package com.mystipixel.royalcommon.hooks;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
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

    private static final NamespacedKey ITEM_ID = new NamespacedKey("royalitems", "item_id");

    private Object service;
    private Method formatIfSupported;
    private Method isPlain;     // null on a RoyalItems older than 2026.52
    private Method shown;       // null on one older than 2026.52.2
    private volatile Set<String> ignored = Set.of();

    /**
     * Data namespaces that only annotate a stack, such as an anti-dupe plugin's ownership mark, and never make
     * it something else. Lower case. Call again after a config reload.
     */
    public void ignoreDataFrom(Collection<String> namespaces) {
        ignored = Set.copyOf(namespaces);
    }

    /**
     * A vanilla item with nothing added but, at most, what RoyalItems wrote on it. RoyalItems itself is asked, so
     * a stack dressed before its config changed, or before it was switched off with {@code enabled: false}, still
     * counts. Without RoyalItems nothing can tell its text from any other, and only an untouched stack does.
     */
    public boolean isPlain(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        stack = withoutIgnoredData(stack);
        if (isUntouched(stack)) {
            return true;
        }
        Boolean answer = askRoyalItems(stack);
        if (answer != null) {
            return answer && isStandardDress(stack);
        }
        ItemStack dressed = dress(new ItemStack(stack.getType()));
        return dressed.hasItemMeta() && stack.isSimilar(dressed);
    }

    // RoyalItems lets an entry of its own borrow a material (super_coal on COAL). That one is only the plain
    // item where plain coal is dressed as it too, which it is not while formatting is off.
    private boolean isStandardDress(ItemStack stack) {
        String id = itemId(stack);
        return id == null || id.equals(stack.getType().name().toLowerCase(Locale.ROOT))
                || id.equals(itemId(dress(new ItemStack(stack.getType()))));
    }

    private static String itemId(ItemStack stack) {
        return stack.hasItemMeta()
                ? stack.getPersistentDataContainer().get(ITEM_ID, PersistentDataType.STRING) : null;
    }

    // null when it can't answer
    private Boolean askRoyalItems(ItemStack stack) {
        if (!resolve() || isPlain == null) {
            return null;
        }
        try {
            return isPlain.invoke(service, stack) instanceof Boolean plain ? plain : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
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
     * A copy of the stack for a menu that shows it and adds lines of its own. RoyalItems can show its names and
     * lore without storing them, and leaves out a stack that has lore: ask for this before adding any. Only put
     * it in a menu, never hand it to a player.
     */
    public ItemStack icon(ItemStack stack) {
        if (stack == null) {
            return null;
        }
        if (resolve() && shown != null) {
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
                formatIfSupported = type.getMethod("formatIfSupported", ItemStack.class);
                isPlain = optional(type, "isPlain");
                shown = optional(type, "shown");
                service = found;
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            service = null;
            return false;
        }
    }

    private static Method optional(Class<?> type, String name) {
        try {
            return type.getMethod(name, ItemStack.class);
        } catch (NoSuchMethodException older) {
            return null;
        }
    }
}
