package com.mystipixel.royalcommon.hooks.fake.skyblock;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class ProfileCreateEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID profileId;
    private final UUID owner;
    private final String gamemode;

    public ProfileCreateEvent(UUID profileId, UUID owner, String gamemode) {
        this.profileId = profileId;
        this.owner = owner;
        this.gamemode = gamemode;
    }

    public UUID getProfileId() {
        return profileId;
    }

    public UUID getOwner() {
        return owner;
    }

    public String getGamemode() {
        return gamemode;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
