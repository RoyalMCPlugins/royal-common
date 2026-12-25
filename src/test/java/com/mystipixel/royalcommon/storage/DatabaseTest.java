package com.mystipixel.royalcommon.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.sql.Statement;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseTest {

    private static final Logger LOGGER = Logger.getLogger("DatabaseTest");

    @TempDir
    Path dir;

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    private static String pragma(Database database, String name) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("PRAGMA " + name)) {
            row.next();
            return row.getString(1);
        }
    }

    @Test
    void opensSqliteWithTheSharedSettings() throws Exception {
        DatabaseSettings settings = DatabaseSettings.from(null).poolName("RoyalTest").sqliteFile("test.db").build();
        Path folder = dir.resolve("plugins/RoyalTest");
        try (Database database = Database.open(settings, folder.toFile(), LOGGER)) {
            assertEquals(Dialect.SQLITE, database.dialect());
            assertEquals("wal", pragma(database, "journal_mode"));
            assertEquals("2", pragma(database, "synchronous"), "FULL");
            assertEquals("5000", pragma(database, "busy_timeout"));
            assertEquals("1", pragma(database, "foreign_keys"));
            assertEquals(1, ((HikariDataSource) database.dataSource()).getMaximumPoolSize());
            database.tx().inTransaction(tx -> {
                try (Statement statement = tx.connection().createStatement()) {
                    statement.executeUpdate("CREATE TABLE t (id INTEGER PRIMARY KEY)");
                }
                return null;
            });
            assertTrue(Files.isRegularFile(folder.resolve("test.db")));
        }
    }

    @Test
    void aPluginCanKeepItsOwnSqliteSettings() throws Exception {
        DatabaseSettings settings = DatabaseSettings.from(yaml("sqlite-file: islands.db\n"))
                .sqliteSynchronous("normal").sqlitePoolSize(4).build();
        try (Database database = Database.open(settings, dir.toFile(), LOGGER)) {
            assertEquals("1", pragma(database, "synchronous"), "NORMAL");
            assertEquals(4, ((HikariDataSource) database.dataSource()).getMaximumPoolSize());
            assertTrue(Files.isRegularFile(dir.resolve("islands.db")));
        }
    }

    @Test
    void readsTheStorageSection() throws Exception {
        DatabaseSettings defaults = DatabaseSettings.from(yaml("type: SQLITE\n")).build();
        assertEquals("sqlite", defaults.type());
        assertFalse(defaults.isMysql());
        assertEquals(10, defaults.connectionTimeoutSeconds);
        assertEquals(10, defaults.lockWaitSeconds);

        DatabaseSettings settings = DatabaseSettings.from(yaml("""
                type: MariaDB
                connection-timeout-seconds: 3
                mysql:
                  host: db.example
                  port: 3307
                  username: royal
                  password: secret
                  pool-size: 1
                  lock-wait-seconds: 99999
                """)).mysqlDatabase("royalbank").mysqlMinPoolSize(2).build();
        assertTrue(settings.isMysql());
        assertEquals("db.example", settings.host);
        assertEquals(3307, settings.port);
        assertEquals("royalbank", settings.database, "the plugin's default when the key is absent");
        assertEquals("royal", settings.username);
        assertEquals("secret", settings.password);
        assertEquals(2, settings.poolSize, "never below the plugin's minimum");
        assertEquals(3600, settings.lockWaitSeconds);
        assertEquals(3, settings.connectionTimeoutSeconds);
    }

    @Test
    void onlyTheLineAnOlderVersionShippedIsReadAsTheNewDefault() throws Exception {
        assertEquals("useSSL=false&allowPublicKeyRetrieval=true", properties("type: mysql\n"));
        assertEquals("useSSL=false&allowPublicKeyRetrieval=true", properties("mysql: {properties: 'useSSL=false'}\n"));
        for (String own : new String[]{"", "useSSL=true", "useSSL=false&serverTimezone=UTC"}) {
            assertEquals(own, properties("mysql: {properties: '" + own + "'}\n"), "the admin's own line stays");
        }
        assertEquals("useSSL=false", DatabaseSettings.from(yaml("mysql: {properties: 'useSSL=false'}\n"))
                .build().properties, "a plugin that never shipped the short line leaves it alone");
    }

    private static String properties(String storage) throws Exception {
        return DatabaseSettings.from(yaml(storage)).oldMysqlProperties("useSSL=false").build().properties;
    }

    @Test
    void anUnknownTypeIsAnErrorNotSqlite() throws Exception {
        DatabaseSettings settings = DatabaseSettings.from(yaml("type: postgres\n")).build();
        SQLException error = assertThrows(SQLException.class, () -> Database.open(settings, dir.toFile(), LOGGER));
        assertTrue(error.getMessage().contains("'postgres' is not supported"), error.getMessage());
        try (var files = Files.list(dir)) {
            assertEquals(0, files.count(), "no stray SQLite file");
        }
    }

    @Test
    void aDatabaseThatCannotBeReachedThrowsInsteadOfHalfOpening() throws Exception {
        // port 1 refuses at once
        DatabaseSettings settings = DatabaseSettings.from(yaml("""
                type: mysql
                connection-timeout-seconds: 1
                mysql:
                  host: 127.0.0.1
                  port: 1
                """)).build();
        SQLException error = assertThrows(SQLException.class, () -> Database.open(settings, dir.toFile(), LOGGER));
        assertTrue(error.getMessage().startsWith("Could not connect to the mysql database"), error.getMessage());
    }

    @Test
    void tellsAnOutageFromABadRow() throws Exception {
        assertTrue(SqlFailures.isOutage(new SQLTransientConnectionException("pool timed out")));
        assertTrue(SqlFailures.isOutage(new SQLException("link failure", "08S01")));
        assertTrue(SqlFailures.isOutage(new SQLException("wrapped", new SQLException("gone", "08006"))));
        assertFalse(SqlFailures.isOutage(new SQLException("Duplicate entry", "23000", 1062)));
        assertFalse(SqlFailures.isOutage(new SQLException("Data too long", "22001", 1406)));

        try (Database database = Database.open(DatabaseSettings.from(null).build(), dir.toFile(), LOGGER)) {
            SQLException badRow = assertThrows(SQLException.class, () -> database.tx().inTransaction(tx -> {
                try (Statement statement = tx.connection().createStatement()) {
                    statement.executeUpdate("CREATE TABLE t (id INTEGER PRIMARY KEY)");
                    statement.executeUpdate("INSERT INTO t VALUES (1)");
                    statement.executeUpdate("INSERT INTO t VALUES (1)");
                }
                return null;
            }));
            assertFalse(SqlFailures.isOutage(badRow));
        }
    }
}
