package me.rrs.discordutils.modules.integrations;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;

import java.awt.Color;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Zero-dependency throttled Anti-Cheat alert hook for GrimAC and Vulcan.
 */
public final class AntiCheatHook implements Listener {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;
    private final Map<String, Long> cooldowns = new ConcurrentHashMap<>();

    public AntiCheatHook(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    public void register() {
        hookGrimAC();
        hookVulcan();
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
        cooldowns.clear();
    }

    @SuppressWarnings("unchecked")
    private void hookGrimAC() {
        if (!Bukkit.getPluginManager().isPluginEnabled("GrimAC")) {
            return;
        }
        try {
            Class<? extends Event> flagClass = (Class<? extends Event>) Class.forName("ac.grim.grimac.api.events.FlagEvent");
            EventExecutor exec = (l, e) -> {
                try {
                    Object grimUser = e.getClass().getMethod("getPlayer").invoke(e);
                    UUID uuid = (UUID) grimUser.getClass().getMethod("getUniqueId").invoke(grimUser);
                    String name = String.valueOf(grimUser.getClass().getMethod("getName").invoke(grimUser));
                    Object check = e.getClass().getMethod("getCheck").invoke(e);
                    String checkName = String.valueOf(check.getClass().getMethod("getCheckName").invoke(check));
                    double vl = ((Number) e.getClass().getMethod("getViolations").invoke(e)).doubleValue();
                    Player online = uuid != null ? Bukkit.getPlayer(uuid) : null;
                    handleFlag("GrimAC", name, uuid, checkName, (int) Math.round(vl), online != null ? online.getPing() : -1);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(flagClass, this, EventPriority.MONITOR, exec, plugin, true);
            plugin.getLogger().info("Integrations hooked into GrimAC for Anti-Cheat alerts.");
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private void hookVulcan() {
        if (!Bukkit.getPluginManager().isPluginEnabled("Vulcan")) {
            return;
        }
        try {
            Class<? extends Event> flagClass = (Class<? extends Event>) Class.forName("me.frep.vulcan.api.event.VulcanFlagEvent");
            EventExecutor exec = (l, e) -> {
                try {
                    Player player = (Player) e.getClass().getMethod("getPlayer").invoke(e);
                    Object check = e.getClass().getMethod("getCheck").invoke(e);
                    String checkName = String.valueOf(check.getClass().getMethod("getName").invoke(check))
                            + " (" + check.getClass().getMethod("getType").invoke(check) + ")";
                    int vl = ((Number) check.getClass().getMethod("getVl").invoke(check)).intValue();
                    handleFlag("Vulcan", player.getName(), player.getUniqueId(), checkName, vl, player.getPing());
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(flagClass, this, EventPriority.MONITOR, exec, plugin, true);
            plugin.getLogger().info("Integrations hooked into Vulcan for Anti-Cheat alerts.");
        } catch (Throwable ignored) {
        }
    }

    private void handleFlag(String engine, String playerName, UUID uuid, String checkName, int vl, int ping) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Anti-Cheat.Enabled", false)) {
            return;
        }
        int minVl = Math.max(1, config.getInt("Anti-Cheat.Min-VL", 5));
        if (vl < minVl) {
            return;
        }
        String channelId = config.getString("Anti-Cheat.Channel-ID", "");
        if (channelId == null || channelId.isBlank()) {
            return;
        }

        long cooldownMs = Math.max(1L, config.getLong("Anti-Cheat.Cooldown-Seconds", 10L)) * 1000L;
        String key = (uuid != null ? uuid.toString() : playerName) + ":" + checkName;
        long now = System.currentTimeMillis();
        Long last = cooldowns.get(key);
        if (last != null && (now - last) < cooldownMs) {
            return;
        }
        cooldowns.put(key, now);

        JDA jda = plugin.getBotManager().getJda();
        if (jda == null) {
            return;
        }
        GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, channelId.trim());
        if (channel == null) {
            return;
        }

        double tps = Math.min(20.0, Bukkit.getTPS()[0]);
        String encoded = URLEncoder.encode(playerName, StandardCharsets.UTF_8);
        String authorTitle = config.getString("Anti-Cheat.Embed.Title", "🚨 {engine} Alert")
                .replace("{engine}", engine)
                .replace("{player}", playerName)
                .replace("{check}", checkName);
        String avatar = config.getString("Anti-Cheat.Embed.Avatar-URL", "https://minotar.net/helm/{PLAYER}/100.png")
                .replace("{PLAYER}", encoded);
        Color color = me.rrs.discordutils.util.ColorUtil.parseColor(config.getString("Anti-Cheat.Embed.Color", "#EF4444"), new Color(0xEF4444));

        EmbedBuilder embed = new EmbedBuilder()
                .setAuthor(authorTitle, null, avatar.isBlank() ? null : avatar)
                .addField(config.getString("Anti-Cheat.Embed.Player-Label", "Player"), "`" + playerName + "`", true)
                .addField(config.getString("Anti-Cheat.Embed.Check-Label", "Check"), "`" + checkName + "`", true)
                .addField(config.getString("Anti-Cheat.Embed.VL-Label", "VL"), "`" + vl + "`", true)
                .addField(config.getString("Anti-Cheat.Embed.Ping-Label", "Ping"), ping >= 0 ? "`" + ping + "ms`" : "`N/A`", true)
                .addField(config.getString("Anti-Cheat.Embed.TPS-Label", "Server TPS"), String.format(Locale.US, "`%.1f`", tps), true)
                .setColor(color)
                .setTimestamp(Instant.now());

        channel.sendMessageEmbeds(embed.build()).queue(null,
                e -> plugin.getLogger().fine("Anti-Cheat alert failed: " + e.getMessage()));
    }
}
