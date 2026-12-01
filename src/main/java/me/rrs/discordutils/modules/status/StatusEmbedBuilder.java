package me.rrs.discordutils.modules.status;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.buttons.ButtonStyle;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.awt.Color;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Builds Online/Offline Server Status embeds, Online Players embeds, and action buttons.
 */
public final class StatusEmbedBuilder {

    public static final String BTN_PLAYERS = "status_players";
    public static final String BTN_GRAPH = "status_graph";
    public static final String BTN_HEALTH = "status_health";
    public static final String BTN_REFRESH = "status_refresh";

    private final Instant startedAt = Instant.now();

    public MessageEmbed buildOnlineEmbed(YamlDocument config) {
        int online = Bukkit.getOnlinePlayers().size();
        int max = Bukkit.getMaxPlayers();
        String tps = formatTps();
        String mspt = formatMspt();
        String uptime = formatUptime();
        String version = Bukkit.getMinecraftVersion();
        String serverIp = config.getString("Server.Address", "play.example.com");
        String serverName = config.getString("Server.Name", "Minecraft Server");

        EmbedBuilder embed = new EmbedBuilder()
                .setTitle(applyPlaceholders(config.getString("Embed.Online.Title", "🟢 {server} — Online"),
                        serverName, serverIp, online, max, tps, mspt, uptime, version))
                .setColor(ColorUtil.parseColor(config.getString("Embed.Online.Color", "#22C55E"), new Color(0x22C55E)))
                .setTimestamp(Instant.now());

        String desc = applyPlaceholders(config.getString("Embed.Online.Description",
                        "Connect at **`{ip}`**"),
                serverName, serverIp, online, max, tps, mspt, uptime, version);
        if (!desc.isBlank()) {
            embed.setDescription(desc);
        }

        String thumb = config.getString("Embed.Thumbnail", "");
        if (thumb != null && !thumb.isBlank()) {
            embed.setThumbnail(thumb);
        }

        embed.addField("👥 Players", "```" + online + " / " + max + "```", true);
        if (config.getBoolean("Embed.Fields.Show-TPS", true)) {
            embed.addField("⚡ TPS", "```" + tps + "```", true);
        }
        if (config.getBoolean("Embed.Fields.Show-MSPT", true)) {
            embed.addField("⏱️ MSPT", "```" + mspt + " ms```", true);
        }
        if (config.getBoolean("Embed.Fields.Show-Uptime", true)) {
            embed.addField("🕒 Uptime", "```" + uptime + "```", true);
        }
        if (config.getBoolean("Embed.Fields.Show-Version", true)) {
            embed.addField("🧩 Version", "```" + version + "```", true);
        }
        if (config.getBoolean("Embed.Fields.Show-Address", true)) {
            embed.addField("🌐 Server IP", "```" + serverIp + "```", true);
        }

        String footer = applyPlaceholders(config.getString("Embed.Footer", "Live Status • Auto-updates"),
                serverName, serverIp, online, max, tps, mspt, uptime, version);
        embed.setFooter(footer, null);
        return embed.build();
    }

    public MessageEmbed buildOfflineEmbed(YamlDocument config) {
        String serverName = config.getString("Server.Name", "Minecraft Server");
        String serverIp = config.getString("Server.Address", "play.example.com");

        EmbedBuilder embed = new EmbedBuilder()
                .setTitle(config.getString("Embed.Offline.Title", "🔴 {server} — Offline")
                        .replace("{server}", serverName)
                        .replace("{ip}", serverIp))
                .setDescription(config.getString("Embed.Offline.Description",
                                "The server is currently offline or restarting. Check back soon!")
                        .replace("{server}", serverName)
                        .replace("{ip}", serverIp))
                .setColor(ColorUtil.parseColor(config.getString("Embed.Offline.Color", "#EF4444"), new Color(0xEF4444)))
                .setTimestamp(Instant.now());

        String thumb = config.getString("Embed.Thumbnail", "");
        if (thumb != null && !thumb.isBlank()) {
            embed.setThumbnail(thumb);
        }
        return embed.build();
    }

    public MessageEmbed buildOnlinePlayersEmbed(YamlDocument config) {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);

        EmbedBuilder embed = new EmbedBuilder()
                .setTitle("👥 Online Players (" + names.size() + " / " + Bukkit.getMaxPlayers() + ")")
                .setColor(ColorUtil.parseColor(config.getString("Embed.Online.Color", "#22C55E"), new Color(0x22C55E)))
                .setTimestamp(Instant.now());

