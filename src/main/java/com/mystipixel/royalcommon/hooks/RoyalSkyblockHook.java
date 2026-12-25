package com.mystipixel.royalcommon.hooks;

import com.mystipixel.royalcommon.profile.Skyblock;
import com.mystipixel.royalcommon.profile.SkyblockProfile;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.Plugin;

/**
 * The server's RoyalSkyblock, reached by reflection through {@code RoyalSkyblockApi} and its events by name, so a
 * plugin needs neither a build dependency nor RoyalSkyblock itself. Plugins use it through
 * {@code profile.ProfileScope}.
 *
 * <p>Put RoyalSkyblock in the plugin's {@code softdepend}. Without that it still works, but nothing is open until
 * RoyalSkyblock has started.
 */
public final class RoyalSkyblockHook implements Skyblock, Listener {

    private static final Class<?>[] PLAYER = {UUID.class};

    /** RoyalSkyblock's methods, looked up once for each time it is loaded. */
    private record Api(Class<?> type, Method active, Method gamemode, Method blocked, Method profiles, Method setNote,
                       Method note) {
    }

    /** The getters of one event class, looked up as they are needed. */
    record Getters(Event event, Map<String, Method> cache) {

        Object get(String name) throws ReflectiveOperationException {
            Method method = cache.get(name);
            if (method == null) {
                method = event.getClass().getMethod(name);
                cache.put(name, method);
            }
            return method.invoke(event);
        }

        // the events name a player as a Player or as an id
        UUID id(String name) throws ReflectiveOperationException {
            Object value = get(name);
            return value instanceof Player player ? player.getUniqueId() : (UUID) value;
        }
    }

    @FunctionalInterface
    interface Handler {
        void handle(Getters event) throws ReflectiveOperationException;
    }

    private final Plugin plugin;
    private final OtherPlugin skyblock;
    private volatile Api api;
    private volatile Class<?> tooOld;
    private Events events;
    // the RoyalSkyblock API class whose events are hooked
    private Class<?> hooked;

    public RoyalSkyblockHook(Plugin plugin) {
        this(plugin, new OtherPlugin(SkyblockSave.PLUGIN, SkyblockSave.API_CLASS, plugin.getLogger()));
    }

    RoyalSkyblockHook(Plugin plugin, OtherPlugin skyblock) {
        this.plugin = plugin;
        this.skyblock = skyblock;
    }

    // --- questions ---

    @Override
    public State state() {
        if (skyblock.plugin() == null) {
            return skyblock.isInstalled() ? State.OFF : State.ABSENT;
        }
        return api() == null ? State.TOO_OLD : State.RUNNING;
    }

    private Api api() {
        Class<?> type = skyblock.type();
        if (type == null || type == tooOld) {
            return null;
        }
        Api known = api;
        if (known != null && known.type() == type) {
            return known;
        }
        try {
            known = new Api(type, find(type, UUID.class, "activeProfileId", PLAYER),
                    find(type, String.class, "profileGamemode", PLAYER),
                    find(type, boolean.class, "featureBlocked", UUID.class, String.class),
                    find(type, CompletableFuture.class, "profilesOf", PLAYER),
                    find(type, boolean.class, "setProfileNote", UUID.class, String.class, String.class),
                    find(type, String.class, "profileNote", UUID.class, String.class));
        } catch (NoSuchMethodException | LinkageError older) {
            tooOld = type;
            return null;
        }
        api = known;
        return known;
    }

