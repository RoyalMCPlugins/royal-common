package com.mystipixel.royalcommon.hooks;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mystipixel.royalitems.FormattedItemService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class RoyalItemsCheckTest {

    private final RoyalItemsCheck check = new RoyalItemsCheck();
    private final PluginManager plugins = mock(PluginManager.class);
    private final ServicesManager services = mock(ServicesManager.class);
    private MockedStatic<Bukkit> bukkit;
    // new ItemStack(type) needs a running server
    private MockedConstruction<ItemStack> fresh;

    @BeforeEach
    void server() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        bukkit.when(Bukkit::getServicesManager).thenReturn(services);
        fresh = Mockito.mockConstruction(ItemStack.class);
    }

    @AfterEach
    void stop() {
        fresh.close();
        bukkit.close();
    }

    @Test
    void onlyAnUntouchedStackIsPlain() {
        ItemStack untouched = stack();
        when(untouched.hasItemMeta()).thenReturn(false);
        assertTrue(check.isPlain(untouched));
        assertFalse(check.isPlain(stack()));
        assertFalse(check.isPlain(null));
    }

    @Test
    void aMenuIconIsAlwaysACopyAndCarriesTheShownLook() {
        ItemStack held = stack();
        ItemStack copy = stack();
        when(held.clone()).thenReturn(copy);
        assertSame(copy, check.icon(held));     // no RoyalItems
        FormattedItemService service = royalItems();
        service.shown = stack();
        assertSame(service.shown, check.icon(held));
        service.shown = held;
        assertSame(copy, check.icon(held));
        service.broken = true;
        assertSame(copy, check.icon(held));
        assertNull(check.icon(null));
    }

    private FormattedItemService royalItems() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugins.getPlugin("RoyalItems")).thenReturn(plugin);
        FormattedItemService service = new FormattedItemService();
        when(services.getRegistration(FormattedItemService.class)).thenReturn(new RegisteredServiceProvider<>(
                FormattedItemService.class, service, ServicePriority.Normal, plugin));
        return service;
    }

    // a stack with a name and lore, not similar to a fresh one
    private static ItemStack stack() {
        Material type = mock(Material.class);
        ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(type);
        when(stack.hasItemMeta()).thenReturn(true);
        return stack;
    }
}
