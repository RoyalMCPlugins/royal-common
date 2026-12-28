package com.mystipixel.royalcommon.hooks;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Answers "is this stack the plain vanilla item?" and gives menus the look RoyalItems shows on an item. RoyalItems
 * only shows its names and lore and never writes them on a stack, so the plain item is the untouched one.
 *
 * <p>{@link #icon} reaches RoyalItems' registered {@code FormattedItemService} by reflection. Knows nothing about
 * eco: a plugin that must also turn away EcoItems keeps its own {@code Items.isCustomItem} check. Main thread.
 */
public final class RoyalItemsCheck {

    static final String PLUGIN = "RoyalItems";
    static final String SERVICE_CLASS = "com.mystipixel.royalitems.FormattedItemService";

    private Object service;
    private Method shown;
    private volatile Set<String> ignored = Set.of();

    /**
     * Data namespaces that only annotate a stack, such as an anti-dupe plugin's ownership mark, and never make
     * it something else. Lower case. Call again after a config reload.
     */
    public void ignoreDataFrom(Collection<String> namespaces) {
        ignored = Set.copyOf(namespaces);
    }

    /** An {@linkplain #isUntouched untouched} vanilla item, apart from data in an ignored namespace. */
    public boolean isPlain(ItemStack stack) {
        return stack != null && !stack.getType().isAir() && isUntouched(withoutIgnoredData(stack));
    }

    /**
     * A copy of the stack for a menu that shows it and adds lines of its own. RoyalItems shows its names and
     * lore without storing them, and leaves out a stack that has lore: ask for this before adding any. Only put
     * it in a menu, never hand it to a player.
     */
    public ItemStack icon(ItemStack stack) {
        if (stack == null) {
            return null;
        }
        if (resolve()) {
            try {
                if (shown.invoke(service, stack) instanceof ItemStack seen) {
                    return seen == stack ? stack.clone() : seen;
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                // the stack as it is
            }
        }
        return stack.clone();
    }

    /**
     * The item exactly as the game hands it out. Anything on it at all makes it something else: a name, damage,
     * enchantments, plugin data, what a bundle or shulker box holds, which potion or book it is.
     */
    public static boolean isUntouched(ItemStack stack) {
        return !stack.hasItemMeta() || stack.isSimilar(new ItemStack(stack.getType()));
    }

    private ItemStack withoutIgnoredData(ItemStack stack) {
        Set<String> namespaces = ignored;
        if (namespaces.isEmpty() || !stack.hasItemMeta()) {
            return stack;
        }
        ItemMeta meta = stack.getItemMeta();
        List<NamespacedKey> marks = meta.getPersistentDataContainer().getKeys().stream()
                .filter(key -> namespaces.contains(key.getNamespace())).toList();
        if (marks.isEmpty()) {
            return stack;
        }
        marks.forEach(meta.getPersistentDataContainer()::remove);
        ItemStack copy = stack.clone();
        copy.setItemMeta(meta);
        return copy;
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
                shown = type.getMethod("shown", ItemStack.class);
                service = found;
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            service = null;
            return false;
        }
    }
}
