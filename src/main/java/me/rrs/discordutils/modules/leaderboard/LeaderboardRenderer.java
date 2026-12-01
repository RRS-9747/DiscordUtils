package me.rrs.discordutils.modules.leaderboard;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.modules.leaderboard.provider.AjLeaderboardsProvider;
import me.rrs.discordutils.modules.leaderboard.provider.LeaderboardRow;
import me.rrs.discordutils.modules.leaderboard.provider.LeaderboardTimeframe;
import me.rrs.discordutils.modules.leaderboard.provider.PlayerRankInfo;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.buttons.ButtonStyle;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.exceptions.ErrorHandler;
import net.dv8tion.jda.api.requests.ErrorResponse;
import org.bukkit.OfflinePlayer;

import java.awt.Color;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Renders embeds, action buttons, and timeframe select menus for both pinned
 * live-updating leaderboards and on-demand /top views backed by ajLeaderboards.
 */
public final class LeaderboardRenderer {

    private static final int MAX_DESCRIPTION_LENGTH = 4000;

    private final DiscordUtils plugin;
    private final LeaderboardModule module;
    private final LeaderboardCardRenderer cardRenderer;
    private final java.util.Map<String, Integer> lastRenderedHashes = new java.util.concurrent.ConcurrentHashMap<>();

    public LeaderboardRenderer(DiscordUtils plugin, LeaderboardModule module) {
        this.plugin = plugin;
        this.module = module;
        this.cardRenderer = new LeaderboardCardRenderer(plugin.getDataFolder(), plugin.getLogger());
    }

    public void clearCache() {
        cardRenderer.clearCache();
        lastRenderedHashes.clear();
    }

    public void invalidateHash(String messageId) {
        if (messageId != null) {
            lastRenderedHashes.remove(messageId);
        }
    }

    public record RenderedLeaderboard(MessageEmbed embed, List<ActionRow> components) {
    }

    public record RenderedTopView(MessageEmbed embed, byte[] cardImage, List<ActionRow> components) {
    }

    public RenderedLeaderboard renderFixedBoard(LeaderboardEntry entry) {
        LeaderboardTimeframe timeframe = LeaderboardTimeframe.fromId(entry.timeframe());
        int page = Math.max(1, entry.currentPage());
        int amount = clampAmount(entry.amount());

        RenderedBody body = renderBody(
                entry.board(),
                entry.displayTitle(),
                timeframe,
                page,
                amount,
                entry.isInteractive(),
                entry.color(),
                entry.thumbnail(),
                entry.extension(),
                null
        );

        List<ActionRow> rows = new ArrayList<>(3);
        Button refreshBtn = Button.of(ButtonStyle.SECONDARY, "lb_refresh_" + entry.messageId(), "Refresh", Emoji.fromFormatted("🔄"));
        Button myRankBtn = Button.of(ButtonStyle.SUCCESS, "lb_myrank_" + entry.messageId(), "My Rank", Emoji.fromFormatted("📍"));
        Button findBtn = Button.of(ButtonStyle.SECONDARY, "lb_find_" + entry.messageId(), "Find Player", Emoji.fromFormatted("🔍"));

        if (entry.isInteractive()) {
            Button prevBtn = Button.primary("lb_prev_" + entry.messageId(), "Previous");
            if (page <= 1) {
                prevBtn = prevBtn.asDisabled();
            }
            Button nextBtn = Button.primary("lb_next_" + entry.messageId(), "Next");
            if (!body.hasNextPage()) {
                nextBtn = nextBtn.asDisabled();
            }
            rows.add(ActionRow.of(prevBtn, nextBtn, refreshBtn, myRankBtn, findBtn));
        } else {
            rows.add(ActionRow.of(refreshBtn, myRankBtn, findBtn));
        }

        if ("hub".equalsIgnoreCase(entry.type())) {
            buildHubBoardMenu("lb_hub_board_" + entry.messageId(), entry.board()).ifPresent(menu -> rows.add(ActionRow.of(menu)));
        }

        if (module.getConfig().getBoolean("Components.Timeframe-Dropdown", true)) {
            rows.add(ActionRow.of(buildTimeframeMenu("lb_tf_" + entry.messageId(), timeframe)));
        }

        return new RenderedLeaderboard(body.embed(), rows);
    }

