package me.rrs.discordutils.modules.bedwars;

import me.rrs.discordutils.database.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * UUID-keyed SQL repository for caching BedWars1058 player stats when players are offline.
 */
public final class BedWars1058Repository {

    private static final String TABLE = "du_bedwars1058_stats";

    private final DatabaseManager databaseManager;
    private final Logger logger;

    public BedWars1058Repository(DatabaseManager databaseManager, Logger logger) {
        this.databaseManager = databaseManager;
        this.logger = logger;
    }

    public void initialize() {
        String sql = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                + "uuid VARCHAR(36) PRIMARY KEY, "
                + "player_name VARCHAR(32) NOT NULL, "
                + "beds_destroyed INT NOT NULL DEFAULT 0, "
                + "deaths INT NOT NULL DEFAULT 0, "
                + "final_kills INT NOT NULL DEFAULT 0, "
                + "final_deaths INT NOT NULL DEFAULT 0, "
                + "games_played INT NOT NULL DEFAULT 0, "
                + "kills INT NOT NULL DEFAULT 0, "
                + "losses INT NOT NULL DEFAULT 0, "
                + "wins INT NOT NULL DEFAULT 0, "
                + "level INT NOT NULL DEFAULT 0, "
                + "win_streak INT NOT NULL DEFAULT 0, "
                + "best_win_streak INT NOT NULL DEFAULT 0"
                + ")";
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to create " + TABLE + " table.", e);
        }
    }

    public void upsertStats(UUID uuid, String playerName, BedWars1058Stats stats) {
        String updateSql = "UPDATE " + TABLE + " SET "
                + "player_name = ?, beds_destroyed = ?, deaths = ?, final_kills = ?, final_deaths = ?, "
                + "games_played = ?, kills = ?, losses = ?, wins = ?, level = ?, win_streak = ?, best_win_streak = ? "
                + "WHERE uuid = ?";
        String insertSql = "INSERT INTO " + TABLE + " ("
                + "uuid, player_name, beds_destroyed, deaths, final_kills, final_deaths, "
                + "games_played, kills, losses, wins, level, win_streak, best_win_streak"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = databaseManager.getConnection()) {
            int updated;
            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, playerName);
                ps.setInt(2, stats.bedsDestroyed());
                ps.setInt(3, stats.deaths());
                ps.setInt(4, stats.finalKills());
                ps.setInt(5, stats.finalDeaths());
                ps.setInt(6, stats.gamesPlayed());
                ps.setInt(7, stats.kills());
                ps.setInt(8, stats.losses());
                ps.setInt(9, stats.wins());
                ps.setInt(10, stats.level());
                ps.setInt(11, stats.winStreak());
                ps.setInt(12, stats.bestWinStreak());
                ps.setString(13, uuid.toString());
                updated = ps.executeUpdate();
            }

            if (updated == 0) {
                try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, playerName);
                    ps.setInt(3, stats.bedsDestroyed());
                    ps.setInt(4, stats.deaths());
                    ps.setInt(5, stats.finalKills());
                    ps.setInt(6, stats.finalDeaths());
                    ps.setInt(7, stats.gamesPlayed());
                    ps.setInt(8, stats.kills());
                    ps.setInt(9, stats.losses());
                    ps.setInt(10, stats.wins());
                    ps.setInt(11, stats.level());
                    ps.setInt(12, stats.winStreak());
                    ps.setInt(13, stats.bestWinStreak());
                    ps.executeUpdate();
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to save BedWars1058 stats for " + playerName, e);
        }
    }

    public Optional<BedWars1058Stats> findByUuid(UUID uuid) {
        String sql = "SELECT beds_destroyed, deaths, final_kills, final_deaths, games_played, "
                + "kills, losses, wins, level, win_streak, best_win_streak FROM " + TABLE + " WHERE uuid = ?";
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(new BedWars1058Stats(
                            rs.getInt("beds_destroyed"),
                            rs.getInt("deaths"),
                            rs.getInt("final_kills"),
                            rs.getInt("final_deaths"),
                            rs.getInt("games_played"),
                            rs.getInt("kills"),
                            rs.getInt("losses"),
                            rs.getInt("wins"),
                            rs.getInt("level"),
                            rs.getInt("win_streak"),
                            rs.getInt("best_win_streak")
                    ));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to load BedWars1058 stats for UUID " + uuid, e);
        }
        return Optional.empty();
    }
}
