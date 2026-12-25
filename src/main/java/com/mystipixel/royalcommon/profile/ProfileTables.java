package com.mystipixel.royalcommon.profile;

import com.mystipixel.royalcommon.storage.Dialect;
import com.mystipixel.royalcommon.storage.Tx;
import com.mystipixel.royalcommon.storage.TxRunner;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * The helper's own three tables next to the plugin's, and every transaction that moves the plugin's rows.
 *
 * <ul>
 *   <li>{@code <prefix>_profile_state}: how old data is moved, the backup, and when servers without
 *       RoyalSkyblock used this database.</li>
 *   <li>{@code <prefix>_profile_players}: players whose old data has been dealt with.</li>
 *   <li>{@code <prefix>_profile_moves}: coop moves that are done but still noted on a server's disk.</li>
 * </ul>
 */
final class ProfileTables {

    /** What there is to do about a player's old data. */
    enum Look {
        /** Nothing, for good. */
        SETTLED,
        /** There are old rows to move. */
        MOVE,
        /** The rows were moved to {@link Found#profile}, but nobody checked that it still exists. */
        CHECK,
        /** Too early to say who moves old data; this player has none. */
        OPEN,
        /** Too early to say who moves old data, and this player has some. */
        LATER
    }

    record Found(Look look, String profile) {
    }

    static final String AUTOMATIC = "automatic";
    static final String STAFF = "staff";
    static final Duration OTHER_SERVER_WINDOW = Duration.ofDays(30);
    /**
     * How long after the update servers on one database wait before old data is moved by itself, so that a server
     * without RoyalSkyblock that starts at the same time can still be noticed.
     */
    static final Duration FIRST_WAIT = Duration.ofMinutes(5);

