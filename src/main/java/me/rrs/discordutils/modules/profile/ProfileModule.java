package me.rrs.discordutils.modules.profile;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.module.PluginModule;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.interactions.InteractionContextType;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Interactive multi-category player profile module supporting both sleek PNG Cards
 * and Rich Discord Embeds, backed by SQL storage, offline stat snapshots (excluding live-only stats),
 * player bios, custom fonts, progress bars, and badges.
 */
public final class ProfileModule implements PluginModule, Listener {

    private final DiscordUtils plugin;
    private YamlDocument config;
    private ProfileRepository repository;
    private ProfileCardRenderer cardRenderer;
    private ProfileSlashCommand slashCommand;
    private boolean enabled;

    public ProfileModule(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return "profile";
    }

    @Override
    public String getDisplayName() {
        return "Profile";
    }

    @Override
    public boolean shouldEnable() {
        return plugin.getConfigManager().getMainConfig().getBoolean("Modules.Profile", true);
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void enable() {
        if (enabled) {
            return;
        }
        try {
            this.config = plugin.getConfigManager().loadModuleConfig("profile.yml", "profile.yml");
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load modules/profile.yml", e);
        }

        this.repository = new ProfileRepository(plugin.getDatabaseManager(), plugin.getLogger());
        this.repository.initialize();
        this.cardRenderer = new ProfileCardRenderer(plugin.getDataFolder(), plugin.getLogger());

        PluginCommand mcCommand = plugin.getCommand("profile");
        if (mcCommand != null) {
            ProfileCommand executor = new ProfileCommand(plugin, this);
            mcCommand.setExecutor(executor);
            mcCommand.setTabCompleter(executor);
        }

        this.slashCommand = new ProfileSlashCommand(plugin, this);
        plugin.getBotManager().registerListener(slashCommand);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        this.enabled = true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (!enabled || config == null || repository == null || !config.getBoolean("Snapshot-Cache.Enabled", true)) {
            return;
        }
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        List<ProfileStat> stats = repository.getAllCached();
        if (stats.isEmpty()) {
            return;
        }

        Map<String, String> snapshot = new HashMap<>();
        for (ProfileStat stat : stats) {
            if (ProfileEmbedRenderer.isSnapshotExcluded(stat.placeholder(), config)) {
                continue;
            }
            String value = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, stat.placeholder())).trim();
            if (!value.isEmpty() && !value.matches("^%.*%$")) {
                snapshot.put(stat.category() + ":" + stat.title(), value);
            }
        }
        if (!snapshot.isEmpty()) {
            plugin.getTaskScheduler().runAsync(() -> repository.saveSnapshots(uuid, snapshot));
        }
    }

    @Override
    public void reload() {
        if (cardRenderer != null) {
            cardRenderer.clearBackgroundCache();
        }
        if (repository != null) {
            plugin.getTaskScheduler().runAsync(() -> {
                repository.refreshCache();
                repository.refreshThemes();
                repository.refreshBios();
            });
        }
    }

    @Override
    public void disable() {
        if (!enabled) {
            return;
        }
        HandlerList.unregisterAll(this);
        if (slashCommand != null) {
            plugin.getBotManager().unregisterListener(slashCommand);
            slashCommand = null;
        }
        this.enabled = false;
    }

    @Override
    public List<SlashCommandData> getSlashCommands() {
        SlashCommandData profileCmd = plugin.getPlayerResolver()
                .buildPlayerLookupCommand(getCommandName(), "Show interactive player profile card & stats")
                .addOptions(new OptionData(OptionType.STRING, "category", "Profile category tab to open", false)
                        .setAutoComplete(true));

        SlashCommandData compareCmd = Commands.slash(getCompareCommandName(), "Compare two Minecraft players side-by-side")
                .addOption(OptionType.STRING, "player1", "First Minecraft username", true)
                .addOption(OptionType.STRING, "player2", "Second Minecraft username", true)
                .addOptions(new OptionData(OptionType.STRING, "category", "Category tab to compare", false)
                        .setAutoComplete(true))
                .setContexts(InteractionContextType.GUILD);

        return List.of(profileCmd, compareCmd);
    }

    public String getCommandName() {
        if (config == null) {
            return "profile";
        }
        String raw = config.getString("Command", "profile");
        return (raw != null && !raw.isBlank()) ? raw.trim().toLowerCase(Locale.ROOT) : "profile";
    }

    public String getCompareCommandName() {
        if (config == null) {
            return "compare";
        }
        String raw = config.getString("Compare-Command", "compare");
        return (raw != null && !raw.isBlank()) ? raw.trim().toLowerCase(Locale.ROOT) : "compare";
    }

    public YamlDocument getConfig() {
        return config;
    }

    public ProfileRepository getRepository() {
        return repository;
    }

    public ProfileCardRenderer getCardRenderer() {
        return cardRenderer;
    }
}
