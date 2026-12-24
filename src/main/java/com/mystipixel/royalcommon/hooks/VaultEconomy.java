package com.mystipixel.royalcommon.hooks;

import java.text.DecimalFormat;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * The server's Vault economy. Vault's current provider is looked up on every call, so an economy that registers
 * after this plugin enabled, or replaces another one later, is used at once. When it is gone nothing is charged
 * any more, but {@link #deposit} still pays into the last one known, because at shutdown the economy plugin can be
 * disabled before the plugin that still owes a player money. Each provider is named in the log once.
 *
 * <p>Safe to create without Vault installed: {@link #isReady} is then false. Check it before the other
 * methods; they throw {@link IllegalStateException} when there is no economy. Main thread.
 */
public final class VaultEconomy {

    /** Money taken by {@link #take}, remembering which economy it came from. */
    public static final class Charge {
        private final Plugin plugin;
        private final Object economy;
        private final OfflinePlayer player;
        private final double amount;
        private boolean refunded;

        private Charge(Plugin plugin, Object economy, OfflinePlayer player, double amount) {
            this.plugin = plugin;
            this.economy = economy;
            this.player = player;
            this.amount = amount;
        }

        public double amount() {
            return amount;
        }

        /**
         * Pays the money back to the economy it was taken from, even if Vault's provider has changed since.
         * Pays at most once. A refusal is logged as SEVERE with the player and amount, because the player is
         * then out of pocket and staff have to put it right; calling again retries.
         *
         * @return false when the economy refused the deposit or this charge was already refunded
         */
        public synchronized boolean refund() {
            if (refunded) {
                return false;
            }
            refunded = Vault.deposit(economy, player, amount);
            if (!refunded) {
                plugin.getLogger().severe("Could not refund " + amount + " to " + player.getName() + " ("
                        + player.getUniqueId() + "): the economy '" + Vault.name(economy) + "' refused the deposit."
                        + " The player is owed this amount.");
            }
            return refunded;
        }
    }

    private final Plugin plugin;
    // net.milkbowl.vault.economy.Economy; typed Object so this class loads on a server without Vault
    private Object economy;
    private Object announced;

    public VaultEconomy(Plugin plugin) {
        this.plugin = plugin;
    }

    /** True when Vault is enabled and an economy is registered with it. */
    public boolean isReady() {
        return current() != null;
    }

    /** The provider's own name, or null when there is none. */
    public String providerName() {
        Object current = current();
        return current == null ? null : Vault.name(current);
    }

    public double balance(OfflinePlayer player) {
        return Vault.balance(required(), player);
    }

    public boolean has(OfflinePlayer player, double amount) {
        return Vault.has(required(), player, amount);
    }

    public boolean withdraw(OfflinePlayer player, double amount) {
        return Vault.withdraw(required(), player, amount);
    }

    public boolean deposit(OfflinePlayer player, double amount) {
        Object current = current();
        if (current == null) {
            current = lastKnown();
        }
        if (current == null) {
            throw new IllegalStateException("No Vault economy is available; check isReady() first");
        }
        return Vault.deposit(current, player, amount);
    }

    /**
     * Takes money and remembers where it came from, for a cost that may have to be given back (the action it
     * paid for fails afterwards).
     *
     * @return null when the economy refused or there is none
     */
    public Charge take(OfflinePlayer player, double amount) {
        Object current = current();
        return current != null && Vault.withdraw(current, player, amount) ? new Charge(plugin, current, player, amount) : null;
    }

    /** Digits the economy keeps after the decimal point, or -1 when it does not round or there is none. */
    public int fractionalDigits() {
        Object current = current();
        return current == null ? -1 : Vault.fractionalDigits(current);
    }

    /**
     * The amount rounded half-up to the digits the economy keeps, so a price worked out with decimals is charged
     * and shown the same way everywhere on a whole-number currency. Unchanged when the economy does not round
     * or there is none.
     */
    public double round(double amount) {
        int digits = fractionalDigits();
        if (digits < 0 || !Double.isFinite(amount)) {
            return amount;
        }
        return java.math.BigDecimal.valueOf(amount).setScale(digits, java.math.RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * The economy's own text for the amount. An economy that keeps decimals but prints whole numbers would
     * show a 10.5 fee as "10"; such an amount is written out in full with the currency's name instead.
     */
    public String format(double amount) {
        Object current = current();
        return current == null ? String.format("%,.2f", amount) : Vault.format(current, amount);
    }

    private Object required() {
        Object current = current();
        if (current == null) {
            throw new IllegalStateException("No Vault economy is available; check isReady() first");
        }
        return current;
    }

    private synchronized Object current() {
        // without Vault its classes cannot be loaded, so nothing below may run
        if (!plugin.getServer().getPluginManager().isPluginEnabled("Vault")) {
            return null;
        }
        Object[] found = Vault.lookup(plugin);
        if (found == null) {
            return null;
        }
        economy = found[0];
        if (economy != announced) {
            announced = economy;
            plugin.getLogger().info("Using Vault economy '" + Vault.name(economy) + "' from " + found[1] + ".");
        }
        return economy;
    }

    private synchronized Object lastKnown() {
        return economy;
    }

    // every reference to a Vault class lives here, so they are only resolved once Vault is known to be there
    private static final class Vault {

        static Object[] lookup(Plugin plugin) {
            RegisteredServiceProvider<Economy> provider =
                    plugin.getServer().getServicesManager().getRegistration(Economy.class);
            if (provider == null || provider.getProvider() == null) {
                return null;
            }
            return new Object[]{provider.getProvider(), provider.getPlugin().getName()};
        }

        static String name(Object economy) {
            return ((Economy) economy).getName();
        }

        static double balance(Object economy, OfflinePlayer player) {
            return ((Economy) economy).getBalance(player);
        }

        static boolean has(Object economy, OfflinePlayer player, double amount) {
            return ((Economy) economy).has(player, amount);
        }

        static boolean withdraw(Object economy, OfflinePlayer player, double amount) {
            return ((Economy) economy).withdrawPlayer(player, amount).transactionSuccess();
        }

        static boolean deposit(Object economy, OfflinePlayer player, double amount) {
            return ((Economy) economy).depositPlayer(player, amount).transactionSuccess();
        }

        static int fractionalDigits(Object economy) {
            return ((Economy) economy).fractionalDigits();
        }

        static String format(Object economy, double amount) {
            Economy current = (Economy) economy;
            String text = current.format(amount);
            double whole = Math.floor(amount);
            if (Double.isFinite(amount) && amount != whole && text != null && text.equals(current.format(whole))) {
                String name = current.currencyNamePlural();
                String exact = new DecimalFormat("#,##0.######").format(amount);
                return name == null || name.isBlank() ? exact : exact + " " + name;
            }
            return text;
        }
    }
}
