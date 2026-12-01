package me.rrs.discordutils.config;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.dejvokep.boostedyaml.dvs.Pattern;
import dev.dejvokep.boostedyaml.dvs.segment.Segment;
import dev.dejvokep.boostedyaml.settings.dumper.DumperSettings;
import dev.dejvokep.boostedyaml.settings.general.GeneralSettings;
import dev.dejvokep.boostedyaml.settings.loader.LoaderSettings;
import dev.dejvokep.boostedyaml.settings.updater.UpdaterSettings;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Centralized BoostedYAML loader and reload registry for main and module configs.
 */
public final class ConfigManager {

    private static final Pattern VERSION_PATTERN = new Pattern(
            Segment.range(1, Integer.MAX_VALUE),
            Segment.literal("."),
            Segment.range(0, 100)
    );

    private final JavaPlugin plugin;
    private final File modulesDir;
    private final Map<String, YamlDocument> loadedConfigs = new ConcurrentHashMap<>();
    private YamlDocument mainConfig;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.modulesDir = new File(plugin.getDataFolder(), "modules");
    }

    public void loadMainConfig() throws IOException {
        ensureDirectories();
        this.mainConfig = loadDocument(new File(plugin.getDataFolder(), "config.yml"), "config.yml");
        loadedConfigs.put("config.yml", this.mainConfig);
    }

    public YamlDocument loadModuleConfig(String outputFileName, String resourcePath) throws IOException {
        ensureDirectories();
        YamlDocument doc = loadDocument(new File(modulesDir, outputFileName), resourcePath);
        loadedConfigs.put("modules/" + outputFileName, doc);
        return doc;
    }

    public YamlDocument getMainConfig() {
        return mainConfig;
    }

    public File getModulesDir() {
        return modulesDir;
    }

    public void reloadAll() throws IOException {
        for (YamlDocument document : loadedConfigs.values()) {
            document.reload();
        }
    }

    private void ensureDirectories() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        if (!modulesDir.exists()) {
            modulesDir.mkdirs();
        }
    }

    private YamlDocument loadDocument(File targetFile, String resourcePath) throws IOException {
        InputStream defaults = plugin.getResource(resourcePath);
        if (defaults == null) {
            throw new IOException("Missing bundled default config resource: " + resourcePath);
        }
        return YamlDocument.create(
                targetFile,
                defaults,
                GeneralSettings.DEFAULT,
                LoaderSettings.builder().setAutoUpdate(true).build(),
                DumperSettings.DEFAULT,
                UpdaterSettings.builder()
                        .setAutoSave(true)
                        .setVersioning(VERSION_PATTERN, "Version")
                        .build()
        );
    }
}
