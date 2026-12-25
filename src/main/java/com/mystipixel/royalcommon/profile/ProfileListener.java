package com.mystipixel.royalcommon.profile;

import java.util.Set;
import java.util.UUID;

/**
 * What a plugin wants to hear from {@link ProfileScope}. Every method runs on the main thread and may be left
 * out. Players are given by id: take the player again with {@code Bukkit.getPlayer} when you need them.
 */
public interface ProfileListener {

    /**
     * The data under this key may be used from now on: read it. Called after a join and a switch, once old data
     * has been moved, and again for a key whose rows a move has changed. Not called at a normal join
     * without RoyalSkyblock.
     */
    default void loaded(ProfileKey key, boolean join) {
    }

    /**
     * The rows under this key are about to be moved or deleted. Queue anything not saved yet on the database thread
     * now, then drop the copy in memory and close menus that show it. Until {@link #loaded} the answer for this
     * key is "not now".
     */
    default void forget(ProfileKey key) {
    }

    /**
     * Before a switch, while the old profile is still active. Deny it while something is being saved or paid; a
     * forced switch can't be denied, so key a late result by the old profile.
     */
    default void beforeSwitch(Skyblock.BeforeSwitch event) {
    }

    /**
     * The player has things from before RoyalSkyblock and no profile of their own they can go to (only Ironman
     * profiles, or only someone else's coop). They stay stored; tell the player. Asked again at every switch.
     */
    default void oldDataWaits(UUID player) {
    }

    /** The player's things from before RoyalSkyblock are now on this profile, which may not be the active one. */
    default void oldDataMoved(ProfileKey to) {
    }

    default void created(UUID profile, UUID owner, String gamemode) {
    }

    default void memberJoined(UUID profile, UUID member) {
    }

    /** Their rows stay until {@link ProfileRows#move} or {@link ProfileRows#delete} is asked for. */
    default void memberRemoved(UUID profile, UUID member, boolean forfeits) {
    }

    /**
     * A profile is gone. With {@link ProfileScope.Builder#rows} the owner's rows are deleted by the helper; the
     * former members are still owed theirs.
     */
    default void deleted(UUID profile, UUID owner, Set<UUID> formerMembers) {
    }

    /**
     * A coop member's rows have been moved ({@code to} is null: deleted), once for each move. For a message or a
     * log line; {@link #loaded} follows for whoever uses the data now.
     */
    default void moved(ProfileKey from, ProfileKey to, ProfileRows.Why why) {
    }

    /**
     * Only without {@link ProfileScope.Builder#rows}: everything under {@code from} belongs under {@code to} now.
     * Write it down before returning, RoyalSkyblock does not say it again. {@code to} is null when the things
     * are to be deleted.
     */
    default void changedHands(ProfileKey from, ProfileKey to, ProfileRows.Why why) {
    }
}
