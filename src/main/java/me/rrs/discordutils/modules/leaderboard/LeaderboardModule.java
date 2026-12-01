package me.rrs.discordutils.modules.leaderboard;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.module.PluginModule;
import me.rrs.discordutils.modules.leaderboard.provider.AjLeaderboardsProvider;
import me.rrs.discordutils.modules.leaderboard.provider.LeaderboardTimeframe;
import me.rrs.discordutils.scheduler.TaskScheduler;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.UserSnowflake;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.interactions.InteractionContextType;
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import us.ajg0702.leaderboards.LeaderboardPlugin;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hybrid Discord leaderboard module powered exclusively by ajLeaderboards with zero SQL DB tables:
 * - Player /top command (on-demand lookup with timeframe dropdown, pagination, and personal rank)
 * - Admin /leaderboard <setup|list|remove> live-updating fixed channel embeds (persisted in YAML)
 */
public final class LeaderboardModule implements PluginModule {

    private final DiscordUtils plugin;
    private YamlDocument config;
    private AjLeaderboardsProvider ajProvider;
    private LeaderboardStore store;
    private LeaderboardRenderer renderer;
    private LeaderboardSlashCommand slashCommand;
    private TaskScheduler.TaskHandle refreshTask;
    private final Map<String, Set<String>> awardedRoleHolders = new ConcurrentHashMap<>();
    private boolean enabled;

    public LeaderboardModule(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return "leaderboard";
    }

    @Override
    public String getDisplayName() {
        return "Leaderboard";
    }

    @Override
    public boolean shouldEnable() {
        return plugin.getConfigManager().getMainConfig().getBoolean("Modules.Leaderboard", true)
                && Bukkit.getPluginManager().isPluginEnabled("ajLeaderboards");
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

        Plugin rawPlugin = Bukkit.getPluginManager().getPlugin("ajLeaderboards");
        if (!(rawPlugin instanceof LeaderboardPlugin ajPlugin)) {
            throw new IllegalStateException("ajLeaderboards plugin instance is not available.");
        }

        try {
            this.config = plugin.getConfigManager().loadModuleConfig("leaderboard.yml", "leaderboard.yml");
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load modules/leaderboard.yml", e);
        }

        this.ajProvider = new AjLeaderboardsProvider(ajPlugin, plugin.getLogger());
        this.store = new LeaderboardStore(plugin.getConfigManager().getModulesDir(), plugin.getLogger());
        this.store.load();

        this.renderer = new LeaderboardRenderer(plugin, this);
        this.slashCommand = new LeaderboardSlashCommand(plugin, this);
        plugin.getBotManager().registerListener(slashCommand);

        scheduleRefreshTask();
        this.enabled = true;
    }

    @Override
    public void reload() {
        if (store != null) {
            store.load();
        }
        if (renderer != null) {
            renderer.clearCache();
        }
        scheduleRefreshTask();
    }

    @Override
    public void disable() {
        if (!enabled) {
            return;
        }
        cancelRefreshTask();
        if (slashCommand != null) {
            plugin.getBotManager().unregisterListener(slashCommand);
            slashCommand = null;
        }
        this.ajProvider = null;
        this.enabled = false;
    }

