package com.mystipixel.royalcommon.hooks;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reads mayor perk multipliers from RoyalMayors by reflection, so there is no build-time dependency. Without
 * RoyalMayors, or when its API cannot be reached, every multiplier is 1.0. Main thread.
 */
public final class MayorsModifiers {

    static final String PLUGIN = "RoyalMayors";
    static final String API_CLASS = "com.mystipixel.royalmayors.api.RoyalModifiers";

    private final OtherPlugin mayors;
    private Class<?> resolvedIn;
    private Method multiplier;
    private Method serverMultiplier;

    public MayorsModifiers(Logger logger) {
        this(new OtherPlugin(PLUGIN, API_CLASS, logger));
    }

    MayorsModifiers(OtherPlugin mayors) {
        this.mayors = mayors;
    }

    /** The multiplier for an online player; 1.0 when nothing applies. */
    public synchronized double multiplier(UUID player, String key) {
        return resolve() ? invoke(multiplier, player, key) : 1.0;
    }

    /** The server-wide multiplier from the sitting mayor's perks; 1.0 when nothing applies. */
    public synchronized double serverMultiplier(String key) {
        return resolve() ? invoke(serverMultiplier, key) : 1.0;
    }

    /** Whether RoyalMayors is installed and its API was found. */
    public synchronized boolean isActive() {
        return resolve();
    }

    /** Keeps a multiplier inside [min, max]; anything that is not a usable number counts as 1.0. */
    public static double clamp(double value, double min, double max) {
        if (!Double.isFinite(value) || value <= 0.0) {
            value = 1.0;
        }
        return Math.max(min, Math.min(max, value));
    }

    private boolean resolve() {
        Class<?> api = mayors.type();
        if (api == null) {
            resolvedIn = null;
            return false;
        }
        if (api != resolvedIn) {
            resolvedIn = api;
            multiplier = null;
            serverMultiplier = null;
            try {
                multiplier = api.getMethod("multiplier", UUID.class, String.class);
                serverMultiplier = api.getMethod("serverMultiplier", String.class);
            } catch (NoSuchMethodException | LinkageError e) {
                mayors.warnOnce("Could not read mayor perks from this RoyalMayors; using no modifier", e);
            }
        }
        return multiplier != null && serverMultiplier != null;
    }

    private double invoke(Method method, Object... args) {
        try {
            Object result = method.invoke(null, args);
            return result instanceof Number number ? number.doubleValue() : 1.0;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            mayors.warnOnce("Could not read mayor perks from RoyalMayors; using no modifier", e);
            return 1.0;
        }
    }
}
