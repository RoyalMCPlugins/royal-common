package com.mystipixel.royalcommon.menu;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;

class ClickGuardTest {

    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private final ClickGuard guard = new ClickGuard(150, clock::get);
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    private void advanceMillis(long millis) {
        clock.addAndGet(millis * 1_000_000L);
    }

    @Test
    void aSecondClickStraightAfterIsIgnored() {
        assertTrue(guard.accept(alice, ClickType.LEFT));
        advanceMillis(40);
        assertFalse(guard.accept(alice, ClickType.LEFT), "the upgrade must not be bought twice");
        assertTrue(guard.accept(bob, ClickType.LEFT), "per player");
        advanceMillis(150);
        assertTrue(guard.accept(alice, ClickType.RIGHT));
    }

    @Test
    void refusedClicksDoNotRestartTheWindow() {
        assertTrue(guard.accept(alice, ClickType.LEFT));
        advanceMillis(100);
        assertFalse(guard.accept(alice, ClickType.LEFT));
        advanceMillis(60);
        assertTrue(guard.accept(alice, ClickType.LEFT), "160 ms after the accepted click");
    }

    @Test
    void clickKindsAMenuDoesNotExpectAreRefused() {
        assertFalse(guard.accept(alice, ClickType.DOUBLE_CLICK));
        assertFalse(guard.accept(alice, ClickType.NUMBER_KEY));
        assertFalse(guard.accept(alice, ClickType.SWAP_OFFHAND));
        assertTrue(guard.accept(alice, ClickType.SHIFT_LEFT), "and a refused kind did not use up the window");
    }

    @Test
    void forgetClearsAPlayer() {
        assertTrue(guard.accept(alice, ClickType.LEFT));
        guard.forget(alice);
        assertTrue(guard.accept(alice, ClickType.LEFT));
    }

    @Test
    void noDebounceWhenZero() {
        ClickGuard open = new ClickGuard(0, clock::get);
        assertTrue(open.accept(alice, ClickType.LEFT));
        assertTrue(open.accept(alice, ClickType.LEFT));
    }

    @Test
    void aMenuCanAllowHotbarKeys() {
        ClickGuard open = new ClickGuard(0, clock::get).allowHotbarKeys();
        assertTrue(open.accept(alice, ClickType.NUMBER_KEY));
        assertTrue(open.accept(alice, ClickType.SWAP_OFFHAND));
        assertFalse(open.accept(alice, ClickType.DOUBLE_CLICK));
    }
}