    private static final Pattern PREFIX = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,39}");
    private static final String MODE = "old-data";
    private static final String BACKUP = "backup";
    private static final String CREATED = "created";
    private static final String DOUBTFUL_RUN = "ran-beside-skyblock-folder";
    private static final String PER_PLAYER_RUN = "per-player:";
    private static final int LOCK_WAIT_SECONDS = 120;

    private final TxRunner db;
    private final ProfileRows rows;
    private final String serverId;
    private final String perPlayerWord;
    private final Logger logger;
    private final Duration firstWait;
    private final String prefix;
    private final String state;
    private final String players;
    private final String moves;
    private volatile boolean backedUp;

    ProfileTables(TxRunner db, ProfileRows rows, String prefix, String serverId, String perPlayerWord, Logger logger,
                  Duration firstWait) {
        if (prefix == null || !PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("Not a table prefix of 1 to 40 letters, digits and _: " + prefix);
        }
        this.db = db;
        this.rows = rows;
        this.serverId = serverId;
        this.perPlayerWord = perPlayerWord;
        this.logger = logger;
        this.firstWait = firstWait;
        this.prefix = prefix;
        this.state = prefix + "_profile_state";
        this.players = prefix + "_profile_players";
        this.moves = prefix + "_profile_moves";
    }

    void create() throws SQLException {
        db.inTransaction(tx -> {
            try (Statement statement = tx.connection().createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + state + " (name VARCHAR(96) NOT NULL PRIMARY KEY,"
                        + " value VARCHAR(255) NOT NULL, changed_at BIGINT NOT NULL)");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + players + " (player VARCHAR(36) NOT NULL PRIMARY KEY,"
                        + " profile VARCHAR(64) NOT NULL, checked INT NOT NULL, moved_at BIGINT NOT NULL)");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + moves + " (id VARCHAR(36) NOT NULL PRIMARY KEY)");
            }
            putIfAbsent(tx, CREATED);
            return null;
        });
    }

    boolean anyProfileRows() throws SQLException {
        try (Connection connection = db.dataSource().getConnection()) {
            return rows.anyProfileRows(connection);
        }
    }

    ProfileKey old(UUID player) {
        return new ProfileKey(player, perPlayerWord);
    }

    // --- who moves old data ---

    /** This server uses the database per player: from now on old rows can be anything, so only staff move them. */
    void perPlayerRun(boolean skyblockFolder) throws SQLException {
        db.inTransaction(tx -> {
            put(tx, PER_PLAYER_RUN + serverId, "seen");
            if (skyblockFolder) {
                putIfAbsent(tx, DOUBTFUL_RUN);
            }
            if (AUTOMATIC.equals(value(tx, MODE))) {
                staffOnly(tx, "a server without RoyalSkyblock uses this database");
            }
            return null;
        });
    }

    /**
     * {@link #AUTOMATIC} or {@link #STAFF}; decided the first time it is asked on a server with RoyalSkyblock. Blank
     * while it is too early for that.
     */
    String mode() throws SQLException {
        return db.inTransaction(this::mode);
    }

    private String mode(Tx tx) throws SQLException {
        String decided = value(tx, MODE);
        if (!decided.isEmpty()) {
            return decided;
        }
        // the insert makes two servers that start together take turns
        boolean first = putIfAbsent(tx, MODE);
        String mode = value(tx, MODE);
        if (!mode.isEmpty()) {
            return mode;
        }
        String why = null;
        // only the first time: while it is too early to decide, players without old data use their profiles already
        if (first && rows.anyProfileRows(tx.connection())) {
            why = "there is data of profiles already";
        } else if (otherServerWithoutSkyblock(tx)) {
            why = "a server without RoyalSkyblock used this database in the last " + OTHER_SERVER_WINDOW.toDays() + " days";
        } else if (has(tx.connection(), DOUBTFUL_RUN)) {
            why = "a server ran without RoyalSkyblock although it has a plugins/RoyalSkyblock folder";
        }
        if (why != null) {
            staffOnly(tx, why);
            return STAFF;
        }
        if (tx.dialect() == Dialect.MYSQL && youngerThan(tx, CREATED, firstWait)) {
            return "";
        }
        put(tx, MODE, AUTOMATIC);
        return AUTOMATIC;
    }

    private void staffOnly(Tx tx, String why) throws SQLException {
        put(tx, MODE, STAFF);
        logger.warning("Players' data from before RoyalSkyblock is not moved to their profiles by itself, because " + why
                + ". It stays stored; staff can list and move it.");
    }

    private boolean youngerThan(Tx tx, String name, Duration age) throws SQLException {
        try (PreparedStatement select = tx.connection().prepareStatement("SELECT 1 FROM " + state
                + " WHERE name = ? AND changed_at > " + tx.dialect().nowMillis() + " - ?")) {
            select.setString(1, name);
            select.setLong(2, age.toMillis());
            try (ResultSet row = select.executeQuery()) {
                return row.next();
            }
        }
    }

    private boolean otherServerWithoutSkyblock(Tx tx) throws SQLException {
        try (PreparedStatement select = tx.connection().prepareStatement("SELECT 1 FROM " + state
                + " WHERE name LIKE ? AND name <> ? AND changed_at > " + tx.dialect().nowMillis() + " - ?")) {
            select.setString(1, PER_PLAYER_RUN + "%");
            select.setString(2, PER_PLAYER_RUN + serverId);
            select.setLong(3, OTHER_SERVER_WINDOW.toMillis());
            try (ResultSet found = select.executeQuery()) {
                return found.next();
            }
        }
    }

    // --- old data of one player ---

    Found look(UUID player) throws SQLException {
        return db.inTransaction(tx -> {
            String mode = mode(tx);
            boolean old = rows.hasRows(tx.connection(), old(player));
            try (PreparedStatement select = tx.connection().prepareStatement(
                    "SELECT profile, checked FROM " + players + " WHERE player = ?")) {
                select.setString(1, player.toString());
                try (ResultSet row = select.executeQuery()) {
                    if (row.next()) {
                        String profile = row.getString(1);
                        boolean checked = row.getInt(2) != 0;
                        if (old && mode.equals(AUTOMATIC) && !rows.keepsOldRows()) {
                            staffOnly(tx, "player " + player + " has new data without a profile although theirs was moved"
                                    + " before; is there a server on this database that was not updated?");
                        }
                        return new Found(checked ? Look.SETTLED : Look.CHECK, profile);
                    }
                }
            }
            if (mode.equals(STAFF)) {
                return new Found(Look.SETTLED, "");
            }
            if (mode.isEmpty()) {
                return new Found(old ? Look.LATER : Look.OPEN, "");
            }
            if (!old) {
                // remembered as well, so that data turning up later is noticed
                markPlayer(tx, player, "", true);
                return new Found(Look.SETTLED, "");
            }
            return new Found(Look.MOVE, "");
        });
    }

    /**
     * Moves the old rows to a profile. By itself this happens once per player, whichever server is first; staff
     * can repeat it. The profile still has to be {@link #checked}.
     *
     * @return false when there is nothing to do any more
     */
    boolean moveOld(UUID player, UUID profile, boolean byStaff) throws SQLException {
        backUp();
        return db.inTransaction(tx -> {
            if (byStaff) {
                if (!rows.hasRows(tx.connection(), old(player))) {
                    return false;
                }
                replacePlayer(tx, player, profile.toString(), false);
            } else if (!AUTOMATIC.equals(mode(tx)) || !markPlayer(tx, player, profile.toString(), false)) {
                return false;
            }
            rows.move(tx, old(player), ProfileKey.of(player, profile), ProfileRows.Why.OLD_DATA);
            return true;
        });
    }

    /** The profile the rows were moved to is gone: on to another one, or back when there is none (null). */
    void moveOn(UUID player, String from, UUID to) throws SQLException {
        db.inTransaction(tx -> {
            if (to == null) {
                try (PreparedStatement delete = tx.connection().prepareStatement("DELETE FROM " + players + " WHERE player = ?")) {
                    delete.setString(1, player.toString());
                    delete.executeUpdate();
                }
            } else {
                replacePlayer(tx, player, to.toString(), false);
            }
            rows.move(tx, new ProfileKey(player, from), to == null ? old(player) : ProfileKey.of(player, to),
                    ProfileRows.Why.OLD_DATA);
            return null;
        });
    }

    void checked(UUID player) throws SQLException {
        db.inTransaction(tx -> {
            try (PreparedStatement update = tx.connection().prepareStatement(
                    "UPDATE " + players + " SET checked = 1 WHERE player = ?")) {
                update.setString(1, player.toString());
                update.executeUpdate();
            }
            return null;
        });
    }

    boolean openElsewhere(UUID player) throws SQLException {
        return rows.openElsewhere(player);
    }

    List<UUID> playersWithOldRows(int limit) throws SQLException {
        try (Connection connection = db.dataSource().getConnection()) {
            return rows.playersWithOldRows(connection, limit);
        }
    }

    boolean handBack(UUID player, UUID profile) throws SQLException {
        backUp();
        return db.inTransaction(tx -> {
            ProfileKey from = ProfileKey.of(player, profile);
            if (!rows.hasRows(tx.connection(), from)) {
                return false;
            }
            rows.move(tx, from, old(player), ProfileRows.Why.HAND_BACK);
            return true;
        });
    }

    // --- coop moves ---

    /**
     * Does one noted move, unless it was done before a crash.
     *
     * @return false when it has to wait: the profile's rows came from a move of old data that is not checked yet
     */
    boolean apply(ProfileMoves.Note note) throws SQLException {
        return db.inTransaction(tx -> {
            if (note.to() == null && unchecked(tx, note.from())) {
                return false;
            }
            try (PreparedStatement insert = tx.connection().prepareStatement(tx.dialect().insertIgnore() + " INTO " + moves
                    + " (id) VALUES (?)")) {
                insert.setString(1, note.id().toString());
                if (insert.executeUpdate() == 0) {
                    return true;
                }
            }
            if (note.to() == null) {
                rows.delete(tx, note.from());
            } else if (!note.to().equals(note.from())) {
                rows.move(tx, note.from(), note.to(), note.why());
            }
            return true;
        });
    }

    /** The note is off the disk, so its mark isn't needed any more. */
    void forgetMove(UUID id) throws SQLException {
        db.inTransaction(tx -> {
            try (PreparedStatement delete = tx.connection().prepareStatement("DELETE FROM " + moves + " WHERE id = ?")) {
                delete.setString(1, id.toString());
                delete.executeUpdate();
            }
            return null;
        });
    }

    private boolean unchecked(Tx tx, ProfileKey key) throws SQLException {
        try (PreparedStatement select = tx.connection().prepareStatement("SELECT 1 FROM " + players
                + " WHERE player = ? AND profile = ? AND checked = 0" + tx.dialect().forUpdate())) {
            select.setString(1, key.player().toString());
            select.setString(2, key.scope());
            try (ResultSet row = select.executeQuery()) {
                return row.next();
            }
        }
    }

    // --- the backup ---

    /** Copies the plugin's tables once, before the first move. Does nothing when there is a copy. */
    private void backUp() throws SQLException {
        if (backedUp) {
            return;
        }
        String made = db.dialect() == Dialect.MYSQL ? backUpMysql() : backUpSqlite();
        if (made != null) {
            logger.info("Copied players' data to " + made + " before moving anything between profiles.");
        }
        backedUp = true;
    }

    private String backUpSqlite() throws SQLException {
        try (Connection connection = db.dataSource().getConnection()) {
            if (has(connection, BACKUP)) {
                return null;
            }
            String path = null;
            try (Statement statement = connection.createStatement();
                 ResultSet databases = statement.executeQuery("PRAGMA database_list")) {
                while (databases.next()) {
                    if ("main".equals(databases.getString("name"))) {
                        path = databases.getString("file");
                    }
                }
            }
            if (path == null || path.isEmpty()) {
                return null;   // only in memory, as in a test
            }
            File copy = new File(path + ".before-profiles");
            try {
                Files.deleteIfExists(copy.toPath());   // from a try that did not finish
            } catch (IOException e) {
                throw new SQLException("Could not replace " + copy, e);
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute("VACUUM INTO '" + copy.getPath().replace("'", "''") + "'");
            }
            putBackup(connection, copy.getName());
            return copy.getName();
        }
    }

    // GET_LOCK belongs to the session, so it survives the implicit commits of the CREATE statements
    private String backUpMysql() throws SQLException {
        String lockName = prefix + "_profile_backup";
        try (Connection connection = db.dataSource().getConnection()) {
            connection.setAutoCommit(true);
            try (PreparedStatement lock = connection.prepareStatement("SELECT GET_LOCK(?, ?)")) {
                lock.setString(1, lockName);
                lock.setInt(2, LOCK_WAIT_SECONDS);
                try (ResultSet row = lock.executeQuery()) {
                    if (!row.next() || row.getInt(1) != 1) {
                        throw new SQLException("Timed out waiting for another server to finish copying the tables");
                    }
                }
            }
            try (Statement statement = connection.createStatement()) {
                if (has(connection, BACKUP)) {
                    return null;
                }
                StringBuilder names = new StringBuilder();
                for (String table : rows.tables()) {
                    String copy = backupTable(table);
                    statement.executeUpdate("DROP TABLE IF EXISTS " + copy);   // from a try that did not finish
                    statement.executeUpdate("CREATE TABLE " + copy + " LIKE " + table);
                    statement.executeUpdate("INSERT INTO " + copy + " SELECT * FROM " + table);
                    names.append(names.isEmpty() ? "" : ", ").append(copy);
                }
                putBackup(connection, "tables");
                return names.toString();
            } finally {
                try (PreparedStatement unlock = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                    unlock.setString(1, lockName);
                    unlock.executeQuery().close();
                }
            }
        }
    }

    static String backupTable(String table) {
        if (!table.matches("[A-Za-z_][A-Za-z0-9_]{0,46}")) {
            throw new IllegalArgumentException("Not a table name of 1 to 47 letters, digits and _: " + table);
        }
        return table + "_before_profiles";
    }

    private boolean has(Connection connection, String name) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT 1 FROM " + state + " WHERE name = ?")) {
            select.setString(1, name);
            try (ResultSet row = select.executeQuery()) {
                return row.next();
            }
        }
    }

    private void putBackup(Connection connection, String value) throws SQLException {
        put(connection, db.dialect(), BACKUP, value);
    }

    // --- small statements ---

    private String value(Tx tx, String name) throws SQLException {
        try (PreparedStatement select = tx.connection().prepareStatement(
                "SELECT value FROM " + state + " WHERE name = ?" + tx.dialect().forUpdate())) {
            select.setString(1, name);
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? row.getString(1) : "";
            }
        }
    }

    private boolean putIfAbsent(Tx tx, String name) throws SQLException {
        try (PreparedStatement insert = tx.connection().prepareStatement(tx.dialect().insertIgnore() + " INTO " + state
                + " (name, value, changed_at) VALUES (?, '', " + tx.dialect().nowMillis() + ")")) {
            insert.setString(1, name);
            return insert.executeUpdate() > 0;
        }
    }

    private void put(Tx tx, String name, String value) throws SQLException {
        put(tx.connection(), tx.dialect(), name, value);
    }

    private void put(Connection connection, Dialect dialect, String name, String value) throws SQLException {
        try (PreparedStatement replace = connection.prepareStatement("REPLACE INTO " + state
                + " (name, value, changed_at) VALUES (?, ?, " + dialect.nowMillis() + ")")) {
            replace.setString(1, name);
            replace.setString(2, value);
            replace.executeUpdate();
        }
    }

    // false when the player is there already, also when another server just did it
    private boolean markPlayer(Tx tx, UUID player, String profile, boolean checked) throws SQLException {
        return writePlayer(tx, tx.dialect().insertIgnore(), player, profile, checked) > 0;
    }

    private void replacePlayer(Tx tx, UUID player, String profile, boolean checked) throws SQLException {
        writePlayer(tx, "REPLACE", player, profile, checked);
    }

    private int writePlayer(Tx tx, String verb, UUID player, String profile, boolean checked) throws SQLException {
        try (PreparedStatement insert = tx.connection().prepareStatement(verb + " INTO " + players
                + " (player, profile, checked, moved_at) VALUES (?, ?, ?, " + tx.dialect().nowMillis() + ")")) {
            insert.setString(1, player.toString());
            insert.setString(2, profile);
            insert.setInt(3, checked ? 1 : 0);
            return insert.executeUpdate();
        }
    }
}
