package com.mystipixel.royalcommon.hooks.fake;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Stands in for RoyalSkyblockApi. */
public final class SkyblockApi {
    public static final List<UUID> SAVED = new ArrayList<>();
    public static boolean fail;

    public static boolean savePlayerNow(UUID player) {
        if (fail) {
            throw new IllegalStateException("profile store is down");
        }
        return SAVED.add(player);
    }
}
