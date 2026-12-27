package com.mystipixel.royalcommon.hooks.fake.skyblock;

import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class CoopPayoutEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final UUID fromProfile;
    private final UUID toProfile;

    public CoopPayoutEvent(Player player, UUID fromProfile, UUID toProfile) {
        this.player = player;
        this.fromProfile = fromProfile;
        this.toProfile = toProfile;
    }

    public Player getPlayer() {
        return player;
    }

    public UUID getFromProfile() {
        return fromProfile;
    }

    public UUID getToProfile() {
        return toProfile;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
