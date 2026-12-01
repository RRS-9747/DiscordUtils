package me.rrs.discordutils.command;

import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.module.PluginModule;
import me.rrs.discordutils.util.MessageUtil;
import net.dv8tion.jda.api.JDA;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Administrative command handler for /discordutils (/du).
 */
public final class DiscordUtilsCommand implements CommandExecutor, TabCompleter {

    private static final String ADMIN_PERMISSION = "discordutils.admin";
    private final DiscordUtils plugin;

    public DiscordUtilsCommand(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            MessageUtil.info(sender, "DiscordUtils v" + plugin.getPluginMeta().getVersion()
                    + " by RRS. Run /" + label + " help for commands.");
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload" -> handleReload(sender);
            case "status" -> handleStatus(sender);
            case "purchase" -> handlePurchase(sender, label, args);
            case "help" -> handleHelp(sender, label);
            default -> MessageUtil.error(sender, "Unknown subcommand. Usage: /" + label + " <reload|status|purchase|help>");
        }
        return true;
    }

    private void handlePurchase(CommandSender sender, String label, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            MessageUtil.error(sender, "You don't have permission to use this command!");
            return;
        }
        if (args.length < 3) {
            MessageUtil.error(sender, "Usage: /" + label + " purchase <player> <package> [price]");
            return;
        }
        String player = args[1];
        String pkg = args[2].replace('_', ' ');
        String price = args.length >= 4 ? String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)) : "";
        for (PluginModule module : plugin.getModuleManager().getModules()) {
            if (module instanceof me.rrs.discordutils.modules.integrations.IntegrationsModule im
                    && im.isEnabled() && im.getStoreFeedHook() != null) {
                boolean sent = im.getStoreFeedHook().postPurchase(player, pkg, price);
                if (sent) {
                    MessageUtil.success(sender, "Store purchase announcement sent for " + player + " (" + pkg + ").");
                } else {
                    MessageUtil.error(sender, "Store-Feed is disabled or Channel-ID is missing in modules/integrations.yml.");
                }
                return;
            }
        }
        MessageUtil.error(sender, "Integrations module is not enabled.");
    }

    private void handleReload(CommandSender sender) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            MessageUtil.error(sender, "You don't have permission to use this command!");
            return;
        }

        try {
            plugin.reloadPlugin();
            MessageUtil.success(sender, "Configuration, bot presence, and modules reloaded.");
        } catch (Exception e) {
            MessageUtil.error(sender, "Reload failed: " + e.getMessage());
            plugin.getLogger().severe("Reload failed: " + e.getMessage());
        }
    }

    private void handleStatus(CommandSender sender) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            MessageUtil.error(sender, "You don't have permission to use this command!");
            return;
        }

        JDA jda = plugin.getBotManager().getJda();
        String botStatus = (jda != null)
                ? jda.getStatus().name() + " (" + jda.getSelfUser().getName() + ", " + jda.getGatewayPing() + "ms)"
                : "DISCONNECTED";

        String dbStatus = plugin.getDatabaseManager().isInitialized()
                ? "CONNECTED (" + plugin.getDatabaseManager().getDatabaseType() + ")"
                : "DISCONNECTED";

        String runtime = plugin.getTaskScheduler().isFolia() ? "Folia" : "Paper/Bukkit";

        MessageUtil.info(sender, "--- DiscordUtils Status ---");
        MessageUtil.info(sender, "Version: " + plugin.getPluginMeta().getVersion() + " | Runtime: " + runtime);
        MessageUtil.info(sender, "Discord Bot: " + botStatus);
        MessageUtil.info(sender, "Database: " + dbStatus);

        StringBuilder moduleSummary = new StringBuilder();
        for (PluginModule module : plugin.getModuleManager().getModules()) {
            if (!moduleSummary.isEmpty()) {
                moduleSummary.append(", ");
            }
            moduleSummary.append(module.getDisplayName())
                    .append("=")
                    .append(module.isEnabled() ? "ON" : "OFF");
        }
        MessageUtil.info(sender, "Modules: " + moduleSummary);
    }

    private void handleHelp(CommandSender sender, String label) {
        MessageUtil.info(sender, "--- DiscordUtils Commands ---");
        MessageUtil.info(sender, "/" + label + " help - Show this help menu");
        if (sender.hasPermission("discordutils.profile.theme") || sender.hasPermission(ADMIN_PERMISSION)) {
            MessageUtil.info(sender, "/profile theme <name> - Choose your personal profile card theme");
        }
        if (sender.hasPermission("discordutils.staffchat")) {
            MessageUtil.info(sender, "/sc <message> - Send a message to private staff chat");
        }
        if (sender.hasPermission(ADMIN_PERMISSION)) {
            MessageUtil.info(sender, "/" + label + " reload - Reload configs, presence, and modules");
            MessageUtil.info(sender, "/" + label + " status - Show bot, database, and module diagnostics");
            MessageUtil.info(sender, "/profile mode <card|embed> - Set default Discord profile view mode");
            MessageUtil.info(sender, "/profile background <file|url|reset> - Set custom Image Card background");
            MessageUtil.info(sender, "/profile add [category] <title> <placeholder> - Add a profile stat");
            MessageUtil.info(sender, "/profile edit <title|papi|category> <category> <title> <newValue> - Edit a stat");
            MessageUtil.info(sender, "/profile remove <category> <title> - Remove a profile stat");
            MessageUtil.info(sender, "/profile list [category] - List configured profile stats");
            MessageUtil.info(sender, "/profile clear [category] - Clear profile stats");
            MessageUtil.info(sender, "/profile preset <survival|pvp|rpg> - Load a multi-tab stat preset");
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (args.length != 1) {
            return Collections.emptyList();
        }

        List<String> candidates = new ArrayList<>();
        candidates.add("help");
        if (sender.hasPermission(ADMIN_PERMISSION)) {
            candidates.add("reload");
            candidates.add("status");
        }

        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String candidate : candidates) {
            if (candidate.startsWith(prefix)) {
                matches.add(candidate);
            }
        }
        return matches;
    }
}
