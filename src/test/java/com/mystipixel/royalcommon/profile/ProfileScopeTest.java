package com.mystipixel.royalcommon.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mystipixel.royalcommon.profile.ProfileAnswer.Mode;
import com.mystipixel.royalcommon.profile.ProfileAnswer.Reason;
import com.mystipixel.royalcommon.profile.ProfileScope.Outcome;
import com.mystipixel.royalcommon.profile.testing.PretendSkyblock;
import com.mystipixel.royalcommon.storage.DbExecutor;
import com.mystipixel.royalcommon.storage.MainQueue;
import com.mystipixel.royalcommon.storage.TestDb;
import com.mystipixel.royalcommon.storage.Tx;
import com.mystipixel.royalcommon.storage.TxRunner;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// A small plugin that keeps amounts per player and scope, with its rows in SQLite (MySqlProfileScopeTest: MySQL).
class ProfileScopeTest {

    static final String WORD = "global";

    @TempDir
    Path plugins;

    final UUID ann = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final List<String> log = new ArrayList<>();
    DataSource source;
    TxRunner tx;
    final List<Server> servers = new ArrayList<>();

    /** One server with the plugin on it. */
    final class Server implements ProfileListener {
        final PretendSkyblock skyblock;
        final Path folder;
        final Logger logger = Logger.getAnonymousLogger();
        final MainQueue main = new MainQueue(task -> { }, logger);
        final DbExecutor db = new DbExecutor("Test", main, logger);
        final AmountRows rows = new AmountRows();
        final List<String> heard = new ArrayList<>();
        ProfileScope scope;
        String denyWith;
        Duration firstWait = Duration.ZERO;
        ProfileKey failForget;

        Server(String name, PretendSkyblock skyblock) {
            this.skyblock = skyblock;
            this.folder = plugins.resolve(name).resolve("plugins").resolve("TestPlugin");
            logger.setUseParentHandlers(false);
            logger.addHandler(new Handler() {
                @Override
                public void publish(LogRecord entry) {
                    synchronized (log) {
                        log.add(entry.getLevel() + " " + entry.getMessage());
                    }
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            });
            servers.add(this);
        }

        Server start() throws Exception {
            scope = ProfileScope.builder(folder.toFile(), logger).skyblock(skyblock).listener(this).firstWait(firstWait)
                    .perPlayerWord(WORD).rows(rows, tx, db, "test", folder.getParent().getParent().getFileName().toString())
                    .build();
            scope.start();
            settle();
            return this;
        }

        void settle() throws Exception {
            for (int quiet = 0; quiet < 12; ) {   // more than the longest chain of database tasks
                skyblock.settle();
                db.submit("wait", () -> null).get();
                quiet = main.drain() ? 0 : quiet + 1;
            }
        }

        void join(UUID player, UUID profile) throws Exception {
            skyblock.join(player, profile);
            settle();
        }

        ProfileAnswer now(UUID player) {
            return scope.now(player);
        }

        <T> T get(CompletableFuture<T> answer) throws Exception {
            settle();
            assertTrue(answer.isDone());
            return answer.get();
        }

        @Override
        public void loaded(ProfileKey key, boolean join) {
            heard.add("loaded " + key.scope() + (join ? " join" : ""));
        }

        @Override
        public void forget(ProfileKey key) {
            heard.add("forget " + key.scope());
            if (key.equals(failForget)) {
                throw new IllegalStateException("made to fail");
            }
        }

        @Override
        public void oldDataWaits(UUID player) {
            heard.add("waits");
        }

        @Override
        public void oldDataMoved(ProfileKey to) {
            heard.add("moved " + to.scope());
        }

        @Override
        public void moved(ProfileKey from, ProfileKey to, ProfileRows.Why why) {
            heard.add(to == null ? "deleted" : "gone " + why);
        }

        @Override
        public void beforeSwitch(Skyblock.BeforeSwitch event) {
            if (denyWith != null) {
                event.deny(denyWith);
            }
        }
    }

    static final class AmountRows implements ProfileRows {
        volatile boolean records;
        volatile boolean fail;
        volatile boolean notYet;
        volatile boolean copies;
        volatile boolean elsewhere;
        volatile Runnable afterMove = () -> { };

        @Override
        public List<String> tables() {
            return List.of("amounts");
        }

        @Override
        public boolean anyProfileRows(Connection connection) throws SQLException {
            try (PreparedStatement select = connection.prepareStatement("SELECT 1 FROM amounts WHERE scope <> ? LIMIT 1")) {
                select.setString(1, WORD);
                try (ResultSet row = select.executeQuery()) {
                    return row.next();
                }
            }
        }

        @Override
        public boolean hasRows(Connection connection, ProfileKey key) throws SQLException {
            return !read(connection, key, "").isEmpty();
        }

        private static List<Long> read(Connection connection, ProfileKey key, String suffix) throws SQLException {
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT qty FROM amounts WHERE owner = ? AND scope = ?" + suffix)) {
                select.setString(1, key.player().toString());
                select.setString(2, key.scope());
                List<Long> found = new ArrayList<>();
                try (ResultSet row = select.executeQuery()) {
                    while (row.next()) {
                        found.add(row.getLong(1));
                    }
                }
                return found;
            }
        }

