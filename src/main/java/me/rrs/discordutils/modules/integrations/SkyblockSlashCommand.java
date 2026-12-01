package me.rrs.discordutils.modules.integrations;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.discord.PlayerResolver;
import me.rrs.discordutils.util.ColorUtil;
import me.rrs.discordutils.util.FloodgateHook;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.awt.Color;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Zero-dependency Skyblock Island Viewer (/island [player]) supporting
 * SuperiorSkyblock2, BentoBox (BSkyBlock / OneBlock), and IridiumSkyblock.
 */
public final class SkyblockSlashCommand extends ListenerAdapter {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;

    public SkyblockSlashCommand(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    public static boolean isAnySkyblockPluginPresent() {
        return Bukkit.getPluginManager().isPluginEnabled("SuperiorSkyblock2")
                || Bukkit.getPluginManager().isPluginEnabled("BentoBox")
                || Bukkit.getPluginManager().isPluginEnabled("IridiumSkyblock");
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Skyblock.Enabled", true)) {
            return;
        }
        String cmd = config.getString("Skyblock.Command", "island");
        if (!event.getName().equalsIgnoreCase(cmd)) {
            return;
        }
        OfflinePlayer player = plugin.getPlayerResolver().resolvePlayer(event);
        if (player == null) {
            return;
        }

        event.deferReply().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            Map<String, String> fields = new LinkedHashMap<>();
            String engine;
            if (Bukkit.getPluginManager().isPluginEnabled("SuperiorSkyblock2")) {
                engine = "SuperiorSkyblock2";
                put(fields, "🏝️ Island Name", papi(player, "%superior_island_name%"));
                put(fields, "⭐ Level", papi(player, "%superior_island_level_format%"));
                put(fields, "💎 Worth", papi(player, "%superior_island_worth_format%"));
                put(fields, "🏦 Bank", papi(player, "%superior_island_bank_format%"));
                put(fields, "👥 Members", papi(player, "%superior_island_size%"));
                put(fields, "🏆 Top Rank", papi(player, "%superior_island_top_worth_rank%"));
            } else if (Bukkit.getPluginManager().isPluginEnabled("IridiumSkyblock")) {
                engine = "IridiumSkyblock";
                put(fields, "🏝️ Island Name", papi(player, "%iridiumskyblock_island_name%"));
                put(fields, "⭐ Level", papi(player, "%iridiumskyblock_island_level%"));
                put(fields, "💎 Value", papi(player, "%iridiumskyblock_island_value%"));
                put(fields, "🏦 Bank", papi(player, "%iridiumskyblock_island_bank_money%"));
                put(fields, "👥 Members", papi(player, "%iridiumskyblock_island_members_count%"));
                put(fields, "🏆 Top Rank", papi(player, "%iridiumskyblock_island_rank%"));
            } else {
                engine = "BentoBox";
                put(fields, "🏝️ Island Name", papi(player, "%bskyblock_island_name%"));
                put(fields, "⭐ Level", papi(player, "%Level_bskyblock_island_level%"));
                put(fields, "👥 Members", papi(player, "%bskyblock_island_members_count%"));
                put(fields, "🏆 Top Rank", papi(player, "%Level_bskyblock_rank%"));
            }

            String name = PlayerResolver.safeName(player);
            String skinName = URLEncoder.encode(FloodgateHook.resolveSkinName(player, name), StandardCharsets.UTF_8);
            Color color = ColorUtil.parseColor(config.getString("Skyblock.Color", "#38BDF8"), new Color(0x38BDF8));
            String title = config.getString("Skyblock.Title", "🏝️ {player}'s Skyblock Island")
                    .replace("{player}", name)
                    .replace("{engine}", engine);
            String thumb = config.getString("Skyblock.Thumbnail", "https://minotar.net/helm/{PLAYER}/100.png")
                    .replace("{PLAYER}", skinName);

            EmbedBuilder embed = new EmbedBuilder()
                    .setTitle(title)
                    .setColor(color)
                    .setTimestamp(Instant.now());
            if (thumb != null && !thumb.isBlank()) {
                embed.setThumbnail(thumb);
            }

            if (fields.isEmpty()) {
                embed.setDescription(config.getString("Skyblock.Empty-Message", "**{player}** does not belong to an island yet.")
                        .replace("{player}", name));
            } else {
                for (Map.Entry<String, String> e : fields.entrySet()) {
                    embed.addField(e.getKey(), "```" + e.getValue() + "```", true);
                }
            }
            hook.editOriginalEmbeds(embed.build()).queue();
        }));
    }

    private static String papi(OfflinePlayer player, String ph) {
        String val = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, ph)).trim();
        return (val.isEmpty() || val.matches("^%.*%$") || val.equalsIgnoreCase("none")) ? "" : val;
    }

    private static void put(Map<String, String> map, String label, String val) {
        if (val != null && !val.isBlank()) {
            map.put(label, val);
        }
    }
}
