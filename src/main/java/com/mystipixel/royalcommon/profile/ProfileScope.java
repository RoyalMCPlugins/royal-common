package com.mystipixel.royalcommon.profile;

import com.mystipixel.royalcommon.hooks.RoyalSkyblockHook;
import com.mystipixel.royalcommon.storage.Database;
import com.mystipixel.royalcommon.storage.DbExecutor;
import com.mystipixel.royalcommon.storage.MainThread;
import com.mystipixel.royalcommon.storage.TxRunner;
import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;

/**
 * Tells a plugin whose data to use: the player's, or that of their RoyalSkyblock profile. Without RoyalSkyblock
 * every player has one set of data under the plugin's own word, exactly as before. With it, every profile has
 * its own. In between, when nobody can tell, the answer is "not now": the plugin shows, gives and takes nothing.
 * What it already holds in memory it still writes, under the key it was read with.
 *
 * <pre>{@code
 * scope = ProfileScope.builder(this)
 *         .perPlayerWord("global")                        // what the tables hold today
 *         .rows(new SackRows(), database, db, "royalsacks", serverId)
 *         .listener(new SackProfiles())
 *         .build();
 * scope.start();                                          // onEnable, after the plugin's tables exist
 *
 * ProfileAnswer now = scope.now(player.getUniqueId());
 * if (!now.ready()) {
 *     messages.send(player, now.reason().passing() ? "loading" : "closed");
 *     return;
 * }
 * ProfileKey key = now.key();
 * db.submit("load " + key, () -> storage.load(key)).thenAcceptAsync(data -> {
 *     if (scope.isCurrent(key)) {                         // the player may have switched meanwhile
 *         cache.put(key, data);
 *     }
 * }, db.mainThread());
 * }</pre>
 *
 * <p>A plugin that lets the owner choose another profile plugin's placeholder still asks here first. The placeholder
 * counts only when the answer is {@link ProfileAnswer.Mode#PER_PLAYER}; with RoyalSkyblock it is not used.
 *
 * <p>With {@link Builder#rows} it also moves rows: old per-player data to a profile when RoyalSkyblock is added,
 * and a coop member's things when they leave. Create one per plugin start and keep it over the plugin's own
 * config reloads. {@link #now}, {@link #isCurrent} and {@link #whereNow} may be called from any thread, the rest
 * on the main thread.
 */
public final class ProfileScope {

    /** What a staff command that moves a player's things did. */
    public enum Outcome {
        MOVED,
        /** Nothing is stored there. */
        NOTHING_THERE,
        /** The player owns nothing but Ironman profiles, or no profile at all. Items never go onto Ironman. */
        NO_PROFILE_FOR_IT,
        /** This player's things are being moved or saved right now; try again in a moment. */
        BUSY,
        /** The player is on another server that uses the same database; move their things when they are not. */
        ON_ANOTHER_SERVER,
        /**
         * RoyalSkyblock has to run for this. Or for {@link ProfileScope#handBack}: it has to be gone for good, and
         * staff must have confirmed that with {@link ProfileScope#confirmRemoval}.
         */
        NOT_NOW,
        /** See the console. */
        FAILED
    }

    private static final long RETRY_MILLIS = 10_000;
    // a coop move that keeps failing closes the data it concerns for a moment at every try, so not too often
    private static final long MAX_MOVE_RETRY_MILLIS = TimeUnit.MINUTES.toMillis(1);
    private static final long ASK_TIMEOUT_SECONDS = 30;
    private static final long PER_PLAYER_NOTE_MILLIS = TimeUnit.DAYS.toMillis(1);
    // how often a profile may vanish right after things were moved to it before it counts as a failure
    private static final int MAX_PICKS = 5;

    /** The plugin's database thread. */
    private interface Worker {
        <T> CompletableFuture<T> submit(String label, Callable<T> work);
    }

    private enum Step { CHECKING, READY, FAILED }

    /** One stay of a player on one profile. */
    private static final class Visit {
        final UUID profile;
        final boolean join;
        volatile Step step = Step.CHECKING;
        volatile long failedAt;
        // tried again without anything having failed
        volatile boolean early;

        Visit(UUID profile, boolean join) {
            this.profile = profile;
            this.join = join;
        }
    }

    private final String perPlayerWord;
    private final Skyblock skyblock;
    private final ProfileListener listener;
    private final MainThread mainThread;
    private final Logger logger;
    private final ProfileMemory memory;
    private final BooleanSupplier hasProfileRows;

    // null without rows()
    private final Worker db;
    private final ProfileTables tables;
    private final ProfileMoves moves;
    private final boolean recordsOnly;

    private volatile boolean started;
    private volatile boolean perPlayer;
    private volatile boolean restartNeeded;
    private volatile long perPlayerNoted;
    private volatile Skyblock.State told;