        @Override
        public List<UUID> playersWithOldRows(Connection connection, int limit) throws SQLException {
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT DISTINCT owner FROM amounts WHERE scope = ? LIMIT ?")) {
                select.setString(1, WORD);
                select.setInt(2, limit);
                List<UUID> found = new ArrayList<>();
                try (ResultSet row = select.executeQuery()) {
                    while (row.next()) {
                        found.add(UUID.fromString(row.getString(1)));
                    }
                }
                return found;
            }
        }

        @Override
        public void move(Tx tx, ProfileKey from, ProfileKey to, Why why) throws SQLException {
            if (notYet) {
                throw new NotYetException("still saving");
            }
            for (long qty : read(tx.connection(), from, tx.dialect().forUpdate())) {
                add(tx.connection(), to, qty);
            }
            if (!copies) {
                delete(tx, from);
            }
            if (fail) {
                throw new SQLException("made to fail");
            }
            afterMove.run();
        }

        @Override
        public void delete(Tx tx, ProfileKey key) throws SQLException {
            try (PreparedStatement delete = tx.connection().prepareStatement(
                    "DELETE FROM amounts WHERE owner = ? AND scope = ?")) {
                delete.setString(1, key.player().toString());
                delete.setString(2, key.scope());
                delete.executeUpdate();
            }
        }

        static void add(Connection connection, ProfileKey key, long qty) throws SQLException {
            long before = read(connection, key, "").stream().mapToLong(Long::longValue).sum();
            try (PreparedStatement replace = connection.prepareStatement(
                    "REPLACE INTO amounts (owner, scope, qty) VALUES (?, ?, ?)")) {
                replace.setString(1, key.player().toString());
                replace.setString(2, key.scope());
                replace.setLong(3, before + qty);
                replace.executeUpdate();
            }
        }

        @Override
        public boolean recordsOnly() {
            return records;
        }

        @Override
        public boolean keepsOldRows() {
            return copies;
        }

