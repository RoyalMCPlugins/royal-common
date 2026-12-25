package com.mystipixel.royalcommon.storage;

import java.util.Locale;
import org.bukkit.configuration.ConfigurationSection;

/**
 * What {@link Database#open} needs, read from a plugin's {@code storage:} section. Every key is optional:
 *
 * <pre>
 * storage:
 *   type: sqlite                  # sqlite, mysql or mariadb
 *   sqlite-file: bank.db
 *   connection-timeout-seconds: 10
 *   mysql:
 *     host: localhost
 *     port: 3306
 *     database: royalbank
 *     username: root
 *     password: ""
 *     properties: "useSSL=false&allowPublicKeyRetrieval=true"
 *     pool-size: 10
 *     lock-wait-seconds: 10
 * </pre>
 */
public final class DatabaseSettings {

    /**
     * Without {@code allowPublicKeyRetrieval} a fresh MySQL 8 or newer turns away a user made the normal way
     * (caching_sha2_password) when the connection is not encrypted.
     */
    public static final String DEFAULT_MYSQL_PROPERTIES = "useSSL=false&allowPublicKeyRetrieval=true";

    public static final class Builder {
        private final ConfigurationSection storage;
        private String poolName = "Royal";
        private String sqliteFile = "data.db";
        private String sqliteSynchronous = "FULL";
        private int sqlitePoolSize = 1;
        private String mysqlDatabase = "minecraft";
        private String mysqlProperties = DEFAULT_MYSQL_PROPERTIES;
        private String oldMysqlProperties;
        private int mysqlPoolSize = 10;
        private int mysqlMinPoolSize = 1;

        private Builder(ConfigurationSection storage) {
            this.storage = storage;
        }

        /** Names the pool's threads and the log lines; use the plugin's name. */
        public Builder poolName(String poolName) {
            this.poolName = poolName;
            return this;
        }

        /** The file name used when {@code sqlite-file} is absent. */
        public Builder sqliteFile(String sqliteFile) {
            this.sqliteFile = sqliteFile;
            return this;
        }

        /**
         * FULL by default: with WAL, NORMAL can lose the last commits on a power cut or OS crash. Only for a
         * plugin that already runs on NORMAL and accepts that.
         */
        public Builder sqliteSynchronous(String mode) {
            String upper = mode.toUpperCase(Locale.ROOT);
            if (!upper.equals("FULL") && !upper.equals("NORMAL") && !upper.equals("EXTRA")) {
                throw new IllegalArgumentException("synchronous must be FULL, NORMAL or EXTRA: " + mode);
            }
            this.sqliteSynchronous = upper;
            return this;
        }

        /**
         * 1 by default: one connection serialises a plugin's transactions and cannot hit SQLITE_BUSY against
         * itself. Only for a plugin that already runs with more.
         */
        public Builder sqlitePoolSize(int size) {
            this.sqlitePoolSize = Math.max(1, size);
            return this;
        }

        /** The database name used when {@code mysql.database} is absent. */
        public Builder mysqlDatabase(String mysqlDatabase) {
            this.mysqlDatabase = mysqlDatabase;
            return this;
        }

        /** The JDBC URL properties used when {@code mysql.properties} is absent. */
        public Builder mysqlProperties(String mysqlProperties) {
            this.mysqlProperties = mysqlProperties;
            return this;
        }

        /**
         * The {@code mysql.properties} line an older version of the plugin shipped. A config that still has exactly
         * this line gets the current default instead, in memory only; any other value is the admin's and stays.
         */
        public Builder oldMysqlProperties(String oldMysqlProperties) {
            this.oldMysqlProperties = oldMysqlProperties;
            return this;
        }

        /** The pool size used when {@code mysql.pool-size} is absent. */
        public Builder mysqlPoolSize(int mysqlPoolSize) {
            this.mysqlPoolSize = mysqlPoolSize;
            return this;
        }

        /** The smallest pool allowed whatever the config says; 1 by default. */
        public Builder mysqlMinPoolSize(int mysqlMinPoolSize) {
            this.mysqlMinPoolSize = Math.max(1, mysqlMinPoolSize);
            return this;
        }

        public DatabaseSettings build() {
            return new DatabaseSettings(this);
        }
    }

    /** @param storage the plugin's {@code storage:} section; null reads as an empty one */
    public static Builder from(ConfigurationSection storage) {
        return new Builder(storage);
    }

    final String poolName;
    final String type;
    final String sqliteFile;
    final String sqliteSynchronous;
    final int sqlitePoolSize;
    final int connectionTimeoutSeconds;
    final String host;
    final int port;
    final String database;
    final String username;
    final String password;
    final String properties;
    final int poolSize;
    final int lockWaitSeconds;

    private DatabaseSettings(Builder builder) {
        ConfigurationSection storage = builder.storage;
        ConfigurationSection mysql = storage == null ? null : storage.getConfigurationSection("mysql");
        this.poolName = builder.poolName;
        this.type = string(storage, "type", "sqlite").trim().toLowerCase(Locale.ROOT);
        this.sqliteFile = string(storage, "sqlite-file", builder.sqliteFile);
        this.sqliteSynchronous = builder.sqliteSynchronous;
        this.sqlitePoolSize = builder.sqlitePoolSize;
        this.connectionTimeoutSeconds = clamp(integer(storage, "connection-timeout-seconds", 10), 1, 600);
        this.host = string(mysql, "host", "localhost");
        this.port = integer(mysql, "port", 3306);
        this.database = string(mysql, "database", builder.mysqlDatabase);
        this.username = string(mysql, "username", "root");
        this.password = string(mysql, "password", "");
        String written = string(mysql, "properties", builder.mysqlProperties);
        this.properties = written.equals(builder.oldMysqlProperties) ? builder.mysqlProperties : written;
        this.poolSize = Math.max(builder.mysqlMinPoolSize, integer(mysql, "pool-size", builder.mysqlPoolSize));
        this.lockWaitSeconds = clamp(integer(mysql, "lock-wait-seconds", 10), 1, 3600);
    }

    /** {@code sqlite}, {@code mysql} or {@code mariadb} as written in the config, lower case. */
    public String type() {
        return type;
    }

    /** True when the config asks for MySQL or MariaDB. */
    public boolean isMysql() {
        return type.equals("mysql") || type.equals("mariadb");
    }

    private static String string(ConfigurationSection section, String key, String fallback) {
        String value = section == null ? null : section.getString(key);
        return value == null ? fallback : value;
    }

    private static int integer(ConfigurationSection section, String key, int fallback) {
        return section == null ? fallback : section.getInt(key, fallback);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