    private final Map<UUID, Visit> visits = new ConcurrentHashMap<>();
    // players whose old data needs no more looking at while this server runs
    private final Set<UUID> settled = ConcurrentHashMap.newKeySet();
    // players whose old data is being looked at or moved; guards the start of a second look
    private final Set<UUID> working = ConcurrentHashMap.newKeySet();
    // keys whose rows are being moved, with how many moves hold each
    private final Map<ProfileKey, Integer> held = new ConcurrentHashMap<>();
    // where a coop member's things went while this server runs
    private final Map<ProfileKey, ProfileKey> movedTo = new ConcurrentHashMap<>();
    // main thread: notes handed to the database thread
    private final Set<UUID> running = new HashSet<>();
    // main thread: asked for while notes were running, which may just have been told to wait
    private boolean runAgain;
    private volatile boolean movesRunning;
    private volatile long movesTriedAt;
    private volatile long moveRetryMillis = RETRY_MILLIS;
    // players staff are moving things for: closed whichever profile they are on
    private final Set<UUID> staffMoving = ConcurrentHashMap.newKeySet();

    private ProfileScope(Builder builder) {
        this.perPlayerWord = builder.perPlayerWord;
        this.skyblock = builder.skyblock;
        this.listener = new Guarded(builder.listener, builder.logger);
        this.mainThread = builder.mainThread != null ? builder.mainThread : builder.fallback;
        this.logger = builder.logger;
        this.memory = new ProfileMemory(builder.dataFolder, builder.usedBefore, builder.logger);
        this.hasProfileRows = builder.hasProfileRows;
        this.db = builder.db;
        this.tables = builder.rows == null ? null : new ProfileTables(builder.tx, builder.rows, builder.tablePrefix,
                builder.serverId, builder.perPlayerWord, builder.logger, builder.firstWait);
        this.moves = builder.rows == null ? null : new ProfileMoves(builder.dataFolder);
        this.recordsOnly = builder.rows != null && builder.rows.recordsOnly();
    }

    public static Builder builder(Plugin plugin) {
        return new Builder(plugin.getDataFolder(), plugin.getLogger())
                .skyblock(new RoyalSkyblockHook(plugin))
                .fallbackMainThread(MainThread.bukkit(plugin));
    }

    /** Without a server, for unit tests: give it a {@code PretendSkyblock} and {@code MainThread.direct()}. */
    public static Builder builder(File dataFolder, Logger logger) {
        return new Builder(dataFolder, logger);
    }

    public static final class Builder {
        private final File dataFolder;
        private final Logger logger;
        private String perPlayerWord;
        private boolean usedBefore;
        private Skyblock skyblock;
        private MainThread mainThread;
        private MainThread fallback = MainThread.direct();
        private Duration firstWait = ProfileTables.FIRST_WAIT;
        private ProfileListener listener = new ProfileListener() { };
        private BooleanSupplier hasProfileRows = () -> false;
        private ProfileRows rows;
        private TxRunner tx;
        private Worker db;
        private String tablePrefix;
        private String serverId;

        private Builder(File dataFolder, Logger logger) {
            this.dataFolder = dataFolder;
            this.logger = logger;
        }

        /** The word the plugin's rows hold when there are no profiles: {@code global}, blank, or null (the default). */
        public Builder perPlayerWord(String word) {
            this.perPlayerWord = word;
            return this;
        }

        /** True when the plugin's own older file says this server has worked with RoyalSkyblock profiles. */
        public Builder usedBefore(boolean used) {
            this.usedBefore = used;
            return this;
        }

        /**
         * Where results of the helper's work arrive. With {@link #rows} and a {@code DbExecutor} that is the executor's
         * own main thread, which should be a {@code MainQueue}: a reload of an eco plugin loses tasks of
         * {@code MainThread.bukkit}, and what was being moved would stay closed until a restart. It has to be the
         * one the plugin's own database results arrive on, or an older one could overtake a move.
         */
        public Builder mainThread(MainThread thread) {
            this.mainThread = thread;
            return this;
        }

        private Builder fallbackMainThread(MainThread thread) {
            this.fallback = thread;
            return this;
        }

        // for tests
        Builder firstWait(Duration wait) {
            this.firstWait = wait;
            return this;
        }

        public Builder listener(ProfileListener profileListener) {
            this.listener = profileListener;
            return this;
        }

        /**
         * Lets the helper move the plugin's rows, in the plugin's own database and on its database thread. It adds
         * three tables, {@code <tablePrefix>_profile_...}.
         *
         * @param serverId this server's name among those sharing the database, see {@code storage.ServerId}
         */
        public Builder rows(ProfileRows profileRows, TxRunner database, DbExecutor executor, String prefix,
                            String serverId) {
            this.fallback = executor.mainThread();
            return rows(profileRows, database, new Worker() {
                @Override
                public <T> CompletableFuture<T> submit(String label, Callable<T> work) {
                    return executor.submit(label, work);
                }
            }, prefix, serverId);
        }

        /**
         * For a plugin with a database thread of its own instead of a {@code DbExecutor}: one that runs everything the
         * plugin writes, in order. Set {@link #mainThread} as well.
         */
        public Builder rows(ProfileRows profileRows, TxRunner database, Executor databaseThread, String prefix,
                            String serverId) {
            return rows(profileRows, database, new Worker() {
                @Override
                public <T> CompletableFuture<T> submit(String label, Callable<T> work) {
                    CompletableFuture<T> result = new CompletableFuture<>();
                    try {
                        databaseThread.execute(() -> {
                            try {
                                result.complete(work.call());
                            } catch (Exception | Error e) {
                                result.completeExceptionally(e);
                            }
                        });
                    } catch (RejectedExecutionException stopped) {
                        result.completeExceptionally(stopped);
                    }
                    return result;
                }
            }, prefix, serverId);
        }

