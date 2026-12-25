package com.mystipixel.royalcommon.profile.testing;

import com.mystipixel.royalcommon.profile.Skyblock;
import com.mystipixel.royalcommon.profile.SkyblockProfile;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * A RoyalSkyblock for unit tests, without a server. It keeps profiles in memory and fires the same events in the
 * same order as the real one, on the calling thread. {@link #profilesOf} answers on a thread of its own, as the real
 * one does: call {@link #settle} before looking at a result. Give it to {@code ProfileScope.builder(folder, logger)}.
 *
 * <pre>{@code
 * PretendSkyblock skyblock = new PretendSkyblock();         // RUNNING; pass State.ABSENT for a normal server
 * UUID solo = skyblock.create(player, "solo");
 * skyblock.join(player, solo);
 * skyblock.switchTo(player, skyblock.create(player, "ironman"));
 * }</pre>
 */
public final class PretendSkyblock implements Skyblock {

    private static final class Profile {
        final UUID id = UUID.randomUUID();
        final String gamemode;
        final long createdAt;
        final UUID owner;
        final Set<UUID> members = new LinkedHashSet<>();

        Profile(UUID owner, String gamemode, long createdAt) {
            this.owner = owner;
            this.gamemode = gamemode;
            this.createdAt = createdAt;
            members.add(owner);
        }
    }

    private final Map<UUID, Profile> profiles = new LinkedHashMap<>();
    private final Map<UUID, UUID> active = new HashMap<>();
    private final Set<UUID> online = new LinkedHashSet<>();
    private final Set<UUID> loading = new HashSet<>();
    private final Map<String, String> notes = new HashMap<>();
    private final Set<String> blocked = new HashSet<>();
    private State state;
    private Events events;
    private boolean unreadable;
    private Consumer<UUID> beforeAnswer = player -> { };
    private long clock = 1;
    private final ExecutorService storage = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "PretendSkyblock-Storage");
        thread.setDaemon(true);
        return thread;
    });

    public PretendSkyblock() {
        this(State.RUNNING);
    }

    public PretendSkyblock(State state) {
        this.state = state;
    }

    // --- what a test does ---

    /** Changes the state without a word, as when it is unloaded. {@link #start} is the announced way. */
    public synchronized void setState(State now) {
        state = now;
    }

    /** RoyalSkyblock starts after the plugin under test. */
    public void start() {
        setState(State.RUNNING);
        events().started();
    }

    /** Waits until every question asked so far has been answered. */
    public void settle() {
        CompletableFuture.runAsync(() -> { }, storage).join();
    }

    /** RoyalSkyblock is disabled while the server carries on. */
    public void stop() {
        setState(State.OFF);
        events().stopped();
    }

    /** Every plugin has been started. */
    public void serverStarted() {
        events().serverStarted();
    }

    /** A new profile, not switched to. */
    public UUID create(UUID owner, String gamemode) {
        Profile profile;
        synchronized (this) {
            profile = new Profile(owner, gamemode, clock++);
            profiles.put(profile.id, profile);
        }
        if (events != null) {
            events.created(profile.id, owner, gamemode);
        }
        return profile.id;
    }

    /** Puts a player on the server while their profile is still loading; {@link #join} finishes it. */
    public synchronized void startJoining(UUID player) {
        online.add(player);
        loading.add(player);
    }

    /** The player joins and this profile loads. */
    public void join(UUID player, UUID profile) {
        synchronized (this) {
            if (state != State.RUNNING) {
                throw new IllegalStateException("no profile loads while RoyalSkyblock is " + state);
            }
            online.add(player);
            loading.remove(player);
            active.put(player, need(profile).id);
        }
        if (events != null) {
            events.switched(player, null, profile);
        }
    }

    /** A player on a server without RoyalSkyblock. */
    public synchronized void joinWithoutProfile(UUID player) {
        online.add(player);
    }

    /**
     * The player asks for a switch. False when a plugin refused it, see {@link #lastDenyMessage}, or when they are on
     * that profile already.
     */
    public boolean switchTo(UUID player, UUID profile) {
        return switchTo(player, profile, false);
    }

    /** The player is moved whether plugins like it or not, as after a kick from a coop. */
    public void forceSwitch(UUID player, UUID profile) {
        switchTo(player, profile, true);
    }

    private boolean switchTo(UUID player, UUID profile, boolean forced) {
        UUID from = activeProfile(player);
        if (profile.equals(from)) {
            return false;
        }
        PreSwitch event = new PreSwitch(player, from, need(profile).id, forced);
        events().beforeSwitch(event);
        lastDenyMessage = event.message;
        if (event.denied && !forced) {
            return false;
        }
        synchronized (this) {
            active.put(player, profile);
        }
        events().switched(player, from, profile);
        return true;
    }

    private String lastDenyMessage;

    /** What the plugin that refused the last switch gave as the reason. */
    public String lastDenyMessage() {
        return lastDenyMessage;
    }

    /**
     * The player goes to another server of the network: still here for a moment, but without a profile, and no switch
     * is announced. Follow it with {@link #quit}. False when a plugin refused.
     */
    public boolean changeServer(UUID player) {
        UUID profile = activeProfile(player);
        PreSwitch event = new PreSwitch(player, profile, profile, false);
        events().beforeSwitch(event);
        lastDenyMessage = event.message;
        if (event.denied) {
            return false;
        }
        synchronized (this) {
            loading.add(player);
        }
        return true;
    }

    public void quit(UUID player) {
        events().quit(player);
        synchronized (this) {
            online.remove(player);
            loading.remove(player);
        }
    }

    public void addMember(UUID coop, UUID member) {
        synchronized (this) {
            need(coop).members.add(member);
        }
        events().memberJoined(coop, member);
    }

    /** Off the coop's list. Their things wait for {@link #payOut}, or with forfeits for {@link #claim}. */
    public void removeMember(UUID coop, UUID member, boolean forfeits) {
        synchronized (this) {
            need(coop).members.remove(member);
        }
        events().memberRemoved(coop, member, forfeits);
    }

    /**
     * An online member who is on the coop is removed from it: off the list, moved to another profile and paid out there,
     * all in one tick as RoyalSkyblock does it.
     */
    public void kick(UUID coop, UUID member, UUID landing) {
        removeMember(coop, member, false);
        forceSwitch(member, landing);
        payOut(member, coop);
    }

    /** The former member gets their things on the profile they are on now; never on Ironman, there they wait. */
    public void payOut(UUID player, UUID coop) {
        String gamemode = gamemode(player);
        if (gamemode == null || gamemode.equals(SkyblockProfile.IRONMAN)) {
            throw new IllegalStateException("RoyalSkyblock pays out only to an active profile that is not Ironman");
        }
        events().payout(player, coop, activeProfile(player));
    }

    public void claim(UUID coop, UUID formerMember, UUID claimer) {
        synchronized (this) {
            if (need(coop).members.contains(formerMember)) {
                throw new IllegalStateException("still a member, so there is nothing to claim");
            }
        }
        events().forfeitClaimed(coop, formerMember, claimer);
    }

    public void expire(UUID coop, UUID formerMember) {
        events().forfeitExpired(coop, formerMember);
    }

    /** The owner deletes a profile. Not one somebody is on: switch or {@link #kick} them first. */
    public void delete(UUID profile) {
        Profile gone;
        synchronized (this) {
            gone = need(profile);
            for (UUID member : gone.members) {
                if (profile.equals(activeProfile(member))) {
                    throw new IllegalStateException("RoyalSkyblock does not delete a profile while somebody is on it");
                }
            }
            profiles.remove(profile);
        }
        Set<UUID> former = new HashSet<>(gone.members);
        former.remove(gone.owner);
        events().deleted(profile, gone.owner, former);
    }

    /** {@link #profilesOf} fails until this is set back. */
    public synchronized void setUnreadable(boolean now) {
        unreadable = now;
    }

    /** Runs before each answer of {@link #profilesOf}, for example to delete a profile at a bad moment. */
    public synchronized void beforeAnswer(Consumer<UUID> action) {
        beforeAnswer = action;
    }

    /** The gamemode of a profile blocks this feature: {@code block("ironman", "trade")}. */
    public synchronized void block(String gamemode, String feature) {
        blocked.add(gamemode + "/" + feature);
    }

    // --- what the plugin asks ---

    @Override
    public synchronized State state() {
        return state;
    }

    @Override
    public synchronized UUID activeProfile(UUID player) {
        return state == State.RUNNING && online.contains(player) && !loading.contains(player) ? active.get(player) : null;
    }

    @Override
    public synchronized String gamemode(UUID player) {
        UUID id = activeProfile(player);
        return id == null ? null : profiles.containsKey(id) ? profiles.get(id).gamemode : null;
    }

    @Override
    public synchronized boolean featureBlocked(UUID player, String feature) {
        if (state != State.RUNNING || !online.contains(player)) {
            return false;
        }
        String gamemode = gamemode(player);
        return gamemode == null || blocked.contains(gamemode + "/" + feature);
    }

    @Override
    public CompletableFuture<List<SkyblockProfile>> profilesOf(UUID player) {
        return CompletableFuture.supplyAsync(() -> {
            Consumer<UUID> first;
            synchronized (this) {
                first = beforeAnswer;
            }
            first.accept(player);
            return list(player);
        }, storage);
    }

    private synchronized List<SkyblockProfile> list(UUID player) {
        if (unreadable) {
            throw new IllegalStateException("profiles can't be read");
        }
        List<SkyblockProfile> list = new ArrayList<>();
        for (Profile profile : state == State.RUNNING ? profiles.values() : List.<Profile>of()) {
            if (profile.members.contains(player)) {
                list.add(new SkyblockProfile(profile.id, "Profile " + profile.createdAt, profile.gamemode,
                        profile.owner, profile.createdAt, profile.id.equals(active.get(player))));
            }
        }
        return list;
    }

    @Override
    public synchronized boolean setNote(UUID player, String key, String value) {
        UUID profile = activeProfile(player);
        if (profile == null) {
            return false;
        }
        if (value == null || value.isBlank()) {
            notes.remove(player + "/" + profile + "/" + key);
        } else {
            notes.put(player + "/" + profile + "/" + key, value);
        }
        return true;
    }

    @Override
    public synchronized String note(UUID player, String key) {
        UUID profile = activeProfile(player);
        return profile == null ? null : notes.getOrDefault(player + "/" + profile + "/" + key, "");
    }

    @Override
    public synchronized Collection<UUID> online() {
        return List.copyOf(online);
    }

    @Override
    public void listen(Events listener) {
        events = listener;
    }

    @Override
    public void stopListening() {
        events = null;
    }

    private Events events() {
        if (events == null) {
            throw new IllegalStateException("nobody listens; was ProfileScope.start() called?");
        }
        return events;
    }

    private synchronized Profile need(UUID profile) {
        Profile found = profiles.get(profile);
        if (found == null) {
            throw new IllegalArgumentException("no such profile: " + profile);
        }
        return found;
    }

    private static final class PreSwitch implements BeforeSwitch {
        private final UUID player;
        private final UUID from;
        private final UUID to;
        private final boolean forced;
        private boolean denied;
        private String message;

        PreSwitch(UUID player, UUID from, UUID to, boolean forced) {
            this.player = player;
            this.from = from;
            this.to = to;
            this.forced = forced;
        }

        @Override
        public UUID player() {
            return player;
        }

        @Override
        public UUID from() {
            return from;
        }

        @Override
        public UUID to() {
            return to;
        }

        @Override
        public boolean forced() {
            return forced;
        }

        @Override
        public void deny(String reason) {
            denied = true;
            message = reason;
        }
    }
}
