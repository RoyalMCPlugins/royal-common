package com.mystipixel.royalcommon.hooks.fake.skyblock;

import java.util.Set;
import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class ProfileDeleteEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID profileId;
    private final UUID owner;
    private final Set<UUID> formerMembers;

    public ProfileDeleteEvent(UUID profileId, UUID owner, Set<UUID> formerMembers) {
        this.profileId = profileId;
        this.owner = owner;
        this.formerMembers = formerMembers;
    }

    public UUID getProfileId() {
        return profileId;
    }

    public UUID getOwner() {
        return owner;
    }

    public Set<UUID> getFormerMembers() {
        return formerMembers;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