        private Builder rows(ProfileRows profileRows, TxRunner database, Worker worker, String prefix, String server) {
            this.rows = profileRows;
            this.tx = database;
            this.db = worker;
            this.tablePrefix = prefix;
            this.serverId = server;
            return this;
        }

        public Builder rows(ProfileRows profileRows, Database database, DbExecutor executor, String prefix,
                            String serverId) {
            return rows(profileRows, database.tx(), executor, prefix, serverId);
        }

        /**
         * For a plugin without {@link #rows}: whether its data has anything that belongs to a profile. Asked at a
         * start without RoyalSkyblock.
         */
        public Builder hasProfileData(BooleanSupplier hasProfileData) {
            this.hasProfileRows = hasProfileData;
            return this;
        }

        /** Another RoyalSkyblock than the server's, for tests. */
        public Builder skyblock(Skyblock other) {
            this.skyblock = other;
            return this;
        }

        public ProfileScope build() {
            if (skyblock == null) {
                throw new IllegalStateException("skyblock() is not set");
            }
            return new ProfileScope(this);
        }
    }

    // --- start and stop ---

    /**
     * Call in {@code onEnable}, once the plugin's own tables exist and before players can use it.
     *
     * @throws SQLException when the database can't be used; don't start the plugin
     * @throws IOException  when {@code profile-moves.yml} can't be read; its message is fit for the console. Don't
     *                      start the plugin: somebody's things would be left out
     */
    public void start() throws SQLException, IOException {
        if (tables != null) {
            tables.create();
            moves.load();
        }
        Skyblock.State state = skyblock.state();
        perPlayer = state == Skyblock.State.ABSENT && openWithoutSkyblock();
        if (perPlayer && tables != null) {
            tables.perPlayerRun(memory.skyblockFolderExists());
            perPlayerNoted = System.currentTimeMillis();
        }
        started = true;
        skyblock.listen(new FromSkyblock());
        if (state == Skyblock.State.RUNNING) {
            skyblockRuns();
        } else {
            tell(state);
        }
        runMoves();
    }

    /** Call in {@code onDisable}, before the database thread is shut down. */
    public void stop() {
        skyblock.stopListening();
    }

    private boolean openWithoutSkyblock() {
        if (memory.removalConfirmed()) {
            logger.info("RoyalSkyblock was removed for good, staff confirmed: one set of data per player.");
            return true;
        }
        if (memory.used()) {
            return false;
        }
        boolean folder = memory.skyblockFolderExists();
        boolean data;
        try {
            data = tables != null ? tables.anyProfileRows() : hasProfileRows.getAsBoolean();
        } catch (SQLException | RuntimeException e) {
            logger.log(Level.WARNING, "Could not tell whether there is data of RoyalSkyblock profiles", e);
            data = true;
        }
        if (folder && data) {
            return false;
        }
        if (folder || data) {
            logger.info((folder ? "There is a plugins/RoyalSkyblock folder" : "There is data of RoyalSkyblock profiles")
                    + ", but RoyalSkyblock is not on this server: one set of data per player.");
        }
        return true;
    }

    // RoyalSkyblock appears in a server that has been handing out per-player data: what the plugin holds of that can't
    // be moved safely while it is in use
    private void appeared() {
        if (perPlayer) {
            perPlayer = false;
            restartNeeded = true;
            logger.severe("RoyalSkyblock was loaded while the server is running. Players' things stay closed until the"
                    + " server is restarted.");
        }
    }

    private void skyblockRuns() {
        appeared();
        if (restartNeeded) {
            return;
        }
        told = Skyblock.State.RUNNING;
        memory.endRemoval();
        memory.markSeen();
        if (tables != null) {
            db.submit("decide how old data is moved", () -> tables.mode());
        }
        for (UUID player : skyblock.online()) {
            UUID profile = skyblock.activeProfile(player);
            if (profile != null) {
                arrived(player, profile, true);
            }
        }
    }

    // once for every change, so the console says what is wrong and not over and over
    private void tell(Skyblock.State state) {
        if (state == told) {
            return;
        }
        told = state;
        switch (state) {
            case OFF, RUNNING -> {
                // off is normal while the server starts and stops; serverStarted() and stopped() say it when it isn't
            }
            case TOO_OLD -> logger.severe("This RoyalSkyblock is too old, so players' things stay closed. Update"
                    + " RoyalSkyblock to 2026.52.2 or newer.");
            case ABSENT -> {
                if (!perPlayer) {
                    logger.severe("This server used RoyalSkyblock and it is missing or failed to load, so players' things"
                            + " stay closed to keep their profiles apart. Put RoyalSkyblock back, or, if it was"
                            + " removed for good, confirm that with this plugin's staff command and restart.");
                }
            }
        }
    }

    // --- the question ---

