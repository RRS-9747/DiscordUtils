package me.rrs.discordutils.modules.leaderboard;

/**
 * Immutable representation of a live-updating Discord leaderboard message.
 */
public record LeaderboardEntry(
        String messageId,
        String channelId,
        String board,
        String title,
        String type,
        int amount,
        int currentPage,
        String timeframe,
        String color,
        String thumbnail,
        String extension
) {
    public boolean isInteractive() {
        return "infinity".equalsIgnoreCase(type);
    }

    public String displayTitle() {
        return (title != null && !title.isBlank()) ? title : board;
    }

    public LeaderboardEntry withPage(int page) {
        return new LeaderboardEntry(
                messageId, channelId, board, title, type, amount,
                Math.max(1, page), timeframe, color, thumbnail, extension
        );
    }
}