    private static Method find(Class<?> type, Class<?> returns, String name, Class<?>... parameters)
            throws NoSuchMethodException {
        Method method = type.getMethod(name, parameters);
        if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != returns) {
            throw new NoSuchMethodException(name);
        }
        return method;
    }

    private Object call(Method method, Object whenFailed, Object... args) {
        try {
            return method.invoke(null, args);
        } catch (InvocationTargetException e) {
            skyblock.warnOnce("RoyalSkyblockApi." + method.getName() + " failed", e.getCause());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            skyblock.warnOnce("Could not call RoyalSkyblockApi." + method.getName(), e);
        }
        return whenFailed;
    }

    @Override
    public UUID activeProfile(UUID player) {
        Api now = api();
        return now == null ? null : (UUID) call(now.active(), null, player);
    }

    @Override
    public String gamemode(UUID player) {
        Api now = api();
        return now == null ? null : (String) call(now.gamemode(), null, player);
    }

    @Override
    public boolean featureBlocked(UUID player, String feature) {
        Api now = api();
        return now != null && (Boolean) call(now.blocked(), true, player, feature);
    }

    @Override
    public boolean setNote(UUID player, String key, String value) {
        Api now = api();
        return now != null && (Boolean) call(now.setNote(), false, player, key, value);
    }

    @Override
    public String note(UUID player, String key) {
        Api now = api();
        return now == null ? null : (String) call(now.note(), null, player, key);
    }

    @Override
    public CompletableFuture<List<SkyblockProfile>> profilesOf(UUID player) {
        Api now = api();
        if (now == null || !(call(now.profiles(), null, player) instanceof CompletableFuture<?> answer)) {
            return CompletableFuture.failedFuture(new IllegalStateException("RoyalSkyblock can't be asked for profiles"));
        }
        return answer.thenApply(list -> {
            List<SkyblockProfile> profiles = new ArrayList<>();
            try {
                for (Object info : (List<?>) list) {
                    profiles.add(profile(info));
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("RoyalSkyblock's ProfileInfo is not as expected", e);
            }
            return profiles;
        });
    }

    private static SkyblockProfile profile(Object info) throws ReflectiveOperationException {
        Class<?> type = info.getClass();
        return new SkyblockProfile((UUID) type.getMethod("id").invoke(info), (String) type.getMethod("name").invoke(info),
                (String) type.getMethod("gamemode").invoke(info), (UUID) type.getMethod("owner").invoke(info),
                (Long) type.getMethod("createdAt").invoke(info), (Boolean) type.getMethod("active").invoke(info));
    }

    @Override
    public Collection<UUID> online() {
        List<UUID> players = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            players.add(player.getUniqueId());
        }
        return players;
    }

    // --- events ---

    @Override
    public void listen(Events listener) {
        this.events = listener;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        hookEvents();
    }

    @Override
    public void stopListening() {
        HandlerList.unregisterAll(this);
        hooked = null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEnable(PluginEnableEvent event) {
        enabled(event.getPlugin());
    }

    void enabled(Plugin other) {
        if (other.getName().equals(SkyblockSave.PLUGIN)) {
            hookEvents();
            events.started();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin().getName().equals(SkyblockSave.PLUGIN) && !Bukkit.isStopping()) {
            events.stopped();
        }
    }

    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        events.serverStarted();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        events.quit(event.getPlayer().getUniqueId());
    }

    private void hookEvents() {
        Class<?> type = skyblock.type();
        if (type == null || type == hooked) {
            return;
        }
        hooked = type;
        // before a switch: other plugins may have refused already
        on(type, "ProfilePreSwitchEvent", EventPriority.HIGH, true, event -> events.beforeSwitch(beforeSwitch(event)));
        on(type, "ProfileSwitchEvent", event -> events.switched(event.id("getPlayer"), event.id("getFrom"),
                event.id("getTo")));
        on(type, "ProfileCreateEvent", event -> events.created(event.id("getProfileId"), event.id("getOwner"),
                (String) event.get("getGamemode")));
        on(type, "ProfileDeleteEvent", event -> events.deleted(event.id("getProfileId"), event.id("getOwner"),
                ids(event.get("getFormerMembers"))));
        on(type, "CoopMemberJoinEvent", event -> events.memberJoined(event.id("getProfileId"), event.id("getMember")));
        on(type, "CoopMemberRemoveEvent", event -> events.memberRemoved(event.id("getProfileId"), event.id("getMember"),
                "FORFEIT".equals(((Enum<?>) event.get("getSettlement")).name())));
        on(type, "CoopPayoutEvent", event -> events.payout(event.id("getPlayer"), event.id("getFromProfile"),
                event.id("getToProfile")));
        on(type, "CoopForfeitClaimEvent", event -> events.forfeitClaimed(event.id("getProfileId"),
                event.id("getFormerMember"), event.id("getPlayer")));
        on(type, "CoopForfeitExpireEvent", event -> events.forfeitExpired(event.id("getProfileId"),
                event.id("getFormerMember")));
    }

    private static Set<UUID> ids(Object set) {
        Set<UUID> ids = new HashSet<>();
        for (Object id : (Collection<?>) set) {
            ids.add((UUID) id);
        }
        return ids;
    }

    private void on(Class<?> apiType, String name, Handler handler) {
        on(apiType, name, EventPriority.NORMAL, false, handler);
    }

    private void on(Class<?> apiType, String name, EventPriority priority, boolean ignoreCancelled, Handler handler) {
        Class<? extends Event> type;
        try {
            type = Class.forName(apiType.getPackageName() + "." + name, true, apiType.getClassLoader())
                    .asSubclass(Event.class);
        } catch (ClassNotFoundException | ClassCastException | LinkageError older) {
            return;   // too old for this one, and then state() says so
        }
        Map<String, Method> cache = new HashMap<>();
        plugin.getServer().getPluginManager().registerEvent(type, this, priority, (listener, event) -> {
            if (type.isInstance(event)) {
                deliver(name, new Getters(event, cache), handler);
            }
        }, plugin, ignoreCancelled);
    }

    private void deliver(String name, Getters event, Handler handler) {
        try {
            handler.handle(event);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not follow RoyalSkyblock's " + name, e);
        }
    }

    private static BeforeSwitch beforeSwitch(Getters event) throws ReflectiveOperationException {
        UUID player = event.id("getPlayer");
        UUID from = event.id("getFrom");
        UUID to = event.id("getTo");
        boolean forced = (Boolean) event.get("isForced");
        Event source = event.event();
        return new BeforeSwitch() {
            @Override
            public UUID player() {
                return player;
            }

            @Override
            public UUID from() {
                return from;
            }

            @Override
            public UUID to() {
                return to;
            }

            @Override
            public boolean forced() {
                return forced;
            }

            @Override
            public void deny(String message) {
                try {
                    source.getClass().getMethod("setCancelled", boolean.class).invoke(source, true);
                    source.getClass().getMethod("setDenyMessage", String.class).invoke(source, message);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("could not refuse a profile switch", e);
                }
            }
        };
    }
}
