package com.mystipixel.royalcommon.hooks;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.inventory.ItemStack;

/**
 * Reports money and item movements to EconGuard and asks it about players, through EconGuard's static bridge
 * ({@code com.mystipixel.econguard.api.EconGuard}) by reflection, so there is no build-time dependency.
 *
 * <p>Reporting is fire-and-forget: without EconGuard, or when a call fails, nothing happens and nothing is
 * thrown. The methods that newer EconGuard versions added return false when the installed one lacks them, so
 * a caller can fall back to an older kind of report. Questions answer the permissive way when EconGuard cannot
 * be asked.
 *
 * <p>Every report also exists with two profiles at the end: the RoyalSkyblock profile the money or items were on,
 * and the other side's. Pass what the plugin knows ({@code ProfileKey.scope()} of a per-profile key) and null for
 * the rest; never guess. An EconGuard from before those fields gets the same report without them.
 */
public final class EconGuardReporter {

    static final String PLUGIN = "EconGuard";
    static final String API_CLASS = "com.mystipixel.econguard.api.EconGuard";

    /** The ledger's item and description columns hold this many characters on MySQL. */
    public static final int TEXT_LIMIT = 255;

    private static final Class<?>[] RECORD = {UUID.class, String.class, String.class, String.class, double.class,
            boolean.class, double.class, UUID.class, String.class, String.class, String.class};
    private static final Class<?>[] RECORD_ITEMS = {UUID.class, String.class, UUID.class, String.class, String.class,
            List.class, String.class, String.class};
    private static final Class<?>[] RECORD_TRADE = {UUID.class, String.class, UUID.class, String.class, String.class,
            double.class, double.class, List.class, String.class, List.class, String.class, String.class};
    private static final Class<?>[] RECORD_PURCHASE = {UUID.class, String.class, UUID.class, String.class,
            String.class, double.class, List.class, String.class};
    private static final Class<?>[] RECORD_SALE_INCOME = {UUID.class, String.class, String.class, String.class,
            double.class, UUID.class, String.class, String.class, List.class};
    private static final Class<?>[] PLAYER = {UUID.class};

    private final OtherPlugin econGuard;
    private Class<?> resolvedIn;
    // method name and number of parameters -> the method, or null when this EconGuard does not have it
    private final Map<String, Method> methods = new HashMap<>();

    public EconGuardReporter(Logger logger) {
        this(new OtherPlugin(PLUGIN, API_CLASS, logger));
    }

    EconGuardReporter(OtherPlugin econGuard) {
        this.econGuard = econGuard;
    }

    /** Whether EconGuard is installed and has the basic {@code record} bridge. */
    public boolean isPresent() {
        return method("record", RECORD) != null;
    }

    /**
     * One money movement of one player.
     *
     * @param incoming true when the player received the amount
     * @param balanceAfter the player's balance afterwards, or {@link Double#NaN} when unknown
     * @param counterparty the other player, or null
     * @param item what the money was for, or null; see {@link #fit}
     * @param note free text for staff, or null
     * @return false when EconGuard is absent
     */
    public boolean record(UUID player, String playerName, String source, String action, double amount,
                          boolean incoming, double balanceAfter, UUID counterparty, String counterpartyName,
                          String item, String note) {
        return call("record", RECORD, player, playerName, source, action, amount, incoming, balanceAfter,
                counterparty, counterpartyName, item, note);
    }

    /** As above, with the profile the money was on and the other player's. */
    public boolean record(UUID player, String playerName, String source, String action, double amount,
                          boolean incoming, double balanceAfter, UUID counterparty, String counterpartyName,
                          String item, String note, String profile, String counterpartyProfile) {
        return callWithProfiles("record", RECORD, profile, counterpartyProfile, player, playerName, source, action,
                amount, incoming, balanceAfter, counterparty, counterpartyName, item, note);
    }

    /** Items that went from one player to another. False when this EconGuard predates item transfers. */
    public boolean recordItems(UUID from, String fromName, UUID to, String toName, String source,
                               List<ItemStack> items, String description, String note) {
        return call("recordItems", RECORD_ITEMS, from, fromName, to, toName, source, items, description, note);
    }

    /** As above, with the giver's and the receiver's profile. */
    public boolean recordItems(UUID from, String fromName, UUID to, String toName, String source,
                               List<ItemStack> items, String description, String note, String fromProfile,
                               String toProfile) {
        return callWithProfiles("recordItems", RECORD_ITEMS, fromProfile, toProfile, from, fromName, to, toName, source,
                items, description, note);
    }

    /** A whole exchange in one report. False when this EconGuard does not value items. */
    public boolean recordTrade(UUID first, String firstName, UUID second, String secondName, String source,
                               double firstPaid, double secondPaid, List<ItemStack> firstGave, String firstText,
                               List<ItemStack> secondGave, String secondText, String note) {
        return call("recordTrade", RECORD_TRADE, first, firstName, second, secondName, source, firstPaid,
                secondPaid, firstGave, firstText, secondGave, secondText, note);
    }