    @Override
    public List<SlashCommandData> getSlashCommands() {
        OptionData timeframeChoices = new OptionData(OptionType.STRING, "timeframe", "Filter by timeframe (Default: All-Time)", false)
                .addChoice("All-Time", "alltime")
                .addChoice("Monthly", "monthly")
                .addChoice("Weekly", "weekly")
                .addChoice("Daily", "daily")
                .addChoice("Yearly", "yearly")
                .addChoice("Hourly", "hourly");

        OptionData topTimeframeChoices = new OptionData(OptionType.STRING, "timeframe", "Filter by timeframe (Default: All-Time)", false)
                .addChoice("All-Time", "alltime")
                .addChoice("Monthly", "monthly")
                .addChoice("Weekly", "weekly")
                .addChoice("Daily", "daily");

        SlashCommandData topCommand = Commands.slash(getTopCommandName(), "View server leaderboards and your personal rank")
                .addOptions(
                        new OptionData(OptionType.STRING, "board", "Board name from ajLeaderboards", true).setAutoComplete(true),
                        topTimeframeChoices,
                        new OptionData(OptionType.INTEGER, "page", "Page number to start on", false).setRequiredRange(1, 100)
                )
                .setContexts(InteractionContextType.GUILD);

        SlashCommandData adminCommand = Commands.slash("leaderboard", "Manage live-updating leaderboards for the server")
                .addSubcommands(
                        new SubcommandData("setup", "Create a new live-updating leaderboard embed")
                                .addOption(OptionType.STRING, "title", "Leaderboard title (e.g. BedWars Kills)", true)
                                .addOptions(new OptionData(OptionType.STRING, "board", "Board name from ajLeaderboards", true).setAutoComplete(true))
                                .addOptions(new OptionData(OptionType.STRING, "type", "Static list or interactive pages", true)
                                        .addChoice("Static List (Fixed amount)", "static")
                                        .addChoice("Interactive Pages (Next/Prev Buttons)", "infinity"))
                                .addOptions(new OptionData(OptionType.INTEGER, "amount", "Players shown (per page for Interactive, 1-25)", true)
                                        .setRequiredRange(1, 25))
                                .addOptions(timeframeChoices)
                                .addOption(OptionType.STRING, "color", "Custom hex or named color (e.g. #FFD700 or GOLD)", false)
                                .addOption(OptionType.STRING, "thumbnail", "Direct URL to an image/icon", false)
                                .addOption(OptionType.STRING, "extension", "Suffix added after scores (e.g. coins)", false),
                        new SubcommandData("hub", "Create a Multi-Board Hub embed with a board switcher dropdown")
                                .addOption(OptionType.STRING, "title", "Hub title (e.g. Server Leaderboards)", false)
                                .addOptions(new OptionData(OptionType.INTEGER, "amount", "Players shown per board (1-25)", false)
                                        .setRequiredRange(1, 25)),
                        new SubcommandData("list", "List all active live-updating leaderboards"),
                        new SubcommandData("remove", "Remove a live-updating leaderboard by its message ID")
                                .addOption(OptionType.STRING, "message_id", "Message ID from /leaderboard list", true)
                )
                .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.ADMINISTRATOR))
                .setContexts(InteractionContextType.GUILD);

        return List.of(topCommand, adminCommand);
    }

    private void scheduleRefreshTask() {
        cancelRefreshTask();
        long intervalSeconds = Math.max(15L, config.getLong("Update-Interval", 60L));
        this.refreshTask = plugin.getTaskScheduler().runTimerAsync(this::refreshAllLeaderboards, 5L, intervalSeconds);
    }

    private void cancelRefreshTask() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
    }

    private void refreshAllLeaderboards() {
        if (!enabled || store == null || renderer == null) {
            return;
        }
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null) {
            return;
        }

        for (LeaderboardEntry entry : store.findAll()) {
            if (entry.channelId() == null || entry.channelId().isBlank()) {
                continue;
            }
            GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, entry.channelId());
            if (channel == null) {
                continue;
            }
            renderer.updateChannelMessage(channel, entry, false);
        }

        syncRoleRewards(jda);
    }

    private void syncRoleRewards(JDA jda) {
        if (config == null || ajProvider == null || !config.getBoolean("Role-Rewards.Enabled", false)) {
            return;
        }
        List<?> entries = config.getList("Role-Rewards.Entries");
        if (entries == null || entries.isEmpty()) {
            return;
        }

        for (Object raw : entries) {
            if (!(raw instanceof Map<?, ?> map)) {
                continue;
            }
            String guildId = map.containsKey("Guild-ID") ? String.valueOf(map.get("Guild-ID")).trim() : "";
            String roleId = map.containsKey("Role-ID") ? String.valueOf(map.get("Role-ID")).trim() : "";
            String board = map.containsKey("Board") ? String.valueOf(map.get("Board")).trim() : "";
            if (guildId.isEmpty() || roleId.isEmpty() || board.isEmpty()) {
                continue;
            }

            int topN = 1;
            if (map.containsKey("Top-N")) {
                try {
                    topN = Math.max(1, Math.min(25, Integer.parseInt(String.valueOf(map.get("Top-N")))));
                } catch (NumberFormatException ignored) {
                }
            }
            LeaderboardTimeframe tf = LeaderboardTimeframe.fromId(
                    map.containsKey("Timeframe") ? String.valueOf(map.get("Timeframe")) : "alltime"
            );

            Guild guild = jda.getGuildById(guildId);
            if (guild == null) {
                continue;
            }
            Role role = guild.getRoleById(roleId);
            if (role == null || !guild.getSelfMember().canInteract(role)) {
                continue;
            }

            List<UUID> topUuids = ajProvider.getTopUuids(board, tf, topN);
            Set<String> desiredDiscordIds = new HashSet<>();
            for (UUID uuid : topUuids) {
                plugin.getPlayerResolver().resolveDiscordId(uuid).ifPresent(desiredDiscordIds::add);
            }

            String rewardKey = guildId + ":" + roleId;
            Set<String> previous = awardedRoleHolders.getOrDefault(rewardKey, Set.of());

            for (String addId : desiredDiscordIds) {
                if (!previous.contains(addId)) {
                    guild.addRoleToMember(UserSnowflake.fromId(addId), role).queue(null, ignored -> {
                    });
                }
            }
            for (String removeId : previous) {
                if (!desiredDiscordIds.contains(removeId)) {
                    guild.removeRoleFromMember(UserSnowflake.fromId(removeId), role).queue(null, ignored -> {
                    });
                }
            }
            awardedRoleHolders.put(rewardKey, desiredDiscordIds);
        }
    }

    public String getTopCommandName() {
        if (config == null) {
            return "top";
        }
        String raw = config.getString("Top-Command.Name", "top");
        return (raw != null && !raw.isBlank()) ? raw.trim().toLowerCase(Locale.ROOT) : "top";
    }

    public YamlDocument getConfig() {
        return config;
    }

    public AjLeaderboardsProvider getAjProvider() {
        return ajProvider;
    }

    public LeaderboardStore getStore() {
        return store;
    }

    public LeaderboardRenderer getRenderer() {
        return renderer;
    }
}