        if (names.isEmpty()) {
            embed.setDescription("No players are currently online.");
        } else {
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (String name : names) {
                String token = "`" + name + "` ";
                if (sb.length() + token.length() > 3800) {
                    int remaining = names.size() - shown;
                    sb.append("\n*...and ").append(remaining).append(" more*");
                    break;
                }
                sb.append(token);
                shown++;
            }
            embed.setDescription(sb.toString().trim());
        }
        return embed.build();
    }

    public ActionRow buildOnlineButtons() {
        Button playersBtn = Button.of(ButtonStyle.PRIMARY, BTN_PLAYERS, "Online Players", Emoji.fromFormatted("👥"));
        Button graphBtn = Button.of(ButtonStyle.SECONDARY, BTN_GRAPH, "24h Graph", Emoji.fromFormatted("📈"));
        Button healthBtn = Button.of(ButtonStyle.SECONDARY, BTN_HEALTH, "Server Health", Emoji.fromFormatted("🔧"));
        Button refreshBtn = Button.of(ButtonStyle.SECONDARY, BTN_REFRESH, "Refresh", Emoji.fromFormatted("🔄"));
        return ActionRow.of(playersBtn, graphBtn, healthBtn, refreshBtn);
    }

    public MessageEmbed buildServerHealthEmbed() {
        Runtime rt = Runtime.getRuntime();
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        long totalMb = rt.totalMemory() / (1024L * 1024L);
        long freeMb = rt.freeMemory() / (1024L * 1024L);
        long usedMb = totalMb - freeMb;
        int pct = maxMb > 0 ? (int) Math.min(100, Math.round((usedMb * 100.0) / maxMb)) : 0;

        int totalChunks = 0;
        int totalEntities = 0;
        StringBuilder worldBreakdown = new StringBuilder();
        for (org.bukkit.World world : Bukkit.getWorlds()) {
            int chunks = world.getLoadedChunks().length;
            int entities = world.getEntityCount();
            int players = world.getPlayers().size();
            totalChunks += chunks;
            totalEntities += entities;
            worldBreakdown.append("• **").append(world.getName()).append("**: ")
                    .append(players).append(" players | ")
                    .append(chunks).append(" chunks | ")
                    .append(entities).append(" entities\n");
        }

        return new EmbedBuilder()
                .setTitle("🔧 Server Health Diagnostics")
                .setColor(new Color(0x38BDF8))
                .addField("💾 JVM Memory", "```" + usedMb + " / " + maxMb + " MB (" + pct + "%)```", true)
                .addField("⚡ TPS / MSPT", "```" + formatTps() + " TPS • " + formatMspt() + " ms```", true)
                .addField("🕒 Uptime", "```" + formatUptime() + "```", true)
                .addField("🗺️ Loaded Chunks", "```" + totalChunks + "```", true)
                .addField("🐾 Active Entities", "```" + totalEntities + "```", true)
                .addField("🧵 CPU Cores", "```" + rt.availableProcessors() + "```", true)
                .addField("🌍 Worlds", worldBreakdown.isEmpty() ? "None" : worldBreakdown.toString().trim(), false)
                .setTimestamp(Instant.now())
                .build();
    }

    public double rawTps() {
        try {
            double[] tps = Bukkit.getTPS();
            if (tps != null && tps.length > 0) {
                return Math.min(20.0, Math.max(0.0, tps[0]));
            }
        } catch (UnsupportedOperationException ignored) {
        }
        return 20.0;
    }

    public double rawMspt() {
        try {
            double mspt = Bukkit.getAverageTickTime();
            return Double.isFinite(mspt) && mspt >= 0.0 ? mspt : 0.0;
        } catch (UnsupportedOperationException ignored) {
            return 0.0;
        }
    }

    public String applyActivityPlaceholders(String template, YamlDocument config) {
        return applyPlaceholders(
                template,
                config.getString("Server.Name", "Minecraft Server"),
                config.getString("Server.Address", "play.example.com"),
                Bukkit.getOnlinePlayers().size(),
                Bukkit.getMaxPlayers(),
                formatTps(),
                formatMspt(),
                formatUptime(),
                Bukkit.getMinecraftVersion()
        );
    }

    private String applyPlaceholders(String text, String serverName, String ip, int online, int max,
                                     String tps, String mspt, String uptime, String version) {
        if (text == null) {
            return "";
        }
        return text
                .replace("{server}", serverName)
                .replace("{ip}", ip)
                .replace("{online}", String.valueOf(online))
                .replace("{max}", String.valueOf(max))
                .replace("{tps}", tps)
                .replace("{mspt}", mspt)
                .replace("{uptime}", uptime)
                .replace("{version}", version);
    }

    public String formatTps() {
        try {
            double[] tps = Bukkit.getTPS();
            if (tps != null && tps.length > 0) {
                double val = Math.min(20.0, Math.max(0.0, tps[0]));
                return String.format(Locale.ROOT, "%.1f", val);
            }
        } catch (UnsupportedOperationException ignored) {
            // Folia does not expose a single global TPS value
        }
        return "20.0";
    }

    public String formatMspt() {
        try {
            double mspt = Bukkit.getAverageTickTime();
            if (Double.isFinite(mspt) && mspt >= 0.0) {
                return String.format(Locale.ROOT, "%.1f", mspt);
            }
        } catch (UnsupportedOperationException ignored) {
        }
        return "N/A";
    }

    public String formatUptime() {
        Duration d = Duration.between(startedAt, Instant.now());
        long days = d.toDays();
        long hours = d.toHoursPart();
        long minutes = d.toMinutesPart();
        if (days > 0) {
            return days + "d " + hours + "h " + minutes + "m";
        }
        if (hours > 0) {
            return hours + "h " + minutes + "m";
        }
        return Math.max(1, minutes) + "m";
    }
}
