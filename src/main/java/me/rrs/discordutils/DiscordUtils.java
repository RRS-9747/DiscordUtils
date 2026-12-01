package me.rrs.discordutils;

import me.rrs.discordutils.command.DiscordUtilsCommand;
import me.rrs.discordutils.config.ConfigManager;
import me.rrs.discordutils.config.LangManager;
import me.rrs.discordutils.database.DatabaseManager;
import me.rrs.discordutils.discord.BotManager;
import me.rrs.discordutils.discord.PlayerResolver;
import me.rrs.discordutils.module.ModuleManager;
import me.rrs.discordutils.modules.bedwars.BedWars1058Module;
import me.rrs.discordutils.modules.bedwars.MBedWarsModule;
import me.rrs.discordutils.modules.bedwars.ScreamingBedWarsModule;
import me.rrs.discordutils.modules.chatsync.ChatSyncModule;
import me.rrs.discordutils.modules.integrations.IntegrationsModule;
import me.rrs.discordutils.modules.leaderboard.LeaderboardModule;
import me.rrs.discordutils.modules.profile.ProfileModule;
import me.rrs.discordutils.modules.rolesync.RoleSyncModule;
import me.rrs.discordutils.modules.status.ServerStatusModule;
import me.rrs.discordutils.scheduler.TaskScheduler;
import me.rrs.discordutils.util.UpdateChecker;
import org.bstats.bukkit.Metrics;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.util.logging.Level;

/**
 * Main entrypoint for DiscordUtils. Coordinates core services and module lifecycles.
 */
public final class DiscordUtils extends JavaPlugin {

    private static final int BSTATS_PLUGIN_ID = 19777;
    private static final long UPDATE_CHECK_INTERVAL_SECONDS = 30L * 60L;

    private TaskScheduler taskScheduler;
    private ConfigManager configManager;
    private LangManager langManager;
    private DatabaseManager databaseManager;
    private BotManager botManager;
    private PlayerResolver playerResolver;
    private ModuleManager moduleManager;
    private UpdateChecker updateChecker;

    @Override
    public void onEnable() {
        getLogger().info("");
        getLogger().info("    " + getPluginMeta().getName() + " v" + getPluginMeta().getVersion());
        getLogger().info("    Running on " + Bukkit.getName());
        getLogger().info("");

        this.taskScheduler = new TaskScheduler(this);
        this.configManager = new ConfigManager(this);
        this.langManager = new LangManager(this);
        this.databaseManager = new DatabaseManager(this);
        this.botManager = new BotManager(this);
        this.playerResolver = new PlayerResolver();
        this.moduleManager = new ModuleManager(this);
        this.updateChecker = new UpdateChecker(this);

        try {
            configManager.loadMainConfig();
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Failed to load config.yml. Disabling DiscordUtils.", e);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        langManager.load(configManager.getMainConfig().getString("Config.Language", "en"));

        // Initialize bStats safely in onEnable
        try {
            new Metrics(this, BSTATS_PLUGIN_ID);
        } catch (Exception e) {
            getLogger().log(Level.FINE, "bStats metrics unavailable: " + e.getMessage());
        }

        registerMainCommand();
        registerModules();

        // Schedule periodic GitHub update checks
        taskScheduler.runTimerAsync(updateChecker::checkForUpdates, 5L, UPDATE_CHECK_INTERVAL_SECONDS);

        // Initialize database and JDA asynchronously, then enable modules on the global region thread
        taskScheduler.runAsync(() -> {
            try {
                databaseManager.initialize(configManager.getMainConfig());
            } catch (Exception e) {
                getLogger().log(Level.SEVERE, "Failed to initialize database. Modules requiring storage will not start.", e);
                return;
            }

            boolean connected = botManager.connect(configManager.getMainConfig());
            if (!connected) {
                return;
            }

            taskScheduler.runGlobal(() -> {
                if (isEnabled()) {
                    moduleManager.enableEligibleModules();
                }
            });
        });
    }

    @Override
    public void onDisable() {
        if (moduleManager != null) {
            moduleManager.disableAll();
        }
        if (taskScheduler != null) {
            taskScheduler.cancelAll();
        }
        if (botManager != null) {
            botManager.shutdown();
        }
        if (databaseManager != null) {
            databaseManager.close();
        }
    }

    public void reloadPlugin() throws IOException {
        configManager.reloadAll();
        langManager.reload(configManager.getMainConfig().getString("Config.Language", "en"));
        botManager.updatePresence(configManager.getMainConfig());
        if (botManager.isConnected()) {
            moduleManager.reloadModules();
        }
    }

    private void registerMainCommand() {
        PluginCommand command = getCommand("discordutils");
        if (command != null) {
            DiscordUtilsCommand executor = new DiscordUtilsCommand(this);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }
    }

    private void registerModules() {
        moduleManager.register(new ProfileModule(this));
        moduleManager.register(new ChatSyncModule(this));
        moduleManager.register(new ServerStatusModule(this));
        moduleManager.register(new LeaderboardModule(this));
        moduleManager.register(new RoleSyncModule(this));
        moduleManager.register(new IntegrationsModule(this));
        moduleManager.register(new BedWars1058Module(this));
        moduleManager.register(new MBedWarsModule(this));
        moduleManager.register(new ScreamingBedWarsModule(this));
    }

    public TaskScheduler getTaskScheduler() {
        return taskScheduler;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public LangManager getLangManager() {
        return langManager;
    }

    public DatabaseManager getDatabaseManager() {
        return databaseManager;
    }

    public BotManager getBotManager() {
        return botManager;
    }

    public PlayerResolver getPlayerResolver() {
        return playerResolver;
    }

    public ModuleManager getModuleManager() {
        return moduleManager;
    }
}
