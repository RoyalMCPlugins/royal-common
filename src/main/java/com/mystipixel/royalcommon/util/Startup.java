package com.mystipixel.royalcommon.util;

import java.util.logging.Level;
import org.bukkit.plugin.Plugin;

/** For a plugin that cannot load its config or reach its database when it enables. */
public final class Startup {

    private Startup() {
    }

    /**
     * Logs why the plugin cannot start and disables it. Call it before any listener, command or task is
     * registered and return from {@code onEnable} straight after, so nothing runs on data that was never
     * loaded. {@code onDisable} still runs: it must cope with fields that are null.
     *
     * @param what what was being done, e.g. {@code "Could not open the database"}
     */
    public static void fail(Plugin plugin, String what, Throwable cause) {
        String reason = cause == null || cause.getMessage() == null ? "" : ": " + cause.getMessage();
        plugin.getLogger().severe(what + reason);
        plugin.getLogger().severe(plugin.getName() + " is disabled until this is fixed and the server is restarted.");
        if (cause != null && !(cause instanceof java.sql.SQLException)
                && !(cause instanceof com.mystipixel.royalcommon.config.BadYamlException)) {
            plugin.getLogger().log(Level.SEVERE, "Details", cause);
        }
        plugin.getServer().getPluginManager().disablePlugin(plugin);
    }
}
