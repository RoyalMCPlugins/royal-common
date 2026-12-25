package com.mystipixel.royalcommon.profile;

import com.mystipixel.royalcommon.storage.Tx;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/**
 * The plugin's own tables, for the moves {@link ProfileScope} makes in them. Everything here runs on the
 * plugin's database thread. {@link #move} and {@link #delete} run inside one transaction together with the
 * helper's own notes: use only the given {@link Tx}, and expect the work to be repeated after a rollback.
 *
 * <p>Another server on the same database may have the moved rows open. So the plugin must save changes ("5 more") or
 * check a version number, never write a whole copy back unseen; a plugin with version numbers raises them in
 * {@link #move}.
 */
public interface ProfileRows {

    enum Why {
        /** Things from before RoyalSkyblock go to a profile, by itself or by a staff command. */
        OLD_DATA,
        /** A former coop member's things go to the profile they are on now. */
        COOP_PAYOUT,
        /** A former coop member's things go to the member who claimed them. */
        COOP_CLAIM,
        /** RoyalSkyblock was removed for good and staff give a profile's things to its player. */
        HAND_BACK
    }

    /** Thrown by {@link #move} and {@link #delete} to be asked again later, without an error in the console. */
    final class NotYetException extends SQLException {
        private static final long serialVersionUID = 1L;

        public NotYetException(String why) {
            super(why);
        }
    }

    /** The tables that hold players' data; copied once before the first move of old data. */
    List<String> tables();

    /** Whether any row belongs to a profile, whoever's. */
    boolean anyProfileRows(Connection connection) throws SQLException;

    /** Whether there is anything under this key worth moving. */
    boolean hasRows(Connection connection, ProfileKey key) throws SQLException;

    /** Players who have rows under the per-player word, for the staff list. */
    List<UUID> playersWithOldRows(Connection connection, int limit) throws SQLException;

    /**
     * Moves every row from one key to the other and leaves nothing behind. Rows that are already there stay:
     * amounts are added up, and where only one can stay, the better one does. Read the rows with
     * {@code tx.dialect().forUpdate()}, so nothing can be added between reading and deleting them.
     */
    void move(Tx tx, ProfileKey from, ProfileKey to, Why why) throws SQLException;

    /** Deletes every row under the key. */
    void delete(Tx tx, ProfileKey key) throws SQLException;

    /**
     * False for items, gear and money, which never go onto an Ironman profile. True for records and progress:
     * a player who owns nothing but Ironman profiles gets them on the oldest of those.
     */
    default boolean recordsOnly() {
        return false;
    }

    /**
     * True when {@link #move} leaves the old rows in place on purpose ({@link Why#OLD_DATA} only), for things without
     * value that should still be there if RoyalSkyblock goes away.
     */
    default boolean keepsOldRows() {
        return false;
    }

    /** Whether another server on this database has the player now; staff can't move their things then. */
    default boolean openElsewhere(UUID player) throws SQLException {
        return false;
    }
}
