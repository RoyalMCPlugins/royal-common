package com.mystipixel.royalcommon.storage;

import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.Set;

/** Tells why a statement failed, for writers that must not lose rows. */
public final class SqlFailures {

    // read-only server, server shutting down, too many connections, disk or table full, lock wait, deadlock
    private static final Set<Integer> MYSQL_TEMPORARY = Set.of(1290, 1836, 1053, 1040, 1021, 1114, 1205, 1213);
    // BUSY, LOCKED, READONLY, IOERR, FULL, CANTOPEN
    private static final Set<Integer> SQLITE_TEMPORARY = Set.of(5, 6, 8, 10, 13, 14);

    private SqlFailures() {
    }

    /**
     * True when the database is unavailable or busy and the rows being written are fine: connection lost or
     * refused, pool exhausted or closed, server shutting down or read-only, lock wait timeout, deadlock, SQLite
     * busy, disk full. Keep the rows and try again later. False for everything else, such as a row that breaks a
     * constraint or does not fit its column: retrying that batch will not help, so write its rows one by one
     * and set aside only the ones that fail.
     */
    public static boolean isOutage(SQLException failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof SQLException sql) {
                for (SQLException e = sql; e != null; e = e.getNextException()) {
                    if (e instanceof SQLTransientException
                            || e instanceof SQLNonTransientConnectionException
                            || e instanceof SQLRecoverableException) {
                        return true;
                    }
                    String state = e.getSQLState();
                    if (state != null && (state.startsWith("08") || state.startsWith("40"))) {
                        return true;
                    }
                    if (isTemporary(state, e.getErrorCode())) {
                        return true;
                    }
                    // Hikari gives a closed pool neither a state nor a code
                    if (state == null && e.getErrorCode() == 0 && e.getMessage() != null
                            && e.getMessage().endsWith("has been closed.")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // sqlite-jdbc sets no SQLState; its codes may carry detail above the low byte
    private static boolean isTemporary(String state, int code) {
        return state == null ? SQLITE_TEMPORARY.contains(code & 0xff) : MYSQL_TEMPORARY.contains(code);
    }
}