    /** Whose data the player uses right now. Ask again every time; never keep the answer over a tick. */
    public ProfileAnswer now(UUID player) {
        if (!started) {
            return ProfileAnswer.notNow(ProfileAnswer.Reason.NOT_STARTED);
        }
        Skyblock.State state = skyblock.state();
        if (state != Skyblock.State.ABSENT) {
            appeared();
        }
        if (restartNeeded) {
            return ProfileAnswer.notNow(ProfileAnswer.Reason.RESTART_NEEDED);
        }
        return switch (state) {
            case ABSENT -> withoutSkyblock(player);
            case OFF -> closed(state, ProfileAnswer.Reason.SKYBLOCK_OFF);
            case TOO_OLD -> closed(state, ProfileAnswer.Reason.SKYBLOCK_TOO_OLD);
            case RUNNING -> onProfile(player);
        };
    }

    private ProfileAnswer closed(Skyblock.State state, ProfileAnswer.Reason reason) {
        tell(state);
        return ProfileAnswer.notNow(reason);
    }

    private ProfileAnswer withoutSkyblock(UUID player) {
        if (!perPlayer) {
            return closed(Skyblock.State.ABSENT, ProfileAnswer.Reason.SKYBLOCK_MISSING);
        }
        ProfileKey key = new ProfileKey(player, perPlayerWord);
        if (held.containsKey(key)) {
            return ProfileAnswer.notNow(ProfileAnswer.Reason.PROFILE_MOVING);
        }
        long now = System.currentTimeMillis();
        if (tables != null && now - perPlayerNoted > PER_PLAYER_NOTE_MILLIS) {
            perPlayerNoted = now;
            db.submit("note that this server has no RoyalSkyblock", () -> {
                tables.perPlayerRun(memory.skyblockFolderExists());
                return null;
            });
        }
        return ProfileAnswer.perPlayer(key);
    }

    private ProfileAnswer onProfile(UUID player) {
        UUID profile = skyblock.activeProfile(player);
        if (profile == null) {
            return ProfileAnswer.notNow(ProfileAnswer.Reason.PROFILE_LOADING);
        }
        if (tables != null) {
            if (!settled.contains(player)) {
                Visit visit = visits.get(player);
                if (visit == null || !visit.profile.equals(profile)) {
                    // no event yet for this profile, or it was missed
                    mainThread.execute(() -> lookAgain(player));
                    return ProfileAnswer.notNow(ProfileAnswer.Reason.OLD_DATA_MOVING);
                }
                if (visit.step == Step.FAILED) {
                    if (System.currentTimeMillis() - visit.failedAt >= RETRY_MILLIS) {
                        look(player, visit);
                    }
                    return ProfileAnswer.notNow(visit.early ? ProfileAnswer.Reason.OLD_DATA_MOVING
                            : ProfileAnswer.Reason.OLD_DATA_FAILED);
                }
                if (visit.step != Step.READY) {
                    return ProfileAnswer.notNow(ProfileAnswer.Reason.OLD_DATA_MOVING);
                }
            }
            if (staffMoving.contains(player)) {
                return ProfileAnswer.notNow(ProfileAnswer.Reason.PROFILE_MOVING);
            }
            if (!moves.isEmpty() && !movesRunning && System.currentTimeMillis() - movesTriedAt >= moveRetryMillis) {
                movesTriedAt = System.currentTimeMillis();
                mainThread.execute(this::runMoves);
            }
        }
        ProfileKey key = ProfileKey.of(player, profile);
        // also while a move away waits to be tried again: what is put there now would be moved as well
        if (held.containsKey(key) || moves != null && moves.leaving(key)) {
            return ProfileAnswer.notNow(ProfileAnswer.Reason.PROFILE_MOVING);
        }
        if (!memory.markUsed()) {
            return ProfileAnswer.notNow(ProfileAnswer.Reason.FILE_NOT_WRITTEN);
        }
        return ProfileAnswer.perProfile(key);
    }

    /** Whether this is still the data the player uses. Ask it when a database result for the key arrives. */
    public boolean isCurrent(ProfileKey key) {
        return key != null && key.equals(now(key.player()).key());
    }

    /**
     * Where to store something that comes back late for a key: the same key, or the one its rows were moved to
     * when the player left a coop while this server was running.
     */
    public ProfileKey whereNow(ProfileKey key) {
        ProfileKey at = key;
        for (int hops = 0; hops < 16; hops++) {
            ProfileKey next = movedTo.get(at);
            if (next == null) {
                break;
            }
            at = next;
        }
        return at;
    }

    /** Whether this server keeps one set of data per player, because it has no RoyalSkyblock. */
    public boolean isPerPlayer() {
        return started && perPlayer && skyblock.state() == Skyblock.State.ABSENT;
    }

    /** RoyalSkyblock's own answers: gamemode, blocked features, names of profiles, notes. */
    public Skyblock skyblock() {
        return skyblock;
    }

    /** Whether the player is on an Ironman profile. False without RoyalSkyblock. */
    public boolean isIronman(UUID player) {
        return SkyblockProfile.IRONMAN.equalsIgnoreCase(skyblock.gamemode(player));
    }

