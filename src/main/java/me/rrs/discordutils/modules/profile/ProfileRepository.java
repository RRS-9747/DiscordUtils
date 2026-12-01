package me.rrs.discordutils.modules.profile;

import me.rrs.discordutils.database.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * SQL-backed multi-category profile stat repository and per-player card theme store
 * with in-memory caches so tab-completion and Discord views never block the main thread.
 */
public final class ProfileRepository {

    public static final String DEFAULT_CATEGORY = "General";
    private static final String TABLE = "du_profile_entries";
    private static final String THEME_TABLE = "du_profile_themes";
    private static final String BIO_TABLE = "du_profile_bios";
    private static final String SNAPSHOT_TABLE = "du_profile_snapshots";

    private final DatabaseManager databaseManager;
    private final Logger logger;
    private volatile List<ProfileStat> cache = Collections.emptyList();
    private final Map<UUID, String> themeCache = new ConcurrentHashMap<>();
    private final Map<UUID, String> bioCache = new ConcurrentHashMap<>();

    public ProfileRepository(DatabaseManager databaseManager, Logger logger) {
        this.databaseManager = databaseManager;
        this.logger = logger;
    }

    public void initialize() {
        String createSql = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                + "category VARCHAR(64) NOT NULL, "
                + "title VARCHAR(128) NOT NULL, "
                + "placeholder VARCHAR(255) NOT NULL, "
                + "display_order INT NOT NULL DEFAULT 0, "
                + "PRIMARY KEY (category, title)"
                + ")";
        String createThemeSql = "CREATE TABLE IF NOT EXISTS " + THEME_TABLE + " ("
                + "uuid VARCHAR(36) PRIMARY KEY, "
                + "theme_id VARCHAR(32) NOT NULL"
                + ")";
        String createBioSql = "CREATE TABLE IF NOT EXISTS " + BIO_TABLE + " ("
                + "uuid VARCHAR(36) PRIMARY KEY, "
                + "bio VARCHAR(160) NOT NULL"
                + ")";
        String createSnapshotSql = "CREATE TABLE IF NOT EXISTS " + SNAPSHOT_TABLE + " ("
                + "uuid VARCHAR(36) NOT NULL, "
                + "stat_key VARCHAR(192) NOT NULL, "
                + "stat_value VARCHAR(255) NOT NULL, "
                + "saved_at BIGINT NOT NULL, "
                + "PRIMARY KEY (uuid, stat_key)"
                + ")";
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps1 = conn.prepareStatement(createSql);
             PreparedStatement ps2 = conn.prepareStatement(createThemeSql);
             PreparedStatement ps3 = conn.prepareStatement(createBioSql);
             PreparedStatement ps4 = conn.prepareStatement(createSnapshotSql)) {
            ps1.executeUpdate();
            ps2.executeUpdate();
            ps3.executeUpdate();
            ps4.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to create profile tables.", e);
        }
        refreshCache();
        refreshThemes();
        refreshBios();
    }

    public void refreshBios() {
        String sql = "SELECT uuid, bio FROM " + BIO_TABLE;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            bioCache.clear();
            while (rs.next()) {
                try {
                    bioCache.put(UUID.fromString(rs.getString("uuid")), rs.getString("bio"));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to load profile bios from database.", e);
        }
    }

    public String getPlayerBio(UUID uuid) {
        return uuid != null ? bioCache.getOrDefault(uuid, "") : "";
    }

    public boolean setPlayerBio(UUID uuid, String bio) {
        if (bio == null || bio.isBlank()) {
            String delSql = "DELETE FROM " + BIO_TABLE + " WHERE uuid = ?";
            try (Connection conn = databaseManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(delSql)) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
                bioCache.remove(uuid);
                return true;
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to clear bio for " + uuid, e);
                return false;
            }
        }

        String trimmed = bio.trim();
        String updateSql = "UPDATE " + BIO_TABLE + " SET bio = ? WHERE uuid = ?";
        String insertSql = "INSERT INTO " + BIO_TABLE + " (uuid, bio) VALUES (?, ?)";
        try (Connection conn = databaseManager.getConnection()) {
            int updated;
            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, trimmed);
                ps.setString(2, uuid.toString());
                updated = ps.executeUpdate();
            }
            if (updated == 0) {
                try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, trimmed);
                    ps.executeUpdate();
                }
            }
            bioCache.put(uuid, trimmed);
            return true;
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to save bio for " + uuid, e);
            return false;
        }
    }

    public void saveSnapshots(UUID uuid, Map<String, String> values) {
        if (uuid == null || values == null || values.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        String updateSql = "UPDATE " + SNAPSHOT_TABLE + " SET stat_value = ?, saved_at = ? WHERE uuid = ? AND stat_key = ?";
        String insertSql = "INSERT INTO " + SNAPSHOT_TABLE + " (uuid, stat_key, stat_value, saved_at) VALUES (?, ?, ?, ?)";
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement updatePs = conn.prepareStatement(updateSql);
             PreparedStatement insertPs = conn.prepareStatement(insertSql)) {
            for (Map.Entry<String, String> entry : values.entrySet()) {
                updatePs.setString(1, entry.getValue());
                updatePs.setLong(2, now);
                updatePs.setString(3, uuid.toString());
                updatePs.setString(4, entry.getKey());
                if (updatePs.executeUpdate() == 0) {
                    insertPs.setString(1, uuid.toString());
                    insertPs.setString(2, entry.getKey());
                    insertPs.setString(3, entry.getValue());
                    insertPs.setLong(4, now);
                    insertPs.executeUpdate();
                }
            }
        } catch (SQLException e) {
            logger.log(Level.FINE, "Failed to save offline profile snapshot for " + uuid, e);
        }
    }

    public Map<String, String> getSnapshots(UUID uuid) {
        if (uuid == null) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new java.util.HashMap<>();
        String sql = "SELECT stat_key, stat_value FROM " + SNAPSHOT_TABLE + " WHERE uuid = ?";
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.put(rs.getString("stat_key"), rs.getString("stat_value"));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.FINE, "Failed to read offline profile snapshot for " + uuid, e);
        }
        return result;
    }

    public void refreshThemes() {
        String sql = "SELECT uuid, theme_id FROM " + THEME_TABLE;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            themeCache.clear();
            while (rs.next()) {
                try {
                    themeCache.put(UUID.fromString(rs.getString("uuid")), rs.getString("theme_id"));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to load profile themes from database.", e);
        }
    }

    public String getPlayerThemeId(UUID uuid) {
        return uuid != null ? themeCache.getOrDefault(uuid, "default") : "default";
    }

    public boolean setPlayerThemeId(UUID uuid, String themeId) {
        String normalized = themeId.trim().toLowerCase(Locale.ROOT);
        String updateSql = "UPDATE " + THEME_TABLE + " SET theme_id = ? WHERE uuid = ?";
        String insertSql = "INSERT INTO " + THEME_TABLE + " (uuid, theme_id) VALUES (?, ?)";

        try (Connection conn = databaseManager.getConnection()) {
            int updated;
            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, normalized);
                ps.setString(2, uuid.toString());
                updated = ps.executeUpdate();
            }
            if (updated == 0) {
                try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, normalized);
                    ps.executeUpdate();
                }
            }
            themeCache.put(uuid, normalized);
            return true;
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to save theme for " + uuid, e);
            return false;
        }
    }

    public void refreshCache() {
        String sql = "SELECT category, title, placeholder, display_order FROM " + TABLE
                + " ORDER BY display_order ASC, category ASC, title ASC";
        List<ProfileStat> loaded = new ArrayList<>();
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                loaded.add(new ProfileStat(
                        rs.getString("category"),
                        rs.getString("title"),
                        rs.getString("placeholder"),
                        rs.getInt("display_order")
                ));
            }
            this.cache = Collections.unmodifiableList(loaded);
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to load profile entries from database.", e);
        }
    }

    public List<ProfileStat> getAllCached() {
        return cache;
    }

    public List<String> getCategoriesCached() {
        Set<String> categories = new LinkedHashSet<>();
        for (ProfileStat stat : cache) {
            categories.add(stat.category());
        }
        return new ArrayList<>(categories);
    }

    public List<ProfileStat> getStatsByCategory(String category) {
        if (category == null) {
            return Collections.emptyList();
        }
        List<ProfileStat> result = new ArrayList<>();
        for (ProfileStat stat : cache) {
            if (stat.category().equalsIgnoreCase(category)) {
                result.add(stat);
            }
        }
        return result;
    }

    public List<String> getTitlesInCategory(String category) {
        List<String> titles = new ArrayList<>();
        for (ProfileStat stat : getStatsByCategory(category)) {
            titles.add(stat.title());
        }
        return titles;
    }

    public String resolveCanonicalCategory(String input) {
        if (input == null || input.isBlank()) {
            return DEFAULT_CATEGORY;
        }
        String trimmed = input.trim();
        for (String existing : getCategoriesCached()) {
            if (existing.equalsIgnoreCase(trimmed)) {
                return existing;
            }
        }
        return trimmed;
    }

    public boolean addStat(String category, String title, String placeholder) {
        String canonicalCategory = resolveCanonicalCategory(category);
        int nextOrder = getNextOrder();
        String sql = "INSERT INTO " + TABLE + " (category, title, placeholder, display_order) VALUES (?, ?, ?, ?)";
        boolean changed = false;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, canonicalCategory);
            ps.setString(2, title);
            ps.setString(3, placeholder);
            ps.setInt(4, nextOrder);
            changed = ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logger.log(Level.FINE, "Could not insert profile stat '" + canonicalCategory + "/" + title + "': " + e.getMessage());
        }
        if (changed) {
            refreshCache();
        }
        return changed;
    }

    public boolean renameTitle(String category, String oldTitle, String newTitle) {
        String canonicalCategory = resolveCanonicalCategory(category);
        String sql = "UPDATE " + TABLE + " SET title = ? WHERE LOWER(category) = ? AND title = ?";
        boolean changed = false;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, newTitle);
            ps.setString(2, canonicalCategory.toLowerCase(Locale.ROOT));
            ps.setString(3, oldTitle);
            changed = ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logger.log(Level.FINE, "Could not rename profile stat '" + oldTitle + "': " + e.getMessage());
        }
        if (changed) {
            refreshCache();
        }
        return changed;
    }

    public boolean updatePlaceholder(String category, String title, String newPlaceholder) {
        String canonicalCategory = resolveCanonicalCategory(category);
        String sql = "UPDATE " + TABLE + " SET placeholder = ? WHERE LOWER(category) = ? AND title = ?";
        boolean changed = false;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, newPlaceholder);
            ps.setString(2, canonicalCategory.toLowerCase(Locale.ROOT));
            ps.setString(3, title);
            changed = ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logger.log(Level.FINE, "Could not update placeholder for '" + title + "': " + e.getMessage());
        }
        if (changed) {
            refreshCache();
        }
        return changed;
    }

    public boolean moveCategory(String oldCategory, String title, String newCategory) {
        String canonicalOld = resolveCanonicalCategory(oldCategory);
        String canonicalNew = resolveCanonicalCategory(newCategory);
        String sql = "UPDATE " + TABLE + " SET category = ? WHERE LOWER(category) = ? AND title = ?";
        boolean changed = false;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, canonicalNew);
            ps.setString(2, canonicalOld.toLowerCase(Locale.ROOT));
            ps.setString(3, title);
            changed = ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logger.log(Level.FINE, "Could not move '" + title + "' to category '" + newCategory + "': " + e.getMessage());
        }
        if (changed) {
            refreshCache();
        }
        return changed;
    }

    public boolean removeStat(String category, String title) {
        String canonicalCategory = resolveCanonicalCategory(category);
        String sql = "DELETE FROM " + TABLE + " WHERE LOWER(category) = ? AND title = ?";
        boolean changed = false;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, canonicalCategory.toLowerCase(Locale.ROOT));
            ps.setString(2, title);
            changed = ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Could not remove profile stat '" + title + "': " + e.getMessage());
        }
        if (changed) {
            refreshCache();
        }
        return changed;
    }

    public int clearCategory(String category) {
        String sql = "DELETE FROM " + TABLE + " WHERE LOWER(category) = ?";
        int deleted;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, category.trim().toLowerCase(Locale.ROOT));
            deleted = ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Could not clear category '" + category + "': " + e.getMessage());
            return 0;
        }
        refreshCache();
        return deleted;
    }

    public int clearAll() {
        String sql = "DELETE FROM " + TABLE;
        int deleted;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            deleted = ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Could not clear all profile stats: " + e.getMessage());
            return 0;
        }
        refreshCache();
        return deleted;
    }

    private int getNextOrder() {
        String sql = "SELECT COALESCE(MAX(display_order), -1) + 1 FROM " + TABLE;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                return rs.getInt(1);
            }
        } catch (SQLException ignored) {
        }
        return cache.size();
    }
}
