package com.mystipixel.royalitems;

import java.util.HashSet;
import java.util.Set;
import org.bukkit.inventory.ItemStack;

/** Stands in for RoyalItems' service with formatting switched off; only the methods the library reaches. */
public final class FormattedItemService {

    public final Set<ItemStack> plain = new HashSet<>();
    public boolean broken;
    public ItemStack dressed;
    public ItemStack shown;

    public ItemStack formatIfSupported(ItemStack stack) {
        return dressed == null ? stack : dressed;
    }

    public ItemStack shown(ItemStack stack) {
        if (broken) {
            throw new IllegalStateException("broken");
        }
        return shown;
    }

    public boolean isPlain(ItemStack stack) {
        if (broken) {
            throw new IllegalStateException("broken");
        }
        return plain.contains(stack);
    }
}
