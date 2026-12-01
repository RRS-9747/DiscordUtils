package me.rrs.discordutils.modules.bedwars;

/**
 * Snapshot of BedWars1058 player statistics for offline persistence and Discord rendering.
 */
public record BedWars1058Stats(
        int bedsDestroyed,
        int deaths,
        int finalKills,
        int finalDeaths,
        int gamesPlayed,
        int kills,
        int losses,
        int wins,
        int level,
        int winStreak,
        int bestWinStreak
) {
    public static final BedWars1058Stats EMPTY = new BedWars1058Stats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
}
