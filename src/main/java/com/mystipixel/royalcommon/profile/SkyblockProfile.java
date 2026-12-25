package com.mystipixel.royalcommon.profile;

import java.util.UUID;

/** One RoyalSkyblock profile a player owns or is a member of. {@code createdAt} is in epoch milliseconds. */
public record SkyblockProfile(UUID id, String name, String gamemode, UUID owner, long createdAt, boolean active) {

    public static final String IRONMAN = "ironman";

    public boolean ironman() {
        return IRONMAN.equalsIgnoreCase(gamemode);
    }
}
