package com.mystipixel.royalcommon.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mystipixel.royalcommon.hooks.fake.skyblock.CoopForfeitClaimEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.CoopForfeitExpireEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.CoopMemberJoinEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.CoopMemberRemoveEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.CoopPayoutEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.ProfileCreateEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.ProfileDeleteEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.ProfilePreSwitchEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.ProfileSwitchEvent;
import com.mystipixel.royalcommon.hooks.fake.skyblock.RoyalSkyblockApi;
import com.mystipixel.royalcommon.profile.Skyblock;
import com.mystipixel.royalcommon.profile.SkyblockProfile;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// RoyalSkyblock is a proxy plugin whose API classes are those in hooks.fake.skyblock.
class RoyalSkyblockHookTest {

    private final Logger logger = Logger.getAnonymousLogger();
    private final Map<Class<?>, EventExecutor> registered = new HashMap<>();
    private final List<String> heard = new ArrayList<>();
    private final UUID ann = UUID.randomUUID();
    private final UUID one = UUID.randomUUID();
    private final UUID two = UUID.randomUUID();
    private Plugin skyblock;
    private boolean enabled = true;
    private String denyWith;

    private final Skyblock.Events events = new Skyblock.Events() {
        @Override
        public void started() {
            heard.add("started");
        }

        @Override
        public void serverStarted() {
            heard.add("server started");
        }

        @Override
        public void stopped() {
            heard.add("stopped");
        }

        @Override
        public void beforeSwitch(Skyblock.BeforeSwitch event) {
            heard.add("before " + event.player() + event.from() + event.to() + event.forced());
            event.deny(denyWith);
        }

        @Override
        public void switched(UUID player, UUID from, UUID to) {
            heard.add("switched " + player + from + to);
        }

        @Override
        public void created(UUID profile, UUID owner, String gamemode) {
            heard.add("created " + profile + owner + gamemode);
        }

        @Override
        public void deleted(UUID profile, UUID owner, Set<UUID> formerMembers) {
            heard.add("deleted " + profile + owner + formerMembers);
        }

        @Override
        public void memberJoined(UUID profile, UUID member) {
            heard.add("joined " + profile + member);
        }

        @Override
        public void memberRemoved(UUID profile, UUID member, boolean forfeits) {
            heard.add("removed " + profile + member + forfeits);
        }

        @Override
        public void payout(UUID player, UUID from, UUID to) {
            heard.add("payout " + player + from + to);
        }

        @Override
        public void forfeitClaimed(UUID profile, UUID formerMember, UUID claimer) {
            heard.add("claimed " + profile + formerMember + claimer);
        }

        @Override
        public void forfeitExpired(UUID profile, UUID formerMember) {
            heard.add("expired " + profile + formerMember);
        }

        @Override
        public void quit(UUID player) {
            heard.add("quit " + player);
        }
    };

