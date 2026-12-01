package me.rrs.discordutils.modules.leaderboard.provider;

import me.rrs.discordutils.discord.PlayerResolver;
import me.rrs.discordutils.util.ColorUtil;
import org.bukkit.OfflinePlayer;
import us.ajg0702.leaderboards.LeaderboardPlugin;
import us.ajg0702.leaderboards.boards.StatEntry;
import us.ajg0702.leaderboards.boards.TimedType;
import us.ajg0702.leaderboards.boards.TopManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Queries ajLeaderboards directly without maintaining any duplicate score database in DiscordUtils.
 */
public final class AjLeaderboardsProvider {

    private final LeaderboardPlugin ajPlugin;
    private final Logger logger;

    public AjLeaderboardsProvider(LeaderboardPlugin ajPlugin, Logger logger) {
        this.ajPlugin = ajPlugin;
        this.logger = logger;
    }

    public List<String> getBoards() {
        TopManager topManager = ajPlugin.getTopManager();
        return topManager != null ? topManager.getBoards() : Collections.emptyList();
    }

    public boolean boardExists(String board) {
        TopManager topManager = ajPlugin.getTopManager();
        return topManager != null && topManager.boardExists(board);
    }

    public int getBoardSize(String board) {
        TopManager topManager = ajPlugin.getTopManager();
        if (topManager == null) {
            return 0;
        }
        try {
            return topManager.getBoardSize(board);
        } catch (Exception e) {
            logger.fine("Failed to read board size for '" + board + "': " + e.getMessage());
            return 0;
        }
    }

    public List<LeaderboardRow> getRange(String board, LeaderboardTimeframe timeframe, int startRank, int endRank) {
        TopManager topManager = ajPlugin.getTopManager();
        if (topManager == null) {
            return Collections.emptyList();
        }

        TimedType timedType = toTimedType(timeframe);
        List<LeaderboardRow> rows = new ArrayList<>();
        try {
            for (int pos = startRank; pos <= endRank; pos++) {
                StatEntry stat = topManager.getStat(pos, board, timedType);
                if (stat == null || !stat.hasPlayer()) {
                    continue;
                }
                String name = ColorUtil.stripColors(stat.getPlayerName());
                if (name.isBlank()) {
                    continue;
                }
                String score = ColorUtil.stripColors(stat.getScoreFormatted());
                rows.add(new LeaderboardRow(pos, name, score));
            }
        } catch (Exception e) {
            logger.fine("Error querying ajLeaderboards board '" + board + "': " + e.getMessage());
        }
        return rows;
    }

    public Optional<PlayerRankInfo> getPlayerRank(OfflinePlayer player, String board, LeaderboardTimeframe timeframe) {
        TopManager topManager = ajPlugin.getTopManager();
        if (topManager == null || player == null) {
            return Optional.empty();
        }
        try {
            StatEntry entry = topManager.getStatEntry(player, board, toTimedType(timeframe));
            if (entry == null || !entry.hasPlayer() || entry.getPosition() <= 0) {
                return Optional.empty();
            }
            String name = ColorUtil.stripColors(entry.getPlayerName());
            if (name.isBlank()) {
                name = PlayerResolver.safeName(player);
            }
            String score = ColorUtil.stripColors(entry.getScoreFormatted());
            return Optional.of(new PlayerRankInfo(entry.getPosition(), name, score));
        } catch (Exception e) {
            logger.fine("Error fetching player rank on '" + board + "': " + e.getMessage());
            return Optional.empty();
        }
    }

    public List<UUID> getTopUuids(String board, LeaderboardTimeframe timeframe, int count) {
        TopManager topManager = ajPlugin.getTopManager();
        if (topManager == null || count <= 0) {
            return Collections.emptyList();
        }
        TimedType timedType = toTimedType(timeframe);
        List<UUID> uuids = new ArrayList<>();
        try {
            for (int pos = 1; pos <= count; pos++) {
                StatEntry stat = topManager.getStat(pos, board, timedType);
                if (stat != null && stat.hasPlayer() && stat.getPlayerID() != null) {
                    uuids.add(stat.getPlayerID());
                }
            }
        } catch (Exception e) {
            logger.fine("Error fetching top UUIDs for '" + board + "': " + e.getMessage());
        }
        return uuids;
    }

    private static TimedType toTimedType(LeaderboardTimeframe timeframe) {
        return switch (timeframe) {
            case HOURLY -> TimedType.HOURLY;
            case DAILY -> TimedType.DAILY;
            case WEEKLY -> TimedType.WEEKLY;
            case MONTHLY -> TimedType.MONTHLY;
            case YEARLY -> TimedType.YEARLY;
            case ALLTIME -> TimedType.ALLTIME;
        };
    }
}
