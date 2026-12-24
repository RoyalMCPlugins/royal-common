package com.mystipixel.royalcommon.util;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class Players {

    private Players() {
    }

    /**
     * Whether items or effects can safely be given to this player object right now: they are online, alive,
     * and this is still the server's object for them. After async work the object held from before may belong
     * to a session that ended (they relogged) or to a player who died meanwhile; items put in a dead player's
     * inventory are dropped or lost, and an old session's inventory is never saved.
     */
    public static boolean isLive(Player player) {
        return player != null && player.isOnline() && !player.isDead()
                && Bukkit.getPlayer(player.getUniqueId()) == player;
    }
}
