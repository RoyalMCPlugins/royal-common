package com.mystipixel.royalcommon.profile;

/**
 * Which data of a player is in use right now, as {@link ProfileScope#now} answers it.
 *
 * @param key    whose rows to use; null exactly when the mode is {@link Mode#NOT_NOW}
 * @param reason why there is no answer; null in the other two modes
 */
public record ProfileAnswer(Mode mode, ProfileKey key, Reason reason) {

    public enum Mode {
        /** No RoyalSkyblock: one set of data per player. */
        PER_PLAYER,
        /** RoyalSkyblock runs: the player's active profile. */
        PER_PROFILE,
        /**
         * Start nothing: show, give and take nothing, and never fall back to the per-player data. What is already
         * in memory is still written, under the key it was read with.
         */
        NOT_NOW
    }

    public enum Reason {
        /** The player's profile is not loaded here: joining, switching, changing server, or offline. */
        PROFILE_LOADING(true),
        /** The player's things from before RoyalSkyblock are being moved to a profile. */
        OLD_DATA_MOVING(true),
        /** Reading or moving those things failed; it is tried again. */
        OLD_DATA_FAILED(true),
        /** The things of this profile are being moved after a coop change or by staff. */
        PROFILE_MOVING(true),
        /** {@link ProfileScope#start} has not run. */
        NOT_STARTED(false),
        /** RoyalSkyblock is installed but not enabled. */
        SKYBLOCK_OFF(false),
        /** RoyalSkyblock is older than this library can work with. */
        SKYBLOCK_TOO_OLD(false),
        /** This server used RoyalSkyblock and it is gone. */
        SKYBLOCK_MISSING(false),
        /** RoyalSkyblock was loaded into a running server that had one set of data per player. */
        RESTART_NEEDED(false),
        /** The file that remembers RoyalSkyblock could not be written. */
        FILE_NOT_WRITTEN(false);

        private final boolean passing;

        Reason(boolean passing) {
            this.passing = passing;
        }

        /** True when it sorts itself out in a moment ("loading"); false when staff have to act ("closed"). */
        public boolean passing() {
            return passing;
        }
    }

    static ProfileAnswer perPlayer(ProfileKey key) {
        return new ProfileAnswer(Mode.PER_PLAYER, key, null);
    }

    static ProfileAnswer perProfile(ProfileKey key) {
        return new ProfileAnswer(Mode.PER_PROFILE, key, null);
    }

    static ProfileAnswer notNow(Reason reason) {
        return new ProfileAnswer(Mode.NOT_NOW, null, reason);
    }

    /** Whether there is a key to use. */
    public boolean ready() {
        return key != null;
    }
}
