package me.rrs.discordutils.modules.profile;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.buttons.ButtonStyle;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.utils.FileUpload;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Handles interactive Discord /profile and /compare commands:
 * - Multi-tab category dropdown switcher
 * - Live PNG Image Card <-> Rich Embed toggle button
 * - Refresh button (5s cooldown)
 * - Direct NameMC link button
 * - Theme customization button for linked profile owners
 * - Side-by-side /compare command (Card + Embed)
 */
public final class ProfileSlashCommand extends ListenerAdapter {

    private static final String BTN_REFRESH = "prof_refresh_";
    private static final String BTN_TOGGLE = "prof_toggle_";
    private static final String BTN_THEME = "prof_theme_";
    private static final String SEL_CATEGORY = "prof_cat_";
    private static final String SEL_THEME = "prof_settheme_";

    private static final String CMP_TOGGLE = "cmp_toggle_";
    private static final String CMP_CAT = "cmp_cat_";

    private static final long REFRESH_COOLDOWN_MS = 5_000L;
    private static final long SESSION_TTL_MS = 30L * 60L * 1000L;

    private record ProfileSession(
            UUID targetUuid,
            String category,
            ProfileViewMode mode,
            String requesterName,
            long touchedAt) {
        ProfileSession withCategory(String nextCategory) {
            return new ProfileSession(targetUuid, nextCategory, mode, requesterName, System.currentTimeMillis());
        }

        ProfileSession withMode(ProfileViewMode nextMode) {
            return new ProfileSession(targetUuid, category, nextMode, requesterName, System.currentTimeMillis());
        }

        ProfileSession touch() {
            return new ProfileSession(targetUuid, category, mode, requesterName, System.currentTimeMillis());
        }
    }

    private record CompareSession(
            UUID player1Uuid,
            UUID player2Uuid,
            String category,
            ProfileViewMode mode,
            String requesterName,
            long touchedAt) {
        CompareSession withCategory(String nextCategory) {
            return new CompareSession(player1Uuid, player2Uuid, nextCategory, mode, requesterName,
                    System.currentTimeMillis());
        }

        CompareSession withMode(ProfileViewMode nextMode) {
            return new CompareSession(player1Uuid, player2Uuid, category, nextMode, requesterName,
                    System.currentTimeMillis());
        }
    }

    private final DiscordUtils plugin;
    private final ProfileModule module;
    private final ProfileEmbedRenderer embedRenderer;
    private final ProfileCardRenderer cardRenderer;
    private final Map<String, ProfileSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, CompareSession> compareSessions = new ConcurrentHashMap<>();
    private final Map<String, Long> refreshCooldowns = new ConcurrentHashMap<>();

    public ProfileSlashCommand(DiscordUtils plugin, ProfileModule module) {
        this.plugin = plugin;
        this.module = module;
        this.embedRenderer = new ProfileEmbedRenderer();
        this.cardRenderer = module.getCardRenderer();
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null) {
            return;
        }

