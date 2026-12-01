package me.rrs.discordutils.modules.status;

import me.rrs.discordutils.DiscordUtils;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles /status <view|setup|remove> slash commands and Online Players / Refresh buttons.
 */
public final class StatusSlashCommand extends ListenerAdapter {

    private static final long REFRESH_COOLDOWN_MS = 5_000L;

    private final DiscordUtils plugin;
    private final ServerStatusModule module;
    private final Map<String, Long> refreshCooldowns = new ConcurrentHashMap<>();

    public StatusSlashCommand(DiscordUtils plugin, ServerStatusModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        if (!event.getName().equalsIgnoreCase(module.getCommandName())) {
            return;
        }

        String sub = event.getSubcommandName();
        if (sub == null || sub.equalsIgnoreCase("view")) {
            handleView(event);
            return;
        }

        if (event.getMember() == null || !event.getMember().hasPermission(Permission.ADMINISTRATOR)) {
            event.reply("You need Administrator permission to manage pinned status panels.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        switch (sub.toLowerCase(Locale.ROOT)) {
            case "setup" -> handleSetup(event);
            case "remove" -> handleRemove(event);
            default -> event.reply("Unknown subcommand.").setEphemeral(true).queue();
        }
    }

    private void handleView(SlashCommandInteractionEvent event) {
        MessageEmbed embed = module.getEmbedBuilder().buildOnlineEmbed(module.getConfig());
        event.replyEmbeds(embed)
                .setComponents(module.getEmbedBuilder().buildOnlineButtons())
                .queue();
    }

    private void handleSetup(SlashCommandInteractionEvent event) {
        if (!(event.getChannel() instanceof GuildMessageChannel channel)) {
            event.reply("Status panels can only be created in guild text channels or threads.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        event.deferReply(true).queue(hook -> {
            MessageEmbed embed = module.getEmbedBuilder().buildOnlineEmbed(module.getConfig());
            channel.sendMessageEmbeds(embed)
                    .setComponents(module.getEmbedBuilder().buildOnlineButtons())
                    .queue(
                            msg -> plugin.getTaskScheduler().runAsync(() -> {
                                module.getStore().save(new StatusPanelStore.StatusPanel(msg.getId(), channel.getId()));
                                hook.editOriginal("Live server status panel created! (ID: `" + msg.getId() + "`)").queue();
                            }),
                            error -> hook.editOriginal("Failed to post status panel: " + error.getMessage()).queue()
                    );
        });
    }

    private void handleRemove(SlashCommandInteractionEvent event) {
        OptionMapping idOpt = event.getOption("message_id");
        String channelId = event.getChannel().getId();

        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            Optional<StatusPanelStore.StatusPanel> target;
            if (idOpt != null && !idOpt.getAsString().isBlank()) {
                String wantedId = idOpt.getAsString().trim();
                target = module.getStore().findAll().stream()
                        .filter(p -> p.messageId().equals(wantedId))
                        .findFirst();
            } else {
                target = module.getStore().findByChannel(channelId);
            }

            if (target.isEmpty()) {
                hook.editOriginal("No live status panel found in this channel (or for that message ID).").queue();
                return;
            }

            StatusPanelStore.StatusPanel panel = target.get();
            module.getStore().delete(panel.messageId());
            if (plugin.getBotManager().getJda() != null) {
                GuildMessageChannel channel = plugin.getBotManager().getJda()
                        .getChannelById(GuildMessageChannel.class, panel.channelId());
                if (channel != null) {
                    channel.deleteMessageById(panel.messageId()).queue(null, ignored -> {
                    });
                }
            }
            hook.editOriginal("Removed live server status panel (`" + panel.messageId() + "`).").queue();
        }));
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        String id = event.getComponentId();
        if (StatusEmbedBuilder.BTN_PLAYERS.equals(id)) {
            MessageEmbed playersEmbed = module.getEmbedBuilder().buildOnlinePlayersEmbed(module.getConfig());
            event.replyEmbeds(playersEmbed).setEphemeral(true).queue();
        } else if (StatusEmbedBuilder.BTN_GRAPH.equals(id)) {
            event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
                try {
                    String serverName = module.getConfig().getString("Server.Name", "Minecraft Server");
                    byte[] png = module.getGraphRenderer().renderGraph(serverName, module.getMetricsHistory().snapshot());
                    hook.sendFiles(net.dv8tion.jda.api.utils.FileUpload.fromData(png, "status-graph.png")).queue();
                } catch (Exception e) {
                    hook.editOriginal("Failed to render performance graph: " + e.getMessage()).queue();
                }
            }));
        } else if (StatusEmbedBuilder.BTN_HEALTH.equals(id)) {
            if (!canViewHealth(event)) {
                event.reply(plugin.getLangManager().get("status.health_no_permission"))
                        .setEphemeral(true)
                        .queue();
                return;
            }
            event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runGlobal(() -> {
                MessageEmbed health = module.getEmbedBuilder().buildServerHealthEmbed();
                hook.editOriginalEmbeds(health).queue();
            }));
        } else if (StatusEmbedBuilder.BTN_REFRESH.equals(id)) {
            String msgId = event.getMessageId();
            long now = System.currentTimeMillis();
            Long last = refreshCooldowns.get(msgId);
            if (last != null && (now - last) < REFRESH_COOLDOWN_MS) {
                long remaining = Math.max(1L, (REFRESH_COOLDOWN_MS - (now - last) + 999L) / 1000L);
                event.reply("Please wait **" + remaining + "s** before refreshing again.")
                        .setEphemeral(true)
                        .queue();
                return;
            }
            refreshCooldowns.put(msgId, now);

            MessageEmbed updated = module.getEmbedBuilder().buildOnlineEmbed(module.getConfig());
            event.editMessageEmbeds(updated)
                    .setComponents(module.getEmbedBuilder().buildOnlineButtons())
                    .queue();
        }
    }

    private boolean canViewHealth(ButtonInteractionEvent event) {
        if (event.getMember() == null) {
            return false;
        }
        if (event.getMember().hasPermission(Permission.ADMINISTRATOR)) {
            return true;
        }
        java.util.List<String> allowedRoles = module.getConfig().getStringList("Health.Allowed-Role-IDs");
        if (allowedRoles != null) {
            for (var role : event.getMember().getRoles()) {
                if (allowedRoles.contains(role.getId())) {
                    return true;
                }
            }
        }
        return false;
    }
}
