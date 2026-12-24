package com.mystipixel.royalcommon.hooks.fake;

import java.util.UUID;

/** Stands in for RoyalMayors' RoyalModifiers. */
public final class Modifiers {
    public static double multiplier(UUID player, String key) {
        return key.equals("bank.interest") ? 1.5 : 1.0;
    }

    public static double serverMultiplier(String key) {
        return key.equals("bazaar.tax") ? 0.8 : 1.0;
    }
}
