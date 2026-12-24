package com.mystipixel.royalcommon.hooks;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/**
 * Finds a class of another plugin on the server without a build-time dependency on it, and notices when that
 * plugin is reloaded or replaced. The class is loaded through the other plugin's own class loader, so it is
 * found even where Paper restricts lookups between plugins.
 */
final class OtherPlugin {

    /** Looks a plugin up by name; null when it is not installed. Replaced in tests. */
    @FunctionalInterface
    interface Finder {
        Plugin find(String name);
    }

    private final String pluginName;
    private final String className;
    private final Logger logger;
    private final Finder finder;
    private final AtomicBoolean warned = new AtomicBoolean();
    private Plugin resolvedFor;
    private Class<?> type;

    OtherPlugin(String pluginName, String className, Logger logger) {
        this(pluginName, className, logger,
                name -> Bukkit.getServer() == null ? null : Bukkit.getPluginManager().getPlugin(name));
    }

    OtherPlugin(String pluginName, String className, Logger logger, Finder finder) {
        this.pluginName = pluginName;
        this.className = className;
        this.logger = logger;
        this.finder = finder;
    }

    /** The enabled plugin instance, or null. */
    synchronized Plugin plugin() {
        try {
            Plugin plugin = finder.find(pluginName);
            return plugin != null && plugin.isEnabled() ? plugin : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Whether the plugin is on the server at all, enabled or not. */
    synchronized boolean isInstalled() {
        try {
            return finder.find(pluginName) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * The class from the plugin that is enabled right now, or null when the plugin is missing, disabled or
     * has no such class. A different plugin instance (after a reload) is looked up afresh.
     */
    synchronized Class<?> type() {
        Plugin plugin = plugin();
        if (plugin == null) {
            resolvedFor = null;
            type = null;
            return null;
        }
        if (plugin != resolvedFor) {
            resolvedFor = plugin;
            type = null;
            warned.set(false);
            try {
                type = Class.forName(className, true, plugin.getClass().getClassLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                warnOnce("This " + pluginName + " has no " + className + "; is it up to date?", null);
            }
        }
        return type;
    }

    /** True when the plugin instance changed since {@code seen}, so cached methods must be looked up again. */
    synchronized boolean changedSince(Plugin seen) {
        return plugin() != seen;
    }

    /** One warning per plugin instance, so a call made every tick cannot flood the log. */
    void warnOnce(String message, Throwable cause) {
        if (warned.compareAndSet(false, true)) {
            logger.log(Level.WARNING, message, cause);
        }
    }
}
