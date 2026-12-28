package com.mystipixel.royalcommon.hooks;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mystipixel.royalitems.FormattedItemService;
import io.papermc.paper.persistence.PersistentDataContainerView;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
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
    void royalItemsIsAskedAlsoWhileItsFormattingIsOff() {
        FormattedItemService service = royalItems();
        ItemStack dressed = stack();
        ItemStack renamed = stack();
        service.plain.add(dressed);     // formatIfSupported hands everything back untouched, as with enabled: false
        assertTrue(check.isPlain(dressed));
        assertFalse(check.isPlain(renamed));
    }

    @Test
    void anEntryThatOnlyBorrowsTheMaterialIsNotPlainWhileFormattingIsOff() {
        FormattedItemService service = royalItems();
        ItemStack coal = stack("coal");
        ItemStack superCoal = stack("super_coal");
        service.plain.add(coal);
        service.plain.add(superCoal);
        assertTrue(check.isPlain(coal));
        assertFalse(check.isPlain(superCoal));
        service.dressed = superCoal;    // formatting on, and natural coal is dressed as super_coal
        assertTrue(check.isPlain(superCoal));
    }

    @Test
    void aFailingAnswerFallsBackToTheComparison() {
        FormattedItemService service = royalItems();
        service.broken = true;
        assertFalse(check.isPlain(stack()));
    }

    @Test
    void withoutRoyalItemsOnlyAnUntouchedStackIsPlain() {
        ItemStack untouched = stack();
        when(untouched.hasItemMeta()).thenReturn(false);
        assertTrue(check.isPlain(untouched));
        assertFalse(check.isPlain(stack()));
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
        return stack(null);
    }

    private static ItemStack stack(String itemId) {
        Material type = mock(Material.class);
        when(type.name()).thenReturn("COAL");
        PersistentDataContainerView data = mock(PersistentDataContainerView.class);
        when(data.get(new NamespacedKey("royalitems", "item_id"), PersistentDataType.STRING)).thenReturn(itemId);
        ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(type);
        when(stack.hasItemMeta()).thenReturn(true);
        when(stack.getPersistentDataContainer()).thenReturn(data);
        return stack;
    }
}
