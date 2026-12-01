package me.rrs.discordutils.modules.rolesync;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.module.PluginModule;
import me.rrs.discordutils.scheduler.TaskScheduler;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.events.guild.member.GuildMemberRoleAddEvent;
import net.dv8tion.jda.api.events.guild.member.GuildMemberRoleRemoveEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.InteractionContextType;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Rank <-> Discord Role & Nickname Sync module.
 */
public final class RoleSyncModule implements PluginModule, Listener {

    private final DiscordUtils plugin;
    private YamlDocument config;
    private RoleSyncService syncService;
    private LuckPermsLiveHook luckPermsHook;
    private ListenerAdapter discordListener;
    private TaskScheduler.TaskHandle syncTask;
    private boolean enabled;

    public RoleSyncModule(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return "rolesync";
    }

    @Override
    public String getDisplayName() {
        return "RoleSync";
    }

    @Override
    public boolean shouldEnable() {
        return plugin.getConfigManager().getMainConfig().getBoolean("Modules.RoleSync", true);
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
            this.config = plugin.getConfigManager().loadModuleConfig("rolesync.yml", "rolesync.yml");
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load modules/rolesync.yml", e);
        }

        this.syncService = new RoleSyncService(plugin, this);
        this.luckPermsHook = new LuckPermsLiveHook(plugin, syncService);
        this.luckPermsHook.register();
        Bukkit.getPluginManager().registerEvents(this, plugin);

        this.discordListener = new ListenerAdapter() {
            @Override
            public void onGuildMemberRoleAdd(GuildMemberRoleAddEvent event) {
                if (syncService != null) {
                    syncService.handleDiscordRoleChange(event.getMember(), event.getRoles(), true);
                }
            }

            @Override
            public void onGuildMemberRoleRemove(GuildMemberRoleRemoveEvent event) {
                if (syncService != null) {
                    syncService.handleDiscordRoleChange(event.getMember(), event.getRoles(), false);
                }
            }

            @Override
            public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
                if (!event.getName().equalsIgnoreCase(getCommandName())) {
                    return;
                }
                handleSyncCommand(event);
            }
        };
        plugin.getBotManager().registerListener(discordListener);

        long interval = Math.max(60L, config.getLong("Sync-Interval-Seconds", 300L));
        this.syncTask = plugin.getTaskScheduler().runTimerAsync(syncService::syncAllOnlinePlayers, 30L, interval);
        this.enabled = true;
    }

    @Override
    public void disable() {
        if (!enabled) {
            return;
        }
        if (syncTask != null) {
            syncTask.cancel();
            syncTask = null;
        }
        if (luckPermsHook != null) {
            luckPermsHook.unregister();
            luckPermsHook = null;
        }
        HandlerList.unregisterAll(this);
        if (discordListener != null) {
            plugin.getBotManager().unregisterListener(discordListener);
            discordListener = null;
        }
        this.syncService = null;
        this.enabled = false;
    }

    @Override
    public void reload() {
        disable();
        enable();
    }

    @Override
    public List<SlashCommandData> getSlashCommands() {
        return List.of(
                Commands.slash(getCommandName(), "Sync your Minecraft rank & nickname with Discord")
                        .addOption(OptionType.STRING, "player", "Minecraft player to sync (Administrators only)", false)
                        .setContexts(InteractionContextType.GUILD)
        );
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (!enabled || syncService == null || config == null || !config.getBoolean("Sync-On-Join", true)) {
            return;
        }
        Player player = event.getPlayer();
        plugin.getTaskScheduler().runAsync(() -> syncService.syncPlayer(player, null));
    }

    private void handleSyncCommand(SlashCommandInteractionEvent event) {
        OptionMapping targetOpt = event.getOption("player");
        OfflinePlayer target;

        if (targetOpt != null) {
            if (event.getMember() == null || !event.getMember().hasPermission(Permission.ADMINISTRATOR)) {
                event.reply(plugin.getLangManager().get("common.no_permission")).setEphemeral(true).queue();
                return;
            }
            String name = targetOpt.getAsString().trim();
            Player online = Bukkit.getPlayerExact(name);
            target = online != null ? online : Bukkit.getOfflinePlayerIfCached(name);
            if (target == null) {
                event.reply(plugin.getLangManager().get("common.player_not_played", "player", name))
                        .setEphemeral(true).queue();
                return;
            }
        } else {
            target = plugin.getPlayerResolver().resolveLinkedPlayer(event.getUser().getId()).orElse(null);
            if (target == null) {
                event.reply(plugin.getLangManager().get("common.account_not_linked")).setEphemeral(true).queue();
                return;
            }
        }

        OfflinePlayer finalTarget = target;
        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() ->
                syncService.syncPlayer(finalTarget, outcome -> hook.editOriginal(
                        (outcome.success() ? "✅ " : "⚠️ ") + outcome.summary()
                ).queue())
        ));
    }

    public String getCommandName() {
        if (config == null) {
            return "sync";
        }
        String raw = config.getString("Command", "sync");
        return (raw == null || raw.isBlank()) ? "sync" : raw.trim().toLowerCase(Locale.ROOT);
    }

    public YamlDocument getConfig() {
        return config;
    }

    public RoleSyncService getSyncService() {
        return syncService;
    }
}
