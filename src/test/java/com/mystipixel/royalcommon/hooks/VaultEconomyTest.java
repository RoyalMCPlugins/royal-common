package com.mystipixel.royalcommon.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.Test;

class VaultEconomyTest {

    /** One purse, whole numbers only. */
    private static final class Purse {
        double balance = 100;
        boolean refuseDeposits;
        final Economy economy = proxy(Economy.class, (self, method, args) -> switch (method.getName()) {
            case "getName" -> "Purse";
            case "getBalance" -> balance;
            case "fractionalDigits" -> 0;
            case "withdrawPlayer" -> answer(balance >= (double) args[1], -(double) args[1]);
            case "depositPlayer" -> answer(!refuseDeposits, (double) args[1]);
            default -> basics(self, method.getName(), args);
        });

        private EconomyResponse answer(boolean ok, double change) {
            if (ok) {
                balance += change;
            }
            return new EconomyResponse(Math.abs(change), balance,
                    ok ? EconomyResponse.ResponseType.SUCCESS : EconomyResponse.ResponseType.FAILURE, "");
        }
    }

    private Economy registered;
    private boolean vault = true;
    private final Plugin plugin = plugin();
    private final OfflinePlayer alice = proxy(OfflinePlayer.class, (self, method, args) -> switch (method.getName()) {
        case "getName" -> "Alice";
        case "getUniqueId" -> new UUID(1, 2);
        default -> basics(self, method.getName(), args);
    });

    private Plugin plugin() {
        PluginManager plugins = proxy(PluginManager.class, (self, method, args) ->
                method.getName().equals("isPluginEnabled") ? (Object) vault : basics(self, method.getName(), args));
        ServicesManager services = proxy(ServicesManager.class, (self, method, args) ->
                method.getName().equals("getRegistration") && registered != null
                        ? new RegisteredServiceProvider<>(Economy.class, registered, ServicePriority.Normal, plugin)
                        : basics(self, method.getName(), args));
        Server server = proxy(Server.class, (self, method, args) -> switch (method.getName()) {
            case "getPluginManager" -> plugins;
            case "getServicesManager" -> services;
            default -> basics(self, method.getName(), args);
        });
        return proxy(Plugin.class, (self, method, args) -> switch (method.getName()) {
            case "getServer" -> server;
            case "getLogger" -> Logger.getLogger("VaultEconomyTest");
            case "getName" -> "PursePlugin";
            default -> basics(self, method.getName(), args);
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(VaultEconomyTest.class.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private static Object basics(Object self, String method, Object[] args) {
        return switch (method) {
            case "hashCode" -> System.identityHashCode(self);
            case "equals" -> self == args[0];
            case "toString" -> "proxy";
            default -> null;
        };
    }

    @Test
    void aRefundGoesBackToTheEconomyThatWasChargedAndOnlyOnce() {
        Purse first = new Purse();
        Purse second = new Purse();
        registered = first.economy;
        VaultEconomy economy = new VaultEconomy(plugin);
        assertNull(economy.take(alice, 500), "refused");
        VaultEconomy.Charge charge = economy.take(alice, 40);
        assertNotNull(charge);
        assertEquals(60, first.balance);

        registered = second.economy;
        assertEquals(100, economy.balance(alice), "the new provider is used at once");
        first.refuseDeposits = true;
        assertFalse(charge.refund());
        first.refuseDeposits = false;
        assertTrue(charge.refund(), "a refused refund can be tried again");
        assertFalse(charge.refund());
        assertEquals(100, first.balance);
        assertEquals(100, second.balance);
    }

    @Test
    void anEconomyThatIsGoneTakesNothingButAPayoutAtShutdownStillLands() {
        Purse purse = new Purse();
        registered = purse.economy;
        VaultEconomy economy = new VaultEconomy(plugin);
        assertTrue(economy.isReady());
        registered = null;
        assertFalse(economy.isReady());
        assertNull(economy.take(alice, 10));
        assertThrows(IllegalStateException.class, () -> economy.withdraw(alice, 10));
        assertTrue(economy.deposit(alice, 25));
        assertEquals(125, purse.balance);
    }

    @Test
    void worksWithoutVaultAndRoundsToTheEconomy() {
        vault = false;
        VaultEconomy economy = new VaultEconomy(plugin);
        assertFalse(economy.isReady());
        assertEquals(10.5, economy.round(10.5));
        assertThrows(IllegalStateException.class, () -> economy.deposit(alice, 1));
        vault = true;
        registered = new Purse().economy;
        assertEquals(11, economy.round(10.5));
    }
}
