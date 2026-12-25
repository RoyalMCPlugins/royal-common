package com.mystipixel.royalcommon.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.File;
import java.sql.SQLException;
import java.util.Properties;
import java.util.logging.Logger;
import javax.sql.DataSource;

/**
 * A plugin's connection pool, opened the same way in every plugin.
 *
 * <ul>
 *   <li>SQLite: one connection, WAL, {@code synchronous=FULL}, a 5 s busy timeout and foreign keys on.</li>
 *   <li>MySQL and MariaDB: a short row lock wait on every connection, so one frozen server holding a lock
 *       cannot block this plugin's database thread for minutes.</li>
 * </ul>
 *
 * {@link #open} either returns a working database or throws with the pool closed; there is no half-open
 * state. A plugin that gets the exception must not start (see {@code util.Startup}).
 *
 * <pre>{@code
 * DatabaseSettings settings = DatabaseSettings.from(getConfig().getConfigurationSection("storage"))
 *         .poolName("RoyalBank").sqliteFile("bank.db").mysqlDatabase("royalbank").build();
 * Database database = Database.open(settings, getDataFolder(), getLogger());
 * }</pre>
 *
 * Needs HikariCP and the JDBC driver in the plugin's {@code libraries:}.
 */
public final class Database implements AutoCloseable {

    static final int SQLITE_BUSY_TIMEOUT_MS = 5000;
    private static final String SQLITE_DRIVER = "org.sqlite.JDBC";
    private static final String MYSQL_DRIVER = "com.mysql.cj.jdbc.Driver";
    private static final int OPEN_ATTEMPTS = 10;

    private final DataSource dataSource;
    private final TxRunner tx;

    private Database(DataSource dataSource, TxRunner tx) {
        this.dataSource = dataSource;
        this.tx = tx;
    }

    /**
     * Blocks while it connects, for up to the configured connection timeout: fine in {@code onEnable}, not on
     * the main thread of a running server.
     *
     * @throws SQLException with a message fit for the console when the type is unknown, a library is missing
     *                      or the database cannot be reached
     */
    public static Database open(DatabaseSettings settings, File dataFolder, Logger logger) throws SQLException {
        boolean mysql = settings.isMysql();
        if (!mysql && !settings.type.equals("sqlite")) {
            throw new SQLException("storage.type '" + settings.type + "' is not supported; use sqlite, mysql or"
                    + " mariadb");
        }
        HikariDataSource pool;
        try {
            pool = mysql ? openMysql(settings) : openSqlite(settings, dataFolder);
        } catch (LinkageError missing) {
            throw new SQLException("HikariCP is not available; add com.zaxxer:HikariCP to the plugin's libraries",
                    missing);
        } catch (RuntimeException failed) {
            throw new SQLException("Could not connect to the " + settings.type + " database: " + rootMessage(failed),
                    failed);
        }
        try {
            Database database = new Database(pool, new TxRunner(pool));
            logger.info("Connected to " + (mysql
                    ? settings.type + " storage (" + settings.host + ":" + settings.port + "/" + settings.database + ")."
                    : "sqlite storage (" + settings.sqliteFile + ")."));
            return database;
        } catch (SQLException | RuntimeException failed) {
            pool.close();
            throw failed;
        }
    }

    /**
     * Wraps a data source that is already set up, for tests. {@link #close} closes it when it is
     * {@link AutoCloseable}.
     */
    public static Database of(DataSource dataSource) throws SQLException {
        return new Database(dataSource, new TxRunner(dataSource));
    }

    private static HikariDataSource openMysql(DatabaseSettings settings) throws SQLException {
        loadDriver(MYSQL_DRIVER, "com.mysql:mysql-connector-j");
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName(settings.poolName);
        hikari.setConnectionTimeout(settings.connectionTimeoutSeconds * 1000L);
        String properties = settings.properties == null || settings.properties.isBlank() ? "" : "?" + settings.properties;
        hikari.setJdbcUrl("jdbc:mysql://" + settings.host + ":" + settings.port + "/" + settings.database + properties);
        hikari.setDriverClassName(MYSQL_DRIVER);
        hikari.setUsername(settings.username);
        hikari.setPassword(settings.password);
        hikari.setMaximumPoolSize(settings.poolSize);
        hikari.setConnectionInitSql(lockWaitSql(settings.lockWaitSeconds));
        return new HikariDataSource(hikari);
    }

