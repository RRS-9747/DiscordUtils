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
 * Zero-dependency /skills slash command for AuraSkills and mcMMO.
 */
public final class SkillsSlashCommand extends ListenerAdapter {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;

    public SkillsSlashCommand(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    public static boolean isAnySkillsPluginPresent() {
        return Bukkit.getPluginManager().isPluginEnabled("AuraSkills")
                || Bukkit.getPluginManager().isPluginEnabled("mcMMO");
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Skills.Enabled", true)) {
            return;
        }
        String cmd = config.getString("Skills.Command", "skills");
        if (!event.getName().equalsIgnoreCase(cmd)) {
            return;
        }
        OfflinePlayer player = plugin.getPlayerResolver().resolvePlayer(event);
        if (player == null) {
            return;
        }

        event.deferReply().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            boolean aura = Bukkit.getPluginManager().isPluginEnabled("AuraSkills");
            String engine = aura ? "AuraSkills" : "mcMMO";
            Map<String, String> skills = new LinkedHashMap<>();

            if (aura) {
                putIfValid(skills, "⚡ Power Level", papi(player, "%auraskills_power%"));
                putIfValid(skills, "⛏️ Mining", papi(player, "%auraskills_mining%"));
                putIfValid(skills, "🌾 Farming", papi(player, "%auraskills_farming%"));
                putIfValid(skills, "🪓 Foraging", papi(player, "%auraskills_foraging%"));
                putIfValid(skills, "⚔️ Fighting", papi(player, "%auraskills_fighting%"));
                putIfValid(skills, "🏹 Archery", papi(player, "%auraskills_archery%"));
                putIfValid(skills, "🛡️ Defense", papi(player, "%auraskills_defense%"));
                putIfValid(skills, "🎣 Fishing", papi(player, "%auraskills_fishing%"));
                putIfValid(skills, "✨ Enchanting", papi(player, "%auraskills_enchanting%"));
            } else {
                putIfValid(skills, "⚡ Power Level", papi(player, "%mcmmo_power_level%"));
                putIfValid(skills, "⛏️ Mining", papi(player, "%mcmmo_level_mining%"));
                putIfValid(skills, "🪓 Woodcutting", papi(player, "%mcmmo_level_woodcutting%"));
                putIfValid(skills, "🌾 Herbalism", papi(player, "%mcmmo_level_herbalism%"));
                putIfValid(skills, "⚔️ Swords", papi(player, "%mcmmo_level_swords%"));
                putIfValid(skills, "🏹 Archery", papi(player, "%mcmmo_level_archery%"));
                putIfValid(skills, "🏃 Acrobatics", papi(player, "%mcmmo_level_acrobatics%"));
                putIfValid(skills, "🎣 Fishing", papi(player, "%mcmmo_level_fishing%"));
                putIfValid(skills, "🔧 Repair", papi(player, "%mcmmo_level_repair%"));
            }

            String name = PlayerResolver.safeName(player);
            String skinName = URLEncoder.encode(FloodgateHook.resolveSkinName(player, name), StandardCharsets.UTF_8);
            Color color = ColorUtil.parseColor(config.getString("Skills.Color", "#A855F7"), new Color(0xA855F7));
            String title = config.getString("Skills.Title", "⚔️ {player}'s {engine} Skills")
                    .replace("{player}", name)
                    .replace("{engine}", engine);
            String thumb = config.getString("Skills.Thumbnail", "https://minotar.net/helm/{PLAYER}/100.png")
                    .replace("{PLAYER}", skinName);

            EmbedBuilder embed = new EmbedBuilder()
                    .setTitle(title)
                    .setColor(color)
                    .setTimestamp(Instant.now());
            if (thumb != null && !thumb.isBlank()) {
                embed.setThumbnail(thumb);
            }

            if (skills.isEmpty()) {
                embed.setDescription(config.getString("Skills.Empty-Message", "No skill data available yet for **{player}**.")
                        .replace("{player}", name));
            } else {
                for (Map.Entry<String, String> e : skills.entrySet()) {
                    embed.addField(e.getKey(), "```" + e.getValue() + "```", true);
                }
            }
            hook.editOriginalEmbeds(embed.build()).queue();
        }));
    }

    private static String papi(OfflinePlayer player, String ph) {
        String val = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, ph)).trim();
        return val.matches("^%.*%$") ? "" : val;
    }

    private static void putIfValid(Map<String, String> map, String label, String val) {
        if (val != null && !val.isBlank()) {
            map.put(label, val);
        }
    }
}
