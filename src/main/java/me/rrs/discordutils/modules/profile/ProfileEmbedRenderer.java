package me.rrs.discordutils.modules.profile;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.discordutils.discord.PlayerResolver;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.bukkit.OfflinePlayer;

import java.awt.Color;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Evaluates PlaceholderAPI stats for a category tab (with smart offline snapshot fallback
 * that never caches live-only stats like ping/online/afk) and renders rich Discord Embeds.
 */
public final class ProfileEmbedRenderer {

    private static final int MAX_EMBED_FIELDS = 25;

    /**
     * Returns true if this placeholder represents live/ephemeral state (e.g. ping, online status,
     * world coordinates, AFK) and must NEVER be saved to or read from offline snapshots.
     */
    public static boolean isSnapshotExcluded(String placeholder, YamlDocument config) {
        if (placeholder == null || placeholder.isBlank()) {
            return true;
        }
        String lower = placeholder.trim().toLowerCase(Locale.ROOT);
        List<String> excludedExact = config.getStringList("Snapshot-Cache.Excluded-Placeholders");
        if (excludedExact != null) {
            for (String ex : excludedExact) {
                if (ex != null && ex.trim().equalsIgnoreCase(lower)) {
                    return true;
                }
            }
        }
        List<String> excludedKeywords = config.getStringList("Snapshot-Cache.Excluded-Keywords");
        if (excludedKeywords != null) {
            for (String kw : excludedKeywords) {
                if (kw != null && !kw.isBlank() && lower.contains(kw.trim().toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
        }
        return false;
    }

    public List<ResolvedStat> evaluateStats(OfflinePlayer player, List<ProfileStat> stats,
                                            Map<String, String> offlineSnapshots, YamlDocument config) {
        String separator = config.getString("Embed.Separator", "_");
        String emptyField = config.getString("Embed.Empty-Field", "---");
        boolean online = player.isOnline();
        boolean snapshotEnabled = config.getBoolean("Snapshot-Cache.Enabled", true);
        List<ResolvedStat> resolved = new ArrayList<>(stats.size());

        for (ProfileStat stat : stats) {
            String label = stat.title().replace(separator, " ");
            boolean excluded = isSnapshotExcluded(stat.placeholder(), config);

            // Never show live-only stats (ping, online, coords) as stale values when player is offline
            if (!online && excluded) {
                resolved.add(new ResolvedStat(label, emptyField));
                continue;
            }

            String value = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, stat.placeholder())).trim();
            boolean missing = value.isEmpty() || value.matches("^%.*%$");

            if (!online && snapshotEnabled && !excluded && offlineSnapshots != null
                    && (missing || value.equals("0") || value.equalsIgnoreCase("null"))) {
                String cached = offlineSnapshots.get(stat.category() + ":" + stat.title());
                if (cached != null && !cached.isBlank()) {
                    value = cached;
                    missing = false;
                }
            }

            if (missing) {
                value = emptyField;
            }
            resolved.add(new ResolvedStat(label, value));
        }
        return resolved;
    }

    public MessageEmbed renderEmbed(OfflinePlayer player, String category, List<ResolvedStat> stats,
                                    String bio, String requesterName, YamlDocument config) {
        EmbedBuilder builder = new EmbedBuilder();
        String playerName = PlayerResolver.safeName(player);
        String uuid = player.getUniqueId().toString();

        String title = ColorUtil.stripColors(config.getString("Embed.Title", "🎮 {PLAYER}'s Profile • {CATEGORY}")
                .replace("{PLAYER}", playerName)
                .replace("{CATEGORY}", category));
        builder.setTitle(title);

        String thumbnail = config.getString("Embed.Thumbnail", "https://minotar.net/helm/{PLAYER}/100.png")
                .replace("{PLAYER}", playerName)
                .replace("{UUID}", uuid);
        if (!thumbnail.isBlank()) {
            builder.setThumbnail(thumbnail);
        }

        String bodyImage = config.getString("Embed.Image", "")
                .replace("{PLAYER}", playerName)
                .replace("{UUID}", uuid);
        if (!bodyImage.isBlank()) {
            builder.setImage(bodyImage);
        }

        boolean online = player.isOnline();
        String stateKey = online ? "Online" : "Offline";
        String statusText = config.getString("Embed.Status." + stateKey, online ? "● Online" : "○ Offline");
        builder.setAuthor(statusText, null, null);

        Color accentColor = ColorUtil.parseColor(
                config.getString("Embed.Status." + stateKey + "Color"),
                online ? new Color(0x22C55E) : new Color(0xEF4444)
        );
        builder.setColor(accentColor);

        String description = config.getString("Embed.Description", "Viewing **{CATEGORY}** statistics for **{PLAYER}**")
                .replace("{PLAYER}", playerName)
                .replace("{CATEGORY}", category);
        if (bio != null && !bio.isBlank()) {
            description = (description.isBlank() ? "" : description + "\n") + "> *" + bio + "*";
        }
        if (!description.isBlank()) {
            builder.setDescription(description);
        }

        boolean inline = config.getBoolean("Embed.Field.InLine", true);
        String titleTemplate = ColorUtil.stripColors(config.getString("Embed.Field.Title", "**{TITLE}**"));
        String valueTemplate = ColorUtil.stripColors(config.getString("Embed.Field.Value", "```{VALUE}```"));

        if (stats.isEmpty()) {
            builder.addField(
                    "No Stats Configured",
                    "An admin can add stats in-game with `/profile add` or `/profile preset survival`.",
                    false
            );
        } else {
            int count = 0;
            for (ResolvedStat stat : stats) {
                if (count >= MAX_EMBED_FIELDS) {
                    break;
                }
                builder.addField(
                        titleTemplate.replace("{TITLE}", stat.label()),
                        valueTemplate.replace("{VALUE}", stat.value()),
                        inline
                );
                count++;
            }
        }

        if (config.getBoolean("Embed.Footer.Timestamp", true)) {
            builder.setTimestamp(Instant.now());
        }

        String footer = config.getString("Embed.Footer.Text", "Category: {CATEGORY} • Requested by {AUTHOR}")
                .replace("{CATEGORY}", category)
                .replace("{AUTHOR}", requesterName);
        if (!footer.isBlank()) {
            builder.setFooter(footer, null);
        }

        return builder.build();
    }

    public MessageEmbed renderCompareEmbed(OfflinePlayer p1, OfflinePlayer p2, String category,
                                           List<ResolvedStat> stats1, List<ResolvedStat> stats2,
                                           String requesterName, YamlDocument config) {
        String name1 = PlayerResolver.safeName(p1);
        String name2 = PlayerResolver.safeName(p2);

        EmbedBuilder builder = new EmbedBuilder()
                .setTitle("⚔️ " + name1 + " vs " + name2 + " • " + category)
                .setColor(ColorUtil.parseColor(config.getString("Card.Accent-Color"), new Color(0x38BDF8)))
                .setTimestamp(Instant.now());

        if (stats1.isEmpty()) {
            builder.setDescription("No stats configured in category **" + category + "**.");
        } else {
            StringBuilder desc = new StringBuilder();
            int wins1 = 0;
            int wins2 = 0;
            int count = Math.min(stats1.size(), stats2.size());

            for (int i = 0; i < count; i++) {
                ResolvedStat s1 = stats1.get(i);
                ResolvedStat s2 = stats2.get(i);
                int cmp = compareNumeric(s1.value(), s2.value());
                if (cmp > 0) {
                    wins1++;
                } else if (cmp < 0) {
                    wins2++;
                }

                String v1 = (cmp > 0 ? "👑 " : "") + "`" + s1.value() + "`";
                String v2 = "`" + s2.value() + "`" + (cmp < 0 ? " 👑" : "");
                desc.append("**").append(s1.label()).append("**\n")
                        .append(name1).append(": ").append(v1)
                        .append("  •  ")
                        .append(name2).append(": ").append(v2)
                        .append("\n\n");
            }

            if (wins1 > 0 || wins2 > 0) {
                desc.append("━━━━━━━━━━━━━━━━━━\n")
                        .append("🏆 **Score:** `").append(name1).append(" ").append(wins1)
                        .append(" - ").append(wins2).append(" ").append(name2).append("`");
            }
            builder.setDescription(desc.toString().trim());
        }

        builder.setFooter("Category: " + category + " • Requested by " + requesterName, null);
        return builder.build();
    }

    /**
     * Compares two stat strings numerically if both parse as finite numbers.
     * Returns >0 if a > b, <0 if a < b, or 0 if equal / non-numeric.
     */
    public static int compareNumeric(String a, String b) {
        Double da = tryParseDouble(a);
        Double db = tryParseDouble(b);
        if (da == null || db == null) {
            return 0;
        }
        return Double.compare(da, db);
    }

    private static Double tryParseDouble(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.replace(",", "").replace("$", "").replace("€", "").replace("£", "").replace("ms", "").trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        double mult = 1.0;
        char last = Character.toUpperCase(cleaned.charAt(cleaned.length() - 1));
        if (last == 'K') {
            mult = 1_000.0;
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        } else if (last == 'M') {
            mult = 1_000_000.0;
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        } else if (last == 'B') {
            mult = 1_000_000_000.0;
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        try {
            double val = Double.parseDouble(cleaned) * mult;
            return Double.isFinite(val) ? val : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
