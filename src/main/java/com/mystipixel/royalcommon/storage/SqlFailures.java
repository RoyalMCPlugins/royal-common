package com.mystipixel.royalcommon.storage;

import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;

/** Tells why a statement failed, for writers that must not lose rows. */
public final class SqlFailures {

    private SqlFailures() {
    }

    /**
     * True when the database could not be reached: connection lost or refused, no connection free in the pool
     * before the timeout, server shutting down. The rows being written are fine; keep them and try again later.
     * False for everything else, such as a row that breaks a constraint: retrying that batch will never work,
     * so isolate the bad row instead of blocking or dropping the rest.
     */
    public static boolean isOutage(SQLException failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof SQLException sql) {
                for (SQLException e = sql; e != null; e = e.getNextException()) {
                    if (e instanceof SQLTransientConnectionException
                            || e instanceof SQLNonTransientConnectionException
                            || e instanceof SQLRecoverableException) {
                        return true;
                    }
                    String state = e.getSQLState();
                    if (state != null && state.startsWith("08")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
