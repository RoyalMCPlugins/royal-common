package com.mystipixel.royalcommon.hooks;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;

/**
 * Asks RoyalSkyblock to save a player's profile now. On a RoyalSkyblock server the player's inventory lives in
 * their profile, which is saved on a timer; after a plugin moves items or coins (a trade, a sack withdrawal, a
 * wardrobe swap, a bazaar sale) a crash before the next autosave would bring back the inventory from before
 * while the plugin's own database keeps the result, which loses or copies items. Call {@link #saveNow} right
 * after such a change.
 *
 * <p>Does nothing when RoyalSkyblock is not installed. Reached by reflection through
 * {@code RoyalSkyblockApi.savePlayerNow(UUID)}, so there is no build-time dependency. Main thread.
 */
public final class SkyblockSave {

    static final String PLUGIN = "RoyalSkyblock";
    static final String API_CLASS = "com.mystipixel.royalskyblock.api.RoyalSkyblockApi";
    static final String METHOD = "savePlayerNow";

    private final OtherPlugin skyblock;
    private Class<?> resolvedIn;
    private Method save;

    public SkyblockSave(Logger logger) {
        this(new OtherPlugin(PLUGIN, API_CLASS, logger));
    }

    SkyblockSave(OtherPlugin skyblock) {
        this.skyblock = skyblock;
    }

    /** The same as the constructor; kept so every hook is created the same way from a plugin. */
    public static SkyblockSave register(Plugin plugin) {
        return new SkyblockSave(plugin.getLogger());
    }

    /** Saves each player's RoyalSkyblock profile now. Never throws; does nothing when the hook is off. */
    public synchronized void saveNow(UUID... players) {
        Method method = method();
        if (method == null) {
            return;
        }
        for (UUID player : players) {
            try {
                method.invoke(null, player);
            } catch (InvocationTargetException e) {
                skyblock.warnOnce("RoyalSkyblockApi." + METHOD + " failed; a profile was not saved on demand", e.getCause());
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                skyblock.warnOnce("Could not call RoyalSkyblockApi." + METHOD + "; profiles are not saved on demand", e);
                return;
            }
        }
    }

    /** Whether the next call will reach RoyalSkyblock. */
    public synchronized boolean isActive() {
        return method() != null;
    }

    private Method method() {
        Class<?> api = skyblock.type();
        if (api == null) {
            resolvedIn = null;
            save = null;
            return null;
        }
        if (api != resolvedIn) {
            resolvedIn = api;
            save = null;
            try {
                Method found = api.getMethod(METHOD, UUID.class);
                if (Modifier.isStatic(found.getModifiers())) {
                    save = found;
                } else {
                    skyblock.warnOnce("RoyalSkyblockApi." + METHOD + " is not static; profiles are not saved on demand", null);
                }
            } catch (NoSuchMethodException | LinkageError e) {
                skyblock.warnOnce("This RoyalSkyblock has no RoyalSkyblockApi." + METHOD + "(UUID) (needs 2026.41.2 or"
                        + " newer); profiles are not saved on demand", null);
            }
        }
        return save;
    }
}
