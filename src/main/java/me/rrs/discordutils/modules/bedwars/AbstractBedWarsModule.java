package me.rrs.discordutils.modules.bedwars;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.discord.PlayerResolver;
import me.rrs.discordutils.module.PluginModule;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.buttons.ButtonStyle;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.utils.FileUpload;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.awt.Color;
import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared base class for BedWars plugin integrations (BedWars1058, MBedWars,
 * ScreamingBedWars)
 * with auto-computed ratios, PNG Card <-> Embed toggle, and Live Match Result
 * Feed embeds.
 */
public abstract class AbstractBedWarsModule implements PluginModule {

    private static final String BTN_TOGGLE_PREFIX = "bw_toggle_";
    private static final long SESSION_TTL_MS = 30L * 60L * 1000L;

    private record BedWarsViewSession(
            OfflinePlayer player,
            String fkdr,
            String wlr,
            String kdr,
            String winRate,
            Map<String, String> cardStats,
            MessageEmbed embed,
            boolean cardMode,
            long touchedAt) {
        BedWarsViewSession toggle() {
            return new BedWarsViewSession(player, fkdr, wlr, kdr, winRate, cardStats, embed, !cardMode,
                    System.currentTimeMillis());
        }
    }

    protected final DiscordUtils plugin;
    protected YamlDocument config;
    private BedWarsCardRenderer cardRenderer;
    private ListenerAdapter slashListener;
    private final Map<String, BedWarsViewSession> sessions = new ConcurrentHashMap<>();
    private boolean enabled;