    private Optional<StringSelectMenu> buildHubBoardMenu(String customId, String activeBoard) {
        List<String> configured = module.getConfig().getStringList("Hub-Boards");
        List<String> boards = (configured != null && !configured.isEmpty())
                ? configured
                : module.getAjProvider().getBoards();
        if (boards.size() <= 1) {
            return Optional.empty();
        }
        StringSelectMenu.Builder menu = StringSelectMenu.create(customId)
                .setPlaceholder("Board: " + activeBoard);
        int added = 0;
        for (String b : boards) {
            if (added >= 25 || b == null || b.isBlank()) {
                continue;
            }
            SelectOption opt = SelectOption.of(b, b);
            if (b.equalsIgnoreCase(activeBoard)) {
                opt = opt.withDefault(true);
            }
            menu.addOptions(opt);
            added++;
        }
        return added > 1 ? Optional.of(menu.build()) : Optional.empty();
    }

    public RenderedTopView renderTopView(String sessionToken, String board, String title,
                                         LeaderboardTimeframe timeframe, int page, int amount,
                                         String extension, OfflinePlayer viewer, boolean cardMode) {
        int safePage = Math.max(1, page);
        int safeAmount = clampAmount(amount);
        int start = (safePage - 1) * safeAmount + 1;
        int end = safePage * safeAmount;

        AjLeaderboardsProvider provider = module.getAjProvider();
        int boardSize = provider.getBoardSize(board);
        List<LeaderboardRow> rows = provider.getRange(board, timeframe, start, end);
        int totalPages = boardSize > 0 ? Math.max(1, (int) Math.ceil((double) boardSize / safeAmount)) : safePage;
        boolean hasNextPage = !rows.isEmpty() && (boardSize <= 0 || end < boardSize);

        List<ActionRow> componentRows = new ArrayList<>(2);
        Button prevBtn = Button.primary("top_prev_" + sessionToken, "Previous");
        if (safePage <= 1) {
            prevBtn = prevBtn.asDisabled();
        }
        Button nextBtn = Button.primary("top_next_" + sessionToken, "Next");
        if (!hasNextPage) {
            nextBtn = nextBtn.asDisabled();
        }
        Button myRankBtn = Button.of(ButtonStyle.SUCCESS, "top_myrank_" + sessionToken, "My Rank", Emoji.fromFormatted("📍"));
        Button findBtn = Button.of(ButtonStyle.SECONDARY, "top_find_" + sessionToken, "Find", Emoji.fromFormatted("🔍"));
        boolean allowToggle = "BOTH".equalsIgnoreCase(module.getConfig().getString("Top-Command.Display-Mode", "BOTH").trim());
        if (allowToggle) {
            Button toggleBtn = cardMode
                    ? Button.of(ButtonStyle.SECONDARY, "top_toggle_" + sessionToken, "Embed", Emoji.fromFormatted("📄"))
                    : Button.of(ButtonStyle.SECONDARY, "top_toggle_" + sessionToken, "Card", Emoji.fromFormatted("🖼️"));
            componentRows.add(ActionRow.of(prevBtn, nextBtn, myRankBtn, findBtn, toggleBtn));
        } else {
            componentRows.add(ActionRow.of(prevBtn, nextBtn, myRankBtn, findBtn));
        }

        if (module.getConfig().getBoolean("Components.Timeframe-Dropdown", true)) {
            componentRows.add(ActionRow.of(buildTimeframeMenu("top_tf_" + sessionToken, timeframe)));
        }

        if (cardMode) {
            try {
                Optional<PlayerRankInfo> selfRank = viewer != null
                        ? provider.getPlayerRank(viewer, board, timeframe)
                        : Optional.empty();
                byte[] png = cardRenderer.renderCard(
                        title, timeframe, safePage, totalPages, rows, extension,
                        viewer != null ? viewer.getName() : null, selfRank, module.getConfig()
                );
                return new RenderedTopView(null, png, componentRows);
            } catch (Exception e) {
                plugin.getLogger().warning("Leaderboard card rendering failed; falling back to embed: " + e.getMessage());
            }
        }

        RenderedBody body = renderBody(
                board, title, timeframe, safePage, safeAmount, true, null, null, extension, viewer
        );
        return new RenderedTopView(body.embed(), null, componentRows);
    }

