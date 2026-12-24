package com.mystipixel.royalcommon.hooks;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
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
    static final String ASYNC_METHOD = "savePlayerNowAsync";

    private Class<?> resolvedIn;
    private Method save;
    private Method saveAsync;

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

    /**
     * Saves the player's inventory for good and says when that is done, for escrow: keep your own record of
     * what moved until this completes with true, and only then drop it.
     *
     * <ul>
     *   <li>RoyalSkyblock with {@code savePlayerNowAsync}: completes on the main thread with true once a profile
     *       row holding the player's state as of this call is written, false when that failed or the player has
     *       no loaded profile.</li>
     *   <li>An older RoyalSkyblock: starts {@code savePlayerNow} and completes with false, because it cannot
     *       say when the write landed.</li>
     *   <li>RoyalSkyblock installed but disabled (it failed to start, or is shutting down): completes with false.
     *       The profile it restores later is older than the change.</li>
     *   <li>No RoyalSkyblock: writes the vanilla player file with {@code Player.saveData()} and completes with
     *       true, or false when the player is offline.</li>
     * </ul>
     *
     * Never completes exceptionally. Call on the main thread right after the inventory change.
     */
    public synchronized CompletableFuture<Boolean> saveNowAsync(UUID player) {
        Method sync = method();
        if (!skyblock.isInstalled()) {
            Player online = Bukkit.getPlayer(player);
            if (online == null) {
                return CompletableFuture.completedFuture(false);
            }
            try {
                online.saveData();
                return CompletableFuture.completedFuture(true);
            } catch (RuntimeException e) {
                skyblock.warnOnce("Could not save the player file of " + online.getName(), e);
                return CompletableFuture.completedFuture(false);
            }
        }
        if (saveAsync != null) {
            try {
                if (saveAsync.invoke(null, player) instanceof CompletableFuture<?> pending) {
                    return pending.handle((done, failure) -> failure == null && Boolean.TRUE.equals(done));
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                skyblock.warnOnce("Could not call RoyalSkyblockApi." + ASYNC_METHOD + "; a profile save was not confirmed", e);
            }
            return CompletableFuture.completedFuture(false);
        }
        if (sync != null) {
            saveNow(player);
        }
        return CompletableFuture.completedFuture(false);
    }

    /** Whether {@link #saveNowAsync} can confirm a write: RoyalSkyblock is absent, or new enough to tell. */
    public synchronized boolean canConfirm() {
        method();
        return !skyblock.isInstalled() || saveAsync != null;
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
            saveAsync = null;
            return null;
        }
        if (api != resolvedIn) {
            resolvedIn = api;
            save = null;
            saveAsync = null;
            try {
                Method found = api.getMethod(ASYNC_METHOD, UUID.class);
                if (Modifier.isStatic(found.getModifiers()) && CompletableFuture.class.isAssignableFrom(found.getReturnType())) {
                    saveAsync = found;
                }
            } catch (NoSuchMethodException | LinkageError older) {
                // a RoyalSkyblock from before confirmed saves
            }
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
