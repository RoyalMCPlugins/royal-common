package com.mystipixel.royalcommon.profile;

import java.util.UUID;

/**
 * Whose data a row is: one player on one profile. Never the profile alone, because the members of a coop each
 * have their own things.
 *
 * @param scope the profile's id, or the plugin's own word for "no profiles" (see
 *              {@link ProfileScope.Builder#perPlayerWord}), which may be null
 */
public record ProfileKey(UUID player, String scope) {

    public ProfileKey {
        if (player == null) {
            throw new IllegalArgumentException("a key needs a player");
        }
    }

    public static ProfileKey of(UUID player, UUID profile) {
        return new ProfileKey(player, profile.toString());
    }

    @Override
    public String toString() {
        return player + "/" + scope;
    }
}
