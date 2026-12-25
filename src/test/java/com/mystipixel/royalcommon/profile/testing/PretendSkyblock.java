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
import java.util.function.Consumer;

/**
 * A RoyalSkyblock for unit tests, without a server. It keeps profiles in memory and fires the same events in the
 * same order as the real one, on the calling thread. Give it to {@code ProfileScope.builder(folder, logger)}.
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

    /** The player asks for a switch. False when a plugin refused it; see {@link #lastDenyMessage}. */
    public boolean switchTo(UUID player, UUID profile) {
        return switchTo(player, profile, false);
    }

    /** The player is moved whether plugins like it or not, as after a kick from a coop. */
    public void forceSwitch(UUID player, UUID profile) {
        switchTo(player, profile, true);
    }

    private boolean switchTo(UUID player, UUID profile, boolean forced) {
        UUID from = activeProfile(player);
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

    /** The former member gets their things on the profile they are on now. */
    public void payOut(UUID player, UUID coop) {
        events().payout(player, coop, activeProfile(player));
    }

    public void claim(UUID coop, UUID formerMember, UUID claimer) {
        events().forfeitClaimed(coop, formerMember, claimer);
    }

    public void expire(UUID coop, UUID formerMember) {
        events().forfeitExpired(coop, formerMember);
    }

    public void delete(UUID profile) {
        Profile gone;
        synchronized (this) {
            gone = need(profile);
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
        Consumer<UUID> first;
        synchronized (this) {
            first = beforeAnswer;
        }
        first.accept(player);
        synchronized (this) {
            if (unreadable || state != State.RUNNING) {
                return CompletableFuture.failedFuture(new IllegalStateException("profiles can't be read"));
            }
            List<SkyblockProfile> list = new ArrayList<>();
            for (Profile profile : profiles.values()) {
                if (profile.members.contains(player)) {
                    list.add(new SkyblockProfile(profile.id, "Profile " + profile.createdAt, profile.gamemode,
                            profile.owner, profile.createdAt, profile.id.equals(active.get(player))));
                }
            }
            return CompletableFuture.completedFuture(list);
        }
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
