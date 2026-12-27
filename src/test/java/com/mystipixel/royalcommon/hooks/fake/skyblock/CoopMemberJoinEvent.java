package com.mystipixel.royalcommon.hooks.fake.skyblock;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class CoopMemberJoinEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID profileId;
    private final UUID member;

    public CoopMemberJoinEvent(UUID profileId, UUID member) {
        this.profileId = profileId;
        this.member = member;
    }

    public UUID getProfileId() {
        return profileId;
    }

    public UUID getMember() {
        return member;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