    // --- old data ---

    // main thread
    private void arrived(UUID player, UUID profile, boolean join) {
        if (restartNeeded) {
            return;
        }
        ProfileKey key = ProfileKey.of(player, profile);
        movedTo.remove(key);   // back on it, for instance invited to the coop again
        Visit visit = new Visit(profile, join);
        visits.put(player, visit);
        if (tables == null || settled.contains(player)) {
            visit.step = Step.READY;
            announce(player);
            return;
        }
        look(player, visit);
    }

    // main thread: RoyalSkyblock says the player is on a profile this has not heard about
    private void lookAgain(UUID player) {
        UUID profile = skyblock.activeProfile(player);
        Visit visit = visits.get(player);
        if (profile != null && (visit == null || !visit.profile.equals(profile))) {
            arrived(player, profile, visit == null);
        }
    }

    private void look(UUID player, Visit visit) {
        if (!working.add(player)) {
            return;   // the running one starts the next when it ends
        }
        visit.step = Step.CHECKING;
        settleOldData(player).whenComplete((result, error) -> mainThread.execute(() -> looked(player, visit, result, error)));
    }

    // main thread; result is null when it failed
    private void looked(UUID player, Visit visit, Settled result, Throwable error) {
        working.remove(player);
        if (result == null) {
            visit.early = causedBy(error, ProfileRows.NotYetException.class);
            if (!visit.early) {
                logger.log(Level.SEVERE, "Could not finish moving the old data of " + player + " to a profile. Their things"
                        + " stay closed; it is tried again when they use them.", error);
            }
            visit.failedAt = System.currentTimeMillis();
            visit.step = Step.FAILED;
        } else {
            visit.step = Step.READY;
            if (result.settled()) {
                settled.add(player);
            }
            if (result.movedTo() != null) {
                listener.oldDataMoved(ProfileKey.of(player, result.movedTo()));
            }
            runMoves();   // a deleted profile may have waited for this
        }
        Visit current = visits.get(player);
        if (current == null) {
            settled.remove(player);
        } else if (current != visit) {
            if (settled.contains(player)) {
                current.step = Step.READY;
                announce(player);
            } else if (current.step == Step.CHECKING) {
                look(player, current);
            }
        } else if (result != null) {
            if (result.waits()) {
                listener.oldDataWaits(player);
            }
            announce(player);
        }
    }

    private static boolean causedBy(Throwable error, Class<? extends Throwable> type) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    /** @param movedTo where the things went just now, or null */
    private record Settled(boolean settled, UUID movedTo, boolean waits) {
        static final Settled DONE = new Settled(true, null, false);
        static final Settled WAITS = new Settled(false, null, true);
    }

    private CompletableFuture<Settled> settleOldData(UUID player) {
        return db.submit("look for old data of " + player, () -> tables.look(player)).thenCompose(found ->
                switch (found.look()) {
                    case SETTLED -> done(Settled.DONE);
                    case OPEN -> done(new Settled(false, null, false));
                    case LATER -> CompletableFuture.failedFuture(new ProfileRows.NotYetException(
                            "old data is not moved in the first minutes after the update"));
                    case CHECK -> check(player, UUID.fromString(found.profile()), 0);
                    case MOVE -> pick(player).thenCompose(target -> target == null
                            ? done(Settled.WAITS)
                            : submitMove("move old data of " + player + " to " + target,
                                    () -> tables.moveOld(player, target, false))
                                    .thenCompose(moved -> moved ? check(player, target, 0)
                                            // another server was first, or staff take care of it now
                                            : done(Settled.DONE)));
                });
    }

    // the profile may have been deleted between asking for it and moving things to it
    private CompletableFuture<Settled> check(UUID player, UUID profile, int picks) {
        return profiles(player).thenCompose(list -> {
            if (list.stream().noneMatch(candidate -> candidate.id().equals(profile))) {
                return moveOn(player, profile, list, picks);
            }
            // asked on the database thread, which does the delete too: the answer may be older than the delete
            return db.submit("old data of " + player + " is in place", () -> {
                if (moves.deleting(ProfileKey.of(player, profile))) {
                    return false;
                }
                tables.checked(player);
                return true;
            }).thenCompose(there -> there ? done(new Settled(true, profile, false)) : moveOn(player, profile, list, picks));
        });
    }

    private CompletableFuture<Settled> moveOn(UUID player, UUID profile, List<SkyblockProfile> known, int picks) {
        if (picks >= MAX_PICKS) {
            return CompletableFuture.failedFuture(new IllegalStateException("no profile stays long enough"));
        }
        UUID next = choose(player, known.stream()
                .filter(candidate -> !moves.deleting(ProfileKey.of(player, candidate.id()))).toList());
        return submitMove("move old data of " + player + " on to " + next, () -> {
            tables.moveOn(player, profile.toString(), next);
            return true;
        }).thenCompose(nothing -> next == null ? done(Settled.WAITS) : check(player, next, picks + 1));
    }

