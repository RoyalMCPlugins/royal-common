package com.mystipixel.royalcommon.hooks.fake;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Stands in for a RoyalSkyblockApi from before confirmed saves. */
public final class OldSkyblockApi {
    public static final List<UUID> SAVED = new ArrayList<>();

    public static boolean savePlayerNow(UUID player) {
        return SAVED.add(player);
    }
}
