package com.mystipixel.royalcommon.hooks.fake.skyblock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The questions of RoyalSkyblockApi 2026.52.2 that RoyalSkyblockHook asks, with the same signatures. */
public final class RoyalSkyblockApi {
    public static final Map<UUID, UUID> ACTIVE = new HashMap<>();
    public static List<ProfileInfo> profiles = List.of();
    public static boolean fail;

    public record ProfileInfo(UUID id, String name, String gamemode, UUID owner, long createdAt, boolean active) {
    }

    public static UUID activeProfileId(UUID player) {
        if (fail) {
            throw new IllegalStateException("made to fail");
        }
        return ACTIVE.get(player);
    }

    public static String profileGamemode(UUID player) {
        return ACTIVE.containsKey(player) ? "ironman" : null;
    }

    public static boolean featureBlocked(UUID player, String feature) {
        return feature.equals("trade");
    }

    public static CompletableFuture<List<ProfileInfo>> profilesOf(UUID player) {
        return CompletableFuture.completedFuture(profiles);
    }

    public static boolean setProfileNote(UUID player, String key, String value) {
        return true;
    }

    public static String profileNote(UUID player, String key) {
        return key;
    }
}
