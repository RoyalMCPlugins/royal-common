package com.mystipixel.royalcommon.hooks;

import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Answers "is this stack the plain vanilla item?" on servers with or without RoyalItems. RoyalItems dresses
 * ordinary drops (wheat, cobblestone) with a name and lore; such a stack is still the vanilla item and must be
 * accepted wherever plain wheat is: sold on the bazaar, stored in a sack, taken as a cost. A stack a player
 * renamed or enchanted is not.
 *
 * <p>Reached through RoyalItems' registered {@code FormattedItemService} by reflection. Knows nothing about
 * eco: a plugin that must also turn away EcoItems keeps its own {@code Items.isCustomItem} check. Main thread.
 */
public final class RoyalItemsCheck {

    static final String PLUGIN = "RoyalItems";
    static final String SERVICE_CLASS = "com.mystipixel.royalitems.FormattedItemService";

    private Object service;
    private Method formatIfSupported;

    /** A vanilla item with nothing added, or exactly what RoyalItems makes of that material. */
    public boolean isPlain(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        if (isUntouched(stack)) {
            return true;
        }
        ItemStack dressed = dress(new ItemStack(stack.getType()));
        return dressed.hasItemMeta() && stack.isSimilar(dressed);
    }

    /** The stack as RoyalItems dresses it, or the stack itself when RoyalItems is absent or leaves it alone. */
    public ItemStack dress(ItemStack plain) {
        if (!resolve()) {
            return plain;
        }
        try {
            return formatIfSupported.invoke(service, plain) instanceof ItemStack dressed ? dressed : plain;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return plain;
        }
    }

    /**
     * No name, lore, enchantments, model data, plugin data, damage, stored enchantments, armour trim or block
     * contents: the item as the game hands it out.
     */
    public static boolean isUntouched(ItemStack stack) {
        if (!stack.hasItemMeta()) {
            return true;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta.hasDisplayName() || meta.hasItemName() || meta.hasLore() || meta.hasEnchants()
                || meta.hasCustomModelData() || !meta.getPersistentDataContainer().isEmpty()) {
            return false;
        }
        if (meta instanceof Damageable damageable && damageable.hasDamage()) {
            return false;
        }
        if (meta instanceof EnchantmentStorageMeta storage && storage.hasStoredEnchants()) {
            return false;
        }
        if (meta instanceof ArmorMeta armor && armor.hasTrim()) {
            return false;
        }
        return !(meta instanceof BlockStateMeta blockState && blockState.hasBlockState());
    }

    // RoyalItems may register its service after this plugin enables, and may be reloaded, so the provider is
    // checked on every call; the lookups are two map reads
    private synchronized boolean resolve() {
        try {
            org.bukkit.plugin.Plugin plugin = Bukkit.getPluginManager().getPlugin(PLUGIN);
            if (plugin == null || !plugin.isEnabled()) {
                service = null;
                return false;
            }
            Class<?> type = Class.forName(SERVICE_CLASS, true, plugin.getClass().getClassLoader());
            RegisteredServiceProvider<?> provider = Bukkit.getServicesManager().getRegistration(type);
            Object found = provider == null ? null : provider.getProvider();
            if (found == null) {
                service = null;
                return false;
            }
            if (found != service) {
                formatIfSupported = type.getMethod("formatIfSupported", ItemStack.class);
                service = found;
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            service = null;
            return false;
        }
    }
}
