package com.mystipixel.royalcommon.hooks.fake;

import java.util.List;
import java.util.UUID;

/** Stands in for an EconGuard whose reports can name profiles. */
public final class ProfileGuard {

    public static void record(UUID player, String playerName, String source, String action, double amount,
                              boolean incoming, double balanceAfter, UUID counterparty, String counterpartyName,
                              String item, String note) {
        Guard.LEDGER.add("record");
    }

    public static void record(UUID player, String playerName, String source, String action, double amount,
                              boolean incoming, double balanceAfter, UUID counterparty, String counterpartyName,
                              String item, String note, String profile, String counterpartyProfile) {
        Guard.LEDGER.add("record " + profile + " " + counterpartyProfile);
    }

    public static void recordItems(UUID from, String fromName, UUID to, String toName, String source, List<?> items,
                                   String description, String note, String fromProfile, String toProfile) {
        Guard.LEDGER.add("items " + fromProfile + " " + toProfile);
    }

    public static void recordTrade(UUID first, String firstName, UUID second, String secondName, String source,
                                   double firstPaid, double secondPaid, List<?> firstGave, String firstText,
                                   List<?> secondGave, String secondText, String note, String firstProfile,
                                   String secondProfile) {
        Guard.LEDGER.add("trade " + firstProfile + " " + secondProfile);
    }

    public static void recordPurchase(UUID buyer, String buyerName, UUID seller, String sellerName, String source,
                                      double paid, List<?> items, String text, String buyerProfile,
                                      String sellerProfile) {
        Guard.LEDGER.add("purchase " + buyerProfile + " " + sellerProfile);
    }

    public static void recordSaleIncome(UUID seller, String sellerName, String source, String action, double amount,
                                        UUID buyer, String buyerName, String item, List<?> sold, String sellerProfile,
                                        String buyerProfile) {
        Guard.LEDGER.add("sale " + sellerProfile + " " + buyerProfile);
    }
}