    /**
     * The statement every MySQL connection starts with. InnoDB waits 50 s for a row lock by default, and
     * {@link TxRunner} retries a lock wait timeout. For a plugin that opens its own pool; {@link #open} already
     * runs it.
     */
    public static String lockWaitSql(int seconds) {
        return "SET SESSION innodb_lock_wait_timeout = " + seconds;
    }

    private static HikariDataSource openSqlite(DatabaseSettings settings, File dataFolder) throws SQLException {
        loadDriver(SQLITE_DRIVER, "org.xerial:sqlite-jdbc");
        if (!dataFolder.isDirectory() && !dataFolder.mkdirs()) {
            throw new SQLException("Could not create the plugin folder " + dataFolder.getAbsolutePath());
        }
        File file = new File(dataFolder, settings.sqliteFile);
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName(settings.poolName);
        hikari.setConnectionTimeout(settings.connectionTimeoutSeconds * 1000L);
        hikari.setJdbcUrl("jdbc:sqlite:" + file.getAbsolutePath());
        hikari.setDriverClassName(SQLITE_DRIVER);
        hikari.setMaximumPoolSize(settings.sqlitePoolSize);
        // driver properties, not connectionInitSql: sqlite-jdbc runs only the first statement of that
        hikari.setDataSourceProperties(sqliteProperties(settings.sqliteSynchronous));
        // Switching a new file to WAL takes a lock that busy_timeout does not cover, so a second server
        // opening the same file at the same moment gets SQLITE_BUSY at once.
        for (int attempt = 1; ; attempt++) {
            try {
                return new HikariDataSource(hikari);
            } catch (RuntimeException failed) {
                if (attempt >= OPEN_ATTEMPTS || !rootMessage(failed).contains("SQLITE_BUSY")) {
                    throw failed;
                }
                try {
                    Thread.sleep(200L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw failed;
                }
            }
        }
    }

    static Properties sqliteProperties(String synchronous) {
        Properties properties = new Properties();
        properties.setProperty("journal_mode", "WAL");
        properties.setProperty("synchronous", synchronous);
        properties.setProperty("busy_timeout", String.valueOf(SQLITE_BUSY_TIMEOUT_MS));
        properties.setProperty("foreign_keys", "true");
        return properties;
    }

    // the class loader that holds this (shaded) class is the plugin's, which is where Paper puts its libraries
    private static void loadDriver(String driverClass, String library) throws SQLException {
        try {
            Class.forName(driverClass, true, Database.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError missing) {
            throw new SQLException("The database driver " + driverClass + " is not available; add " + library
                    + " to the plugin's libraries", missing);
        }
    }

    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null ? root.getClass().getSimpleName() : message;
    }

    public TxRunner tx() {
        return tx;
    }

    /** The pool, for read-only queries outside a transaction such as a version poll. */
    public DataSource dataSource() {
        return dataSource;
    }

    public Dialect dialect() {
        return tx.dialect();
    }

    /** Closes the pool. Call last in {@code onDisable}, after the database thread has been shut down. */
    @Override
    public void close() {
        if (dataSource instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
                // nothing useful to do with a pool that will not close during shutdown
            }
        }
        if (dialect() == Dialect.MYSQL) {
            stopMysqlCleanupThread();
        }
    }

    // Connector/J keeps a thread that would pin this plugin's class loader after a plugin reload. Each plugin
    // has its own copy of the driver, so this stops no other plugin's.
    private static void stopMysqlCleanupThread() {
        try {
            Class<?> cleanup = Class.forName("com.mysql.cj.jdbc.AbandonedConnectionCleanupThread", false,
                    Database.class.getClassLoader());
            cleanup.getMethod("uncheckedShutdown").invoke(null);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            // another driver, or none
        }
    }
}
