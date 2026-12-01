package me.rrs.discordutils.modules.profile;

import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.util.ColorUtil;
import me.rrs.discordutils.util.MessageUtil;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * In-game /profile command:
 * - Admin subcommands (discordutils.admin): add, edit, remove, list, clear,
 * preset
 * - Player theme selection (discordutils.profile.theme): /profile theme
 * <themeName>
 */
public final class ProfileCommand implements CommandExecutor, TabCompleter {

    private static final String ADMIN_PERMISSION = "discordutils.admin";
    private static final String THEME_PERMISSION = "discordutils.profile.theme";
    private static final String BIO_PERMISSION = "discordutils.profile.bio";

    private final DiscordUtils plugin;
    private final ProfileModule module;

    public ProfileCommand(DiscordUtils plugin, ProfileModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command cmd,
            @NotNull String label, @NotNull String[] args) {
        if (!module.isEnabled()) {
            MessageUtil.error(sender, "The Profile module is currently disabled.");
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("theme")) {
            handleTheme(sender, args);
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("bio")) {
            handleBio(sender, args);
            return true;
        }

        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            if (sender.hasPermission(THEME_PERMISSION) || sender.hasPermission(BIO_PERMISSION)) {
                MessageUtil.info(sender, "Usage: /profile <theme|bio> ...");
            } else {
                MessageUtil.error(sender, plugin.getLangManager().get("common.no_permission"));
            }
            return true;
        }

        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "add" -> handleAdd(sender, args);
            case "edit" -> handleEdit(sender, args);
            case "remove" -> handleRemove(sender, args);
            case "list" -> handleList(sender, args);
            case "clear" -> handleClear(sender, args);
            case "preset" -> handlePreset(sender, args);
            case "background", "bg" -> handleBackground(sender, args);
            case "mode" -> handleMode(sender, args);
            default -> sendUsage(sender);
        }
        return true;
    }

    private void handleBackground(CommandSender sender, String[] args) {
        if (args.length < 2) {
            String current = module.getConfig().getString("Card.Background-Image", "");
            List<String> localFiles = listLocalBackgroundImages();
            MessageUtil.info(sender, "Current Card Background: " + (current.isBlank() ? "(Default / Theme)" : current));
            MessageUtil.info(sender, "Local files in plugins/DiscordUtils/backgrounds/: "
                    + (localFiles.isEmpty() ? "(none — drop .png/.jpg files there)" : String.join(", ", localFiles)));
            MessageUtil.info(sender, "Usage: /profile background <filename|url|reset>");
            return;
        }

        String value = args[1].trim();
        if (value.equalsIgnoreCase("reset") || value.equalsIgnoreCase("none") || value.equalsIgnoreCase("default")) {
            saveBackgroundSetting(sender, "");
            return;
        }

        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            saveBackgroundSetting(sender, value);
            return;
        }

        File local = module.getCardRenderer().resolveLocalBackgroundFile(value);
        if (local == null || !local.isFile()) {
            MessageUtil.error(sender, "Image file '" + value
                    + "' not found! Place your .png/.jpg file inside plugins/DiscordUtils/backgrounds/ or pass a direct https:// URL.");
            return;
        }

        saveBackgroundSetting(sender, value);
    }

    private void saveBackgroundSetting(CommandSender sender, String newValue) {
        try {
            module.getConfig().set("Card.Background-Image", newValue);
            module.getConfig().save();
            module.getCardRenderer().clearBackgroundCache();
            if (newValue.isEmpty()) {
                MessageUtil.success(sender, "Profile card background reset to default theme backdrop.");
            } else {
                MessageUtil.success(sender, "Profile card background set to '" + newValue + "'.");
            }
        } catch (IOException e) {
            MessageUtil.error(sender, "Failed to save modules/profile.yml: " + e.getMessage());
        }
    }

    private void handleMode(CommandSender sender, String[] args) {
        if (args.length < 2) {
            MessageUtil.info(sender, "Current Display-Mode: " + module.getConfig().getString("Display-Mode", "BOTH"));
            MessageUtil.info(sender, "Usage: /profile mode <both|card|embed>");
            return;
        }
        String mode = args[1].trim().toUpperCase(Locale.ROOT);
        if (!mode.equals("BOTH") && !mode.equals("CARD") && !mode.equals("EMBED")) {
            MessageUtil.error(sender, "Invalid mode. Choose 'both', 'card', or 'embed'.");
            return;
        }
        try {
            module.getConfig().set("Display-Mode", mode);
            module.getConfig().save();
            MessageUtil.success(sender, "Profile display mode set to " + mode + ".");
        } catch (IOException e) {
            MessageUtil.error(sender, "Failed to save modules/profile.yml: " + e.getMessage());
        }
    }

    private List<String> listLocalBackgroundImages() {
        File dir = module.getCardRenderer().getBackgroundsDir();
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<>();
        for (File f : files) {
            if (!f.isFile()) {
                continue;
            }
            String lower = f.getName().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                    || lower.endsWith(".gif") || lower.endsWith(".bmp")) {
                names.add(f.getName());
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private void handleBio(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            MessageUtil.error(sender, "Only players can set a personal profile bio.");
            return;
        }
        if (!player.hasPermission(BIO_PERMISSION) && !player.hasPermission(ADMIN_PERMISSION)) {
            MessageUtil.error(player, plugin.getLangManager().get("common.no_permission"));
            return;
        }
        if (args.length < 2) {
            String current = module.getRepository().getPlayerBio(player.getUniqueId());
            MessageUtil.info(player, "Current bio: " + (current.isBlank() ? "(none)" : current));
            MessageUtil.info(player, "Usage: /profile bio <text|clear>");
            return;
        }

        if (args.length == 2 && args[1].equalsIgnoreCase("clear")) {
            plugin.getTaskScheduler().runAsync(() -> {
                module.getRepository().setPlayerBio(player.getUniqueId(), "");
                plugin.getTaskScheduler().runGlobal(() ->
                        MessageUtil.success(player, plugin.getLangManager().get("profile.bio_cleared")));
            });
            return;
        }

        String rawBio = ColorUtil.stripColors(String.join(" ", Arrays.copyOfRange(args, 1, args.length))).trim();
        int maxLen = Math.max(20, Math.min(150, module.getConfig().getInt("Card.Bio-Max-Length", 90)));
        if (rawBio.length() > maxLen) {
            MessageUtil.error(player, plugin.getLangManager().get("profile.bio_too_long", "{max}", String.valueOf(maxLen)));
            return;
        }

        plugin.getTaskScheduler().runAsync(() -> {
            module.getRepository().setPlayerBio(player.getUniqueId(), rawBio);
            plugin.getTaskScheduler().runGlobal(() ->
                    MessageUtil.success(player, plugin.getLangManager().get("profile.bio_updated")));
        });
    }

    private void handleTheme(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            MessageUtil.error(sender, "Only players can select a personal profile card theme.");
            return;
        }
        if (!player.hasPermission(THEME_PERMISSION) && !player.hasPermission(ADMIN_PERMISSION)) {
            MessageUtil.error(sender, "You don't have permission to customize your profile theme!");
            return;
        }

        Map<String, ProfileTheme> themes = ProfileTheme.loadThemes(module.getConfig());
        if (args.length < 2) {
            String current = module.getRepository().getPlayerThemeId(player.getUniqueId());
            MessageUtil.info(player,
                    "Current theme: " + current + " | Available: " + String.join(", ", themes.keySet()));
            MessageUtil.info(player, "Usage: /profile theme <name>");
            return;
        }

        String requested = args[1].trim().toLowerCase(Locale.ROOT);
        ProfileTheme chosen = themes.get(requested);
        if (chosen == null) {
            MessageUtil.error(player,
                    "Unknown theme '" + args[1] + "'. Available: " + String.join(", ", themes.keySet()));
            return;
        }

        plugin.getTaskScheduler().runAsync(() -> {
            boolean saved = module.getRepository().setPlayerThemeId(player.getUniqueId(), chosen.id());
            plugin.getTaskScheduler().runGlobal(() -> {
                if (saved) {
                    MessageUtil.success(player, "Profile card theme updated to '" + chosen.displayName() + "'!");
                } else {
                    MessageUtil.error(player, "Failed to save theme preference.");
                }
            });
        });
    }

    private void sendUsage(CommandSender sender) {
        MessageUtil.info(sender, "--- Profile Management ---");
        MessageUtil.info(sender, "/profile theme <name> - Choose your personal card theme");
        MessageUtil.info(sender, "/profile mode <card|embed> - Set default Discord view mode");
        MessageUtil.info(sender, "/profile background <file|url|reset> - Set custom Image Card background");
        MessageUtil.info(sender, "/profile add [category] <title> <placeholder>");
        MessageUtil.info(sender, "/profile edit <title|papi|category> <category> <title> <newValue>");
        MessageUtil.info(sender, "/profile remove <category> <title>");
        MessageUtil.info(sender, "/profile list [category]");
        MessageUtil.info(sender, "/profile clear [category]");
        MessageUtil.info(sender, "/profile preset <survival|pvp|rpg>");
    }

    private void handleAdd(CommandSender sender, String[] args) {
        String category;
        String title;
        String placeholder;

        if (args.length == 3) {
            category = ProfileRepository.DEFAULT_CATEGORY;
            title = args[1];
            placeholder = args[2];
        } else if (args.length == 4) {
            category = args[1];
            title = args[2];
            placeholder = args[3];
        } else {
            MessageUtil.error(sender, "Usage: /profile add [category] <title> <placeholder>");
            return;
        }

        if (!isValidPlaceholder(placeholder)) {
            MessageUtil.error(sender, "Invalid placeholder format (expected %placeholder_name%).");
            return;
        }

        plugin.getTaskScheduler().runAsync(() -> {
            boolean added = module.getRepository().addStat(category, title, placeholder);
            plugin.getTaskScheduler().runGlobal(() -> {
                if (added) {
                    MessageUtil.success(sender, "Added [" + category + "] '" + title + "' -> " + placeholder);
                } else {
                    MessageUtil.error(sender, "Stat '" + title + "' already exists in category '" + category + "'.");
                }
            });
        });
    }

    private void handleEdit(CommandSender sender, String[] args) {
        if (args.length != 5) {
            MessageUtil.error(sender, "Usage: /profile edit <title|papi|category> <category> <title> <newValue>");
            return;
        }

        String field = args[1].toLowerCase(Locale.ROOT);
        String category = args[2];
        String title = args[3];
        String newValue = args[4];

        switch (field) {
            case "title" -> plugin.getTaskScheduler().runAsync(() -> {
                boolean updated = module.getRepository().renameTitle(category, title, newValue);
                plugin.getTaskScheduler().runGlobal(() -> {
                    if (updated) {
                        MessageUtil.success(sender,
                                "Renamed [" + category + "] '" + title + "' to '" + newValue + "'.");
                    } else {
                        MessageUtil.error(sender, "Could not rename '" + title + "' in '" + category + "'.");
                    }
                });
            });
            case "papi" -> {
                if (!isValidPlaceholder(newValue)) {
                    MessageUtil.error(sender, "Invalid placeholder format (expected %placeholder_name%).");
                    return;
                }
                plugin.getTaskScheduler().runAsync(() -> {
                    boolean updated = module.getRepository().updatePlaceholder(category, title, newValue);
                    plugin.getTaskScheduler().runGlobal(() -> {
                        if (updated) {
                            MessageUtil.success(sender,
                                    "Updated placeholder for [" + category + "] '" + title + "' -> " + newValue);
                        } else {
                            MessageUtil.error(sender, "Stat '" + title + "' not found in category '" + category + "'.");
                        }
                    });
                });
            }
            case "category" -> plugin.getTaskScheduler().runAsync(() -> {
                boolean updated = module.getRepository().moveCategory(category, title, newValue);
                plugin.getTaskScheduler().runGlobal(() -> {
                    if (updated) {
                        MessageUtil.success(sender,
                                "Moved '" + title + "' from [" + category + "] to [" + newValue + "].");
                    } else {
                        MessageUtil.error(sender, "Could not move '" + title + "' to category '" + newValue + "'.");
                    }
                });
            });
            default -> MessageUtil.error(sender, "Invalid field. Use 'title', 'papi', or 'category'.");
        }
    }

    private void handleRemove(CommandSender sender, String[] args) {
        String category;
        String title;
        if (args.length == 2) {
            category = ProfileRepository.DEFAULT_CATEGORY;
            title = args[1];
        } else if (args.length == 3) {
            category = args[1];
            title = args[2];
        } else {
            MessageUtil.error(sender, "Usage: /profile remove <category> <title>");
            return;
        }

        plugin.getTaskScheduler().runAsync(() -> {
            boolean removed = module.getRepository().removeStat(category, title);
            plugin.getTaskScheduler().runGlobal(() -> {
                if (removed) {
                    MessageUtil.success(sender, "Removed [" + category + "] '" + title + "'.");
                } else {
                    MessageUtil.error(sender, "Stat '" + title + "' not found in category '" + category + "'.");
                }
            });
        });
    }

    private void handleList(CommandSender sender, String[] args) {
        ProfileRepository repo = module.getRepository();
        if (args.length >= 2) {
            String cat = args[1];
            List<ProfileStat> stats = repo.getStatsByCategory(cat);
            if (stats.isEmpty()) {
                MessageUtil.info(sender, "No stats found in category '" + cat + "'.");
                return;
            }
            MessageUtil.info(sender, "Profile Stats in [" + stats.getFirst().category() + "] (" + stats.size() + "):");
            for (ProfileStat stat : stats) {
                MessageUtil.info(sender, " - " + stat.title() + " => " + stat.placeholder());
            }
            return;
        }

        List<String> categories = repo.getCategoriesCached();
        if (categories.isEmpty()) {
            MessageUtil.info(sender, "No profile stats configured. Use /profile add or /profile preset survival.");
            return;
        }

        MessageUtil.info(sender, "Configured Profile Categories (" + categories.size() + "):");
        for (String cat : categories) {
            List<ProfileStat> stats = repo.getStatsByCategory(cat);
            MessageUtil.info(sender, "[" + cat + "] (" + stats.size() + " stat(s)):");
            for (ProfileStat stat : stats) {
                MessageUtil.info(sender, "  • " + stat.title() + " => " + stat.placeholder());
            }
        }
    }

    private void handleClear(CommandSender sender, String[] args) {
        if (args.length >= 2) {
            String cat = args[1];
            plugin.getTaskScheduler().runAsync(() -> {
                int removed = module.getRepository().clearCategory(cat);
                plugin.getTaskScheduler().runGlobal(() -> MessageUtil.success(sender,
                        "Removed " + removed + " stat(s) from category '" + cat + "'."));
            });
        } else {
            plugin.getTaskScheduler().runAsync(() -> {
                int removed = module.getRepository().clearAll();
                plugin.getTaskScheduler().runGlobal(
                        () -> MessageUtil.success(sender, "Cleared all profile stats (" + removed + " removed)."));
            });
        }
    }

    private void handlePreset(CommandSender sender, String[] args) {
        if (args.length < 2) {
            MessageUtil.error(sender, "Usage: /profile preset <survival|pvp|rpg>");
            return;
        }

        String sep = module.getConfig().getString("Embed.Separator", "_");
        String presetName = args[1].toLowerCase(Locale.ROOT);
        List<ProfileStat> preset = switch (presetName) {
            case "survival", "1" -> List.of(
                    new ProfileStat("Overview", "Rank", "%vault_prefix%", 0),
                    new ProfileStat("Overview", "Level", "%player_level%", 1),
                    new ProfileStat("Overview", "Balance", "%vault_eco_balance_formatted%", 2),
                    new ProfileStat("Overview", "Ping", "%player_ping%", 3),
                    new ProfileStat("Overview", "Play" + sep + "Time", "%statistic_time_played%", 4),
                    new ProfileStat("Combat", "Players" + sep + "Killed", "%statistic_player_kills%", 5),
                    new ProfileStat("Combat", "Mobs" + sep + "Killed", "%statistic_mob_kills%", 6),
                    new ProfileStat("Combat", "Deaths", "%statistic_deaths%", 7),
                    new ProfileStat("World", "Blocks" + sep + "Mined", "%statistic_mine_block%", 8),
                    new ProfileStat("World", "Jumps", "%statistic_jump%", 9));
            case "pvp" -> List.of(
                    new ProfileStat("Combat", "Kills", "%statistic_player_kills%", 0),
                    new ProfileStat("Combat", "Deaths", "%statistic_deaths%", 1),
                    new ProfileStat("Combat", "Mobs" + sep + "Killed", "%statistic_mob_kills%", 2),
                    new ProfileStat("Combat", "Damage" + sep + "Dealt", "%statistic_damage_dealt%", 3),
                    new ProfileStat("Overview", "Rank", "%vault_prefix%", 4),
                    new ProfileStat("Overview", "Ping", "%player_ping%", 5),
                    new ProfileStat("Overview", "Play" + sep + "Time", "%statistic_time_played%", 6));
            case "rpg" -> List.of(
                    new ProfileStat("Character", "Rank", "%vault_prefix%", 0),
                    new ProfileStat("Character", "Level", "%player_level%", 1),
                    new ProfileStat("Character", "Health", "%player_health%", 2),
                    new ProfileStat("Character", "Play" + sep + "Time", "%statistic_time_played%", 3),
                    new ProfileStat("Combat", "Kills", "%statistic_player_kills%", 4),
                    new ProfileStat("Combat", "Mobs" + sep + "Killed", "%statistic_mob_kills%", 5),
                    new ProfileStat("Combat", "Deaths", "%statistic_deaths%", 6),
                    new ProfileStat("Wealth", "Balance", "%vault_eco_balance_formatted%", 7),
                    new ProfileStat("Wealth", "Blocks" + sep + "Mined", "%statistic_mine_block%", 8));
            default -> null;
        };

        if (preset == null) {
            MessageUtil.error(sender, "Unknown preset '" + args[1] + "'. Available: survival, pvp, rpg.");
            return;
        }

        plugin.getTaskScheduler().runAsync(() -> {
            int added = 0;
            for (ProfileStat stat : preset) {
                if (module.getRepository().addStat(stat.category(), stat.title(), stat.placeholder())) {
                    added++;
                }
            }
            int finalAdded = added;
            plugin.getTaskScheduler().runGlobal(() -> MessageUtil.success(sender,
                    "Preset '" + presetName + "' applied (" + finalAdded + " stat(s) added)."));
        });
    }

    private boolean isValidPlaceholder(String value) {
        return value != null && value.length() >= 3 && value.startsWith("%") && value.endsWith("%");
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command cmd,
            @NotNull String alias, @NotNull String[] args) {
        if (!module.isEnabled()) {
            return Collections.emptyList();
        }

        boolean isAdmin = sender.hasPermission(ADMIN_PERMISSION);
        boolean canTheme = isAdmin || sender.hasPermission(THEME_PERMISSION);
        boolean canBio = isAdmin || sender.hasPermission(BIO_PERMISSION);
        if (!canTheme && !canBio) {
            return Collections.emptyList();
        }

        ProfileRepository repo = module.getRepository();
        if (args.length == 1) {
            List<String> subs = new ArrayList<>();
            if (canTheme) {
                subs.add("theme");
            }
            if (canBio) {
                subs.add("bio");
            }
            if (isAdmin) {
                subs.addAll(Arrays.asList("mode", "background", "add", "edit", "remove", "list", "clear", "preset"));
            }
            return filterPrefix(subs, args[0]);
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("theme") && args.length == 2) {
            return filterPrefix(new ArrayList<>(ProfileTheme.loadThemes(module.getConfig()).keySet()), args[1]);
        }
        if (sub.equals("bio") && args.length == 2) {
            return filterPrefix(List.of("clear"), args[1]);
        }
        if (!isAdmin) {
            return Collections.emptyList();
        }

        if (args.length == 2) {
            return switch (sub) {
                case "mode" -> filterPrefix(Arrays.asList("both", "card", "embed"), args[1]);
                case "background", "bg" -> {
                    List<String> bgOptions = new ArrayList<>();
                    bgOptions.add("reset");
                    bgOptions.addAll(listLocalBackgroundImages());
                    yield filterPrefix(bgOptions, args[1]);
                }
                case "preset" -> filterPrefix(Arrays.asList("survival", "pvp", "rpg"), args[1]);
                case "edit" -> filterPrefix(Arrays.asList("title", "papi", "category"), args[1]);
                case "add", "remove", "list", "clear" -> filterPrefix(repo.getCategoriesCached(), args[1]);
                default -> Collections.emptyList();
            };
        }

        if (args.length == 3) {
            if (sub.equals("edit")) {
                return filterPrefix(repo.getCategoriesCached(), args[2]);
            }
            if (sub.equals("remove")) {
                return filterPrefix(repo.getTitlesInCategory(args[1]), args[2]);
            }
        }

        if (args.length == 4 && sub.equals("edit")) {
            return filterPrefix(repo.getTitlesInCategory(args[2]), args[3]);
        }

        if (args.length == 5 && sub.equals("edit") && args[1].equalsIgnoreCase("category")) {
            return filterPrefix(repo.getCategoriesCached(), args[4]);
        }

        return Collections.emptyList();
    }

    private List<String> filterPrefix(List<String> options, String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) {
                matches.add(option);
            }
        }
        return matches;
    }
}