        if (event.getName().equalsIgnoreCase(module.getCommandName())) {
            handleProfileCommand(event, config);
        } else if (event.getName().equalsIgnoreCase(module.getCompareCommandName())) {
            handleCompareCommand(event, config);
        }
    }

    private void handleProfileCommand(SlashCommandInteractionEvent event, YamlDocument config) {
        OfflinePlayer target = plugin.getPlayerResolver().resolvePlayer(event);
        if (target == null) {
            return;
        }

        OptionMapping catOpt = event.getOption("category");
        String activeCategory = resolveCategory(catOpt != null ? catOpt.getAsString() : null);
        ProfileViewMode initialMode = resolveInitialMode(config);
        String requester = event.getUser().getName();

        event.deferReply().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            String token = createProfileSession(new ProfileSession(
                    target.getUniqueId(), activeCategory, initialMode, requester, System.currentTimeMillis()));
            renderAndSendProfile(hook, token, target, activeCategory, initialMode, requester);
        }));
    }

    private void handleCompareCommand(SlashCommandInteractionEvent event, YamlDocument config) {
        OptionMapping opt1 = event.getOption("player1");
        OptionMapping opt2 = event.getOption("player2");
        if (opt1 == null || opt2 == null) {
            event.reply("Please specify both `player1` and `player2`.").setEphemeral(true).queue();
            return;
        }

        OfflinePlayer p1 = resolveByName(opt1.getAsString());
        if (p1 == null) {
            event.reply("`" + opt1.getAsString() + "` has not played on this server before.").setEphemeral(true)
                    .queue();
            return;
        }
        OfflinePlayer p2 = resolveByName(opt2.getAsString());
        if (p2 == null) {
            event.reply("`" + opt2.getAsString() + "` has not played on this server before.").setEphemeral(true)
                    .queue();
            return;
        }

        OptionMapping catOpt = event.getOption("category");
        String activeCategory = resolveCategory(catOpt != null ? catOpt.getAsString() : null);
        ProfileViewMode initialMode = resolveInitialMode(config);
        String requester = event.getUser().getName();

        event.deferReply().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            String token = createCompareSession(new CompareSession(
                    p1.getUniqueId(), p2.getUniqueId(), activeCategory, initialMode, requester,
                    System.currentTimeMillis()));
            renderAndSendCompare(hook, token, p1, p2, activeCategory, initialMode, requester);
        }));
    }

    @Override
    public void onCommandAutoCompleteInteraction(CommandAutoCompleteInteractionEvent event) {
        if (!event.getFocusedOption().getName().equals("category")) {
            return;
        }
        String name = event.getName();
        if (!name.equalsIgnoreCase(module.getCommandName()) && !name.equalsIgnoreCase(module.getCompareCommandName())) {
            return;
        }

        String prefix = event.getFocusedOption().getValue().toLowerCase(Locale.ROOT);
        List<Command.Choice> choices = module.getRepository().getCategoriesCached().stream()
                .filter(cat -> cat.toLowerCase(Locale.ROOT).startsWith(prefix))
                .limit(25)
                .map(cat -> new Command.Choice(cat, cat))
                .toList();
        event.replyChoices(choices).queue();
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        String id = event.getComponentId();

        if (id.startsWith(BTN_THEME)) {
            handleThemeButton(event, id.substring(BTN_THEME.length()));
        } else if (id.startsWith(BTN_REFRESH) || id.startsWith(BTN_TOGGLE)) {
            handleProfileButton(event, id);
        } else if (id.startsWith(CMP_TOGGLE)) {
            handleCompareToggle(event, id.substring(CMP_TOGGLE.length()));
        }
    }

    @Override
    public void onStringSelectInteraction(StringSelectInteractionEvent event) {
        String id = event.getComponentId();
        if (event.getValues().isEmpty()) {
            return;
        }
        String selected = event.getValues().getFirst();

        if (id.startsWith(SEL_CATEGORY)) {
            handleProfileCategorySwitch(event, id.substring(SEL_CATEGORY.length()), selected);
        } else if (id.startsWith(SEL_THEME)) {
            handleThemeSelect(event, id.substring(SEL_THEME.length()), selected);
        } else if (id.startsWith(CMP_CAT)) {
            handleCompareCategorySwitch(event, id.substring(CMP_CAT.length()), selected);
        }
    }

    private void handleProfileButton(ButtonInteractionEvent event, String id) {
        boolean isRefresh = id.startsWith(BTN_REFRESH);
        String token = isRefresh ? id.substring(BTN_REFRESH.length()) : id.substring(BTN_TOGGLE.length());
        ProfileSession session = sessions.get(token);
        if (session == null) {
            event.reply("This profile view expired. Run `/" + module.getCommandName() + "` again.")
                    .setEphemeral(true).queue();
            return;
        }

        if (isRefresh) {
            long now = System.currentTimeMillis();
            Long last = refreshCooldowns.get(token);
            if (last != null && (now - last) < REFRESH_COOLDOWN_MS) {
                long remaining = Math.max(1L, (REFRESH_COOLDOWN_MS - (now - last) + 999L) / 1000L);
                event.reply("Please wait **" + remaining + "s** before refreshing again.")
                        .setEphemeral(true).queue();
                return;
            }
            refreshCooldowns.put(token, now);
        }

        if (!isRefresh && !isBothMode(module.getConfig())) {
            event.reply("Switching display views is disabled by the server administrator.").setEphemeral(true).queue();
            return;
        }

        ProfileSession updated = isRefresh ? session.touch() : session.withMode(session.mode().toggle());
        sessions.put(token, updated);

        event.deferEdit().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            OfflinePlayer target = Bukkit.getOfflinePlayer(updated.targetUuid());
            String safeCategory = resolveCategory(updated.category());
            renderAndSendProfile(hook, token, target, safeCategory, updated.mode(), updated.requesterName());
        }));
    }

    private void handleThemeButton(ButtonInteractionEvent event, String token) {
        ProfileSession session = sessions.get(token);
        if (session == null) {
            event.reply("This profile view expired. Run `/" + module.getCommandName() + "` again.")
                    .setEphemeral(true).queue();
            return;
        }

        Optional<OfflinePlayer> linked = plugin.getPlayerResolver().resolveLinkedPlayer(event.getUser().getId());
        if (linked.isEmpty() || !linked.get().getUniqueId().equals(session.targetUuid())) {
            event.reply(
                    "Only the linked owner of this Minecraft account can change its card theme (or run `/profile theme` in-game).")
                    .setEphemeral(true).queue();
            return;
        }

        Map<String, ProfileTheme> themes = ProfileTheme.loadThemes(module.getConfig());
        String currentThemeId = module.getRepository().getPlayerThemeId(session.targetUuid());
        StringSelectMenu.Builder menu = StringSelectMenu.create(SEL_THEME + session.targetUuid())
                .setPlaceholder("Choose your profile card theme");

        for (ProfileTheme theme : themes.values()) {
            SelectOption opt = SelectOption.of(theme.displayName(), theme.id())
                    .withDescription("Theme ID: " + theme.id());
            if (theme.id().equalsIgnoreCase(currentThemeId)) {
                opt = opt.withDefault(true);
            }
            menu.addOptions(opt);
        }

        event.reply("🎨 Select a theme for your profile card, then click **Refresh** on your profile:")
                .setComponents(ActionRow.of(menu.build()))
                .setEphemeral(true)
                .queue();
    }

    private void handleThemeSelect(StringSelectInteractionEvent event, String uuidStr, String chosenThemeId) {
        UUID uuid;
        try {
            uuid = UUID.fromString(uuidStr);
        } catch (IllegalArgumentException e) {
            event.reply("Invalid theme session.").setEphemeral(true).queue();
            return;
        }

        Optional<OfflinePlayer> linked = plugin.getPlayerResolver().resolveLinkedPlayer(event.getUser().getId());
        if (linked.isEmpty() || !linked.get().getUniqueId().equals(uuid)) {
            event.reply("You can only change your own profile theme.").setEphemeral(true).queue();
            return;
        }

        ProfileTheme theme = ProfileTheme.resolve(module.getConfig(), chosenThemeId);
        event.deferReply(true).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            module.getRepository().setPlayerThemeId(uuid, theme.id());
            hook.editOriginal("✅ Your profile card theme is now **" + theme.displayName()
                    + "**! Click **Refresh** to preview it.").queue();
        }));
    }

    private void handleProfileCategorySwitch(StringSelectInteractionEvent event, String token, String selected) {
        ProfileSession session = sessions.get(token);
        if (session == null) {
            event.reply("This profile view expired. Run `/" + module.getCommandName() + "` again.")
                    .setEphemeral(true).queue();
            return;
        }

        String nextCategory = resolveCategory(selected);
        ProfileSession updated = session.withCategory(nextCategory);
        sessions.put(token, updated);

        event.deferEdit().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            OfflinePlayer target = Bukkit.getOfflinePlayer(updated.targetUuid());
            renderAndSendProfile(hook, token, target, nextCategory, updated.mode(), updated.requesterName());
        }));
    }

    private void handleCompareToggle(ButtonInteractionEvent event, String token) {
        CompareSession session = compareSessions.get(token);
        if (session == null) {
            event.reply("This comparison expired. Run `/" + module.getCompareCommandName() + "` again.")
                    .setEphemeral(true).queue();
            return;
        }
        if (!isBothMode(module.getConfig())) {
            event.reply("Switching display views is disabled by the server administrator.").setEphemeral(true).queue();
            return;
        }
        CompareSession updated = session.withMode(session.mode().toggle());
        compareSessions.put(token, updated);

        event.deferEdit().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            OfflinePlayer p1 = Bukkit.getOfflinePlayer(updated.player1Uuid());
            OfflinePlayer p2 = Bukkit.getOfflinePlayer(updated.player2Uuid());
            renderAndSendCompare(hook, token, p1, p2, resolveCategory(updated.category()), updated.mode(),
                    updated.requesterName());
        }));
    }

    private void handleCompareCategorySwitch(StringSelectInteractionEvent event, String token, String selected) {
        CompareSession session = compareSessions.get(token);
        if (session == null) {
            event.reply("This comparison expired. Run `/" + module.getCompareCommandName() + "` again.")
                    .setEphemeral(true).queue();
            return;
        }
        String nextCategory = resolveCategory(selected);
        CompareSession updated = session.withCategory(nextCategory);
        compareSessions.put(token, updated);

        event.deferEdit().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            OfflinePlayer p1 = Bukkit.getOfflinePlayer(updated.player1Uuid());
            OfflinePlayer p2 = Bukkit.getOfflinePlayer(updated.player2Uuid());
            renderAndSendCompare(hook, token, p1, p2, nextCategory, updated.mode(), updated.requesterName());
        }));
    }

    private void renderAndSendProfile(InteractionHook hook, String token, OfflinePlayer target,
            String category, ProfileViewMode mode, String requesterName) {
        YamlDocument config = module.getConfig();
        List<ProfileStat> rawStats = module.getRepository().getStatsByCategory(category);
        Map<String, String> offlineSnapshots = target.isOnline()
                ? Collections.emptyMap()
                : module.getRepository().getSnapshots(target.getUniqueId());
        List<ResolvedStat> resolvedStats = embedRenderer.evaluateStats(target, rawStats, offlineSnapshots, config);
        String bio = module.getRepository().getPlayerBio(target.getUniqueId());
        List<ActionRow> components = buildProfileComponents(token, target, category, mode, config);

        if (mode == ProfileViewMode.CARD) {
            try {
                String themeId = module.getRepository().getPlayerThemeId(target.getUniqueId());
                ProfileTheme theme = ProfileTheme.resolve(config, themeId);
                byte[] png = cardRenderer.renderCard(target, category, resolvedStats, bio, requesterName, theme, config);
                hook.editOriginal("")
                        .setReplace(true)
                        .setEmbeds(Collections.emptyList())
                        .setFiles(FileUpload.fromData(png, "profile.png"))
                        .setComponents(components)
                        .queue();
                return;
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Profile card rendering failed; falling back to embed.", e);
            }
        }

        MessageEmbed embed = embedRenderer.renderEmbed(target, category, resolvedStats, bio, requesterName, config);
        hook.editOriginal("")
                .setReplace(true)
                .setAttachments(Collections.emptyList())
                .setEmbeds(embed)
                .setComponents(components)
                .queue();
    }

    private void renderAndSendCompare(InteractionHook hook, String token, OfflinePlayer p1, OfflinePlayer p2,
            String category, ProfileViewMode mode, String requesterName) {
        YamlDocument config = module.getConfig();
        List<ProfileStat> rawStats = module.getRepository().getStatsByCategory(category);
        Map<String, String> snap1 = p1.isOnline() ? Collections.emptyMap() : module.getRepository().getSnapshots(p1.getUniqueId());
        Map<String, String> snap2 = p2.isOnline() ? Collections.emptyMap() : module.getRepository().getSnapshots(p2.getUniqueId());
        List<ResolvedStat> stats1 = embedRenderer.evaluateStats(p1, rawStats, snap1, config);
        List<ResolvedStat> stats2 = embedRenderer.evaluateStats(p2, rawStats, snap2, config);
        List<ActionRow> components = buildCompareComponents(token, category, mode, config);

        if (mode == ProfileViewMode.CARD) {
            try {
                byte[] png = cardRenderer.renderCompareCard(p1, p2, category, stats1, stats2, requesterName, config);
                hook.editOriginal("")
                        .setReplace(true)
                        .setEmbeds(Collections.emptyList())
                        .setFiles(FileUpload.fromData(png, "compare.png"))
                        .setComponents(components)
                        .queue();
                return;
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Compare card rendering failed; falling back to embed.", e);
            }
        }

        MessageEmbed embed = embedRenderer.renderCompareEmbed(p1, p2, category, stats1, stats2, requesterName, config);
        hook.editOriginal("")
                .setReplace(true)
                .setAttachments(Collections.emptyList())
                .setEmbeds(embed)
                .setComponents(components)
                .queue();
    }

    private List<ActionRow> buildProfileComponents(String token, OfflinePlayer target, String activeCategory,
            ProfileViewMode mode, YamlDocument config) {
        List<ActionRow> rows = new ArrayList<>(2);
        List<Button> buttons = new ArrayList<>(3);

        buttons.add(Button.of(ButtonStyle.SECONDARY, BTN_REFRESH + token, "Refresh", Emoji.fromFormatted("🔄")));

        if (isBothMode(config)) {
            buttons.add(mode == ProfileViewMode.CARD
                    ? Button.of(ButtonStyle.PRIMARY, BTN_TOGGLE + token, "Embed View", Emoji.fromFormatted("📄"))
                    : Button.of(ButtonStyle.PRIMARY, BTN_TOGGLE + token, "Card View", Emoji.fromFormatted("🖼️")));
        }

        if (config.getBoolean("Components.Theme-Button", true) && ProfileTheme.loadThemes(config).size() > 1) {
            buttons.add(Button.of(ButtonStyle.SECONDARY, BTN_THEME + token, "Theme", Emoji.fromFormatted("🎨")));
        }

        rows.add(ActionRow.of(buttons));
        buildCategoryDropdownRow(SEL_CATEGORY + token, activeCategory).ifPresent(rows::add);
        return rows;
    }

    private List<ActionRow> buildCompareComponents(String token, String activeCategory,
            ProfileViewMode mode, YamlDocument config) {
        List<ActionRow> rows = new ArrayList<>(2);
        if (isBothMode(config)) {
            Button toggle = mode == ProfileViewMode.CARD
                    ? Button.of(ButtonStyle.PRIMARY, CMP_TOGGLE + token, "Embed View", Emoji.fromFormatted("📄"))
                    : Button.of(ButtonStyle.PRIMARY, CMP_TOGGLE + token, "Card View", Emoji.fromFormatted("🖼️"));
            rows.add(ActionRow.of(toggle));
        }
        buildCategoryDropdownRow(CMP_CAT + token, activeCategory).ifPresent(rows::add);
        return rows;
    }

    private boolean isBothMode(YamlDocument config) {
        return config != null && "BOTH".equalsIgnoreCase(config.getString("Display-Mode", "BOTH").trim());
    }

    private ProfileViewMode resolveInitialMode(YamlDocument config) {
        String raw = config != null ? config.getString("Display-Mode", "BOTH").trim() : "BOTH";
        return "EMBED".equalsIgnoreCase(raw) ? ProfileViewMode.EMBED : ProfileViewMode.CARD;
    }

    private Optional<ActionRow> buildCategoryDropdownRow(String customId, String activeCategory) {
        List<String> categories = module.getRepository().getCategoriesCached();
        if (categories.size() <= 1) {
            return Optional.empty();
        }
        StringSelectMenu.Builder menu = StringSelectMenu.create(customId)
                .setPlaceholder("Category: " + activeCategory);
        int added = 0;
        for (String cat : categories) {
            if (added >= 25) {
                break;
            }
            int count = module.getRepository().getStatsByCategory(cat).size();
            SelectOption opt = SelectOption.of(cat, cat)
                    .withDescription(count + " stat" + (count == 1 ? "" : "s"));
            if (cat.equalsIgnoreCase(activeCategory)) {
                opt = opt.withDefault(true);
            }
            menu.addOptions(opt);
            added++;
        }
        return Optional.of(ActionRow.of(menu.build()));
    }

    private OfflinePlayer resolveByName(String rawName) {
        String trimmed = rawName.trim();
        Player online = Bukkit.getPlayerExact(trimmed);
        if (online != null) {
            return online;
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(trimmed);
        return (cached != null && (cached.isOnline() || cached.hasPlayedBefore())) ? cached : null;
    }

    private String resolveCategory(String requested) {
        List<String> categories = module.getRepository().getCategoriesCached();
        if (categories.isEmpty()) {
            return ProfileRepository.DEFAULT_CATEGORY;
        }
        if (requested != null && !requested.isBlank()) {
            for (String cat : categories) {
                if (cat.equalsIgnoreCase(requested.trim())) {
                    return cat;
                }
            }
        }
        return categories.getFirst();
    }

    private String createProfileSession(ProfileSession session) {
        long cutoff = System.currentTimeMillis() - SESSION_TTL_MS;
        sessions.entrySet().removeIf(e -> e.getValue().touchedAt() < cutoff);
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        sessions.put(token, session);
        return token;
    }

    private String createCompareSession(CompareSession session) {
        long cutoff = System.currentTimeMillis() - SESSION_TTL_MS;
        compareSessions.entrySet().removeIf(e -> e.getValue().touchedAt() < cutoff);
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        compareSessions.put(token, session);
        return token;
    }
}
