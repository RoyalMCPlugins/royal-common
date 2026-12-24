package com.mystipixel.royalcommon.hooks.fake;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Stands in for an EconGuard that predates recordTrade, recordPurchase and isYoung. */
public final class Guard {
    public static final List<String> LEDGER = new ArrayList<>();
    public static UUID blocked;

    public static void record(UUID player, String playerName, String source, String action, double amount,
                              boolean incoming, double balanceAfter, UUID counterparty, String counterpartyName,
                              String item, String note) {
        LEDGER.add(playerName + " " + source + "/" + action + " " + (incoming ? "+" : "-") + amount);
    }

    public static void recordItems(UUID from, String fromName, UUID to, String toName, String source,
                                   List<?> items, String description, String note) {
        LEDGER.add(fromName + " -> " + toName + " " + description);
    }

    public static boolean allowTrade(UUID player) {
        return !player.equals(blocked);
    }

    public static boolean isFlagged(UUID player) {
        return player.equals(blocked);
    }
}
