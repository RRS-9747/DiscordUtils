package me.rrs.discordutils.modules.leaderboard.provider;

/**
 * Personal rank and formatted score for a specific player on a leaderboard.
 */
public record PlayerRankInfo(int rank, String playerName, String formattedScore) {
}
