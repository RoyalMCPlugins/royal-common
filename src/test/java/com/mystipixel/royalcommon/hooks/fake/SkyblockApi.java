package com.mystipixel.royalcommon.hooks.fake;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Stands in for RoyalSkyblockApi. */
public final class SkyblockApi {
    public static final List<UUID> SAVED = new ArrayList<>();
    public static boolean fail;
    public static CompletableFuture<Boolean> pending;

    public static boolean savePlayerNow(UUID player) {
        if (fail) {
            throw new IllegalStateException("profile store is down");
        }
        return SAVED.add(player);
    }

    public static CompletableFuture<Boolean> savePlayerNowAsync(UUID player) {
        pending = new CompletableFuture<>();
        return pending;
    }
}
