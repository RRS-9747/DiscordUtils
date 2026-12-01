package me.rrs.discordutils.modules.rolesync;

import me.rrs.discordutils.DiscordUtils;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Subscribes to LuckPerms' UserDataRecalculateEvent via reflection (zero hard dependency)
 * so Discord roles & nicknames sync instantaneously the moment a player's rank changes.
 */
public final class LuckPermsLiveHook {

    private static final long DEBOUNCE_MS = 2_000L;

    private final DiscordUtils plugin;
    private final RoleSyncService syncService;
    private final Map<UUID, Long> lastSync = new ConcurrentHashMap<>();
    private AutoCloseable subscription;

    public LuckPermsLiveHook(DiscordUtils plugin, RoleSyncService syncService) {
        this.plugin = plugin;
        this.syncService = syncService;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public boolean register() {
        if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            return false;
        }
        try {
            Class<?> providerClass = Class.forName("net.luckperms.api.LuckPermsProvider");
            Object api = providerClass.getMethod("get").invoke(null);
            Object eventBus = api.getClass().getMethod("getEventBus").invoke(api);
            Class<?> eventClass = Class.forName("net.luckperms.api.event.user.UserDataRecalculateEvent");

            Consumer<Object> handler = this::onUserDataRecalculate;
            Method subscribe = eventBus.getClass().getMethod("subscribe", Object.class, Class.class, Consumer.class);
            Object sub = subscribe.invoke(eventBus, plugin, eventClass, handler);
            if (sub instanceof AutoCloseable closeable) {
                this.subscription = closeable;
            }
            plugin.getLogger().info("RoleSync hooked into LuckPerms live events for instant rank sync.");
            return true;
        } catch (Throwable t) {
            plugin.getLogger().fine("LuckPerms live event hook unavailable: " + t.getMessage());
            return false;
        }
    }

    public void unregister() {
        if (subscription != null) {
            try {
                subscription.close();
            } catch (Exception ignored) {
            }
            subscription = null;
        }
        lastSync.clear();
    }

    private void onUserDataRecalculate(Object event) {
        try {
            Object user = event.getClass().getMethod("getUser").invoke(event);
            if (user == null) {
                return;
            }
            UUID uuid = (UUID) user.getClass().getMethod("getUniqueId").invoke(user);
            if (uuid == null) {
                return;
            }
            long now = System.currentTimeMillis();
            Long prev = lastSync.get(uuid);
            if (prev != null && (now - prev) < DEBOUNCE_MS) {
                return;
            }
            lastSync.put(uuid, now);
            OfflinePlayer player = Bukkit.getOfflinePlayer(uuid);
            plugin.getTaskScheduler().runAsync(() -> syncService.syncPlayer(player, null));
        } catch (Throwable ignored) {
        }
    }
}
