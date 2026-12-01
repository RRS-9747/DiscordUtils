package me.rrs.discordutils.modules.leaderboard.provider;

import java.util.List;
import java.util.Locale;

/**
 * Supported leaderboard timeframes across both ajLeaderboards and the built-in tracker.
 */
public enum LeaderboardTimeframe {
    ALLTIME("alltime", "All-Time"),
    YEARLY("yearly", "Yearly"),
    MONTHLY("monthly", "Monthly"),
    WEEKLY("weekly", "Weekly"),
    DAILY("daily", "Daily"),
    HOURLY("hourly", "Hourly");

    public static final List<LeaderboardTimeframe> DROPDOWN_OPTIONS = List.of(
            ALLTIME, MONTHLY, WEEKLY, DAILY
    );

    private final String id;
    private final String displayName;

    LeaderboardTimeframe(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static LeaderboardTimeframe fromId(String raw) {
        if (raw == null || raw.isBlank()) {
            return ALLTIME;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (LeaderboardTimeframe tf : values()) {
            if (tf.id.equals(normalized)) {
                return tf;
            }
        }
        return ALLTIME;
    }
}
