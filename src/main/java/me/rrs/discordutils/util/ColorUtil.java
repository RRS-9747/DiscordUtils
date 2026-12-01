package me.rrs.discordutils.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.awt.Color;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Color parsing, Minecraft color stripping, and Adventure component helpers.
 */
public final class ColorUtil {

    private static final Pattern STRIP_COLOR_PATTERN = Pattern.compile(
            "(?i)(?:[&§]x(?:[&§][0-9a-f]){6})|(?:[&§]#[0-9a-f]{6})|(?:[&§][0-9a-fk-or])"
    );

    private static final LegacyComponentSerializer AMPERSAND_SERIALIZER =
            LegacyComponentSerializer.builder()
                    .character('&')
                    .hexColors()
                    .useUnusualXRepeatedCharacterHexFormat()
                    .build();

    private static final Map<String, Color> NAMED_COLORS = Map.ofEntries(
            Map.entry("BLACK", Color.BLACK),
            Map.entry("BLUE", Color.BLUE),
            Map.entry("CYAN", Color.CYAN),
            Map.entry("AQUA", Color.CYAN),
            Map.entry("DARK_GRAY", Color.DARK_GRAY),
            Map.entry("DARK_GREY", Color.DARK_GRAY),
            Map.entry("GRAY", Color.GRAY),
            Map.entry("GREY", Color.GRAY),
            Map.entry("GREEN", Color.GREEN),
            Map.entry("LIGHT_GRAY", Color.LIGHT_GRAY),
            Map.entry("LIGHT_GREY", Color.LIGHT_GRAY),
            Map.entry("MAGENTA", Color.MAGENTA),
            Map.entry("PURPLE", new Color(0x9B59B6)),
            Map.entry("ORANGE", Color.ORANGE),
            Map.entry("GOLD", new Color(0xFFD700)),
            Map.entry("PINK", Color.PINK),
            Map.entry("RED", Color.RED),
            Map.entry("WHITE", Color.WHITE),
            Map.entry("YELLOW", Color.YELLOW),
            Map.entry("BLURPLE", new Color(0x5865F2))
    );

    private ColorUtil() {
    }

    /**
     * Parses a named color (e.g. "CYAN", "GOLD") or hex string ("#RRGGBB", "#RRGGBBAA", "RRGGBB").
     */
    public static Color parseColor(String raw, Color fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String trimmed = raw.trim();
        Color named = NAMED_COLORS.get(trimmed.toUpperCase(Locale.ROOT));
        if (named != null) {
            return named;
        }

        String hex = trimmed.startsWith("#") ? trimmed.substring(1) : trimmed;
        try {
            if (hex.length() == 6) {
                int rgb = Integer.parseInt(hex, 16);
                return new Color(rgb);
            }
            if (hex.length() == 8) {
                int r = Integer.parseInt(hex.substring(0, 2), 16);
                int g = Integer.parseInt(hex.substring(2, 4), 16);
                int b = Integer.parseInt(hex.substring(4, 6), 16);
                int a = Integer.parseInt(hex.substring(6, 8), 16);
                return new Color(r, g, b, a);
            }
        } catch (NumberFormatException ignored) {
        }
        return fallback;
    }

    /**
     * Removes standard (&/§), hex (&#RRGGBB), and Bungee hex (§x§R§R§G§G§B§B) Minecraft color codes.
     */
    public static String stripColors(String input) {
        if (input == null || input.isEmpty()) {
            return input == null ? "" : input;
        }
        return STRIP_COLOR_PATTERN.matcher(input).replaceAll("");
    }

    /**
     * Deserializes a trusted legacy '&' formatted string into an Adventure Component.
     */
    public static Component fromLegacy(String legacyText) {
        if (legacyText == null || legacyText.isEmpty()) {
            return Component.empty();
        }
        return AMPERSAND_SERIALIZER.deserialize(legacyText);
    }
}
