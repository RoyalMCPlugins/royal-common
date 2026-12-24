package com.mystipixel.royalcommon.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DuplicateServerCheckTest {

    @TempDir
    Path dir;

    private final List<String> logged = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private HikariDataSource pool;
    private TxRunner db;

    @BeforeEach
    void setUp() throws SQLException {
        logger.setFilter(record -> {
            logged.add(record.getMessage());
            return false;
        });
        pool = TestDb.sqlite(dir.resolve("test.db"));
        db = new TxRunner(pool);
        server("any").createTable();
    }

    @AfterEach
    void tearDown() {
        pool.close();
    }

    private DuplicateServerCheck server(String id) {
        return new DuplicateServerCheck(db, "royaltest", id, logger);
    }

    @Test
    void aCopiedServerIsReportedByBothSidesOnce() throws Exception {
        DuplicateServerCheck original = server("lobby");
        DuplicateServerCheck copy = server("lobby");
        assertTrue(original.beat());
        assertTrue(copy.beat(), "looks like a restart so far");
        assertFalse(original.beat());
        assertFalse(copy.beat());
        assertFalse(original.beat());
        assertEquals(2, logged.size(), "once per server, not on every beat");
        assertTrue(logged.get(0).contains("'lobby'"));
    }

    @Test
    void aRestartOrAnotherIdIsNotReported() throws Exception {
        DuplicateServerCheck beforeCrash = server("lobby");
        beforeCrash.beat();
        beforeCrash.beat();
        DuplicateServerCheck restarted = server("lobby");
        DuplicateServerCheck survival = server("survival");
        for (int i = 0; i < 3; i++) {
            assertTrue(restarted.beat());
            assertTrue(survival.beat());
        }
        assertTrue(logged.isEmpty());
    }

    @Test
    void theReportStopsBeingTrueOnceTheOtherServerIsGone() throws Exception {
        DuplicateServerCheck original = server("lobby");
        original.beat();
        server("lobby").beat();
        assertFalse(original.beat());
        assertTrue(original.beat());
    }
}
