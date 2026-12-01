package me.rrs.discordutils.modules.leaderboard;

import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.modules.leaderboard.provider.LeaderboardRow;
import me.rrs.discordutils.modules.leaderboard.provider.LeaderboardTimeframe;
import me.rrs.discordutils.modules.leaderboard.provider.PlayerRankInfo;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.modals.Modal;
import net.dv8tion.jda.api.utils.FileUpload;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.awt.Color;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles:
 * - Player /top slash command (ajLeaderboards autocomplete, pagination, timeframe dropdown, My Rank)
 * - Admin /leaderboard <setup|list|remove> live-updating fixed channel embeds
 * - Pagination, refresh (with 5s cooldown), My Rank buttons, and timeframe dropdowns
 */
public final class LeaderboardSlashCommand extends ListenerAdapter {

    private static final String LB_PREV = "lb_prev_";
    private static final String LB_NEXT = "lb_next_";
    private static final String LB_REFRESH = "lb_refresh_";
    private static final String LB_MYRANK = "lb_myrank_";
    private static final String LB_FIND = "lb_find_";
    private static final String LB_TF = "lb_tf_";
    private static final String LB_HUB_BOARD = "lb_hub_board_";

    private static final String TOP_PREV = "top_prev_";
    private static final String TOP_NEXT = "top_next_";
    private static final String TOP_MYRANK = "top_myrank_";
    private static final String TOP_FIND = "top_find_";
    private static final String TOP_TOGGLE = "top_toggle_";
    private static final String TOP_TF = "top_tf_";

    private static final String MODAL_FIND_LB = "modal_find_lb_";
    private static final String MODAL_FIND_TOP = "modal_find_top_";

    private static final long REFRESH_COOLDOWN_MS = 5_000L;
    private static final long SESSION_TTL_MS = 30L * 60L * 1000L;

    private record TopSession(
            String board,
            String title,
            LeaderboardTimeframe timeframe,
            int page,
            int amount,
            String extension,
            boolean cardMode,
            long touchedAt
    ) {
        TopSession withPage(int nextPage) {
            return new TopSession(board, title, timeframe, Math.max(1, nextPage), amount, extension, cardMode, System.currentTimeMillis());
        }

        TopSession withTimeframe(LeaderboardTimeframe nextTf) {
            return new TopSession(board, title, nextTf, 1, amount, extension, cardMode, System.currentTimeMillis());
        }

        TopSession toggleMode() {
            return new TopSession(board, title, timeframe, page, amount, extension, !cardMode, System.currentTimeMillis());
        }
    }

    private final DiscordUtils plugin;
    private final LeaderboardModule module;
    private final Map<String, TopSession> topSessions = new ConcurrentHashMap<>();
    private final Map<String, Long> refreshCooldowns = new ConcurrentHashMap<>();

    public LeaderboardSlashCommand(DiscordUtils plugin, LeaderboardModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        String cmd = event.getName();
        if (cmd.equalsIgnoreCase(module.getTopCommandName())) {
            handleTopCommand(event);
        } else if (cmd.equalsIgnoreCase("leaderboard")) {
            handleAdminLeaderboardCommand(event);
        }
    }