    // a plugin that asks for more time has not failed, so the database thread must not log it as that
    private <T> CompletableFuture<T> submitMove(String label, Callable<T> work) {
        return db.submit(label, () -> {
            try {
                return CompletableFuture.completedFuture(work.call());
            } catch (ProfileRows.NotYetException later) {
                return CompletableFuture.<T>failedFuture(later);
            }
        }).thenCompose(answer -> answer);
    }

    private static <T> CompletableFuture<T> done(T value) {
        return CompletableFuture.completedFuture(value);
    }

    private CompletableFuture<UUID> pick(UUID player) {
        return profiles(player).thenApply(list -> choose(player, list));
    }

    // somebody on a profile has at least that one, so an empty list means RoyalSkyblock could not be asked
    private CompletableFuture<List<SkyblockProfile>> profiles(UUID player) {
        return skyblock.profilesOf(player).orTimeout(ASK_TIMEOUT_SECONDS, TimeUnit.SECONDS).thenApply(list -> {
            if (list.isEmpty()) {
                throw new IllegalStateException("RoyalSkyblock knows no profiles of " + player);
            }
            return list;
        });
    }

    // the oldest profile they own that is not Ironman; records may go to the oldest Ironman one if that is all
    private UUID choose(UUID player, List<SkyblockProfile> list) {
        UUID ironman = null;
        for (SkyblockProfile profile : list) {
            if (!player.equals(profile.owner())) {
                continue;
            }
            if (!profile.ironman()) {
                return profile.id();
            }
            if (ironman == null) {
                ironman = profile.id();
            }
        }
        return recordsOnly ? ironman : null;
    }

    // main thread: the plugin may read what the player uses now
    private void announce(UUID player) {
        ProfileAnswer answer = now(player);
        if (answer.ready()) {
            Visit visit = visits.get(player);
            listener.loaded(answer.key(), visit != null && visit.join);
        }
    }

    // --- coop moves ---

