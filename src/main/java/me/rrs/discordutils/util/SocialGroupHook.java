package me.rrs.discordutils.util;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.awt.Color;
import java.util.Optional;

/**
 * Zero-dependency resolver for Lands, Towny, and SimpleClans memberships
 * so Profile cards can automatically display a player's Land / Town / Clan badge.
 */
public final class SocialGroupHook {

    public record GroupBadge(String label, Color color) {
    }

    private SocialGroupHook() {
    }

    public static Optional<GroupBadge> resolveBadge(OfflinePlayer player) {
        if (player == null) {
            return Optional.empty();
        }

        // 1. Lands
        if (Bukkit.getPluginManager().isPluginEnabled("Lands")) {
            String land = resolvePapi(player, "%lands_land_name_plain%", "%lands_land_name%");
            if (!land.isEmpty()) {
                return Optional.of(new GroupBadge(land, new Color(0x10B981)));
            }
        }

        // 2. Towny
        if (Bukkit.getPluginManager().isPluginEnabled("Towny")) {
            String town = resolvePapi(player, "%townyadvanced_town%", "%towny_town%");
            if (!town.isEmpty()) {
                return Optional.of(new GroupBadge(town, new Color(0x3B82F6)));
            }
        }

        // 3. SimpleClans
        if (Bukkit.getPluginManager().isPluginEnabled("SimpleClans")) {
            String clan = resolvePapi(player, "%simpleclans_clan_name%", "%simpleclans_clan_color_tag%");
            if (!clan.isEmpty()) {
                return Optional.of(new GroupBadge(clan, new Color(0xF59E0B)));
            }
        }

        return Optional.empty();
    }

    private static String resolvePapi(OfflinePlayer player, String... candidates) {
        for (String ph : candidates) {
            String value = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, ph)).trim();
            if (!value.isEmpty()
                    && !value.matches("^%.*%$")
                    && !value.equalsIgnoreCase("none")
                    && !value.equalsIgnoreCase("wilderness")
                    && !value.equals("-")) {
                return value;
            }
        }
        return "";
    }
}
