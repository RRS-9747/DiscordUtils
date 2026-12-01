package me.rrs.discordutils.modules.profile;

import java.util.Locale;

/**
 * Display mode for Discord /profile responses.
 */
public enum ProfileViewMode {
    CARD,
    EMBED;

    public ProfileViewMode toggle() {
        return this == CARD ? EMBED : CARD;
    }

    public static ProfileViewMode fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return CARD;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (normalized.equals("EMBED")) {
            return EMBED;
        }
        return CARD; // Accepts "CARD" or legacy "IMAGE"
    }
}
