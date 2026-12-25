package com.mystipixel.royalcommon.hooks.fake.skyblock;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class CoopMemberRemoveEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID profileId;
    private final UUID member;
    private final Settlement settlement;

    public enum Settlement { PAYOUT, FORFEIT }

    public CoopMemberRemoveEvent(UUID profileId, UUID member, Settlement settlement) {
        this.profileId = profileId;
        this.member = member;
        this.settlement = settlement;
    }

    public UUID getProfileId() {
        return profileId;
    }

    public UUID getMember() {
        return member;
    }

    public Settlement getSettlement() {
        return settlement;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
