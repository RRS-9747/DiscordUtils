package me.rrs.discordutils.modules.status;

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
 * Lightweight YAML-backed store for pinned live-updating server status panels.
 */
public final class StatusPanelStore {

    public record StatusPanel(String messageId, String channelId) {
    }

    private final File file;
    private final Logger logger;
    private final Map<String, StatusPanel> panels = new ConcurrentHashMap<>();
    private final Object ioLock = new Object();

    public StatusPanelStore(File modulesDir, Logger logger) {
        this.file = new File(modulesDir, "status-data.yml");
        this.logger = logger;
    }

    public void load() {
        panels.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yaml.getConfigurationSection("panels");
        if (root == null) {
            return;
        }
        for (String msgId : root.getKeys(false)) {
            String channelId = root.getString(msgId + ".channelId", "");
            if (!channelId.isBlank()) {
                panels.put(msgId, new StatusPanel(msgId, channelId));
            }
        }
    }

    public void save(StatusPanel panel) {
        panels.put(panel.messageId(), panel);
        flush();
    }

    public void delete(String messageId) {
        if (panels.remove(messageId) != null) {
            flush();
        }
    }

    public Optional<StatusPanel> findByChannel(String channelId) {
        for (StatusPanel panel : panels.values()) {
            if (panel.channelId().equals(channelId)) {
                return Optional.of(panel);
            }
        }
        return Optional.empty();
    }

    public List<StatusPanel> findAll() {
        return new ArrayList<>(panels.values());
    }

    private void flush() {
        synchronized (ioLock) {
            YamlConfiguration yaml = new YamlConfiguration();
            for (StatusPanel panel : panels.values()) {
                yaml.set("panels." + panel.messageId() + ".channelId", panel.channelId());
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