    public String formatPersonalRankMessage(String discordUserId, String board, String title,
                                            LeaderboardTimeframe timeframe, String extension) {
        Optional<OfflinePlayer> linked = plugin.getPlayerResolver().resolveLinkedPlayer(discordUserId);
        if (linked.isEmpty()) {
            return "Your Discord account is not linked to a Minecraft player! Link your account to check your rank.";
        }

        OfflinePlayer player = linked.get();
        Optional<PlayerRankInfo> rankInfo = module.getAjProvider().getPlayerRank(player, board, timeframe);
        if (rankInfo.isEmpty()) {
            return "No recorded score found for **" + title + "** (" + timeframe.getDisplayName() + ") yet.";
        }

        PlayerRankInfo info = rankInfo.get();
        String score = appendExtension(info.formattedScore(), extension);
        return "📍 **" + info.playerName() + "** on **" + title + "** (" + timeframe.getDisplayName() + ")\n"
                + "Rank: **#" + info.rank() + "** • Score: `" + score + "`";
    }

    public void updateChannelMessage(GuildMessageChannel channel, LeaderboardEntry entry) {
        updateChannelMessage(channel, entry, false);
    }

    public void updateChannelMessage(GuildMessageChannel channel, LeaderboardEntry entry, boolean force) {
        RenderedLeaderboard rendered = renderFixedBoard(entry);
        // Smart Diff-Skip: skip Discord REST call if content has not changed since last render
        int contentHash = java.util.Objects.hash(
                rendered.embed().getTitle(),
                rendered.embed().getDescription(),
                rendered.embed().getFooter() != null ? rendered.embed().getFooter().getText() : ""
        );
        if (!force && Integer.valueOf(contentHash).equals(lastRenderedHashes.get(entry.messageId()))) {
            return;
        }
        lastRenderedHashes.put(entry.messageId(), contentHash);

        channel.editMessageEmbedsById(entry.messageId(), rendered.embed())
                .setComponents(rendered.components())
                .queue(
                        null,
                        new ErrorHandler().handle(ErrorResponse.UNKNOWN_MESSAGE, ignored -> {
                            plugin.getLogger().warning("Leaderboard message " + entry.messageId() + " was deleted; removing from leaderboard-data.yml.");
                            lastRenderedHashes.remove(entry.messageId());
                            plugin.getTaskScheduler().runAsync(() -> module.getStore().delete(entry.messageId()));
                        })
                );
    }

    private record RenderedBody(MessageEmbed embed, boolean hasNextPage) {
    }

