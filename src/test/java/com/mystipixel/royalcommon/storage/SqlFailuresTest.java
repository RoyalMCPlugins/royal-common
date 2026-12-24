package com.mystipixel.royalcommon.storage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLTransactionRollbackException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqlFailuresTest {

    @TempDir
    java.nio.file.Path dir;

    @Test
    void temporaryMySqlFailuresKeepTheRows() {
        assertTrue(SqlFailures.isOutage(new SQLTransactionRollbackException("deadlock", "40001", 1213)));
        assertTrue(SqlFailures.isOutage(new SQLException("lock wait timeout", "HY000", 1205)));
        assertTrue(SqlFailures.isOutage(new SQLException("read-only", "HY000", 1290)));
        assertTrue(SqlFailures.isOutage(new SQLException("gone", "08S01", 0)));
    }

    @Test
    void aBadRowIsNotAnOutage() {
        assertFalse(SqlFailures.isOutage(new SQLIntegrityConstraintViolationException("duplicate", "23000", 1062)));
        assertFalse(SqlFailures.isOutage(new SQLException("data too long", "22001", 1406)));
        assertFalse(SqlFailures.isOutage(new SQLException("no such column", "42S22", 1054)));
    }

    @Test
    void realSqliteAndPoolFailures() throws Exception {
        String url = "jdbc:sqlite:" + dir.resolve("t.db");
        try (Connection one = DriverManager.getConnection(url); Connection two = DriverManager.getConnection(url);
                Statement a = one.createStatement(); Statement b = two.createStatement()) {
            a.execute("CREATE TABLE t (id INTEGER PRIMARY KEY)");
            a.execute("INSERT INTO t VALUES (1)");
            assertFalse(SqlFailures.isOutage(assertThrows(SQLException.class, () -> a.execute("INSERT INTO t VALUES (1)"))));
            b.execute("PRAGMA busy_timeout = 0");
            a.execute("BEGIN IMMEDIATE");
            assertTrue(SqlFailures.isOutage(assertThrows(SQLException.class, () -> b.execute("INSERT INTO t VALUES (2)"))));
            a.execute("ROLLBACK");
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        HikariDataSource pool = new HikariDataSource(config);
        pool.close();
        assertTrue(SqlFailures.isOutage(assertThrows(SQLException.class, pool::getConnection)));
    }
}
