package com.mystipixel.royalcommon.profile;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * What the Royal plugins ask RoyalSkyblock. {@code hooks.RoyalSkyblockHook} is the real one;
 * {@code profile.testing.PretendSkyblock}, in the {@code tests} jar, stands in for it in unit tests.
 *
 * <p>The questions never block, never throw and may be asked from any thread.
 */
public interface Skyblock {

    enum State {
        /** Not on the server, or its jar failed to load. */
        ABSENT,
        /** On the server but not enabled: still starting, failed to start, or stopping. */
        OFF,
        /** Enabled, but without the methods this library needs (2026.52.2 has them). */
        TOO_OLD,
        RUNNING
    }

    State state();

    /** The player's loaded profile; null while it loads, for offline players and unless it is running. */
    UUID activeProfile(UUID player);

    /** {@code solo}, {@code coop} or {@code ironman}; null whenever {@link #activeProfile} is. */
    String gamemode(UUID player);

    /**
     * Whether the active profile's gamemode blocks a feature such as {@code trade}. Also true while the profile
     * is loading; false without RoyalSkyblock.
     */
    boolean featureBlocked(UUID player, String feature);

    /**
     * Every profile the player owns or is a member of, oldest first; also for offline players. Completes on
     * another thread, exceptionally when it could not be read. An empty list can also mean that RoyalSkyblock
     * was not there to ask.
     */
    CompletableFuture<List<SkyblockProfile>> profilesOf(UUID player);

    /** Keeps a small value with the active profile's inventory, see {@code RoyalSkyblockApi.setProfileNote}. */
    boolean setNote(UUID player, String key, String value);

    /** A note of the active profile: blank when there is none, null when no profile is loaded. */
    String note(UUID player, String key);

    /** The players on this server. Main thread. */
    Collection<UUID> online();

    /** Starts handing events to the listener, also when RoyalSkyblock starts later. Main thread. */
    void listen(Events events);

    /** Stops doing so. */
    void stopListening();

    /** RoyalSkyblock's events, on the main thread. */
    interface Events {

        /** RoyalSkyblock has just been enabled. */
        void started();

        /** Every plugin of the server has been enabled, or has failed to. */
        void serverStarted();

        /** RoyalSkyblock was disabled while the server carries on. */
        void stopped();

        void beforeSwitch(BeforeSwitch event);

        /** A profile is loaded and active: after a join ({@code from} is null) and after a switch. */
        void switched(UUID player, UUID from, UUID to);

        void created(UUID profile, UUID owner, String gamemode);

        void deleted(UUID profile, UUID owner, Set<UUID> formerMembers);

        void memberJoined(UUID profile, UUID member);

        /** {@code forfeits}: their things stay with the coop instead of being paid out. */
        void memberRemoved(UUID profile, UUID member, boolean forfeits);

        /** A former coop member gets their things; {@code to} is their active profile. */
        void payout(UUID player, UUID from, UUID to);

        /** A coop member claimed what a former member left behind. */
        void forfeitClaimed(UUID profile, UUID formerMember, UUID claimer);

        /** What a former member left behind can't be claimed any more. */
        void forfeitExpired(UUID profile, UUID formerMember);

        /** The player left the server. */
        void quit(UUID player);
    }

    /** The old profile is still active; {@link #deny} keeps the player on it unless the switch is forced. */
    interface BeforeSwitch {

        UUID player();

        UUID from();

        /** The same as {@link #from} when the player is moving to another server of the network. */
        UUID to();

        /** The player was removed from a coop, or moved by staff: it happens whatever a plugin says. */
        boolean forced();

        /** @param message shown to the player, {@code &} colours; null for RoyalSkyblock's own text */
        void deny(String message);
    }
}
