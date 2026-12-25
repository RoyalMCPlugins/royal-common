package com.mystipixel.royalcommon.hooks.fake.skyblock;

import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class ProfilePreSwitchEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final UUID from;
    private final UUID to;
    private final boolean forced;
    private boolean cancelled;
    public String denyMessage;

    public ProfilePreSwitchEvent(Player player, UUID from, UUID to, boolean forced) {
        this.player = player;
        this.from = from;
        this.to = to;
        this.forced = forced;
    }

    public Player getPlayer() {
        return player;
    }

    public UUID getFrom() {
        return from;
    }

    public UUID getTo() {
        return to;
    }

    public boolean isForced() {
        return forced;
    }

    @Override
    public boolean isCancelled() {
        return cancelled && !forced;
    }

    @Override
    public void setCancelled(boolean cancel) {
        cancelled = cancel;
    }

    public void setDenyMessage(String legacyText) {
        denyMessage = legacyText;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
