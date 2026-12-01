package me.rrs.discordutils.module;

import me.rrs.discordutils.DiscordUtils;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;

/**
 * Coordinates enabling, reloading, and disabling all registered plugin modules.
 */
public final class ModuleManager {

    private final DiscordUtils plugin;
    private final List<PluginModule> modules = new ArrayList<>();

    public ModuleManager(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    public void register(PluginModule module) {
        modules.add(module);
    }

    public List<PluginModule> getModules() {
        return Collections.unmodifiableList(modules);
    }

    public void enableEligibleModules() {
        for (PluginModule module : modules) {
            if (!module.shouldEnable()) {
                continue;
            }
            enableSafely(module);
        }
        syncSlashCommands();
    }

    public void reloadModules() {
        boolean slashCommandsChanged = false;

        for (PluginModule module : modules) {
            boolean desired = module.shouldEnable();
            boolean active = module.isEnabled();

            if (desired && !active) {
                enableSafely(module);
                slashCommandsChanged = true;
            } else if (!desired && active) {
                disableSafely(module);
                slashCommandsChanged = true;
            } else if (desired) {
                try {
                    module.reload();
                    slashCommandsChanged = true;
                } catch (Exception e) {
                    plugin.getLogger().log(Level.SEVERE, "Failed to reload module " + module.getDisplayName(), e);
                }
            }
        }

        if (slashCommandsChanged) {
            syncSlashCommands();
        }
    }

    public void disableAll() {
        for (int i = modules.size() - 1; i >= 0; i--) {
            PluginModule module = modules.get(i);
            if (module.isEnabled()) {
                disableSafely(module);
            }
        }
    }

    public void syncSlashCommands() {
        List<SlashCommandData> commands = new ArrayList<>();
        for (PluginModule module : modules) {
            if (module.isEnabled()) {
                commands.addAll(module.getSlashCommands());
            }
        }
        plugin.getBotManager().syncSlashCommands(commands);
    }

    private void enableSafely(PluginModule module) {
        try {
            module.enable();
            plugin.getLogger().info("Enabled module: " + module.getDisplayName());
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to enable module " + module.getDisplayName(), e);
        }
    }

    private void disableSafely(PluginModule module) {
        try {
            module.disable();
            plugin.getLogger().info("Disabled module: " + module.getDisplayName());
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Error while disabling module " + module.getDisplayName(), e);
        }
    }
}
