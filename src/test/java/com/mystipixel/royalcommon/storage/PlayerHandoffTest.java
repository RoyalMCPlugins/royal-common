package com.mystipixel.royalcommon.storage;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Two PlayerHandoff objects with different server ids on one SQLite file stand in for two servers.
class PlayerHandoffTest {

    @TempDir
    Path dir;

    private HikariDataSource pool;
    private TxRunner db;
    private PlayerHandoff lobby;
    private PlayerHandoff survival;
    private final UUID alice = UUID.randomUUID();

    @BeforeEach
    void setUp() throws SQLException {
        pool = TestDb.sqlite(dir.resolve("test.db"));
        db = new TxRunner(pool);
        lobby = new PlayerHandoff(db, "royaltest", "lobby", Duration.ofMinutes(1));
        survival = new PlayerHandoff(db, "royaltest", "survival", Duration.ofMinutes(1));
        lobby.createTable();
        survival.createTable();
    }

    @AfterEach
    void tearDown() {
        pool.close();
    }

    @Test
    void tableNameUsesThePrefix() {
        assertEquals("royaltest_player_session", lobby.table());
    }

    @Test
    void followsAPlayerFromServerToServer() throws SQLException {
        assertEquals(PlayerHandoff.Status.NO_RECORD, survival.check(alice).status());

        lobby.markActive(alice);
        assertEquals(PlayerHandoff.Status.THIS_SERVER, lobby.check(alice).status());
        PlayerHandoff.Result busy = survival.check(alice);
        assertEquals(PlayerHandoff.Status.ACTIVE_ELSEWHERE, busy.status());
        assertEquals("lobby", busy.holder());
        assertFalse(busy.ready());

        assertTrue(lobby.markSaved(alice));
        PlayerHandoff.Result saved = survival.check(alice);
        assertEquals(PlayerHandoff.Status.SAVED, saved.status());
        assertTrue(saved.ready());

        survival.markActive(alice);
        assertEquals(PlayerHandoff.Status.ACTIVE_ELSEWHERE, lobby.check(alice).status());
        assertFalse(lobby.markSaved(alice), "a late save from the old server must not mark the new one's row");
        assertEquals(PlayerHandoff.Status.ACTIVE_ELSEWHERE, lobby.check(alice).status());
    }

    @Test
    void rowsOfAServerThatStoppedHeartbeatingGoStale() throws Exception {
        PlayerHandoff crashed = new PlayerHandoff(db, "royaltest", "crashed", Duration.ofMillis(300));
        PlayerHandoff waiting = new PlayerHandoff(db, "royaltest", "waiting", Duration.ofMillis(300));
        crashed.markActive(alice);
        assertEquals(PlayerHandoff.Status.ACTIVE_ELSEWHERE, waiting.check(alice).status());

        Thread.sleep(200);
        assertEquals(1, crashed.heartbeat());
        Thread.sleep(200);
        assertEquals(PlayerHandoff.Status.ACTIVE_ELSEWHERE, waiting.check(alice).status(), "heartbeat kept it fresh");

        Thread.sleep(250);
        assertEquals(PlayerHandoff.Status.STALE, waiting.check(alice).status());
    }

    // The crashed server comes back under the same id and heartbeats again. Its old rows must not stay fresh.
    @Test
    void aCrashedServerThatRestartsStopsClaimingItsPlayers() throws Exception {
        UUID bob = UUID.randomUUID();
        UUID carol = UUID.randomUUID();
        PlayerHandoff crashed = new PlayerHandoff(db, "royaltest", "crashed", Duration.ofMillis(400));
        PlayerHandoff other = new PlayerHandoff(db, "royaltest", "other", Duration.ofMillis(400));
        crashed.markActive(alice);
        crashed.markActive(bob);
        other.markActive(carol);
        // the process dies here: no markSaved for alice or bob

        PlayerHandoff restarted = new PlayerHandoff(db, "royaltest", "crashed", Duration.ofMillis(400));
        restarted.markActive(carol.equals(alice) ? bob : UUID.randomUUID()); // someone new joins the restarted server
        assertEquals(1, restarted.heartbeat(), "only the player it loaded itself, not the two left from the crash");
        assertEquals(PlayerHandoff.Status.ACTIVE_ELSEWHERE, other.check(alice).status(), "not stale yet");

        Thread.sleep(250);
        restarted.heartbeat();
        other.heartbeat();
        assertEquals(2, restarted.releaseLeftovers(), "alice and bob, untouched for over half the stale time");
        assertEquals(PlayerHandoff.Status.SAVED, other.check(alice).status());
        assertTrue(other.check(bob).ready());
        assertEquals(PlayerHandoff.Status.THIS_SERVER, other.check(carol).status(), "another server's players are untouched");
        assertEquals(0, restarted.releaseLeftovers());
        assertEquals(1, restarted.heartbeat(), "its own live player is still held");

        // and the player can then move on normally
        other.markActive(alice);
        assertEquals(PlayerHandoff.Status.ACTIVE_ELSEWHERE, restarted.check(alice).status());
    }

    @Test
    void leftoversGoStaleEvenWithoutTheReleaseCall() throws Exception {
        PlayerHandoff crashed = new PlayerHandoff(db, "royaltest", "crashed", Duration.ofMillis(300));
        PlayerHandoff other = new PlayerHandoff(db, "royaltest", "other", Duration.ofMillis(300));
        crashed.markActive(alice);
        PlayerHandoff restarted = new PlayerHandoff(db, "royaltest", "crashed", Duration.ofMillis(300));
        for (int i = 0; i < 4; i++) {
            Thread.sleep(100);
            assertEquals(0, restarted.heartbeat());
        }
        assertEquals(PlayerHandoff.Status.STALE, other.check(alice).status());
    }

    // two servers given the same id by mistake: one starting up must not free the other's live players
    @Test
    void releasingLeftoversSparesRowsThatAreStillRefreshed() throws Exception {
        PlayerHandoff twinA = new PlayerHandoff(db, "royaltest", "copied", Duration.ofMinutes(1));
        PlayerHandoff twinB = new PlayerHandoff(db, "royaltest", "copied", Duration.ofMinutes(1));
        PlayerHandoff third = new PlayerHandoff(db, "royaltest", "third", Duration.ofMinutes(1));
        twinA.markActive(alice);
        assertEquals(0, twinB.releaseLeftovers());
        assertEquals(PlayerHandoff.Status.ACTIVE_ELSEWHERE, third.check(alice).status());
    }

    @Test
    void aSavedPlayerIsNoLongerRefreshed() throws Exception {
        lobby.markActive(alice);
        assertEquals(1, lobby.heartbeat());
        assertTrue(lobby.markSaved(alice));
        assertEquals(0, lobby.heartbeat());
        lobby.markActive(alice);
        survival.markActive(alice); // taken over
        assertEquals(0, lobby.heartbeat(), "the row is another server's now");
        assertEquals(1, survival.heartbeat());
    }

    @Test
    void sqliteNeverWaits() throws SQLException {
        lobby.markActive(alice);
        long start = System.nanoTime();
        PlayerHandoff.Result result = survival.awaitSaved(alice, Duration.ofSeconds(10));
        assertEquals(PlayerHandoff.Status.SINGLE_SERVER, result.status());
        assertTrue(result.ready());
        assertTrue(System.nanoTime() - start < Duration.ofSeconds(1).toNanos());
    }
}