        @Override
        public boolean openElsewhere(UUID player) {
            return elsewhere;
        }
    }

    DataSource open() {
        return TestDb.sqlite(plugins.resolve("data.db"));
    }

    @BeforeEach
    void setUp() throws Exception {
        source = open();
        tx = new TxRunner(source);
        for (String table : List.of("amounts", "amounts_before_profiles", "test_profile_state", "test_profile_players",
                "test_profile_moves")) {
            TestDb.exec(tx, "DROP TABLE IF EXISTS " + table);
        }
        TestDb.exec(tx, "CREATE TABLE amounts (owner VARCHAR(36) NOT NULL, scope VARCHAR(64) NOT NULL, qty BIGINT NOT NULL,"
                + " PRIMARY KEY (owner, scope))");
    }

    @AfterEach
    void tearDown() throws Exception {
        servers.forEach(server -> server.db.shutdown(Duration.ofSeconds(5)));
        ((AutoCloseable) source).close();
    }

    void put(UUID player, Object scope, long qty) throws SQLException {
        try (Connection connection = source.getConnection()) {
            AmountRows.add(connection, new ProfileKey(player, scope.toString()), qty);
        }
    }

    long amount(UUID player, Object scope) throws SQLException {
        try (Connection connection = source.getConnection()) {
            return AmountRows.read(connection, new ProfileKey(player, scope.toString()), "").stream()
                    .mapToLong(Long::longValue).sum();
        }
    }

    boolean logged(String part) {
        synchronized (log) {
            return log.stream().anyMatch(line -> line.contains(part));
        }
    }

    static void assertClosed(Reason reason, ProfileAnswer answer) {
        assertEquals(new ProfileAnswer(Mode.NOT_NOW, null, reason), answer);
    }

    void assertProfile(UUID player, UUID profile, ProfileAnswer answer) {
        assertEquals(new ProfileAnswer(Mode.PER_PROFILE, ProfileKey.of(player, profile), null), answer);
    }

    void assertPerPlayer(UUID player, ProfileAnswer answer) {
        assertEquals(new ProfileAnswer(Mode.PER_PLAYER, new ProfileKey(player, WORD), null), answer);
    }

    // --- which data ---

    @Test
    void aServerWithoutSkyblockIsPerPlayer() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        server.skyblock.joinWithoutProfile(ann);
        assertPerPlayer(ann, server.now(ann));
        assertTrue(server.scope.isPerPlayer());
        assertFalse(server.scope.isIronman(ann));
        assertTrue(log.isEmpty(), "nothing to tell a normal server: " + log);
        assertFalse(Files.exists(server.folder.resolve(ProfileMemory.FILE_NAME)));
        assertEquals(5, amount(ann, WORD));
    }

    @Test
    void theWordMayBeNull() throws Exception {
        PretendSkyblock absent = new PretendSkyblock(Skyblock.State.ABSENT);
        ProfileScope scope = ProfileScope.builder(plugins.resolve("x/plugins/P").toFile(), Logger.getAnonymousLogger())
                .skyblock(absent).build();
        assertClosed(Reason.NOT_STARTED, scope.now(ann));
        scope.start();
        assertPerPlayerNull(scope.now(ann));
        assertTrue(scope.isCurrent(new ProfileKey(ann, null)));
        scope.stop();
    }

    private void assertPerPlayerNull(ProfileAnswer answer) {
        assertEquals(new ProfileAnswer(Mode.PER_PLAYER, new ProfileKey(ann, null), null), answer);
        assertTrue(answer.ready());
    }

    @Test
    void followsTheActiveProfile() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        UUID solo = server.skyblock.create(ann, "solo");
        UUID ironman = server.skyblock.create(ann, "ironman");
        server.skyblock.startJoining(ann);
        assertClosed(Reason.PROFILE_LOADING, server.now(ann));
        server.join(ann, solo);
        ProfileAnswer first = server.now(ann);
        assertProfile(ann, solo, first);
        assertFalse(server.scope.isIronman(ann));
        assertTrue(server.skyblock.switchTo(ann, ironman));
        assertProfile(ann, ironman, server.now(ann));
        assertTrue(server.scope.isIronman(ann));
        assertFalse(server.scope.isCurrent(first.key()));
        assertEquals(List.of("loaded " + solo + " join", "loaded " + ironman), server.heard);
        server.skyblock.quit(ann);
        assertClosed(Reason.PROFILE_LOADING, server.now(ann));
    }

    @Test
    void thePluginCanRefuseASwitch() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        UUID solo = server.skyblock.create(ann, "solo");
        UUID other = server.skyblock.create(ann, "solo");
        server.join(ann, solo);
        server.denyWith = "busy";
        assertFalse(server.skyblock.switchTo(ann, other));
        assertEquals("busy", server.skyblock.lastDenyMessage());
        assertProfile(ann, solo, server.now(ann));
        server.skyblock.forceSwitch(ann, other);
        assertProfile(ann, other, server.now(ann));
    }

    @Test
    void closedWhileSkyblockIsOffOrTooOldAndOpenOnceItRuns() throws Exception {
        Server server = new Server("a", new PretendSkyblock(Skyblock.State.OFF)).start();
        UUID solo = server.skyblock.create(ann, "solo");
        server.skyblock.joinWithoutProfile(ann);
        assertClosed(Reason.SKYBLOCK_OFF, server.now(ann));
        server.skyblock.serverStarted();
        assertTrue(logged("SEVERE RoyalSkyblock is installed but did not start"));
        server.skyblock.setState(Skyblock.State.TOO_OLD);
        assertClosed(Reason.SKYBLOCK_TOO_OLD, server.now(ann));
        assertTrue(logged("Update RoyalSkyblock"));
        server.skyblock.start();
        server.join(ann, solo);
        assertProfile(ann, solo, server.now(ann));
        server.skyblock.stop();
        assertClosed(Reason.SKYBLOCK_OFF, server.now(ann));
        assertTrue(logged("SEVERE RoyalSkyblock was switched off"));
        server.skyblock.setState(Skyblock.State.ABSENT);
        assertClosed(Reason.SKYBLOCK_MISSING, server.now(ann));
    }

    @Test
    void skyblockLoadedIntoARunningServerNeedsARestart() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        UUID solo = server.skyblock.create(ann, "solo");
        server.skyblock.joinWithoutProfile(ann);
        assertPerPlayer(ann, server.now(ann));
        server.skyblock.start();
        server.join(ann, solo);
        assertClosed(Reason.RESTART_NEEDED, server.now(ann));
        assertEquals(5, amount(ann, WORD), "the plugin may still write there");
        assertTrue(logged("until the server is restarted"));
    }

    @Test
    void onTheWayToAnotherServerThereIsNoProfile() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        server.join(ann, server.skyblock.create(ann, "solo"));
        assertTrue(server.skyblock.changeServer(ann));
        assertClosed(Reason.PROFILE_LOADING, server.now(ann));
    }

    @Test
    void playersAlreadyOnlineAreMovedToo() throws Exception {
        put(ann, WORD, 5);
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        skyblock.join(ann, solo);
        Server server = new Server("a", skyblock).start();
        assertProfile(ann, solo, server.now(ann));
        assertEquals(5, amount(ann, solo));
        assertEquals(List.of("moved " + solo, "loaded " + solo + " join"), server.heard);
    }

    // --- a start without RoyalSkyblock ---

    @Test
    void aMissingSkyblockClosesUntilStaffConfirm() throws Exception {
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        new Server("a", skyblock).start().join(ann, solo);

        Server without = new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        assertClosed(Reason.SKYBLOCK_MISSING, without.now(ann));
        assertTrue(logged("SEVERE This server used RoyalSkyblock"));
        assertTrue(without.scope.confirmRemoval("Victor"));
        assertClosed(Reason.SKYBLOCK_MISSING, without.now(ann));

        Server confirmed = new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        assertPerPlayer(ann, confirmed.now(ann));

        Server back = new Server("a", skyblock).start();
        assertFalse(back.scope.confirmRemoval("Victor"));
        assertClosed(Reason.SKYBLOCK_MISSING,
                new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start().now(ann));
    }

    @Test
    void tryingSkyblockWithoutPlayersDoesNotClose() throws Exception {
        new Server("a", new PretendSkyblock()).start();
        assertPerPlayer(ann, new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start().now(ann));
    }

    @Test
    void withoutAFileItClosesOnlyWithProfileDataAndTheFolder() throws Exception {
        assertPerPlayer(ann, new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start().now(ann));
        Files.createDirectories(plugins.resolve("a/plugins/RoyalSkyblock"));
        assertPerPlayer(ann, new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start().now(ann));
        assertTrue(logged("There is a plugins/RoyalSkyblock folder"));
        put(bob, UUID.randomUUID(), 1);
        assertClosed(Reason.SKYBLOCK_MISSING,
                new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start().now(ann));
        assertPerPlayer(ann, new Server("b", new PretendSkyblock(Skyblock.State.ABSENT)).start().now(ann));
        assertTrue(logged("There is data of RoyalSkyblock profiles"));
    }

    @Test
    void anUnreadableFileCountsAsUsedAndIsReplacedOnceSkyblockRuns() throws Exception {
        Path file = plugins.resolve("a/plugins/TestPlugin").resolve(ProfileMemory.FILE_NAME);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "seen: [");
        assertClosed(Reason.SKYBLOCK_MISSING,
                new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start().now(ann));
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        Server server = new Server("a", skyblock).start();
        server.join(ann, solo);
        assertProfile(ann, solo, server.now(ann));
        assertTrue(Files.readString(file).contains("used: true"));
    }

    @Test
    void closedWhenTheFileCannotBeWritten() throws Exception {
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        Server server = new Server("a", skyblock);
        Files.createDirectories(server.folder.getParent());
        Files.writeString(server.folder, "");   // a file where the plugin's folder should be
        server.start().join(ann, solo);
        assertClosed(Reason.FILE_NOT_WRITTEN, server.now(ann));
    }

    // --- old data ---

    @Test
    void oldDataGoesToTheOldestOwnProfileThatIsNotIronman() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock()).start();
        PretendSkyblock skyblock = server.skyblock;
        UUID ironman = skyblock.create(ann, "ironman");
        UUID coop = skyblock.create(bob, "coop");
        skyblock.addMember(coop, ann);
        UUID solo = skyblock.create(ann, "solo");
        skyblock.create(ann, "solo");
        put(ann, solo, 2);
        TestDb.exec(tx, "UPDATE test_profile_state SET value = 'automatic' WHERE name = 'old-data'");

        skyblock.join(ann, ironman);
        assertClosed(Reason.OLD_DATA_MOVING, server.now(ann));
        assertFalse(skyblock.switchTo(ann, solo), "a switch waits for the move");
        server.settle();
        assertProfile(ann, ironman, server.now(ann));
        assertEquals(7, amount(ann, solo));
        assertEquals(0, amount(ann, WORD));
        assertEquals(0, amount(ann, ironman));
        assertEquals(List.of("moved " + solo, "loaded " + ironman + " join"), server.heard);
        assertBackup(5 + 2);
    }

    void assertBackup(long total) throws Exception {
        File copy = plugins.resolve("data.db.before-profiles").toFile();
        assertTrue(copy.isFile());
        try (var backup = TestDb.sqlite(copy.toPath())) {
            assertEquals(total, TestDb.queryLong(new TxRunner(backup), "SELECT SUM(qty) FROM amounts"));
        }
    }

    @Test
    void itemsWaitForAnIronmanPlayerAndRecordsDoNot() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock()).start();
        UUID ironman = server.skyblock.create(ann, "ironman");
        server.join(ann, ironman);
        assertProfile(ann, ironman, server.now(ann));
        assertEquals(5, amount(ann, WORD));
        assertEquals(List.of("waits", "loaded " + ironman + " join"), server.heard);
        assertEquals(Outcome.NO_PROFILE_FOR_IT, server.get(server.scope.moveOldData(ann)));

        UUID solo = server.skyblock.create(ann, "solo");
        assertTrue(server.skyblock.switchTo(ann, solo));
        assertClosed(Reason.OLD_DATA_MOVING, server.now(ann));
        server.settle();
        assertEquals(5, amount(ann, solo));

        put(bob, WORD, 3);
        Server records = new Server("b", new PretendSkyblock());
        records.rows.records = true;
        records.start();
        UUID only = records.skyblock.create(bob, "ironman");
        records.join(bob, only);
        assertEquals(3, amount(bob, only));
    }

    @Test
    void aFailedMoveStaysClosedAndIsTriedAgain() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock()).start();
        server.rows.fail = true;
        UUID solo = server.skyblock.create(ann, "solo");
        server.join(ann, solo);
        assertClosed(Reason.OLD_DATA_FAILED, server.now(ann));
        assertEquals(5, amount(ann, WORD));
        assertEquals(0, amount(ann, solo));
        assertEquals(List.of(), server.heard);
        server.rows.fail = false;
        server.skyblock.quit(ann);
        server.join(ann, solo);
        assertProfile(ann, solo, server.now(ann));
        assertEquals(5, amount(ann, solo));
    }

    @Test
    void aPluginThatIsStillSavingIsAskedAgainWithoutAnError() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock()).start();
        server.rows.notYet = true;
        UUID solo = server.skyblock.create(ann, "solo");
        server.join(ann, solo);
        assertClosed(Reason.OLD_DATA_MOVING, server.now(ann));
        server.skyblock.quit(ann);
        assertEquals(Outcome.BUSY, server.get(server.scope.moveOldData(ann)));
        assertFalse(logged("SEVERE"), log.toString());
        server.rows.notYet = false;
        server.join(ann, solo);
        assertEquals(5, amount(ann, solo));
    }

    @Test
    void skyblockNotAnsweringKeepsItClosed() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock()).start();
        UUID solo = server.skyblock.create(ann, "solo");
        server.skyblock.setUnreadable(true);
        server.join(ann, solo);
        assertClosed(Reason.OLD_DATA_FAILED, server.now(ann));
        assertEquals(5, amount(ann, WORD));
    }

    @Test
    void aProfileDeletedDuringTheMoveDoesNotTakeTheThingsWithIt() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock()).start();
        UUID first = server.skyblock.create(ann, "solo");
        UUID second = server.skyblock.create(ann, "solo");
        // gone between the move and the look whether it is still there; the delete comes in while the move is unchecked
        AtomicBoolean moved = new AtomicBoolean();
        CountDownLatch deleted = new CountDownLatch(1);
        server.rows.afterMove = () -> {
            if (moved.compareAndSet(false, true)) {
                server.main.execute(() -> deleteThen(server, first, deleted));
            }
        };
        server.skyblock.beforeAnswer(player -> {
            if (moved.get()) {
                runOnMain(server, deleted);
            }
        });
        server.join(ann, second);
        assertEquals(5, amount(ann, second));
        assertEquals(0, amount(ann, first));
        assertEquals(0, amount(ann, WORD));
        assertProfile(ann, second, server.now(ann));
        assertTrue(new ProfileMovesReader(server.folder).isEmpty(), "the delete was done afterwards");
    }

    @Test
    void aProfileDeletedRightAfterTheAnswerIsNoticed() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock()).start();
        UUID first = server.skyblock.create(ann, "solo");
        UUID second = server.skyblock.create(ann, "solo");
        // the answer still has the profile, and it is deleted while what follows waits for the database thread
        AtomicBoolean moved = new AtomicBoolean();
        AtomicBoolean asked = new AtomicBoolean();
        CountDownLatch deleted = new CountDownLatch(1);
        server.rows.afterMove = () -> moved.set(true);
        server.skyblock.beforeAnswer(player -> {
            if (moved.get() && asked.compareAndSet(false, true)) {
                server.db.submit("keep the thread busy", () -> {
                    server.skyblock.settle();
                    server.main.execute(() -> deleteThen(server, first, deleted));
                    runOnMain(server, deleted);
                    return null;
                });
            }
        });
        server.join(ann, second);
        assertEquals(0, deleted.getCount());
        assertEquals(5, amount(ann, second));
        assertEquals(0, amount(ann, first));
        assertEquals(0, amount(ann, WORD));
        assertProfile(ann, second, server.now(ann));
        assertTrue(new ProfileMovesReader(server.folder).isEmpty(), "the delete was done afterwards");
    }

    static void deleteThen(Server server, UUID profile, CountDownLatch deleted) {
        server.skyblock.delete(profile);
        deleted.countDown();
    }

    // the test's own thread may have taken the task already, so an empty queue doesn't mean it is done
    static void runOnMain(Server server, CountDownLatch until) {
        server.main.drain();
        try {
            assertTrue(until.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What is still noted on disk. */
    record ProfileMovesReader(Path folder) {
        boolean isEmpty() throws IOException {
            ProfileMoves moves = new ProfileMoves(folder.toFile());
            moves.load();
            return moves.all().isEmpty();
        }
    }

    @Test
    void aMoveInterruptedBeforeTheCheckIsCheckedAtTheNextJoin() throws Exception {
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID gone = UUID.randomUUID();
        UUID solo = skyblock.create(ann, "solo");
        Server server = new Server("a", skyblock).start();
        put(ann, gone, 5);
        TestDb.exec(tx, "INSERT INTO test_profile_players VALUES ('" + ann + "', '" + gone + "', 0, 0)");
        server.join(ann, solo);
        assertEquals(5, amount(ann, solo));
        assertEquals(0, amount(ann, gone));
    }

    @Test
    void profileDataThatWasThereAlreadyLeavesOldDataToStaff() throws Exception {
        put(ann, WORD, 5);
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        put(ann, solo, 2);
        Server server = new Server("a", skyblock).start();
        server.join(ann, solo);
        assertProfile(ann, solo, server.now(ann));
        assertEquals(5, amount(ann, WORD));
        assertTrue(logged("there is data of profiles already"));
        assertEquals(List.of(ann), server.get(server.scope.oldData(10)));

        server.heard.clear();
        CompletableFuture<Outcome> moving = server.scope.moveOldData(ann);
        assertClosed(Reason.PROFILE_MOVING, server.now(ann));
        assertEquals(Outcome.BUSY, server.scope.moveOldData(ann).get());
        assertEquals(Outcome.MOVED, server.get(moving));
        assertEquals(7, amount(ann, solo));
        assertEquals(List.of("forget " + solo, "loaded " + solo + " join"), server.heard);
        assertEquals(Outcome.NOTHING_THERE, server.get(server.scope.moveOldData(ann)));
        assertProfile(ann, solo, server.now(ann));
    }

    @Test
    void anotherServerWithoutSkyblockLeavesOldDataToStaff() throws Exception {
        put(ann, WORD, 5);
        new Server("survival", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        Server server = new Server("sky", skyblock).start();
        server.join(ann, solo);
        assertEquals(5, amount(ann, WORD));
        assertTrue(logged("without RoyalSkyblock used this database"));
    }

    @Test
    void aRunBesideASkyblockFolderLeavesOldDataToStaff() throws Exception {
        Files.createDirectories(plugins.resolve("a/plugins/RoyalSkyblock"));
        new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        put(ann, WORD, 5);
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        new Server("a", skyblock).start().join(ann, solo);
        assertEquals(0, amount(ann, solo));
        assertEquals(5, amount(ann, WORD));
    }

    @Test
    void keptOldRowsAreNoSurprise() throws Exception {
        put(ann, WORD, 5);
        put(bob, WORD, 3);
        Server server = new Server("a", new PretendSkyblock());
        server.rows.copies = true;
        server.start();
        UUID solo = server.skyblock.create(ann, "solo");
        server.join(ann, solo);
        server.skyblock.quit(ann);
        server.join(ann, solo);
        assertEquals(5, amount(ann, solo), "copied once");
        assertEquals(5, amount(ann, WORD));
        UUID other = server.skyblock.create(bob, "solo");
        server.join(bob, other);
        assertEquals(3, amount(bob, other));
    }

    @Test
    void staffCannotMoveThingsThatAreOpenOnAnotherServer() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock()).start();
        server.skyblock.create(ann, "solo");
        server.rows.elsewhere = true;
        assertEquals(Outcome.ON_ANOTHER_SERVER, server.get(server.scope.moveOldData(ann)));
        assertEquals(5, amount(ann, WORD));
    }

    @Test
    void theSameServerWithoutSkyblockBeforeStillMovesByItself() throws Exception {
        put(ann, WORD, 5);
        new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        new Server("a", skyblock).start().join(ann, solo);
        assertEquals(5, amount(ann, solo));
    }

    @Test
    void aLaterStartWithoutSkyblockEndsMovingByItself() throws Exception {
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        new Server("a", skyblock).start();
        new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        put(ann, WORD, 5);
        new Server("a", skyblock).start().join(ann, solo);
        assertEquals(5, amount(ann, WORD));
        assertEquals(0, amount(ann, solo));
    }

    @Test
    void newOldDataOfAPlayerWhoIsDoneIsNoticed() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        UUID solo = server.skyblock.create(ann, "solo");
        server.join(ann, solo);
        server.skyblock.quit(ann);
        put(ann, WORD, 5);
        put(bob, WORD, 3);
        server.join(ann, solo);
        assertEquals(5, amount(ann, WORD));
        assertTrue(logged("a server on this database that was not updated"));
        server.join(bob, server.skyblock.create(bob, "solo"));
        assertEquals(3, amount(bob, WORD), "nobody's is moved by itself any more");
    }

    @Test
    void afterTheRemovalStaffCanHandAProfileBack() throws Exception {
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID solo = skyblock.create(ann, "solo");
        Server server = new Server("a", skyblock).start();
        server.join(ann, solo);
        put(ann, solo, 5);
        assertEquals(Outcome.NOT_NOW, server.scope.handBack(ann, solo).get());
        Server without = new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        assertEquals(Outcome.NOT_NOW, without.scope.handBack(ann, solo).get());
        without.scope.confirmRemoval("Victor");
        without = new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        without.skyblock.joinWithoutProfile(ann);
        without.rows.elsewhere = true;
        assertEquals(Outcome.ON_ANOTHER_SERVER, without.get(without.scope.handBack(ann, solo)));
        without.rows.elsewhere = false;
        without.rows.notYet = true;
        assertEquals(Outcome.BUSY, without.get(without.scope.handBack(ann, solo)));
        assertFalse(logged("hand the data"), log.toString());
        assertEquals(5, amount(ann, solo));
        assertEquals(0, amount(ann, WORD));
        without.rows.notYet = false;
        without.rows.fail = true;
        assertEquals(Outcome.FAILED, without.get(without.scope.handBack(ann, solo)));
        assertTrue(logged("Could not hand the data"));
        assertEquals(5, amount(ann, solo));
        without.rows.fail = false;
        List<String> once = List.of("forget " + WORD, "loaded " + WORD);
        assertEquals(Collections.nCopies(3, once).stream().flatMap(List::stream).toList(), without.heard);
        without.heard.clear();
        assertEquals(Outcome.MOVED, without.get(without.scope.handBack(ann, solo)));
        assertEquals(5, amount(ann, WORD));
        assertEquals(List.of("forget " + WORD, "loaded " + WORD), without.heard);
        assertEquals(Outcome.NOTHING_THERE, without.get(without.scope.handBack(ann, solo)));
    }

    @Test
    void handingBackNeedsTheConfirmedRemoval() throws Exception {
        UUID solo = UUID.randomUUID();
        put(ann, solo, 5);
        Server server = new Server("a", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        assertTrue(server.scope.isPerPlayer());
        assertEquals(Outcome.NOT_NOW, server.get(server.scope.handBack(ann, solo)));
        assertEquals(5, amount(ann, solo));
        assertEquals(0, amount(ann, WORD));
        Files.createDirectories(plugins.resolve("a").resolve("plugins"));
        server.scope.confirmRemoval("Victor");
        assertEquals(Outcome.MOVED, server.get(server.scope.handBack(ann, solo)));
        assertEquals(5, amount(ann, WORD));
    }

    // --- coops ---

    @Test
    void aPayoutMovesTheMembersThingsToTheirProfile() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        PretendSkyblock skyblock = server.skyblock;
        UUID coop = skyblock.create(bob, "coop");
        UUID solo = skyblock.create(ann, "solo");
        skyblock.addMember(coop, ann);
        server.join(ann, coop);
        put(ann, coop, 5);
        put(bob, coop, 9);
        put(ann, solo, 1);
        ProfileKey old = server.now(ann).key();
        skyblock.removeMember(coop, ann, false);
        skyblock.forceSwitch(ann, solo);
        server.settle();
        assertEquals(5, amount(ann, coop), "stays until the payout");
        server.heard.clear();
        skyblock.payOut(ann, coop);
        assertClosed(Reason.PROFILE_MOVING, server.now(ann));
        assertEquals(ProfileKey.of(ann, solo), server.scope.whereNow(old));
        assertFalse(new ProfileMovesReader(server.folder).isEmpty(), "written down before the event is over");
        server.settle();
        assertEquals(6, amount(ann, solo));
        assertEquals(0, amount(ann, coop));
        assertEquals(9, amount(bob, coop));
        assertEquals(List.of("forget " + coop, "forget " + solo, "gone COOP_PAYOUT", "loaded " + solo),
                server.heard);
        assertProfile(ann, solo, server.now(ann));
        assertTrue(new ProfileMovesReader(server.folder).isEmpty());
        assertEquals(0, TestDb.queryLong(tx, "SELECT COUNT(*) FROM test_profile_moves"));

        skyblock.addMember(coop, ann);
        skyblock.switchTo(ann, coop);
        assertEquals(old, server.scope.whereNow(old), "invited again: it is theirs again");
    }

    @Test
    void aFailedPayoutIsDoneAtTheNextStart() throws Exception {
        PretendSkyblock skyblock = new PretendSkyblock();
        Server server = new Server("a", skyblock).start();
        UUID coop = skyblock.create(bob, "coop");
        UUID solo = skyblock.create(ann, "solo");
        server.join(ann, solo);
        put(ann, coop, 5);
        server.rows.fail = true;
        skyblock.payOut(ann, coop);
        server.settle();
        assertEquals(5, amount(ann, coop));
        assertProfile(ann, solo, server.now(ann));
        skyblock.switchTo(ann, skyblock.create(ann, "solo"));
        skyblock.delete(solo);   // must not overtake the payout that waits
        server.rows.fail = false;
        new Server("a", skyblock).start();
        assertEquals(0, amount(ann, coop));
        assertEquals(0, amount(ann, solo));
        assertTrue(new ProfileMovesReader(server.folder).isEmpty());
    }

    @Test
    void whatWasReadBeforeAMoveIsNotTakenForNew() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        PretendSkyblock skyblock = server.skyblock;
        UUID coop = skyblock.create(bob, "coop");
        UUID solo = skyblock.create(ann, "solo");
        skyblock.addMember(coop, ann);
        server.join(ann, solo);
        skyblock.switchTo(ann, coop);
        put(ann, coop, 5);
        put(ann, solo, 1);
        ProfileKey key = ProfileKey.of(ann, solo);
        List<Boolean> accepted = new ArrayList<>();
        skyblock.removeMember(coop, ann, false);
        skyblock.forceSwitch(ann, solo);
        server.db.submit("load", () -> amount(ann, solo))
                .thenAcceptAsync(old -> accepted.add(server.scope.isCurrent(key)), server.db.mainThread());
        skyblock.payOut(ann, coop);
        server.db.submit("wait", () -> null).get();   // both are done before the next tick
        server.settle();
        assertEquals(List.of(false), accepted);
        assertEquals("loaded " + solo, server.heard.getLast());
        assertProfile(ann, solo, server.now(ann));
    }

    @Test
    void aLaterMoveWaitsForAnEarlierOneThatFails() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        PretendSkyblock skyblock = server.skyblock;
        UUID coop = skyblock.create(UUID.randomUUID(), "coop");
        UUID solo = skyblock.create(bob, "solo");
        skyblock.addMember(coop, bob);
        server.join(bob, coop);
        put(ann, coop, 5);
        put(bob, coop, 1);
        server.rows.afterMove = () -> {
            server.rows.afterMove = () -> { };
            throw new IllegalStateException("made to fail once");
        };
        skyblock.claim(coop, ann, bob);
        skyblock.kick(coop, bob, solo);
        server.settle();
        skyblock.expire(UUID.randomUUID(), ann);   // anything that makes it try again
        server.settle();
        assertEquals(6, amount(bob, solo));
        assertEquals(0, amount(bob, coop));
        assertTrue(new ProfileMovesReader(server.folder).isEmpty());
    }

    @Test
    void nothingCanBePutWhereAMoveIsStillToTakeThingsFrom() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        PretendSkyblock skyblock = server.skyblock;
        UUID coop = skyblock.create(bob, "coop");
        put(ann, coop, 5);
        server.rows.notYet = true;
        skyblock.claim(coop, ann, bob);
        server.settle();
        assertFalse(logged("SEVERE"));
        skyblock.addMember(coop, ann);
        server.join(ann, coop);
        assertClosed(Reason.PROFILE_MOVING, server.now(ann));
        server.rows.notYet = false;
        skyblock.expire(UUID.randomUUID(), ann);
        server.settle();
        assertEquals(5, amount(bob, coop));
        assertProfile(ann, coop, server.now(ann));
        assertEquals("loaded " + coop, server.heard.getLast());
    }

    @Test
    void anErrorInThePluginDoesNotStopAMove() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        PretendSkyblock skyblock = server.skyblock;
        UUID coop = skyblock.create(bob, "coop");
        UUID solo = skyblock.create(ann, "solo");
        server.join(ann, solo);
        put(ann, coop, 5);
        server.failForget = ProfileKey.of(ann, solo);
        skyblock.payOut(ann, coop);
        server.settle();
        assertEquals(5, amount(ann, solo));
        assertProfile(ann, solo, server.now(ann));
        assertTrue(logged("ProfileListener.forget failed"));
    }

    @Test
    void worksWithThePluginsOwnDatabaseThread() throws Exception {
        put(ann, WORD, 5);
        Server server = new Server("a", new PretendSkyblock());
        java.util.concurrent.Executor own = task -> server.db.submit("own", task);
        ProfileScope scope = ProfileScope.builder(server.folder.toFile(), server.logger).skyblock(server.skyblock)
                .mainThread(server.main).perPlayerWord(WORD).firstWait(Duration.ZERO)
                .rows(server.rows, tx, own, "test", "a").build();
        scope.start();
        UUID solo = server.skyblock.create(ann, "solo");
        server.join(ann, solo);
        assertProfile(ann, solo, scope.now(ann));
        assertEquals(5, amount(ann, solo));
    }

    @Test
    void aMoveThatWasDoneBeforeACrashIsNotRepeated() throws Exception {
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID coop = skyblock.create(bob, "coop");
        UUID solo = skyblock.create(ann, "solo");
        Server server = new Server("a", skyblock).start();
        ProfileMoves.Note note = new ProfileMoves.Note(UUID.randomUUID(), ProfileKey.of(ann, coop),
                ProfileKey.of(ann, solo), ProfileRows.Why.COOP_PAYOUT);
        new ProfileMoves(server.folder.toFile()).add(note);
        TestDb.exec(tx, "INSERT INTO test_profile_moves VALUES ('" + note.id() + "')");
        put(ann, coop, 5);   // since then they joined the coop again
        new Server("a", skyblock).start();
        assertEquals(5, amount(ann, coop));
        assertTrue(new ProfileMovesReader(server.folder).isEmpty());
    }

    @Test
    void claimsExpiriesAndDeletedProfiles() throws Exception {
        Server server = new Server("a", new PretendSkyblock()).start();
        PretendSkyblock skyblock = server.skyblock;
        UUID cat = UUID.randomUUID();
        UUID coop = skyblock.create(bob, "coop");
        put(ann, coop, 5);
        put(bob, coop, 1);
        put(cat, coop, 7);
        skyblock.claim(coop, ann, bob);
        server.settle();
        assertEquals(6, amount(bob, coop));
        assertEquals(0, amount(ann, coop));
        put(ann, coop, 2);
        skyblock.expire(coop, ann);
        server.settle();
        assertEquals(0, amount(ann, coop));
        assertEquals(List.of("forget " + coop, "forget " + coop, "gone COOP_CLAIM", "forget " + coop, "deleted"), server.heard);
        skyblock.delete(coop);
        server.settle();
        assertEquals(0, amount(bob, coop));
        assertEquals(7, amount(cat, coop), "a former member is still owed theirs");
    }

    @Test
    void aBrokenMovesFileStopsTheStart() throws Exception {
        Server server = new Server("a", new PretendSkyblock());
        Files.createDirectories(server.folder);
        Files.writeString(server.folder.resolve(ProfileMoves.FILE_NAME), "moves:\n- id: x\n");
        IOException refused = assertThrows(IOException.class, server::start);
        assertTrue(refused.getMessage().contains("not readable"));
    }

    @Test
    void withoutRowsThePluginHearsWhoGetsWhat() throws Exception {
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID coop = skyblock.create(bob, "coop");
        UUID solo = skyblock.create(ann, "solo");
        List<String> heard = new ArrayList<>();
        ProfileScope scope = ProfileScope.builder(plugins.resolve("x/plugins/P").toFile(), Logger.getAnonymousLogger())
                .skyblock(skyblock).listener(new ProfileListener() {
                    @Override
                    public void changedHands(ProfileKey from, ProfileKey to, ProfileRows.Why why) {
                        heard.add(why + " " + from + " " + to);
                    }
                }).build();
        scope.start();
        skyblock.join(ann, solo);
        assertProfile(ann, solo, scope.now(ann));
        skyblock.payOut(ann, coop);
        assertEquals(ProfileKey.of(ann, solo), scope.whereNow(ProfileKey.of(ann, coop)));
        skyblock.quit(ann);
        skyblock.delete(solo);
        assertEquals(List.of("COOP_PAYOUT " + ann + "/" + coop + " " + ann + "/" + solo, "null " + ann + "/" + solo + " null"),
                heard);
        assertNotNull(scope.skyblock());
        assertNull(scope.now(bob).key());
    }
}
