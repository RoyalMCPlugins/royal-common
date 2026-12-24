package com.mystipixel.royalcommon.menu;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;

/**
 * Decides whether a menu click may act. Refuses a click another plugin already cancelled, the kinds of click
 * that move items in ways a menu does not expect, and a second click that arrives straight after the first.
 *
 * <pre>{@code
 * @EventHandler(priority = EventPriority.HIGH)
 * public void onClick(InventoryClickEvent event) {
 *     if (!(event.getInventory().getHolder() instanceof MyMenu menu)) return;
 *     boolean act = clicks.accept(event);   // before cancelling it ourselves
 *     event.setCancelled(true);
 *     if (act) menu.click(event);
 * }
 * }</pre>
 */
public final class ClickGuard {

    public static final long DEFAULT_DEBOUNCE_MILLIS = 150;

    private final long debounceNanos;
    private final LongSupplier nanoTime;
    private final Map<UUID, Long> lastClick = new ConcurrentHashMap<>();
    private volatile boolean hotbarKeys;

    public ClickGuard() {
        this(DEFAULT_DEBOUNCE_MILLIS);
    }

    /** @param debounceMillis how long after an accepted click the same player's next one is ignored; 0 for none */
    public ClickGuard(long debounceMillis) {
        this(debounceMillis, System::nanoTime);
    }

    ClickGuard(long debounceMillis, LongSupplier nanoTime) {
        this.debounceNanos = Math.max(0, debounceMillis) * 1_000_000L;
        this.nanoTime = nanoTime;
    }

    /**
     * Lets number-key and off-hand swap clicks through, for a menu that handles them. They are refused by
     * default because they move an item between the menu and the hotbar in one click.
     */
    public ClickGuard allowHotbarKeys() {
        this.hotbarKeys = true;
        return this;
    }

    /**
     * Whether a drag puts items into the menu (the top inventory). Cancel such a drag in any menu that is not
     * meant to hold the player's items: left alone, the dragged items sit in the menu and are deleted when it
     * closes or redraws. A drag that stays inside the player's own inventory is harmless.
     */
    public static boolean dragsIntoMenu(InventoryDragEvent event) {
        int menuSlots = event.getView().getTopInventory().getSize();
        for (int slot : event.getRawSlots()) {
            if (slot < menuSlots) {
                return true;
            }
        }
        return false;
    }

    /**
     * Call before cancelling the event yourself. False when the click was already cancelled (another plugin
     * protects that item), is a double-click, number key or off-hand swap, or comes inside the debounce window.
     */
    public boolean accept(InventoryClickEvent event) {
        if (event.isCancelled()) {
            return false;
        }
        return accept(event.getWhoClicked().getUniqueId(), event.getClick());
    }

    /** The same decision for a click that is known not to be cancelled. */
    public boolean accept(UUID player, ClickType click) {
        if (click == ClickType.DOUBLE_CLICK || click == ClickType.UNKNOWN) {
            return false;
        }
        if (!hotbarKeys && (click == ClickType.NUMBER_KEY || click == ClickType.SWAP_OFFHAND)) {
            return false;
        }
        if (debounceNanos == 0) {
            return true;
        }
        long now = nanoTime.getAsLong();
        Long before = lastClick.get(player);
        if (before != null && now - before < debounceNanos) {
            return false;
        }
        lastClick.put(player, now);
        return true;
    }

    /** Call when the player quits. */
    public void forget(UUID player) {
        lastClick.remove(player);
    }
}
