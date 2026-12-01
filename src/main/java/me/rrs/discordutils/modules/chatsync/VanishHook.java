package me.rrs.discordutils.modules.chatsync;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;

import java.util.Collections;

/**
 * Dynamically hooks SuperVanish / PremiumVanish (PlayerHideEvent & PlayerShowEvent)
 * without any compile-time dependency so toggling /vanish sends realistic fake leave/join
 * messages to Discord just like in-game.
 */
public final class VanishHook implements Listener {

    private final DiscordUtils plugin;
    private final ChatSyncModule module;

    public VanishHook(DiscordUtils plugin, ChatSyncModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    @SuppressWarnings("unchecked")
    public void register() {
        if (!Bukkit.getPluginManager().isPluginEnabled("SuperVanish")
                && !Bukkit.getPluginManager().isPluginEnabled("PremiumVanish")) {
            return;
        }
        try {
            Class<? extends Event> hideClass = (Class<? extends Event>) Class.forName("de.myzelyam.api.vanish.PlayerHideEvent");
            Class<? extends Event> showClass = (Class<? extends Event>) Class.forName("de.myzelyam.api.vanish.PlayerShowEvent");

            EventExecutor hideExec = (l, e) -> handleVanishToggle(e, true);
            EventExecutor showExec = (l, e) -> handleVanishToggle(e, false);

            Bukkit.getPluginManager().registerEvent(hideClass, this, EventPriority.MONITOR, hideExec, plugin, true);
            Bukkit.getPluginManager().registerEvent(showClass, this, EventPriority.MONITOR, showExec, plugin, true);
            plugin.getLogger().info("ChatSync hooked into SuperVanish/PremiumVanish fake join/leave events.");
        } catch (Throwable ignored) {
        }
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    private void handleVanishToggle(Event event, boolean hidden) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Minecraft-To-Discord.Enabled", true)
                || !config.getBoolean("Minecraft-To-Discord.Vanish-Fake-Join-Leave", true)) {
            return;
        }
        try {
            Object isSilent = null;
            try {
                isSilent = event.getClass().getMethod("isSilent").invoke(event);
            } catch (NoSuchMethodException ignored) {
            }
            if (Boolean.TRUE.equals(isSilent)) {
                return;
            }
            Object pObj = event.getClass().getMethod("getPlayer").invoke(event);
            if (!(pObj instanceof Player player)) {
                return;
            }
            String key = hidden ? "Minecraft-To-Discord.Leave-Message" : "Minecraft-To-Discord.Join-Message";
            String fallback = hidden ? "**{user}** left the server" : "**{user}** joined the server";
            String msg = config.getString(key, fallback);
            if (msg == null || msg.isBlank()) {
                return;
            }
            String channelId = config.getString("Channel-ID", "");
            if (channelId == null || channelId.isBlank()) {
                return;
            }
            JDA jda = plugin.getBotManager().getJda();
            if (jda == null) {
                return;
            }
            GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, channelId.trim());
            if (channel != null) {
                channel.sendMessage(msg.replace("{user}", player.getName()))
                        .setAllowedMentions(Collections.emptyList())
                        .queue();
            }
        } catch (Throwable ignored) {
        }
    }
}
