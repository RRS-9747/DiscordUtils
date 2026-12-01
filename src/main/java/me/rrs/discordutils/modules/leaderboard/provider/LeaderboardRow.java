package me.rrs.discordutils.modules.leaderboard.provider;

/**
 * Single ranked entry in a leaderboard page.
 */
public record LeaderboardRow(int rank, String playerName, String formattedScore) {
}
