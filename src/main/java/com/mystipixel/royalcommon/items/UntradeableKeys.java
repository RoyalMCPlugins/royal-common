package com.mystipixel.royalcommon.items;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Container;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;

/**
 * Persistent-data tags that mark an item as never tradeable, sellable or storable, whatever its material.
 * Another plugin's menu items carry such a tag (RoyalJoin's hotbar items carry {@code royaljoin:item-id}) and
 * that plugin hands out a fresh copy when its item goes missing, so one that left the player's hands would be a
 * free extra. Entries are a full key ({@code royaljoin:item-id}) or a whole namespace ({@code royaljoin:*}).
 * Matched on the tag alone, so no dependency on the plugin that set it is needed.
 */
public final class UntradeableKeys {

    /** For a config without an {@code untradeable-pdc-keys} list, so an old config is covered too. */
    public static final List<String> DEFAULTS = List.of("royaljoin:item-id");

    // bundles can sit in shulker boxes and nest, so one level is not enough; the cap bounds the work
    private static final int MAX_DEPTH = 8;

    private final List<NamespacedKey> keys;
    private final Set<String> namespaces;

    private UntradeableKeys(List<NamespacedKey> keys, Set<String> namespaces) {
        this.keys = keys;
        this.namespaces = namespaces;
    }

    /** Entries that are not a {@code namespace:key} or {@code namespace:*} are skipped with a warning. */
    public static UntradeableKeys parse(List<String> entries, Logger logger) {
        List<NamespacedKey> keys = new ArrayList<>();
        Set<String> namespaces = new HashSet<>();
        for (String raw : entries) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String entry = raw.trim().toLowerCase(Locale.ROOT);
            if (entry.endsWith(":*") && entry.indexOf(':') == entry.length() - 2) {
                String namespace = entry.substring(0, entry.length() - 2);
                if (NamespacedKey.fromString(namespace + ":x") != null) {
                    namespaces.add(namespace);
                    continue;
                }
            } else if (entry.indexOf(':') > 0) {
                NamespacedKey key = NamespacedKey.fromString(entry);
                if (key != null) {
                    keys.add(key);
                    continue;
                }
            }
            logger.warning("untradeable-pdc-keys entry '" + raw.trim() + "' is not a namespace:key"
                    + " (or namespace:*); ignoring it.");
        }
        return new UntradeableKeys(List.copyOf(keys), Set.copyOf(namespaces));
    }

    public boolean isEmpty() {
        return keys.isEmpty() && namespaces.isEmpty();
    }

    /** Whether the stack itself carries one of the tags. */
    public boolean matches(ItemStack stack) {
        return !isEmpty() && stack != null && stack.hasItemMeta() && matches(stack.getItemMeta());
    }

    /** Whether the stack, or anything packed inside it (a bundle, a shulker box), carries one of the tags. */
    public boolean refuses(ItemStack stack) {
        return !isEmpty() && refuses(stack, 0);
    }

    private boolean refuses(ItemStack stack, int depth) {
        if (stack == null || !stack.hasItemMeta()) {
            return false;
        }
        if (depth >= MAX_DEPTH) {
            return true;   // nested too deep to check, so not to be trusted
        }
        ItemMeta meta = stack.getItemMeta();
        if (matches(meta)) {
            return true;
        }
        for (ItemStack inner : contents(meta)) {
            if (inner != null && refuses(inner, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private static List<ItemStack> contents(ItemMeta meta) {
        if (meta instanceof BundleMeta bundle) {
            return bundle.getItems();
        }
        if (meta instanceof BlockStateMeta states && states.hasBlockState()
                && states.getBlockState() instanceof Container container) {
            return Arrays.asList(container.getSnapshotInventory().getContents());
        }
        return List.of();
    }

    private boolean matches(ItemMeta meta) {
        PersistentDataContainer container = meta == null ? null : meta.getPersistentDataContainer();
        if (container == null) {
            return false;
        }
        for (NamespacedKey key : keys) {
            if (container.has(key)) {
                return true;
            }
        }
        if (!namespaces.isEmpty()) {
            for (NamespacedKey key : container.getKeys()) {
                if (namespaces.contains(key.getNamespace())) {
                    return true;
                }
            }
        }
        return false;
    }
}
