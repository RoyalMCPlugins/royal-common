package com.mystipixel.royalcommon.storage;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Notices when two running servers use the same server id, which happens when a server folder is copied together
 * with its {@code server-id.txt}. Both then count as one server: {@link PlayerHandoff} no longer waits for the
 * other's save, and both run the jobs a {@link Lease} is meant to give to one.
 *
 * <p>Table {@code <prefix>_server}: server_id and run_id, a random id of the process that wrote it last. Each
 * server writes its own run id on every {@link #beat}. A restart replaces the run id once and the old process
 * never writes again; when a running server finds that somebody else has replaced its run id, another live
 * server is using the same server id. No clock is involved, so a restart right after a crash is not mistaken
 * for a second server.
 *
 * <p>It only reports. Call {@link #beat} on the database thread wherever {@link PlayerHandoff#heartbeat} or a
 * lease renewal already runs. With both servers up, each reports it within one or two beats.
 */
public final class DuplicateServerCheck {

    private final TxRunner db;
    private final String table;
    private final String serverId;
    private final Logger logger;
    private final String runId = UUID.randomUUID().toString();
    private boolean registered;
    private boolean reported;

    public DuplicateServerCheck(TxRunner db, String tablePrefix, String serverId, Logger logger) {
        this.db = db;
        this.table = Sql.prefix(tablePrefix) + "_server";
        this.serverId = serverId;
        this.logger = logger;
    }

    public String table() {
        return table;
    }

    public void createTable() throws SQLException {
        String text = db.dialect() == Dialect.MYSQL ? "VARCHAR(64)" : "TEXT";
        db.inTransaction(tx -> {
            try (Statement statement = tx.connection().createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + table + " (server_id " + text
                        + " NOT NULL PRIMARY KEY, run_id " + text + " NOT NULL)");
            }
            return null;
        });
    }

    /**
     * Writes this server's run id and reports, once per start, when another running server replaced it.
     *
     * @return false when another running server uses the same server id
     */
    public synchronized boolean beat() throws SQLException {
        String last = db.inTransaction(tx -> {
            String current = null;
            try (PreparedStatement select = tx.connection().prepareStatement("SELECT run_id FROM " + table
                    + " WHERE server_id = ?" + db.dialect().forUpdate())) {
                select.setString(1, serverId);
                try (ResultSet row = select.executeQuery()) {
                    if (row.next()) {
                        current = row.getString(1);
                    }
                }
            }
            if (!runId.equals(current)) {
                try (PreparedStatement write = tx.connection().prepareStatement(current == null
                        ? "INSERT INTO " + table + " (run_id, server_id) VALUES (?, ?)"
                        : "UPDATE " + table + " SET run_id = ? WHERE server_id = ?")) {
                    write.setString(1, runId);
                    write.setString(2, serverId);
                    write.executeUpdate();
                }
            }
            return current;
        });
        boolean replaced = registered && last != null && !runId.equals(last);
        registered = true;
        if (replaced && !reported) {
            reported = true;
            logger.severe("Another running server uses the same server id '" + serverId + "'. Players can lose or"
                    + " copy items when they switch between the two, and jobs meant for one server run on both."
                    + " Stop one of them and give it its own id: set server-id in this plugin's config, or delete "
                    + ServerId.FILE_NAME + " in its plugin folder if the folder was copied.");
        }
        return !replaced;
    }
}
