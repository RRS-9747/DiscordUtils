package me.rrs.discordutils.util;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.UUID;

/**
 * Zero-dependency Geyser / Floodgate helper:
 * - Detects Bedrock players via FloodgateApi reflection (or Floodgate UUID / prefix fallback)
 * - Resolves safe skin lookup names so Minotar / MC-Heads URLs never 404 for Bedrock accounts
 */
public final class FloodgateHook {

    private FloodgateHook() {
    }

    public static boolean isFloodgateEnabled() {
        return Bukkit.getPluginManager().isPluginEnabled("floodgate")
                || Bukkit.getPluginManager().isPluginEnabled("Geyser-Spigot");
    }

    public static boolean isBedrockPlayer(OfflinePlayer player) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        if (Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
            try {
                Class<?> apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
                Object api = apiClass.getMethod("getInstance").invoke(null);
                Object result = apiClass.getMethod("isFloodgatePlayer", UUID.class).invoke(api, uuid);
                if (result instanceof Boolean b) {
                    return b;
                }
            } catch (Throwable ignored) {
            }
        }
        // Fallback: Floodgate UUIDs have mostSignificantBits == 0 or name starts with '.'
        if (uuid.getMostSignificantBits() == 0L) {
            return true;
        }
        String name = player.getName();
        return name != null && name.startsWith(".");
    }

    /**
     * Returns a Java-compatible username for Minotar / MC-Heads avatar & 3D body renders.
     * Strips Floodgate's leading prefix (e.g. ".Steve" -> "Steve") or falls back to "MHF_Steve".
     */
    public static String resolveSkinName(OfflinePlayer player, String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "MHF_Steve";
        }
        if (isBedrockPlayer(player)) {
            String stripped = rawName.startsWith(".") ? rawName.substring(1).trim() : rawName.trim();
            return stripped.isEmpty() ? "MHF_Steve" : stripped;
        }
        return rawName;
    }
}
