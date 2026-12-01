package me.rrs.discordutils.modules.status;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.module.PluginModule;
import me.rrs.discordutils.scheduler.TaskScheduler;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorHandler;
import net.dv8tion.jda.api.interactions.InteractionContextType;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import net.dv8tion.jda.api.requests.ErrorResponse;

import java.awt.Color;
import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Live Server Status panel, Start/Stop alerts, and PlaceholderAPI-powered rotating bot activity.
 */
public final class ServerStatusModule implements PluginModule {

    private final DiscordUtils plugin;
    private YamlDocument config;
    private StatusPanelStore store;
    private StatusEmbedBuilder embedBuilder;
    private StatusMetricsHistory metricsHistory;
    private StatusGraphRenderer graphRenderer;
    private StatusSlashCommand slashCommand;
    private TaskScheduler.TaskHandle panelRefreshTask;
    private TaskScheduler.TaskHandle activityRotationTask;
    private TaskScheduler.TaskHandle metricsSampleTask;
    private TaskScheduler.TaskHandle voiceCounterTask;
    private final AtomicInteger activityIndex = new AtomicInteger(0);
    private volatile int lastPanelHash = 0;
    private boolean enabled;

    public ServerStatusModule(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return "serverstatus";
    }

    @Override
    public String getDisplayName() {
        return "ServerStatus";
    }

    @Override
    public boolean shouldEnable() {
        return plugin.getConfigManager().getMainConfig().getBoolean("Modules.ServerStatus", true);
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
            this.config = plugin.getConfigManager().loadModuleConfig("status.yml", "status.yml");
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load modules/status.yml", e);
        }

        this.store = new StatusPanelStore(plugin.getConfigManager().getModulesDir(), plugin.getLogger());
        this.store.load();
        this.embedBuilder = new StatusEmbedBuilder();
        this.metricsHistory = new StatusMetricsHistory();
        this.graphRenderer = new StatusGraphRenderer();
        this.slashCommand = new StatusSlashCommand(plugin, this);

