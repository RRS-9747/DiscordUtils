package me.rrs.discordutils.util;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.modules.chatsync.ChatSyncModule;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.UUID;

/**
 * Zero-dependency EssentialsX / CMI AFK awareness:
 * - Static isAfk(OfflinePlayer) for Profile status pills
 * - Optional ChatSync AFK enter/leave announcements via dynamic Bukkit events
 */
public final class AfkHook implements Listener {

    private final DiscordUtils plugin;
    private final ChatSyncModule chatModule;

    public AfkHook(DiscordUtils plugin, ChatSyncModule chatModule) {
        this.plugin = plugin;
        this.chatModule = chatModule;
    }

    public static boolean isAfk(OfflinePlayer player) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        UUID uuid = player.getUniqueId();

        // 1. EssentialsX
        Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
        if (ess != null && ess.isEnabled()) {
            try {
                Object user = ess.getClass().getMethod("getUser", UUID.class).invoke(ess, uuid);
                if (user != null) {
                    Object afk = user.getClass().getMethod("isAfk").invoke(user);
                    if (Boolean.TRUE.equals(afk)) return true;
                }
            } catch (Throwable ignored) {
            }
        }

        // 2. CMI
        Plugin cmi = Bukkit.getPluginManager().getPlugin("CMI");
        if (cmi != null && cmi.isEnabled()) {
            try {
                Object pm = cmi.getClass().getMethod("getPlayerManager").invoke(cmi);
                Object user = pm.getClass().getMethod("getUser", UUID.class).invoke(pm, uuid);
                if (user != null) {
                    Object afk = user.getClass().getMethod("isAfk").invoke(user);
                    if (Boolean.TRUE.equals(afk)) return true;
                }
            } catch (Throwable ignored) {
            }
        }

        return false;
    }

    @SuppressWarnings("unchecked")
    public void register() {
        // EssentialsX AfkStatusChangeEvent
        if (Bukkit.getPluginManager().isPluginEnabled("Essentials")) {
            try {
                Class<? extends Event> essClass = (Class<? extends Event>) Class.forName("net.ess3.api.events.AfkStatusChangeEvent");
                EventExecutor exec = (l, e) -> {
                    try {
                        Object affected = e.getClass().getMethod("getAffected").invoke(e);
                        boolean goingAfk = Boolean.TRUE.equals(e.getClass().getMethod("getValue").invoke(e));
                        Object base = affected.getClass().getMethod("getBase").invoke(affected);
                        if (base instanceof Player p) {
                            postAfkMessage(p.getName(), goingAfk);
                        }
                    } catch (Throwable ignored) {
                    }
                };
                Bukkit.getPluginManager().registerEvent(essClass, this, EventPriority.MONITOR, exec, plugin, true);
            } catch (Throwable ignored) {
            }
        }

        // CMI CMIAfkEnterEvent / CMIAfkLeaveEvent
        if (Bukkit.getPluginManager().isPluginEnabled("CMI")) {
            try {
                Class<? extends Event> enterClass = (Class<? extends Event>) Class.forName("com.Zrips.CMI.events.CMIAfkEnterEvent");
                Class<? extends Event> leaveClass = (Class<? extends Event>) Class.forName("com.Zrips.CMI.events.CMIAfkLeaveEvent");
                Bukkit.getPluginManager().registerEvent(enterClass, this, EventPriority.MONITOR, (l, e) -> handleCmiAfk(e, true), plugin, true);
                Bukkit.getPluginManager().registerEvent(leaveClass, this, EventPriority.MONITOR, (l, e) -> handleCmiAfk(e, false), plugin, true);
            } catch (Throwable ignored) {
            }
        }
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    private void handleCmiAfk(Event e, boolean entering) {
        try {
            Object p = e.getClass().getMethod("getPlayer").invoke(e);
            if (p instanceof Player player) {
                postAfkMessage(player.getName(), entering);
            }
        } catch (Throwable ignored) {
        }
    }

    private void postAfkMessage(String playerName, boolean goingAfk) {
        YamlDocument config = chatModule.getConfig();
        if (config == null || !config.getBoolean("Minecraft-To-Discord.Enabled", true)
                || !config.getBoolean("Minecraft-To-Discord.AFK-Messages.Enabled", false)) {
            return;
        }
        String key = goingAfk ? "Minecraft-To-Discord.AFK-Messages.Enter-Message" : "Minecraft-To-Discord.AFK-Messages.Leave-Message";
        String fallback = goingAfk ? "💤 **{user}** is now AFK" : "👋 **{user}** is no longer AFK";
        String msg = config.getString(key, fallback);
        if (msg == null || msg.isBlank()) return;

        String channelId = config.getString("Channel-ID", "");
        if (channelId == null || channelId.isBlank()) return;
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null) return;
        GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, channelId.trim());
        if (channel != null) {
            channel.sendMessage(msg.replace("{user}", playerName))
                    .setAllowedMentions(Collections.emptyList())
                    .queue();
        }
    }
}
