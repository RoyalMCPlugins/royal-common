package com.mystipixel.royalcommon.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mystipixel.royalcommon.hooks.fake.Guard;
import com.mystipixel.royalcommon.hooks.fake.Modifiers;
import com.mystipixel.royalcommon.hooks.fake.ProfileGuard;
import com.mystipixel.royalcommon.hooks.fake.SkyblockApi;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// The other plugin is a proxy whose class loader is the test's, so its "API" is a class in hooks.fake.
class HooksTest {

    private final List<String> warnings = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private Plugin installed;
    private boolean enabled = true;

    @BeforeEach
    void setUp() {
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        SkyblockApi.SAVED.clear();
        SkyblockApi.fail = false;
        Guard.LEDGER.clear();
        Guard.blocked = null;
    }

    private Plugin fakePlugin() {
        return (Plugin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isEnabled" -> enabled;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private OtherPlugin other(String className) {
        return new OtherPlugin("Other", className, logger, name -> installed);
    }

    @Test
    void doesNothingWithoutTheOtherPlugin() {
        SkyblockSave save = new SkyblockSave(other(SkyblockApi.class.getName()));
        assertFalse(save.isActive());
        save.saveNow(UUID.randomUUID());
        MayorsModifiers mayors = new MayorsModifiers(other(Modifiers.class.getName()));
        assertEquals(1.0, mayors.multiplier(UUID.randomUUID(), "bank.interest"));
        EconGuardReporter guard = new EconGuardReporter(other(Guard.class.getName()));
        assertFalse(guard.isPresent());
        assertFalse(guard.record(UUID.randomUUID(), "a", "bank", "deposit", 1, true, Double.NaN, null, null, null, null));
        assertTrue(guard.allowTrade(UUID.randomUUID()));
        assertTrue(warnings.isEmpty(), "a missing optional plugin is not worth a warning");
    }

    @Test
    void savesThroughSkyblockAndFollowsEnableDisableAndReload() {
        SkyblockSave save = new SkyblockSave(other(SkyblockApi.class.getName()));
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        installed = fakePlugin();
        assertTrue(save.isActive(), "found although it was installed after the hook was made");
        save.saveNow(alice, bob);
        assertEquals(List.of(alice, bob), SkyblockApi.SAVED);

        enabled = false;
        assertFalse(save.isActive());
        save.saveNow(alice);
        assertEquals(2, SkyblockApi.SAVED.size());

        enabled = true;
        installed = fakePlugin(); // reloaded: a new instance
        save.saveNow(alice);
        assertEquals(3, SkyblockApi.SAVED.size());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void aFailingSaveWarnsOnceAndNeverThrows() {
        SkyblockSave save = new SkyblockSave(other(SkyblockApi.class.getName()));
        installed = fakePlugin();
        SkyblockApi.fail = true;
        save.saveNow(UUID.randomUUID(), UUID.randomUUID());
        save.saveNow(UUID.randomUUID());
        assertEquals(1, warnings.size(), warnings.toString());

        SkyblockApi.fail = false;
        UUID alice = UUID.randomUUID();
        save.saveNow(alice);
        assertEquals(List.of(alice), SkyblockApi.SAVED, "one failure does not switch the hook off");
    }

    @Test
    void anOutOfDateSkyblockWarnsOnce() {
        SkyblockSave save = new SkyblockSave(other("com.mystipixel.royalcommon.hooks.fake.Missing"));
        installed = fakePlugin();
        assertFalse(save.isActive());
        save.saveNow(UUID.randomUUID());
        save.saveNow(UUID.randomUUID());
        assertEquals(1, warnings.size(), warnings.toString());

        SkyblockSave noMethod = new SkyblockSave(other(Modifiers.class.getName()));
        assertFalse(noMethod.isActive());
    }

    @Test
    void aConfirmedSaveCompletesWhenSkyblockSaysTheRowIsWritten() throws Exception {
        SkyblockSave save = new SkyblockSave(other(SkyblockApi.class.getName()));
        installed = fakePlugin();
        assertTrue(save.canConfirm());

        java.util.concurrent.CompletableFuture<Boolean> written = save.saveNowAsync(UUID.randomUUID());
        assertFalse(written.isDone(), "escrow must be kept until the write lands");
        SkyblockApi.pending.complete(true);
        assertTrue(written.get());

        java.util.concurrent.CompletableFuture<Boolean> failed = save.saveNowAsync(UUID.randomUUID());
        SkyblockApi.pending.completeExceptionally(new IllegalStateException("boom"));
        assertFalse(failed.get(), "never exceptional, and never true on a failure");
    }

    @Test
    void anOlderSkyblockSavesButCannotConfirm() throws Exception {
        com.mystipixel.royalcommon.hooks.fake.OldSkyblockApi.SAVED.clear();
        SkyblockSave save = new SkyblockSave(other(com.mystipixel.royalcommon.hooks.fake.OldSkyblockApi.class.getName()));
        installed = fakePlugin();
        assertTrue(save.isActive());
        assertFalse(save.canConfirm());
        UUID alice = UUID.randomUUID();
        assertFalse(save.saveNowAsync(alice).get(), "the save was started, but nothing says when it landed");
        assertEquals(List.of(alice), com.mystipixel.royalcommon.hooks.fake.OldSkyblockApi.SAVED);
    }

    @Test
    void readsMayorMultipliers() {
        MayorsModifiers mayors = new MayorsModifiers(other(Modifiers.class.getName()));
        installed = fakePlugin();
        assertTrue(mayors.isActive());
        assertEquals(1.5, mayors.multiplier(UUID.randomUUID(), "bank.interest"));
        assertEquals(1.0, mayors.multiplier(UUID.randomUUID(), "other"));
        assertEquals(0.8, mayors.serverMultiplier("bazaar.tax"));
        enabled = false;
        assertEquals(1.0, mayors.serverMultiplier("bazaar.tax"));

        assertEquals(2.0, MayorsModifiers.clamp(5.0, 0.5, 2.0));
        assertEquals(1.0, MayorsModifiers.clamp(Double.NaN, 0.5, 2.0));
        assertEquals(1.0, MayorsModifiers.clamp(-3, 0.5, 2.0));
    }

    @Test
    void sendsProfilesToAnEconGuardThatKnowsThem() {
        UUID alice = UUID.randomUUID();
        installed = fakePlugin();
        EconGuardReporter older = new EconGuardReporter(other(Guard.class.getName()));
        assertTrue(older.record(alice, "Alice", "bank", "deposit", 50, false, 950, null, null, null, null, "p1", null));
        assertFalse(older.recordPurchase(alice, "Alice", null, null, "auction", 10, List.of(), null, "p1", "p2"));
        assertEquals(List.of("Alice bank/deposit -50.0"), Guard.LEDGER);

        Guard.LEDGER.clear();
        EconGuardReporter guard = new EconGuardReporter(other(ProfileGuard.class.getName()));
        assertTrue(guard.record(alice, "Alice", "bank", "deposit", 50, false, 950, null, null, null, null, "p1", null));
        assertTrue(guard.record(alice, "Alice", "bank", "deposit", 50, false, 950, null, null, null, null, null, null));
        assertTrue(guard.recordItems(alice, "Alice", null, "Bob", "trade", List.of(), "x", null, "p1", "p2"));
        assertTrue(guard.recordTrade(alice, "Alice", null, "Bob", "trade", 0, 0, List.of(), null, List.of(), null, null,
                "p1", "p2"));
        assertTrue(guard.recordPurchase(alice, "Alice", null, "Bob", "auction", 10, List.of(), null, "p1", "p2"));
        assertTrue(guard.recordSaleIncome(alice, "Alice", "auction", "sale", 10, null, "Bob", "x", List.of(), "p1", "p2"));
        assertEquals(List.of("record p1 null", "record", "items p1 p2", "trade p1 p2", "purchase p1 p2", "sale p1 p2"),
                Guard.LEDGER);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void reportsToEconGuardAndSaysWhatAnOlderOneLacks() {
        EconGuardReporter guard = new EconGuardReporter(other(Guard.class.getName()));
        installed = fakePlugin();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        assertTrue(guard.isPresent());
        assertTrue(guard.record(alice, "Alice", "bank", "deposit", 50, false, 950, null, null, null, null));
        assertTrue(guard.recordItems(alice, "Alice", bob, "Bob", "trade", List.of(), "3 diamonds", null));
        assertFalse(guard.recordTrade(alice, "Alice", bob, "Bob", "trade", 0, 0, List.of(), null, List.of(), null, null),
                "missing on this EconGuard: the caller falls back");
        assertFalse(guard.recordPurchase(alice, "Alice", bob, "Bob", "auction", 10, List.of(), null));
        assertEquals(List.of("Alice bank/deposit -50.0", "Alice -> Bob 3 diamonds"), Guard.LEDGER);

        Guard.blocked = bob;
        assertTrue(guard.allowTrade(alice));
        assertFalse(guard.allowTrade(bob));
        assertTrue(guard.isFlagged(bob));
        assertFalse(guard.isYoung(bob), "missing on this EconGuard: the permissive answer");
        assertTrue(guard.allowTrade(null));
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void fitCutsOnACharacterBoundary() {
        assertNull(EconGuardReporter.fit(null));
        assertEquals("short", EconGuardReporter.fit("short"));
        String exact = "x".repeat(255);
        assertEquals(exact, EconGuardReporter.fit(exact));
        String cut = EconGuardReporter.fit("x".repeat(300));
        assertEquals(255, cut.length());
        assertTrue(cut.endsWith("..."));
        // a surrogate pair straddling the cut
        String emoji = "x".repeat(251) + "\uD83D\uDC8E" + "y".repeat(20);
        String fitted = EconGuardReporter.fit(emoji);
        assertFalse(Character.isHighSurrogate(fitted.charAt(fitted.length() - 4)), fitted);
        assertTrue(fitted.length() <= 255);
    }

    @Test
    void aDisabledSkyblockNeverConfirmsASave() throws Exception {
        SkyblockSave save = new SkyblockSave(other(SkyblockApi.class.getName()));
        installed = fakePlugin();
        enabled = false;
        assertFalse(save.canConfirm());
        assertFalse(save.saveNowAsync(UUID.randomUUID()).get(), "the profile it restores later is older");
    }
}