    private RenderedBody renderBody(String board, String displayTitle, LeaderboardTimeframe timeframe,
                                    int page, int amount, boolean paginated,
                                    String colorOverride, String thumbOverride, String extension,
                                    OfflinePlayer viewer) {
        YamlDocument config = module.getConfig();
        AjLeaderboardsProvider provider = module.getAjProvider();

        EmbedBuilder embed = new EmbedBuilder();
        String titleTemplate = config.getString("Embed.Title", "🏆 Leaderboard - {board} ({timeframe})");
        embed.setTitle(titleTemplate
                .replace("{board}", displayTitle)
                .replace("{timeframe}", timeframe.getDisplayName())
                .replace("{page}", String.valueOf(page)));

        String colorRaw = (colorOverride != null && !colorOverride.isBlank())
                ? colorOverride
                : config.getString("Embed.Color", "#FFD700");
        embed.setColor(ColorUtil.parseColor(colorRaw, Color.ORANGE));

        String thumb = (thumbOverride != null && !thumbOverride.isBlank())
                ? thumbOverride
                : config.getString("Embed.Thumbnail", "");
        if (thumb != null && !thumb.isBlank()) {
            embed.setThumbnail(thumb);
        }

        String image = config.getString("Embed.Image", "");
        if (image != null && !image.isBlank()) {
            embed.setImage(image);
        }

        StringBuilder desc = new StringBuilder();
        String header = config.getString("Embed.Description.Header", "Top players for **{board}** • `{timeframe}`")
                .replace("{board}", displayTitle)
                .replace("{timeframe}", timeframe.getDisplayName());
        if (!header.isBlank()) {
            desc.append(header).append("\n\n");
        }

        int start = paginated ? ((page - 1) * amount + 1) : 1;
        int end = paginated ? (page * amount) : amount;

        int boardSize = provider.getBoardSize(board);
        List<LeaderboardRow> rows = provider.getRange(board, timeframe, start, end);
        String lineFormat = config.getString("Embed.Description.Format", "**#{position}** • {player} ━ `{score}`");
        String viewerName = viewer != null ? viewer.getName() : null;

        if (rows.isEmpty()) {
            desc.append(config.getString("Embed.Description.Empty", "No records to display yet."));
        } else {
            for (LeaderboardRow row : rows) {
                String score = appendExtension(row.formattedScore(), extension);
                String line = lineFormat
                        .replace("{position}", String.valueOf(row.rank()))
                        .replace("{player}", row.playerName())
                        .replace("{score}", score);

                if (viewerName != null && viewerName.equalsIgnoreCase(row.playerName())) {
                    line = "▶ " + line;
                }

                if (desc.length() + line.length() + 1 > MAX_DESCRIPTION_LENGTH) {
                    break;
                }
                desc.append(line).append("\n");
            }
        }
        embed.setDescription(desc.toString());

        int totalPages = boardSize > 0 ? Math.max(1, (int) Math.ceil((double) boardSize / amount)) : page;
        boolean hasNextPage = !rows.isEmpty() && (boardSize <= 0 || end < boardSize);

        String footerText = config.getString("Embed.Footer.Text", "Page {page}/{pages} • {timeframe}")
                .replace("{page}", String.valueOf(page))
                .replace("{pages}", String.valueOf(totalPages))
                .replace("{timeframe}", timeframe.getDisplayName());

        if (viewer != null) {
            Optional<PlayerRankInfo> selfRank = provider.getPlayerRank(viewer, board, timeframe);
            if (selfRank.isPresent()) {
                PlayerRankInfo info = selfRank.get();
                footerText = footerText + " • Your Rank: #" + info.rank()
                        + " (" + appendExtension(info.formattedScore(), extension) + ")";
            }
        }

        String footerIcon = config.getString("Embed.Footer.Icon-URL", "");
        embed.setFooter(footerText, (footerIcon != null && !footerIcon.isBlank()) ? footerIcon : null);
        embed.setTimestamp(Instant.now());

        return new RenderedBody(embed.build(), hasNextPage);
    }

    private StringSelectMenu buildTimeframeMenu(String customId, LeaderboardTimeframe current) {
        StringSelectMenu.Builder menu = StringSelectMenu.create(customId)
                .setPlaceholder("Timeframe: " + current.getDisplayName());

        for (LeaderboardTimeframe tf : LeaderboardTimeframe.DROPDOWN_OPTIONS) {
            SelectOption option = SelectOption.of(tf.getDisplayName(), tf.getId())
                    .withDescription("View " + tf.getDisplayName().toLowerCase() + " rankings");
            if (tf == current) {
                option = option.withDefault(true);
            }
            menu.addOptions(option);
        }
        return menu.build();
    }

    private static int clampAmount(int raw) {
        return Math.max(1, Math.min(25, raw));
    }

    private static String appendExtension(String score, String extension) {
        if (extension != null && !extension.isBlank()) {
            return score + " " + extension.trim();
        }
        return score;
    }
}