    /** As above, with both players' profiles. */
    public boolean recordTrade(UUID first, String firstName, UUID second, String secondName, String source,
                               double firstPaid, double secondPaid, List<ItemStack> firstGave, String firstText,
                               List<ItemStack> secondGave, String secondText, String note, String firstProfile,
                               String secondProfile) {
        return callWithProfiles("recordTrade", RECORD_TRADE, firstProfile, secondProfile, first, firstName, second,
                secondName, source, firstPaid, secondPaid, firstGave, firstText, secondGave, secondText, note);
    }

    /** What a buyer got for what they paid. False when this EconGuard does not weigh sales. */
    public boolean recordPurchase(UUID buyer, String buyerName, UUID seller, String sellerName, String source,
                                  double paid, List<ItemStack> items, String description) {
        return call("recordPurchase", RECORD_PURCHASE, buyer, buyerName, seller, sellerName, source, paid, items,
                description);
    }

    /** As above, with the buyer's and the seller's profile. */
    public boolean recordPurchase(UUID buyer, String buyerName, UUID seller, String sellerName, String source,
                                  double paid, List<ItemStack> items, String description, String buyerProfile,
                                  String sellerProfile) {
        return callWithProfiles("recordPurchase", RECORD_PURCHASE, buyerProfile, sellerProfile, buyer, buyerName, seller,
                sellerName, source, paid, items, description);
    }

    /** A seller's income and the items it paid for. False when this EconGuard lacks it. */
    public boolean recordSaleIncome(UUID seller, String sellerName, String source, String action, double amount,
                                    UUID buyer, String buyerName, String item, List<ItemStack> sold) {
        return call("recordSaleIncome", RECORD_SALE_INCOME, seller, sellerName, source, action, amount, buyer,
                buyerName, item, sold);
    }

    /** As above, with the seller's and the buyer's profile. */
    public boolean recordSaleIncome(UUID seller, String sellerName, String source, String action, double amount,
                                    UUID buyer, String buyerName, String item, List<ItemStack> sold,
                                    String sellerProfile, String buyerProfile) {
        return callWithProfiles("recordSaleIncome", RECORD_SALE_INCOME, sellerProfile, buyerProfile, seller, sellerName,
                source, action, amount, buyer, buyerName, item, sold);
    }

    /** False only when EconGuard says this player's trades are blocked. True when it cannot be asked. */
    public boolean allowTrade(UUID player) {
        return ask("allowTrade", player, true);
    }

    /** Whether the player carries an anti-abuse flag. False when EconGuard cannot be asked. */
    public boolean isFlagged(UUID player) {
        return ask("isFlagged", player, false);
    }

    /** Whether the account is young by EconGuard's rule. False when EconGuard cannot be asked. */
    public boolean isYoung(UUID player) {
        return ask("isYoung", player, false);
    }

    /**
     * Cuts a description to what the ledger can store, with an ASCII "..." marker and never through the middle
     * of a character: half a surrogate pair fails the insert on some MySQL character sets.
     */
    public static String fit(String text) {
        if (text == null || text.length() <= TEXT_LIMIT) {
            return text;
        }
        int cut = TEXT_LIMIT - 3;
        if (Character.isHighSurrogate(text.charAt(cut - 1))) {
            cut--;
        }
        return text.substring(0, cut) + "...";
    }

    // the same method with two more strings at the end, or without them where EconGuard has no such method
    private boolean callWithProfiles(String name, Class<?>[] signature, String profile, String otherProfile,
                                     Object... args) {
        if (profile != null || otherProfile != null) {
            Class<?>[] longer = Arrays.copyOf(signature, signature.length + 2);
            longer[signature.length] = String.class;
            longer[signature.length + 1] = String.class;
            if (method(name, longer) != null) {
                Object[] all = Arrays.copyOf(args, args.length + 2);
                all[args.length] = profile;
                all[args.length + 1] = otherProfile;
                return call(name, longer, all);
            }
        }
        return call(name, signature, args);
    }

    private boolean call(String name, Class<?>[] signature, Object... args) {
        Method method = method(name, signature);
        if (method == null) {
            return false;
        }
        try {
            method.invoke(null, args);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // the bridge exists but this report failed: say it was handled, or the caller would report again
            // in the older form and the ledger could end up with the movement twice
            econGuard.warnOnce("An EconGuard report (" + name + ") failed; it was not recorded", e);
            return true;
        }
    }

    private boolean ask(String name, UUID player, boolean whenUnknown) {
        Method method = player == null ? null : method(name, PLAYER);
        if (method == null) {
            return whenUnknown;
        }
        try {
            return method.invoke(null, player) instanceof Boolean answer ? answer : whenUnknown;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            econGuard.warnOnce("EconGuard could not answer " + name + "; carrying on without it", e);
            return whenUnknown;
        }
    }

    private synchronized Method method(String name, Class<?>[] signature) {
        Class<?> api = econGuard.type();
        if (api == null) {
            resolvedIn = null;
            methods.clear();
            return null;
        }
        if (api != resolvedIn) {
            resolvedIn = api;
            methods.clear();
        }
        String id = name + "/" + signature.length;
        if (!methods.containsKey(id)) {
            Method found = null;
            try {
                found = api.getMethod(name, signature);
            } catch (NoSuchMethodException | LinkageError older) {
                // this EconGuard predates the method
            }
            methods.put(id, found);
        }
        return methods.get(id);
    }
}
