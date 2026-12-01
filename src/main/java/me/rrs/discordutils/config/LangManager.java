package me.rrs.discordutils.config;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.dejvokep.boostedyaml.settings.dumper.DumperSettings;
import dev.dejvokep.boostedyaml.settings.general.GeneralSettings;
import dev.dejvokep.boostedyaml.settings.loader.LoaderSettings;
import dev.dejvokep.boostedyaml.settings.updater.UpdaterSettings;
import me.rrs.discordutils.util.ColorUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.logging.Level;

/**
 * Multi-language message manager loading plugins/DiscordUtils/lang/<code >.yml
 * with automatic fallback to bundled lang/en.yml for any missing keys.
 */
public final class LangManager {

    private final JavaPlugin plugin;
    private final File langDir;
    private YamlDocument activeLang;
    private YamlDocument fallbackLang;
    private String currentCode = "en";

    public LangManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.langDir = new File(plugin.getDataFolder(), "lang");
    }

    public void load(String languageCode) {
        if (!langDir.exists()) {
            langDir.mkdirs();
        }
        String code = (languageCode == null || languageCode.isBlank())
                ? "en"
                : languageCode.trim().toLowerCase(Locale.ROOT);
        this.currentCode = code;

        // Always ensure lang/en.yml exists on disk as reference & fallback
        try (InputStream enStream = plugin.getResource("lang/en.yml")) {
            if (enStream != null) {
                this.fallbackLang = YamlDocument.create(
                        new File(langDir, "en.yml"),
                        enStream,
                        GeneralSettings.DEFAULT,
                        LoaderSettings.builder().setAutoUpdate(true).build(),
                        DumperSettings.DEFAULT,
                        UpdaterSettings.DEFAULT
                );
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to load lang/en.yml", e);
        }

        if ("en".equals(code)) {
            this.activeLang = this.fallbackLang;
            return;
        }

        File targetFile = new File(langDir, code + ".yml");
        try {
            InputStream bundled = plugin.getResource("lang/" + code + ".yml");
            if (bundled != null) {
                try (bundled) {
                    this.activeLang = YamlDocument.create(targetFile, bundled);
                }
            } else if (targetFile.isFile()) {
                this.activeLang = YamlDocument.create(targetFile);
            } else {
                plugin.getLogger().warning("Language file lang/" + code + ".yml not found; falling back to lang/en.yml.");
                this.activeLang = this.fallbackLang;
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to load lang/" + code + ".yml; falling back to en.yml.", e);
            this.activeLang = this.fallbackLang;
        }
    }

    public void reload(String languageCode) {
        load(languageCode);
    }

    public String getLanguageCode() {
        return currentCode;
    }

    /**
     * Resolves a localized string by dot-key and applies alternating key/value replacements.
     */
    public String get(String key, String... replacements) {
        String value = null;
        if (activeLang != null && activeLang.contains(key)) {
            value = activeLang.getString(key);
        }
        if ((value == null || value.isEmpty()) && fallbackLang != null && fallbackLang.contains(key)) {
            value = fallbackLang.getString(key);
        }
        if (value == null) {
            value = key;
        }
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            String placeholder = replacements[i];
            String replacement = replacements[i + 1] != null ? replacements[i + 1] : "";
            value = value.replace(placeholder, replacement);
        }
        return value;
    }

    public Component component(String key, String... replacements) {
        return ColorUtil.fromLegacy(get(key, replacements));
    }
}