        recordMetricsSample();
        plugin.getBotManager().registerListener(slashCommand);
        scheduleTasks();
        sendLifecycleAlert(true);
        this.enabled = true;
    }

    @Override
    public void reload() {
        if (store != null) {
            store.load();
        }
        scheduleTasks();
    }

    @Override
    public void disable() {
        if (!enabled) {
            return;
        }
        cancelTasks();
        markPanelsOfflineSync();
        sendLifecycleAlert(false);

        if (slashCommand != null) {
            plugin.getBotManager().unregisterListener(slashCommand);
            slashCommand = null;
        }
        this.enabled = false;
    }

    @Override
    public List<SlashCommandData> getSlashCommands() {
        return List.of(
                Commands.slash(getCommandName(), "View or manage live Minecraft server status")
                        .addSubcommands(
                                new SubcommandData("view", "View live server status, TPS, uptime, and online players"),
                                new SubcommandData("setup", "[Admin] Post a pinned auto-updating status panel in this channel"),
                                new SubcommandData("remove", "[Admin] Remove a pinned status panel")
                                        .addOption(OptionType.STRING, "message_id", "Optional panel message ID (defaults to this channel)", false)
                        )
                        .setContexts(InteractionContextType.GUILD)
        );
    }

    private void scheduleTasks() {
        cancelTasks();

        long panelInterval = Math.max(15L, config.getLong("Update-Interval", 30L));
        this.panelRefreshTask = plugin.getTaskScheduler().runTimerAsync(this::refreshAllPanels, 3L, panelInterval);

        // Record player/TPS sample every 15 minutes for the 24h trend graph
        this.metricsSampleTask = plugin.getTaskScheduler().runTimerAsync(this::recordMetricsSample, 900L, 900L);

        if (config.getBoolean("Dynamic-Activity.Enabled", true)) {
            long activityInterval = Math.max(15L, config.getLong("Dynamic-Activity.Interval", 30L));
            this.activityRotationTask = plugin.getTaskScheduler().runTimerAsync(this::rotateBotActivity, 2L, activityInterval);
        }

        if (config.getBoolean("Voice-Counters.Enabled", false)) {
            long vcInterval = Math.max(600L, config.getLong("Voice-Counters.Interval", 600L));
            this.voiceCounterTask = plugin.getTaskScheduler().runTimerAsync(this::updateVoiceCounters, 15L, vcInterval);
        }
    }

    private void cancelTasks() {
        if (panelRefreshTask != null) {
            panelRefreshTask.cancel();
            panelRefreshTask = null;
        }
        if (activityRotationTask != null) {
            activityRotationTask.cancel();
            activityRotationTask = null;
        }
        if (metricsSampleTask != null) {
            metricsSampleTask.cancel();
            metricsSampleTask = null;
        }
        if (voiceCounterTask != null) {
            voiceCounterTask.cancel();
            voiceCounterTask = null;
        }
    }

    private void recordMetricsSample() {
        if (metricsHistory != null && embedBuilder != null) {
            metricsHistory.record(org.bukkit.Bukkit.getOnlinePlayers().size(), embedBuilder.rawTps(), embedBuilder.rawMspt());
        }
    }

    private void updateVoiceCounters() {
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null || config == null) {
            return;
        }
        List<?> counters = config.getList("Voice-Counters.Channels");
        if (counters == null || counters.isEmpty()) {
            return;
        }
        for (Object raw : counters) {
            if (!(raw instanceof Map<?, ?> map)) {
                continue;
            }
            String channelId = map.containsKey("Channel-ID") ? String.valueOf(map.get("Channel-ID")).trim() : "";
            String format = map.containsKey("Format") ? String.valueOf(map.get("Format")) : "";
            if (channelId.isEmpty() || format.isBlank()) {
                continue;
            }
            var vc = jda.getVoiceChannelById(channelId);
            if (vc == null) {
                continue;
            }
            String newName = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(null,
                    embedBuilder.applyActivityPlaceholders(format, config))).trim();
            if (newName.isBlank() || newName.equals(vc.getName())) {
                continue;
            }
            if (newName.length() > 100) {
                newName = newName.substring(0, 100);
            }
            vc.getManager().setName(newName).queue(null, ignored -> {
            });
        }
    }

    private void refreshAllPanels() {
        if (!enabled || store == null) {
            return;
        }
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null) {
            return;
        }

        List<StatusPanelStore.StatusPanel> panels = store.findAll();
        if (panels.isEmpty()) {
            return;
        }

        MessageEmbed embed = embedBuilder.buildOnlineEmbed(config);
        // Smart Diff-Skip: avoid redundant Discord edits if displayed metrics haven't changed
        StringBuilder hashInput = new StringBuilder();
        for (MessageEmbed.Field f : embed.getFields()) {
            hashInput.append(f.getName()).append('=').append(f.getValue()).append(';');
        }
        int hash = hashInput.toString().hashCode();
        if (hash == lastPanelHash) {
            return;
        }
        lastPanelHash = hash;
        for (StatusPanelStore.StatusPanel panel : panels) {
            GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, panel.channelId());
            if (channel == null) {
                continue;
            }
            channel.editMessageEmbedsById(panel.messageId(), embed)
                    .setComponents(embedBuilder.buildOnlineButtons())
                    .queue(
                            null,
                            new ErrorHandler().handle(ErrorResponse.UNKNOWN_MESSAGE, ignored -> {
                                plugin.getLogger().warning("Status panel message " + panel.messageId() + " was deleted; removing from status-data.yml.");
                                store.delete(panel.messageId());
                            })
                    );
        }
    }

    private void markPanelsOfflineSync() {
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null || store == null) {
            return;
        }
        List<StatusPanelStore.StatusPanel> panels = store.findAll();
        if (panels.isEmpty()) {
            return;
        }
        MessageEmbed offlineEmbed = embedBuilder.buildOfflineEmbed(config);
        for (StatusPanelStore.StatusPanel panel : panels) {
            GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, panel.channelId());
            if (channel == null) {
                continue;
            }
            try {
                channel.editMessageEmbedsById(panel.messageId(), offlineEmbed)
                        .setComponents(Collections.emptyList())
                        .complete();
            } catch (Exception ignored) {
            }
        }
    }

    private void rotateBotActivity() {
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null || config == null) {
            return;
        }
        List<?> entries = config.getList("Dynamic-Activity.Entries");
        if (entries == null || entries.isEmpty()) {
            return;
        }

        int idx = Math.floorMod(activityIndex.getAndIncrement(), entries.size());
        Object raw = entries.get(idx);
        if (!(raw instanceof Map<?, ?> map)) {
            return;
        }

        String rawType = map.containsKey("Type") ? String.valueOf(map.get("Type")) : "PLAYING";
        String rawText = map.containsKey("Text") ? String.valueOf(map.get("Text")) : "";
        if (rawText.isBlank()) {
            return;
        }

        String rendered = embedBuilder.applyActivityPlaceholders(rawText, config);
        rendered = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(null, rendered)).trim();
        if (rendered.isBlank()) {
            return;
        }

        Activity.ActivityType type = Activity.ActivityType.PLAYING;
        try {
            type = Activity.ActivityType.valueOf(rawType.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
        }
        jda.getPresence().setActivity(Activity.of(type, rendered));
    }

    private void sendLifecycleAlert(boolean starting) {
        if (config == null || !config.getBoolean("Alerts.Enabled", false)) {
            return;
        }
        String channelId = config.getString("Alerts.Channel-ID", "");
        if (channelId == null || channelId.isBlank()) {
            return;
        }
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null) {
            return;
        }
        GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, channelId.trim());
        if (channel == null) {
            return;
        }

        String prefix = starting ? "Alerts.Start." : "Alerts.Stop.";
        String serverName = config.getString("Server.Name", "Minecraft Server");
        String title = config.getString(prefix + "Title", starting ? "🟢 Server Started" : "🔴 Server Stopped")
                .replace("{server}", serverName);
        String desc = config.getString(prefix + "Description",
                        starting ? "**{server}** is now online and ready to join!" : "**{server}** is shutting down.")
                .replace("{server}", serverName);
        Color color = ColorUtil.parseColor(config.getString(prefix + "Color"), starting ? new Color(0x22C55E) : new Color(0xEF4444));

        MessageEmbed embed = new EmbedBuilder()
                .setTitle(title)
                .setDescription(desc)
                .setColor(color)
                .setTimestamp(Instant.now())
                .build();

        if (starting) {
            channel.sendMessageEmbeds(embed).queue();
        } else {
            try {
                channel.sendMessageEmbeds(embed).complete();
            } catch (Exception ignored) {
            }
        }
    }

    public String getCommandName() {
        if (config == null) {
            return "status";
        }
        String raw = config.getString("Command", "status");
        return (raw != null && !raw.isBlank()) ? raw.trim().toLowerCase(Locale.ROOT) : "status";
    }

    public YamlDocument getConfig() {
        return config;
    }

    public StatusPanelStore getStore() {
        return store;
    }

    public StatusEmbedBuilder getEmbedBuilder() {
        return embedBuilder;
    }

    public StatusMetricsHistory getMetricsHistory() {
        return metricsHistory;
    }

    public StatusGraphRenderer getGraphRenderer() {
        return graphRenderer;
    }
}