    protected AbstractBedWarsModule(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    protected abstract String getDependencyPluginName();

    protected abstract String getConfigFileName();

    protected abstract String getConfigResourceName();

    protected abstract void onModuleEnable();

    protected abstract void onModuleDisable();

    protected abstract void handleStatsCommand(SlashCommandInteractionEvent event, OfflinePlayer player,
            YamlDocument config);

    @Override
    public boolean shouldEnable() {
        return plugin.getConfigManager().getMainConfig().getBoolean("Modules.BedWars", false)
                && Bukkit.getPluginManager().isPluginEnabled(getDependencyPluginName());
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public final void enable() {
        if (enabled) {
            return;
        }
        try {
            this.config = plugin.getConfigManager().loadModuleConfig(getConfigFileName(), getConfigResourceName());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load modules/" + getConfigFileName(), e);
        }

        this.cardRenderer = new BedWarsCardRenderer(plugin.getDataFolder(), plugin.getLogger());
        onModuleEnable();

        this.slashListener = new ListenerAdapter() {
            @Override
            public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
                if (config == null) {
                    return;
                }
                String commandName = config.getString("Command", "bedwars");
                if (!event.getName().equalsIgnoreCase(commandName)) {
                    return;
                }
                OfflinePlayer player = plugin.getPlayerResolver().resolvePlayer(event);
                if (player == null) {
                    return;
                }
                handleStatsCommand(event, player, config);
            }

            @Override
            public void onButtonInteraction(ButtonInteractionEvent event) {
                String id = event.getComponentId();
                if (!id.startsWith(BTN_TOGGLE_PREFIX)) {
                    return;
                }
                if (config == null || !"BOTH".equalsIgnoreCase(config.getString("Display-Mode", "BOTH").trim())) {
                    event.reply("Switching display views is disabled by the server administrator.").setEphemeral(true)
                            .queue();
                    return;
                }
                String token = id.substring(BTN_TOGGLE_PREFIX.length());
                BedWarsViewSession session = sessions.get(token);
                if (session == null) {
                    event.reply(plugin.getLangManager().get("common.session_expired")).setEphemeral(true).queue();
                    return;
                }
                BedWarsViewSession updated = session.toggle();
                sessions.put(token, updated);
                event.deferEdit()
                        .queue(hook -> plugin.getTaskScheduler().runAsync(() -> renderSession(hook, token, updated)));
            }
        };
        plugin.getBotManager().registerListener(slashListener);
        this.enabled = true;
    }

    @Override
    public final void disable() {
        if (!enabled) {
            return;
        }
        if (slashListener != null) {
            plugin.getBotManager().unregisterListener(slashListener);
            slashListener = null;
        }
        onModuleDisable();
        this.enabled = false;
    }

    @Override
    public List<SlashCommandData> getSlashCommands() {
        String cmdName = config.getString("Command", "bedwars");
        return List.of(plugin.getPlayerResolver().buildPlayerLookupCommand(cmdName, "Show BedWars player stats"));
    }

    protected void sendStatsView(InteractionHook hook, OfflinePlayer player, YamlDocument cfg,
            String fkdr, String wlr, String kdr, String winRate,
            Map<String, String> cardStats, EmbedBuilder embedBuilder) {
        boolean defaultCard = !"EMBED".equalsIgnoreCase(cfg.getString("Display-Mode", "BOTH").trim());
        long cutoff = System.currentTimeMillis() - SESSION_TTL_MS;
        sessions.entrySet().removeIf(e -> e.getValue().touchedAt() < cutoff);

        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        BedWarsViewSession session = new BedWarsViewSession(
                player, fkdr, wlr, kdr, winRate, cardStats, embedBuilder.build(), defaultCard,
                System.currentTimeMillis());
        sessions.put(token, session);
        renderSession(hook, token, session);
    }

    private void renderSession(InteractionHook hook, String token, BedWarsViewSession session) {
        boolean allowToggle = config != null
                && "BOTH".equalsIgnoreCase(config.getString("Display-Mode", "BOTH").trim());
        List<ActionRow> components = allowToggle
                ? List.of(ActionRow.of(session.cardMode()
                        ? Button.of(ButtonStyle.PRIMARY, BTN_TOGGLE_PREFIX + token, "Embed View",
                                Emoji.fromFormatted("📄"))
                        : Button.of(ButtonStyle.PRIMARY, BTN_TOGGLE_PREFIX + token, "Card View",
                                Emoji.fromFormatted("🖼️"))))
                : Collections.emptyList();

        if (session.cardMode() && cardRenderer != null) {
            try {
                String cardTitle = config != null ? config.getString("Card.Title", "BEDWARS") : "BEDWARS";
                byte[] png = cardRenderer.renderCard(
                        session.player(), cardTitle,
                        session.fkdr(), session.wlr(), session.kdr(), session.winRate(),
                        session.cardStats(), config);
                hook.editOriginal("")
                        .setReplace(true)
                        .setEmbeds(Collections.emptyList())
                        .setFiles(FileUpload.fromData(png, "bedwars.png"))
                        .setComponents(components)
                        .queue();
                return;
            } catch (Exception e) {
                plugin.getLogger().warning("BedWars PNG card render failed; falling back to embed: " + e.getMessage());
            }
        }

        hook.editOriginal("")
                .setReplace(true)
                .setAttachments(Collections.emptyList())
                .setEmbeds(session.embed())
                .setComponents(components)
                .queue();
    }

    protected void postMatchResult(String arenaName, String winningTeam, List<String> winnerNames) {
        if (config == null || !config.getBoolean("Match-Feed.Enabled", false)) {
            return;
        }
        String channelId = config.getString("Match-Feed.Channel-ID", "");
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

        String teamLabel = (winningTeam != null && !winningTeam.isBlank()) ? ColorUtil.stripColors(winningTeam)
                : "Winners";
        String playersText = (winnerNames == null || winnerNames.isEmpty())
                ? "Unknown"
                : String.join(", ", winnerNames);

        MessageEmbed embed = new EmbedBuilder()
                .setTitle("🏆 BedWars Match Ended — " + ColorUtil.stripColors(arenaName))
                .setColor(ColorUtil.parseColor(config.getString("Match-Feed.Color", "#F59E0B"), new Color(0xF59E0B)))
                .addField("Winning Team", "```" + teamLabel + "```", true)
                .addField("Arena", "```" + ColorUtil.stripColors(arenaName) + "```", true)
                .addField("Players", "`" + playersText + "`", false)
                .setFooter(getDisplayName() + " Match Feed")
                .setTimestamp(Instant.now())
                .build();

        channel.sendMessageEmbeds(embed).queue(null,
                err -> plugin.getLogger().warning("Failed to post BedWars match feed: " + err.getMessage()));
    }

    protected static String formatRatio(int numerator, int denominator) {
        double val = denominator <= 0 ? numerator : ((double) numerator / denominator);
        return String.format(Locale.ROOT, "%.2f", val);
    }

    protected static String formatWinRate(int wins, int losses) {
        int total = wins + losses;
        if (total <= 0) {
            return "0.0%";
        }
        return String.format(Locale.ROOT, "%.1f%%", (wins * 100.0) / total);
    }

    protected EmbedBuilder createBaseEmbed(OfflinePlayer player, YamlDocument cfg) {
        String playerName = PlayerResolver.safeName(player);
        String uuid = player.getUniqueId().toString();

        EmbedBuilder builder = new EmbedBuilder()
                .setTitle(cfg.getString("Embed.Title", "🎮 BedWars Stats for **{PLAYER}**")
                        .replace("{PLAYER}", playerName))
                .setColor(ColorUtil.parseColor(cfg.getString("Embed.Color", "CYAN"), Color.CYAN))
                .setTimestamp(Instant.now());

        String thumbnail = cfg.getString("Embed.Thumbnail", "")
                .replace("{PLAYER}", playerName)
                .replace("{UUID}", uuid);
        if (!thumbnail.isBlank()) {
            builder.setThumbnail(thumbnail);
        }
        return builder;
    }

    protected void addStatField(EmbedBuilder builder, YamlDocument cfg,
            String statKey, String placeholderToken, String value) {
        if (!cfg.getBoolean("Stats." + statKey + ".Enable", false)) {
            return;
        }
        String name = cfg.getString("Stats." + statKey + ".Name", statKey);
        String template = cfg.getString("Stats." + statKey + ".Value", "```" + placeholderToken + "```");
        String safeValue = (value != null && !value.isBlank()) ? ColorUtil.stripColors(value) : "0";
        builder.addField(name, template.replace(placeholderToken, safeValue), true);
    }
}