    // main thread, inside RoyalSkyblock's event
    private void changedHands(ProfileKey from, ProfileKey to, ProfileRows.Why why) {
        if (to != null && !to.equals(from)) {
            movedTo.put(from, to);
        }
        if (tables == null) {
            listener.changedHands(from, to, why);
            return;
        }
        ProfileMoves.Note note = new ProfileMoves.Note(UUID.randomUUID(), from, to, why);
        try {
            moves.add(note);
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Could not write " + ProfileMoves.FILE_NAME + ". The things of " + from
                    + (to == null ? " are still deleted" : " still go to " + to) + " now, but if the server stops before"
                    + " that is done, staff have to do it.", e);
        }
        runMoves();
    }

    // main thread
    private void runMoves() {
        if (tables == null) {
            return;
        }
        movesTriedAt = System.currentTimeMillis();
        List<ProfileMoves.Note> todo = new ArrayList<>();
        for (ProfileMoves.Note note : moves.all()) {
            if (running.add(note.id())) {
                todo.add(note);
            } else {
                runAgain = true;
            }
        }
        if (todo.isEmpty()) {
            return;
        }
        movesRunning = true;
        for (ProfileMoves.Note note : todo) {
            hold(note.from());
            if (note.to() != null) {
                hold(note.to());
            }
        }
        db.submit("move the things of " + todo.size() + " former coop member(s)", () -> apply(todo))
                .whenComplete((result, error) -> mainThread.execute(() ->
                        applied(todo, error == null ? result : new Applied(List.of(), true))));
    }

    /** @param failed whether any went wrong, rather than having to wait */
    private record Applied(List<ProfileMoves.Note> done, boolean failed) {
    }

    // Database thread. One that fails or has to wait holds up later ones for the same data, or a delete could
    // overtake a move; the others go on.
    private Applied apply(List<ProfileMoves.Note> todo) {
        List<ProfileMoves.Note> done = new ArrayList<>();
        boolean failed = false;
        for (ProfileMoves.Note note : todo) {
            if (moves.blocked(note)) {
                continue;
            }
            try {
                if (!tables.apply(note)) {
                    continue;
                }
            } catch (ProfileRows.NotYetException later) {
                continue;
            } catch (SQLException | RuntimeException e) {
                failed = true;
                logger.log(Level.SEVERE, "Could not " + (note.to() == null ? "delete the things of " + note.from()
                        : "move the things of " + note.from() + " to " + note.to()) + "; it is tried again", e);
                continue;
            }
            done.add(note);
            try {
                moves.done(note);
                tables.forgetMove(note.id());
            } catch (IOException | SQLException e) {
                // the mark in the database keeps it from being done twice
                logger.log(Level.WARNING, "A coop move is done but still noted in " + ProfileMoves.FILE_NAME, e);
            }
        }
        return new Applied(done, failed);
    }

    // main thread, and only here the data opens again: a read queued before the move has arrived by now and was
    // refused because the answer was still "not now"
    private void applied(List<ProfileMoves.Note> todo, Applied result) {
        Set<ProfileKey> changed = new LinkedHashSet<>();
        for (ProfileMoves.Note note : todo) {
            running.remove(note.id());
            release(note.from());
            changed.add(note.from());
            if (note.to() != null) {
                release(note.to());
                changed.add(note.to());
            }
        }
        movesRunning = !running.isEmpty();
        movesTriedAt = System.currentTimeMillis();
        moveRetryMillis = result.failed() ? Math.min(moveRetryMillis * 2, MAX_MOVE_RETRY_MILLIS) : RETRY_MILLIS;
        for (ProfileMoves.Note note : result.done()) {
            listener.moved(note.from(), note.to(), note.why());
        }
        if (runAgain) {
            runAgain = false;
            runMoves();
        }
        reload(changed);
    }

    private void reload(Set<ProfileKey> changed) {
        for (ProfileKey key : changed) {
            if (key.equals(now(key.player()).key())) {
                listener.loaded(key, false);
            }
        }
    }

    // main thread
    private void hold(ProfileKey key) {
        // forget first: what the plugin queues in it is stored under the key before the move runs
        listener.forget(key);
        held.merge(key, 1, Integer::sum);
    }

    private void release(ProfileKey key) {
        held.computeIfPresent(key, (k, count) -> count == 1 ? null : count - 1);
    }

    // --- staff ---

    /**
     * Staff say that RoyalSkyblock was removed for good, for all Royal plugins of this server. From the next start on
     * there is one set of data per player. The profiles' data stays stored; see {@link #handBack}.
     *
     * @param by who said so, for the file
     * @return false when RoyalSkyblock is on the server
     */
    public boolean confirmRemoval(String by) throws IOException {
        if (skyblock.state() != Skyblock.State.ABSENT) {
            return false;
        }
        memory.confirmRemoval(by);
        return true;
    }

    /** Players who still have data from before RoyalSkyblock, or from a time without it. Needs {@link Builder#rows}. */
    public CompletableFuture<List<UUID>> oldData(int limit) {
        return db.submit("list old data", () -> tables.playersWithOldRows(limit));
    }

    /**
     * Moves a player's data from before RoyalSkyblock to the profile it would go to by itself, online here or
     * offline. For staff, who know where the data comes from. Main thread; completes there. Needs {@link Builder#rows}.
     */
    public CompletableFuture<Outcome> moveOldData(UUID player) {
        if (skyblock.state() != Skyblock.State.RUNNING || restartNeeded) {
            return done(Outcome.NOT_NOW);
        }
        if (!working.add(player)) {
            return done(Outcome.BUSY);
        }
        UUID active = skyblock.activeProfile(player);
        if (active != null) {
            listener.forget(ProfileKey.of(player, active));
        }
        staffMoving.add(player);
        CompletableFuture<Outcome> answer = new CompletableFuture<>();
        db.submit("is " + player + " on another server", () -> tables.openElsewhere(player)).thenCompose(elsewhere ->
                        elsewhere ? done(Outcome.ON_ANOTHER_SERVER) : staffMove(player))
                .whenComplete((outcome, error) -> mainThread.execute(() -> {
                    boolean later = causedBy(error, ProfileRows.NotYetException.class);
                    if (error != null && !later) {
                        logger.log(Level.SEVERE, "Could not move the old data of " + player, error);
                    }
                    staffMoving.remove(player);
                    working.remove(player);
                    staffMoved(player);
                    answer.complete(later ? Outcome.BUSY : error != null ? Outcome.FAILED : outcome);
                }));
        return answer;
    }

    private CompletableFuture<Outcome> staffMove(UUID player) {
        return skyblock.profilesOf(player).orTimeout(ASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .thenApply(list -> choose(player, list))
                .thenCompose(target -> target == null ? done(Outcome.NO_PROFILE_FOR_IT)
                        : submitMove("staff move old data of " + player + " to " + target,
                                () -> tables.moveOld(player, target, true))
                                .thenCompose(moved -> moved ? check(player, target, 0).thenApply(settled ->
                                        settled.settled() ? Outcome.MOVED : Outcome.NO_PROFILE_FOR_IT)
                                        : done(Outcome.NOTHING_THERE)));
    }

    // main thread
    private void staffMoved(UUID player) {
        runMoves();
        Visit visit = visits.get(player);
        if (visit != null && visit.step == Step.CHECKING) {
            look(player, visit);   // they arrived on another profile meanwhile
        } else if (visit != null) {
            announce(player);
        }
    }

    /**
     * After RoyalSkyblock was removed for good: gives one profile's data to its player. {@link Outcome#NOT_NOW} until
     * staff have confirmed the removal ({@link #confirmRemoval}), also on a server that is per player anyway. Main
     * thread; completes there. Needs {@link Builder#rows}.
     */
    public CompletableFuture<Outcome> handBack(UUID player, UUID profile) {
        if (!isPerPlayer() || !memory.removalConfirmed()) {
            return done(Outcome.NOT_NOW);
        }
        if (!working.add(player)) {
            return done(Outcome.BUSY);
        }
        ProfileKey to = tables.old(player);
        hold(to);
        CompletableFuture<Outcome> answer = new CompletableFuture<>();
        submitMove("hand the data of profile " + profile + " to " + player, () -> tables.openElsewhere(player)
                        ? Outcome.ON_ANOTHER_SERVER
                        : tables.handBack(player, profile) ? Outcome.MOVED : Outcome.NOTHING_THERE)
                .whenComplete((outcome, error) -> mainThread.execute(() -> {
                    boolean later = causedBy(error, ProfileRows.NotYetException.class);
                    if (error != null && !later) {
                        logger.log(Level.SEVERE, "Could not hand the data of profile " + profile + " to " + player, error);
                    }
                    release(to);
                    working.remove(player);
                    if (skyblock.online().contains(player)) {
                        reload(Set.of(to));
                    }
                    answer.complete(later ? Outcome.BUSY : error != null ? Outcome.FAILED : outcome);
                }));
        return answer;
    }

    // --- events ---

    private final class FromSkyblock implements Skyblock.Events {

        @Override
        public void started() {
            Skyblock.State state = skyblock.state();
            if (state == Skyblock.State.RUNNING) {
                skyblockRuns();
            } else {
                tell(state);
            }
        }

        @Override
        public void serverStarted() {
            if (skyblock.state() == Skyblock.State.OFF) {
                logger.severe("RoyalSkyblock is installed but did not start, so players' things stay closed to keep"
                        + " their profiles apart. See its own error above.");
            }
        }

        @Override
        public void stopped() {
            logger.severe("RoyalSkyblock was switched off while the server is running, so players' things stay closed to"
                    + " keep their profiles apart.");
        }

        @Override
        public void beforeSwitch(Skyblock.BeforeSwitch event) {
            if (working.contains(event.player()) || held.containsKey(ProfileKey.of(event.player(), event.from()))) {
                event.deny(null);
            }
            listener.beforeSwitch(event);
        }

        @Override
        public void switched(UUID player, UUID from, UUID to) {
            arrived(player, to, from == null);
        }

        @Override
        public void created(UUID profile, UUID owner, String gamemode) {
            listener.created(profile, owner, gamemode);
        }

        @Override
        public void deleted(UUID profile, UUID owner, Set<UUID> formerMembers) {
            changedHands(ProfileKey.of(owner, profile), null, null);
            listener.deleted(profile, owner, formerMembers);
        }

        @Override
        public void memberJoined(UUID profile, UUID member) {
            listener.memberJoined(profile, member);
        }

        @Override
        public void memberRemoved(UUID profile, UUID member, boolean forfeits) {
            listener.memberRemoved(profile, member, forfeits);
        }

        @Override
        public void payout(UUID player, UUID from, UUID to) {
            changedHands(ProfileKey.of(player, from), ProfileKey.of(player, to), ProfileRows.Why.COOP_PAYOUT);
        }

        @Override
        public void forfeitClaimed(UUID profile, UUID formerMember, UUID claimer) {
            changedHands(ProfileKey.of(formerMember, profile), ProfileKey.of(claimer, profile),
                    ProfileRows.Why.COOP_CLAIM);
        }

        @Override
        public void forfeitExpired(UUID profile, UUID formerMember) {
            changedHands(ProfileKey.of(formerMember, profile), null, null);
        }

        @Override
        public void quit(UUID player) {
            visits.remove(player);
            if (!working.contains(player)) {
                settled.remove(player);
            }
        }
    }

    /** The plugin's listener. An error in it is logged and must not keep a move, and so somebody's things, from going on. */
    private record Guarded(ProfileListener plugin, Logger logger) implements ProfileListener {

        private void call(String what, Runnable call) {
            try {
                call.run();
            } catch (RuntimeException | LinkageError e) {
                logger.log(Level.SEVERE, "ProfileListener." + what + " failed", e);
            }
        }

        @Override
        public void loaded(ProfileKey key, boolean join) {
            call("loaded", () -> plugin.loaded(key, join));
        }

        @Override
        public void forget(ProfileKey key) {
            call("forget", () -> plugin.forget(key));
        }

        @Override
        public void beforeSwitch(Skyblock.BeforeSwitch event) {
            call("beforeSwitch", () -> plugin.beforeSwitch(event));
        }

        @Override
        public void oldDataWaits(UUID player) {
            call("oldDataWaits", () -> plugin.oldDataWaits(player));
        }

        @Override
        public void oldDataMoved(ProfileKey to) {
            call("oldDataMoved", () -> plugin.oldDataMoved(to));
        }

        @Override
        public void created(UUID profile, UUID owner, String gamemode) {
            call("created", () -> plugin.created(profile, owner, gamemode));
        }

        @Override
        public void memberJoined(UUID profile, UUID member) {
            call("memberJoined", () -> plugin.memberJoined(profile, member));
        }

        @Override
        public void memberRemoved(UUID profile, UUID member, boolean forfeits) {
            call("memberRemoved", () -> plugin.memberRemoved(profile, member, forfeits));
        }

        @Override
        public void deleted(UUID profile, UUID owner, Set<UUID> formerMembers) {
            call("deleted", () -> plugin.deleted(profile, owner, formerMembers));
        }

        @Override
        public void moved(ProfileKey from, ProfileKey to, ProfileRows.Why why) {
            call("moved", () -> plugin.moved(from, to, why));
        }

        @Override
        public void changedHands(ProfileKey from, ProfileKey to, ProfileRows.Why why) {
            call("changedHands", () -> plugin.changedHands(from, to, why));
        }
    }
}
