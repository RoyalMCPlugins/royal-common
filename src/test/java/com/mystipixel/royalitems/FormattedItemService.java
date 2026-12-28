package com.mystipixel.royalitems;

import org.bukkit.inventory.ItemStack;

/** Stands in for RoyalItems' service; only the method the library reaches. */
public final class FormattedItemService {

    public boolean broken;
    public ItemStack shown;

    public ItemStack shown(ItemStack stack) {
        if (broken) {
            throw new IllegalStateException("broken");
        }
        return shown;
    }
}