    @BeforeEach
    void setUp() {
        logger.setUseParentHandlers(false);
        RoyalSkyblockApi.ACTIVE.clear();
        RoyalSkyblockApi.profiles = List.of();
        RoyalSkyblockApi.fail = false;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(RoyalSkyblockHookTest.class.getClassLoader(), new Class<?>[]{type},
                (self, method, args) -> switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(self);
                    case "equals" -> self == args[0];
                    default -> handler.invoke(self, method, args);
                }));
    }

    private Plugin plugin() {
        PluginManager manager = proxy(PluginManager.class, (self, method, args) -> {
            if (method.getName().equals("registerEvent")) {
                registered.put((Class<?>) args[0], (EventExecutor) args[3]);
            }
            return null;
        });
        Server server = proxy(Server.class, (self, method, args) -> manager);
        return proxy(Plugin.class, (self, method, args) -> switch (method.getName()) {
            case "isEnabled" -> enabled;
            case "getServer" -> server;
            case "getLogger" -> logger;
            default -> null;
        });
    }

    private RoyalSkyblockHook hook(Class<?> api) {
        return new RoyalSkyblockHook(plugin(), new OtherPlugin("RoyalSkyblock", api.getName(), logger, name -> skyblock));
    }

    private void fire(Event event) throws Exception {
        registered.get(event.getClass()).execute(null, event);
    }

    private Player player(UUID id) {
        return proxy(Player.class, (self, method, args) -> id);
    }

    @Test
    void tellsTheFourStatesApart() {
        RoyalSkyblockHook hook = hook(RoyalSkyblockApi.class);
        assertEquals(Skyblock.State.ABSENT, hook.state());
        assertNull(hook.activeProfile(ann));
        assertFalse(hook.featureBlocked(ann, "trade"));
        assertThrows(CompletionException.class, () -> hook.profilesOf(ann).join());
        skyblock = plugin();
        assertEquals(Skyblock.State.RUNNING, hook.state());
        enabled = false;
        assertEquals(Skyblock.State.OFF, hook.state());
        enabled = true;
        assertEquals(Skyblock.State.TOO_OLD, hook(com.mystipixel.royalcommon.hooks.fake.SkyblockApi.class).state());
        assertNull(hook(com.mystipixel.royalcommon.hooks.fake.SkyblockApi.class).activeProfile(ann));
    }

    @Test
    void asksTheApi() {
        RoyalSkyblockHook hook = hook(RoyalSkyblockApi.class);
        skyblock = plugin();
        RoyalSkyblockApi.ACTIVE.put(ann, one);
        RoyalSkyblockApi.profiles = List.of(new RoyalSkyblockApi.ProfileInfo(one, "Apple", "ironman", ann, 5, true));
        assertEquals(one, hook.activeProfile(ann));
        assertEquals("ironman", hook.gamemode(ann));
        assertTrue(hook.featureBlocked(ann, "trade"));
        assertFalse(hook.featureBlocked(ann, "bazaar"));
        assertTrue(hook.setNote(ann, "k", "v"));
        assertEquals("k", hook.note(ann, "k"));
        assertEquals(List.of(new SkyblockProfile(one, "Apple", "ironman", ann, 5, true)), hook.profilesOf(ann).join());
        RoyalSkyblockApi.fail = true;
        assertNull(hook.activeProfile(ann), "a failing question is no answer, not a crash");
    }

    @Test
    void passesEveryEventOn() throws Exception {
        skyblock = plugin();
        hook(RoyalSkyblockApi.class).listen(events);
        denyWith = "busy";
        ProfilePreSwitchEvent before = new ProfilePreSwitchEvent(player(ann), one, two, false);
        fire(before);
        assertTrue(before.isCancelled());
        assertEquals("busy", before.denyMessage);
        fire(new ProfileSwitchEvent(player(ann), null, one));
        fire(new ProfileCreateEvent(one, ann, "solo"));
        fire(new ProfileDeleteEvent(one, ann, Set.of(two)));
        fire(new CoopMemberJoinEvent(one, ann));
        fire(new CoopMemberRemoveEvent(one, ann, CoopMemberRemoveEvent.Settlement.FORFEIT));
        fire(new CoopPayoutEvent(player(ann), one, two));
        fire(new CoopForfeitClaimEvent(player(ann), one, two));
        fire(new CoopForfeitExpireEvent(one, two));
        assertEquals(List.of("before " + ann + one + two + false, "switched " + ann + null + one,
                "created " + one + ann + "solo", "deleted " + one + ann + Set.of(two), "joined " + one + ann,
                "removed " + one + ann + true, "payout " + ann + one + two, "claimed " + one + two + ann,
                "expired " + one + two), heard);
    }

    @Test
    void hooksTheEventsOnceSkyblockIsThere() {
        RoyalSkyblockHook hook = hook(RoyalSkyblockApi.class);
        hook.listen(events);
        assertTrue(registered.isEmpty());
        skyblock = proxy(Plugin.class, (self, method, args) -> switch (method.getName()) {
            case "isEnabled" -> true;
            case "getName" -> "RoyalSkyblock";
            default -> null;
        });
        hook.enabled(skyblock);
        assertEquals(9, registered.size());
        assertEquals(List.of("started"), heard);
    }
}