    private void handleTopCommand(SlashCommandInteractionEvent event) {
        String board = getStringOption(event, "board", null);
        if (board == null || board.isBlank()) {
            event.reply("Please specify a leaderboard name.").setEphemeral(true).queue();
            return;
        }

        if (!module.getAjProvider().boardExists(board)) {
            event.reply("The ajLeaderboards board `" + board + "` does not exist on this server.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        LeaderboardTimeframe timeframe = LeaderboardTimeframe.fromId(getStringOption(event, "timeframe", "alltime"));
        int page = (int) Math.max(1L, Math.min(100L, getLongOption(event, "page", 1L)));
        int amount = Math.max(1, Math.min(25, module.getConfig().getInt("Top-Command.Per-Page", 10)));
        boolean defaultCard = !"EMBED".equalsIgnoreCase(module.getConfig().getString("Top-Command.Display-Mode", "BOTH").trim());
        String callerId = event.getUser().getId();

        event.deferReply().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            OfflinePlayer viewer = plugin.getPlayerResolver().resolveLinkedPlayer(callerId).orElse(null);
            TopSession session = new TopSession(board, board, timeframe, page, amount, "", defaultCard, System.currentTimeMillis());
            String token = createSession(session);
            sendTopView(hook, token, session, viewer);
        }));
    }

    private void handleAdminLeaderboardCommand(SlashCommandInteractionEvent event) {
        if (event.getMember() == null || !event.getMember().hasPermission(Permission.ADMINISTRATOR)) {
            event.reply("You do not have permission to manage live leaderboards.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        String sub = event.getSubcommandName();
        if (sub == null) {
            return;
        }

        switch (sub.toLowerCase(Locale.ROOT)) {
            case "setup" -> handleAdminSetup(event);
            case "hub" -> handleAdminHub(event);
            case "list" -> handleAdminList(event);
            case "remove" -> handleAdminRemove(event);
            default -> event.reply("Unknown subcommand.").setEphemeral(true).queue();
        }
    }

    private void handleAdminHub(SlashCommandInteractionEvent event) {
        if (!(event.getChannel() instanceof GuildMessageChannel guildChannel)) {
            event.reply("Leaderboards can only be placed in guild text channels or threads.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        List<String> configured = module.getConfig().getStringList("Hub-Boards");
        List<String> boards = (configured != null && !configured.isEmpty())
                ? configured
                : module.getAjProvider().getBoards();
        if (boards.isEmpty()) {
            event.reply("No ajLeaderboards boards are available for the Multi-Board Hub.").setEphemeral(true).queue();
            return;
        }

        String defaultBoard = boards.getFirst();
        String title = getStringOption(event, "title", "Server Leaderboards Hub");
        int amount = (int) Math.max(1L, Math.min(25L, getLongOption(event, "amount", 10L)));

        event.deferReply(true).queue(hook -> guildChannel.sendMessage("Preparing multi-board leaderboard hub...").queue(
                message -> plugin.getTaskScheduler().runAsync(() -> {
                    LeaderboardEntry entry = new LeaderboardEntry(
                            message.getId(), guildChannel.getId(), defaultBoard, title, "hub",
                            amount, 1, "alltime", null, null, ""
                    );
                    module.getStore().save(entry);
                    module.getRenderer().updateChannelMessage(guildChannel, entry, true);
                    hook.editOriginal("Multi-Board Hub **" + title + "** created! (ID: `" + message.getId() + "`)").queue();
                }),
                error -> hook.editOriginal("Failed to post hub leaderboard: " + error.getMessage()).queue()
        ));
    }

    private void handleAdminSetup(SlashCommandInteractionEvent event) {
        if (!(event.getChannel() instanceof GuildMessageChannel guildChannel)) {
            event.reply("Leaderboards can only be placed in guild text channels or threads.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        String board = getStringOption(event, "board", null);
        String title = getStringOption(event, "title", null);
        String type = getStringOption(event, "type", "static");
        int amount = (int) Math.max(1L, Math.min(25L, getLongOption(event, "amount", 10L)));
        if (board == null || title == null) {
            event.reply("Missing required options.").setEphemeral(true).queue();
            return;
        }

        if (!module.getAjProvider().boardExists(board)) {
            event.reply("The ajLeaderboards board `" + board + "` does not exist on this server.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        String timeframe = LeaderboardTimeframe.fromId(getStringOption(event, "timeframe", "alltime")).getId();
        String color = getStringOption(event, "color", null);
        String thumbnail = getStringOption(event, "thumbnail", null);
        String extension = getStringOption(event, "extension", "");

        event.deferReply(true).queue(hook -> guildChannel.sendMessage("Preparing leaderboard...").queue(
                message -> plugin.getTaskScheduler().runAsync(() -> {
                    LeaderboardEntry entry = new LeaderboardEntry(
                            message.getId(),
                            guildChannel.getId(),
                            board,
                            title,
                            type,
                            amount,
                            1,
                            timeframe,
                            color,
                            thumbnail,
                            extension
                    );
                    module.getStore().save(entry);
                    module.getRenderer().updateChannelMessage(guildChannel, entry);
                    hook.editOriginal("Live leaderboard **" + title + "** created! (ID: `" + message.getId() + "`)").queue();
                }),
                error -> hook.editOriginal("Failed to post leaderboard message: " + error.getMessage()).queue()
        ));
    }

    private void handleAdminList(SlashCommandInteractionEvent event) {
        List<LeaderboardEntry> entries = module.getStore().findAll();
        if (entries.isEmpty()) {
            event.reply("No live-updating leaderboards are currently configured.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        EmbedBuilder embed = new EmbedBuilder()
                .setTitle("📋 Active Live Leaderboards (" + entries.size() + ")")
                .setColor(Color.CYAN)
                .setFooter("Powered by ajLeaderboards");

        StringBuilder desc = new StringBuilder();
        for (LeaderboardEntry entry : entries) {
            desc.append("• **").append(entry.displayTitle()).append("** (`").append(entry.board()).append("`)\n")
                    .append("  Channel: <#").append(entry.channelId()).append("> • Mode: `").append(entry.type())
                    .append("` • Timeframe: `").append(entry.timeframe()).append("`\n")
                    .append("  ID: `").append(entry.messageId()).append("`\n\n");
        }
        embed.setDescription(desc.toString().trim());
        event.replyEmbeds(embed.build()).setEphemeral(true).queue();
    }

    private void handleAdminRemove(SlashCommandInteractionEvent event) {
        String messageId = getStringOption(event, "message_id", null);
        if (messageId == null || messageId.isBlank()) {
            event.reply("Provide a valid leaderboard `message_id` (see `/leaderboard list`).")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            Optional<LeaderboardEntry> found = module.getStore().findByMessageId(messageId.trim());
            if (found.isEmpty()) {
                hook.editOriginal("No live leaderboard found with ID `" + messageId + "`.").queue();
                return;
            }

            LeaderboardEntry entry = found.get();
            module.getStore().delete(entry.messageId());

            if (plugin.getBotManager().getJda() != null) {
                GuildMessageChannel channel = plugin.getBotManager().getJda()
                        .getChannelById(GuildMessageChannel.class, entry.channelId());
                if (channel != null) {
                    channel.deleteMessageById(entry.messageId()).queue(null, ignored -> {
                    });
                }
            }

            hook.editOriginal("Removed live leaderboard **" + entry.displayTitle() + "** (`" + entry.messageId() + "`).").queue();
        }));
    }

    @Override
    public void onCommandAutoCompleteInteraction(CommandAutoCompleteInteractionEvent event) {
        String cmd = event.getName();
        String focused = event.getFocusedOption().getName();
        if (!focused.equals("board")) {
            return;
        }
        if (!cmd.equalsIgnoreCase("leaderboard") && !cmd.equalsIgnoreCase(module.getTopCommandName())) {
            return;
        }

        String prefix = event.getFocusedOption().getValue().toLowerCase(Locale.ROOT);
        List<Command.Choice> choices = module.getAjProvider().getBoards().stream()
                .filter(b -> b.toLowerCase(Locale.ROOT).startsWith(prefix))
                .limit(25)
                .map(b -> new Command.Choice(b, b))
                .toList();
        event.replyChoices(choices).queue();
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        String id = event.getComponentId();

        if (id.startsWith(LB_MYRANK)) {
            handleFixedMyRank(event, id.substring(LB_MYRANK.length()));
        } else if (id.startsWith(LB_FIND)) {
            openFindPlayerModal(event, MODAL_FIND_LB + id.substring(LB_FIND.length()));
        } else if (id.startsWith(LB_PREV) || id.startsWith(LB_NEXT) || id.startsWith(LB_REFRESH)) {
            handleFixedPaginationOrRefresh(event, id);
        } else if (id.startsWith(TOP_MYRANK)) {
            handleTopMyRank(event, id.substring(TOP_MYRANK.length()));
        } else if (id.startsWith(TOP_FIND)) {
            openFindPlayerModal(event, MODAL_FIND_TOP + id.substring(TOP_FIND.length()));
        } else if (id.startsWith(TOP_TOGGLE)) {
            handleTopToggle(event, id.substring(TOP_TOGGLE.length()));
        } else if (id.startsWith(TOP_PREV) || id.startsWith(TOP_NEXT)) {
            handleTopPagination(event, id);
        }
    }

    private void openFindPlayerModal(ButtonInteractionEvent event, String modalId) {
        TextInput input = TextInput.create("player", TextInputStyle.SHORT)
                .setPlaceholder("Enter Minecraft username (e.g. Steve)")
                .setMinLength(1)
                .setMaxLength(16)
                .setRequired(true)
                .build();
        Modal modal = Modal.create(modalId, "🔍 Find Player Rank")
                .addComponents(Label.of("Minecraft Username", input))
                .build();
        event.replyModal(modal).queue();
    }

    @Override
    public void onModalInteraction(ModalInteractionEvent event) {
        String modalId = event.getModalId();
        boolean isLb = modalId.startsWith(MODAL_FIND_LB);
        boolean isTop = modalId.startsWith(MODAL_FIND_TOP);
        if (!isLb && !isTop) {
            return;
        }

        var mapping = event.getValue("player");
        String queryName = mapping != null ? mapping.getAsString().trim() : "";
        if (queryName.isEmpty()) {
            event.reply("Please enter a valid username.").setEphemeral(true).queue();
            return;
        }

        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            String board;
            String title;
            LeaderboardTimeframe tf;
            String extension;

            if (isLb) {
                Optional<LeaderboardEntry> entry = module.getStore().findByMessageId(modalId.substring(MODAL_FIND_LB.length()));
                if (entry.isEmpty()) {
                    hook.editOriginal(plugin.getLangManager().get("common.session_expired")).queue();
                    return;
                }
                board = entry.get().board();
                title = entry.get().displayTitle();
                tf = LeaderboardTimeframe.fromId(entry.get().timeframe());
                extension = entry.get().extension();
            } else {
                TopSession session = topSessions.get(modalId.substring(MODAL_FIND_TOP.length()));
                if (session == null) {
                    hook.editOriginal(plugin.getLangManager().get("common.session_expired")).queue();
                    return;
                }
                board = session.board();
                title = session.title();
                tf = session.timeframe();
                extension = session.extension();
            }

            Player online = Bukkit.getPlayerExact(queryName);
            OfflinePlayer target = online != null ? online : Bukkit.getOfflinePlayerIfCached(queryName);
            if (target == null) {
                hook.editOriginal(plugin.getLangManager().get("common.player_not_played", "{player}", queryName)).queue();
                return;
            }

            Optional<PlayerRankInfo> rankInfo = module.getAjProvider().getPlayerRank(target, board, tf);
            if (rankInfo.isEmpty()) {
                hook.editOriginal(plugin.getLangManager().get("leaderboard.player_not_found_on_board",
                        "{player}", queryName, "{board}", title, "{timeframe}", tf.getDisplayName())).queue();
                return;
            }

            PlayerRankInfo info = rankInfo.get();
            String scoreDisplay = (extension != null && !extension.isBlank())
                    ? info.formattedScore() + " " + extension
                    : info.formattedScore();

            String gapText = "";
            if (info.rank() > 1) {
                List<LeaderboardRow> above = module.getAjProvider().getRange(board, tf, info.rank() - 1, info.rank() - 1);
                if (!above.isEmpty()) {
                    LeaderboardRow next = above.getFirst();
                    gapText = plugin.getLangManager().get("leaderboard.find_player_gap",
                            "{diff}", next.formattedScore() + " vs " + info.formattedScore(),
                            "{next_rank}", String.valueOf(next.rank()),
                            "{next_player}", next.playerName());
                }
            }

            hook.editOriginal(plugin.getLangManager().get("leaderboard.find_player_result",
                    "{player}", info.playerName(),
                    "{board}", title,
                    "{timeframe}", tf.getDisplayName(),
                    "{rank}", String.valueOf(info.rank()),
                    "{score}", scoreDisplay,
                    "{gap}", gapText)).queue();
        }));
    }

    @Override
    public void onStringSelectInteraction(StringSelectInteractionEvent event) {
        String id = event.getComponentId();
        List<String> values = event.getValues();
        if (values.isEmpty()) {
            return;
        }
        String firstValue = values.getFirst();

        if (id.startsWith(LB_HUB_BOARD)) {
            handleHubBoardPreview(event, id.substring(LB_HUB_BOARD.length()), firstValue);
            return;
        }

        LeaderboardTimeframe selected = LeaderboardTimeframe.fromId(firstValue);
        if (id.startsWith(TOP_TF)) {
            handleTopTimeframeSwitch(event, id.substring(TOP_TF.length()), selected);
        } else if (id.startsWith(LB_TF)) {
            handleFixedTimeframePreview(event, id.substring(LB_TF.length()), selected);
        }
    }

    private void handleHubBoardPreview(StringSelectInteractionEvent event, String msgId, String selectedBoard) {
        String callerId = event.getUser().getId();
        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            Optional<LeaderboardEntry> found = module.getStore().findByMessageId(msgId);
            if (found.isEmpty()) {
                hook.editOriginal("This leaderboard hub is no longer active.").queue();
                return;
            }
            LeaderboardEntry hub = found.get();
            OfflinePlayer viewer = plugin.getPlayerResolver().resolveLinkedPlayer(callerId).orElse(null);
            boolean defaultCard = !"EMBED".equalsIgnoreCase(module.getConfig().getString("Top-Command.Display-Mode", "BOTH").trim());
            TopSession session = new TopSession(
                    selectedBoard, selectedBoard, LeaderboardTimeframe.fromId(hub.timeframe()),
                    1, hub.amount(), hub.extension(), defaultCard, System.currentTimeMillis()
            );
            String token = createSession(session);
            sendTopView(hook, token, session, viewer);
        }));
    }

    private void handleFixedMyRank(ButtonInteractionEvent event, String msgId) {
        String userId = event.getUser().getId();
        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            Optional<LeaderboardEntry> found = module.getStore().findByMessageId(msgId);
            if (found.isEmpty()) {
                hook.editOriginal("This leaderboard is no longer active.").queue();
                return;
            }
            LeaderboardEntry entry = found.get();
            String msg = module.getRenderer().formatPersonalRankMessage(
                    userId,
                    entry.board(),
                    entry.displayTitle(),
                    LeaderboardTimeframe.fromId(entry.timeframe()),
                    entry.extension()
            );
            hook.editOriginal(msg).queue();
        }));
    }

    private void handleFixedPaginationOrRefresh(ButtonInteractionEvent event, String id) {
        boolean isPrev = id.startsWith(LB_PREV);
        boolean isNext = id.startsWith(LB_NEXT);
        boolean isRefresh = id.startsWith(LB_REFRESH);
        String msgId = isRefresh ? id.substring(LB_REFRESH.length()) : id.substring(LB_PREV.length());

        if (isRefresh) {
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
        }

        event.deferEdit().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            Optional<LeaderboardEntry> found = module.getStore().findByMessageId(msgId);
            if (found.isEmpty()) {
                hook.sendMessage("This leaderboard is no longer active.").setEphemeral(true).queue();
                return;
            }

            LeaderboardEntry entry = found.get();
            if (isPrev && entry.currentPage() > 1) {
                entry = entry.withPage(entry.currentPage() - 1);
                module.getStore().updatePage(msgId, entry.currentPage());
            } else if (isNext) {
                int size = module.getAjProvider().getBoardSize(entry.board());
                int maxPage = size > 0 ? (int) Math.ceil((double) size / Math.max(1, entry.amount())) : entry.currentPage() + 1;
                if (entry.currentPage() < maxPage) {
                    entry = entry.withPage(entry.currentPage() + 1);
                    module.getStore().updatePage(msgId, entry.currentPage());
                }
            }

            LeaderboardRenderer.RenderedLeaderboard rendered = module.getRenderer().renderFixedBoard(entry);
            hook.editOriginalEmbeds(rendered.embed())
                    .setComponents(rendered.components())
                    .queue();
        }));
    }

    private void handleFixedTimeframePreview(StringSelectInteractionEvent event, String msgId, LeaderboardTimeframe selected) {
        String callerId = event.getUser().getId();
        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            Optional<LeaderboardEntry> found = module.getStore().findByMessageId(msgId);
            if (found.isEmpty()) {
                hook.editOriginal("This leaderboard is no longer active.").queue();
                return;
            }
            LeaderboardEntry entry = found.get();
            OfflinePlayer viewer = plugin.getPlayerResolver().resolveLinkedPlayer(callerId).orElse(null);
            boolean defaultCard = !"EMBED".equalsIgnoreCase(module.getConfig().getString("Top-Command.Display-Mode", "BOTH").trim());
            TopSession session = new TopSession(
                    entry.board(), entry.displayTitle(), selected, 1, entry.amount(), entry.extension(), defaultCard, System.currentTimeMillis()
            );
            String token = createSession(session);
            sendTopView(hook, token, session, viewer);
        }));
    }

    private void handleTopToggle(ButtonInteractionEvent event, String token) {
        if (!"BOTH".equalsIgnoreCase(module.getConfig().getString("Top-Command.Display-Mode", "BOTH").trim())) {
            event.reply("Switching display views is disabled by the server administrator.").setEphemeral(true).queue();
            return;
        }
        TopSession session = topSessions.get(token);
        if (session == null) {
            event.reply("This leaderboard session expired. Run `/" + module.getTopCommandName() + "` again.")
                    .setEphemeral(true)
                    .queue();
            return;
        }
        TopSession updated = session.toggleMode();
        topSessions.put(token, updated);
        String callerId = event.getUser().getId();

        event.deferEdit().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            OfflinePlayer viewer = plugin.getPlayerResolver().resolveLinkedPlayer(callerId).orElse(null);
            sendTopView(hook, token, updated, viewer);
        }));
    }

    private void handleTopMyRank(ButtonInteractionEvent event, String token) {
        TopSession session = topSessions.get(token);
        if (session == null) {
            event.reply("This leaderboard session expired. Run `/" + module.getTopCommandName() + "` again.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        String userId = event.getUser().getId();
        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            String msg = module.getRenderer().formatPersonalRankMessage(
                    userId, session.board(), session.title(), session.timeframe(), session.extension()
            );
            hook.editOriginal(msg).queue();
        }));
    }

    private void handleTopPagination(ButtonInteractionEvent event, String id) {
        boolean isPrev = id.startsWith(TOP_PREV);
        String token = id.substring(isPrev ? TOP_PREV.length() : TOP_NEXT.length());
        TopSession session = topSessions.get(token);
        if (session == null) {
            event.reply("This leaderboard session expired. Run `/" + module.getTopCommandName() + "` again.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        String callerId = event.getUser().getId();
        event.deferEdit().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            int nextPage = session.page();
            if (isPrev && nextPage > 1) {
                nextPage--;
            } else if (!isPrev) {
                int size = module.getAjProvider().getBoardSize(session.board());
                int maxPage = size > 0 ? (int) Math.ceil((double) size / Math.max(1, session.amount())) : nextPage + 1;
                if (nextPage < maxPage) {
                    nextPage++;
                }
            }

            TopSession updated = session.withPage(nextPage);
            topSessions.put(token, updated);

            OfflinePlayer viewer = plugin.getPlayerResolver().resolveLinkedPlayer(callerId).orElse(null);
            sendTopView(hook, token, updated, viewer);
        }));
    }

    private void handleTopTimeframeSwitch(StringSelectInteractionEvent event, String token, LeaderboardTimeframe selected) {
        TopSession session = topSessions.get(token);
        if (session == null) {
            event.reply("This leaderboard session expired. Run `/" + module.getTopCommandName() + "` again.")
                    .setEphemeral(true)
                    .queue();
            return;
        }

        String callerId = event.getUser().getId();
        event.deferEdit().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            TopSession updated = session.withTimeframe(selected);
            topSessions.put(token, updated);

            OfflinePlayer viewer = plugin.getPlayerResolver().resolveLinkedPlayer(callerId).orElse(null);
            sendTopView(hook, token, updated, viewer);
        }));
    }

    private void sendTopView(InteractionHook hook, String token, TopSession session, OfflinePlayer viewer) {
        LeaderboardRenderer.RenderedTopView rendered = module.getRenderer().renderTopView(
                token, session.board(), session.title(), session.timeframe(),
                session.page(), session.amount(), session.extension(), viewer, session.cardMode()
        );
        if (rendered.cardImage() != null) {
            hook.editOriginal("")
                    .setReplace(true)
                    .setEmbeds(Collections.emptyList())
                    .setFiles(FileUpload.fromData(rendered.cardImage(), "leaderboard.png"))
                    .setComponents(rendered.components())
                    .queue();
        } else {
            hook.editOriginal("")
                    .setReplace(true)
                    .setAttachments(Collections.emptyList())
                    .setEmbeds(rendered.embed())
                    .setComponents(rendered.components())
                    .queue();
        }
    }

    private String createSession(TopSession session) {
        long cutoff = System.currentTimeMillis() - SESSION_TTL_MS;
        topSessions.entrySet().removeIf(e -> e.getValue().touchedAt() < cutoff);
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        topSessions.put(token, session);
        return token;
    }

    private static String getStringOption(SlashCommandInteractionEvent event, String name, String fallback) {
        OptionMapping opt = event.getOption(name);
        return opt != null ? opt.getAsString() : fallback;
    }

    private static long getLongOption(SlashCommandInteractionEvent event, String name, long fallback) {
        OptionMapping opt = event.getOption(name);
        return opt != null ? opt.getAsLong() : fallback;
    }
}
