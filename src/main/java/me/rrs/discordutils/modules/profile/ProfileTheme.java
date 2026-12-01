package me.rrs.discordutils.modules.profile;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.dejvokep.boostedyaml.block.implementation.Section;
import me.rrs.discordutils.util.ColorUtil;

import java.awt.Color;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Color and backdrop theme for Profile PNG cards (supports optional per-theme custom background image).
 */
public record ProfileTheme(
        String id,
        String displayName,
        Color accent,
        Color backgroundStart,
        Color backgroundEnd,
        boolean useBundledBackground,
        String backgroundImage
) {
    public static final ProfileTheme FALLBACK = new ProfileTheme(
            "default",
            "Cyan Frost",
            new Color(0x38BDF8),
            new Color(0x0F172A),
            new Color(0x1E293B),
            true,
            ""
    );

    public static Map<String, ProfileTheme> loadThemes(YamlDocument config) {
        Map<String, ProfileTheme> map = new LinkedHashMap<>();
        Section section = config != null ? config.getSection("Card.Themes") : null;
        if (section != null) {
            for (Object rawKey : section.getKeys()) {
                String id = rawKey.toString().trim().toLowerCase(Locale.ROOT);
                Section s = section.getSection(rawKey.toString());
                if (s == null) {
                    continue;
                }
                map.put(id, new ProfileTheme(
                        id,
                        s.getString("Name", rawKey.toString()),
                        ColorUtil.parseColor(s.getString("Accent"), FALLBACK.accent()),
                        ColorUtil.parseColor(s.getString("Background-Start"), FALLBACK.backgroundStart()),
                        ColorUtil.parseColor(s.getString("Background-End"), FALLBACK.backgroundEnd()),
                        s.getBoolean("Use-Bundled-Background", false),
                        s.getString("Background-Image", "")
                ));
            }
        }
        if (map.isEmpty()) {
            map.put("default", FALLBACK);
        }
        return Collections.unmodifiableMap(map);
    }

    public static ProfileTheme resolve(YamlDocument config, String themeId) {
        Map<String, ProfileTheme> all = loadThemes(config);
        if (themeId != null && !themeId.isBlank()) {
            ProfileTheme match = all.get(themeId.trim().toLowerCase(Locale.ROOT));
            if (match != null) {
                return match;
            }
        }
        ProfileTheme def = all.get("default");
        return def != null ? def : all.values().iterator().next();
    }
}
