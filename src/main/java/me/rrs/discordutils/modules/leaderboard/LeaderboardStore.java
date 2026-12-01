package me.rrs.discordutils.modules.leaderboard;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Lightweight YAML-backed store for pinned live-updating leaderboard message references.
 * Uses zero SQL/database tables — all ranking data lives strictly in ajLeaderboards.
 */
public final class LeaderboardStore {

    private final File file;
    private final Logger logger;
    private final Map<String, LeaderboardEntry> entries = new ConcurrentHashMap<>();
    private final Object ioLock = new Object();

    public LeaderboardStore(File modulesDir, Logger logger) {
        this.file = new File(modulesDir, "leaderboard-data.yml");
        this.logger = logger;
    }

    public void load() {
        entries.clear();
        if (!file.exists()) {
            return;
        }

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yaml.getConfigurationSection("leaderboards");
        if (root == null) {
            return;
        }

        for (String messageId : root.getKeys(false)) {
            ConfigurationSection sec = root.getConfigurationSection(messageId);
            if (sec == null) {
                continue;
            }
            String channelId = sec.getString("channelId", "");
            String board = sec.getString("board", "");
            if (channelId.isBlank() || board.isBlank()) {
                continue;
            }
            entries.put(messageId, new LeaderboardEntry(
                    messageId,
                    channelId,
                    board,
                    sec.getString("title", board),
                    sec.getString("type", "static"),
                    Math.max(1, sec.getInt("amount", 10)),
                    Math.max(1, sec.getInt("currentPage", 1)),
                    sec.getString("timeframe", "alltime"),
                    sec.getString("color"),
                    sec.getString("thumbnail"),
                    sec.getString("extension", "")
            ));
        }
    }

    public void save(LeaderboardEntry entry) {
        entries.put(entry.messageId(), entry);
        flushToDisk();
    }

    public void delete(String messageId) {
        if (entries.remove(messageId) != null) {
            flushToDisk();
        }
    }

    public void updatePage(String messageId, int newPage) {
        LeaderboardEntry existing = entries.get(messageId);
        if (existing != null) {
            entries.put(messageId, existing.withPage(newPage));
            flushToDisk();
        }
    }

    public List<LeaderboardEntry> findAll() {
        return new ArrayList<>(entries.values());
    }

    public Optional<LeaderboardEntry> findByMessageId(String messageId) {
        return Optional.ofNullable(entries.get(messageId));
    }

    private void flushToDisk() {
        synchronized (ioLock) {
            YamlConfiguration yaml = new YamlConfiguration();
            for (LeaderboardEntry entry : entries.values()) {
                String path = "leaderboards." + entry.messageId() + ".";
                yaml.set(path + "channelId", entry.channelId());
                yaml.set(path + "board", entry.board());
                yaml.set(path + "title", entry.title());
                yaml.set(path + "type", entry.type());
                yaml.set(path + "amount", entry.amount());
                yaml.set(path + "currentPage", entry.currentPage());
                yaml.set(path + "timeframe", entry.timeframe());
                if (entry.color() != null) {
                    yaml.set(path + "color", entry.color());
                }
                if (entry.thumbnail() != null) {
                    yaml.set(path + "thumbnail", entry.thumbnail());
                }
                if (entry.extension() != null && !entry.extension().isEmpty()) {
                    yaml.set(path + "extension", entry.extension());
                }
            }

            try {
                File parent = file.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                yaml.save(file);
            } catch (IOException e) {
                logger.log(Level.WARNING, "Failed to save " + file.getName(), e);
            }
        }
    }
}
