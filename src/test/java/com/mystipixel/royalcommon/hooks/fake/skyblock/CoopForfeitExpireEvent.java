package com.mystipixel.royalcommon.hooks.fake.skyblock;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class CoopForfeitExpireEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID profileId;
    private final UUID formerMember;

    public CoopForfeitExpireEvent(UUID profileId, UUID formerMember) {
        this.profileId = profileId;
        this.formerMember = formerMember;
    }

    public UUID getProfileId() {
        return profileId;
    }

    public UUID getFormerMember() {
        return formerMember;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
