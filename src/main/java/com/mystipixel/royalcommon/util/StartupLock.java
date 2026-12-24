package com.mystipixel.royalcommon.util;

import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * For a plugin that protects something and cannot load its config: disabling it would switch the protection
 * off (a mine left unprotected, hunger back on, islands open), so it stays enabled but locked. While locked
 * the plugin denies the actions it guards and does nothing else; the console is reminded why every few
 * minutes; a reload that parses unlocks it.
 *
 * <pre>{@code
 * private final StartupLock lock = new StartupLock(this);
 *
 * // onEnable
 * try {
 *     config.load();
 * } catch (BadYamlException e) {
 *     lock.lock(e.getMessage());      // then register listeners as usual; they check lock.isLocked()
 * }
 *
 * // reload command
 * if (ConfigFile.reloadAll(sender, config)) lock.unlock();
 *
 * // listeners
 * if (lock.isLocked()) { event.setCancelled(true); return; }   // the safe answer for this plugin
 * }</pre>
 *
 * Plugins that only add features (a shop, a bank) should stop instead: see {@link Startup#fail}.
 */
public final class StartupLock {

    private static final long REMIND_TICKS = 5 * 60 * 20L;

    private final Plugin plugin;
    private volatile String reason;
    private BukkitTask reminder;

    public StartupLock(Plugin plugin) {
        this.plugin = plugin;
    }

    /** True from {@link #lock} until {@link #unlock}. Safe from any thread. */
    public boolean isLocked() {
        return reason != null;
    }

    /** Why it is locked, or null. */
    public String reason() {
        return reason;
    }

    /** Locks, logs why, and repeats that in the console every five minutes. Main thread. */
    public void lock(String reason) {
        this.reason = reason == null ? "unknown problem" : reason;
        warn();
        if (reminder == null) {
            reminder = plugin.getServer().getScheduler().runTaskTimer(plugin, this::warn, REMIND_TICKS, REMIND_TICKS);
        }
    }

    /** Unlocks after a load that worked. Main thread. */
    public void unlock() {
        if (reason == null) {
            return;
        }
        reason = null;
        if (reminder != null) {
            reminder.cancel();
            reminder = null;
        }
        plugin.getLogger().info(plugin.getName() + " is unlocked: its files load again.");
    }

    private void warn() {
        String why = reason;
        if (why != null) {
            plugin.getLogger().severe(plugin.getName() + " is LOCKED and denies what it protects until this is"
                    + " fixed and reloaded: " + why);
        }
    }
}
