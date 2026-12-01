package me.rrs.discordutils.discord;

import github.scarsz.discordsrv.DiscordSRV;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionContextType;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.essentialsx.api.v2.services.discordlink.DiscordLinkService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves Minecraft OfflinePlayers from Discord slash command options and linked accounts
 * (DiscordSRV / EssentialsDiscordLink), with consistent validation and non-blocking lookups.
 */
public final class PlayerResolver {

    public boolean isAccountLinkingAvailable() {
        return Bukkit.getPluginManager().isPluginEnabled("DiscordSRV")
                || Bukkit.getPluginManager().isPluginEnabled("EssentialsDiscordLink");
    }

    /**
     * Builds a standard player-lookup slash command with optional user/name options if an
     * account-linking plugin is installed, or a required name option otherwise.
     */
    public SlashCommandData buildPlayerLookupCommand(String commandName, String description) {
        String normalized = commandName.trim().toLowerCase(Locale.ROOT);
        SlashCommandData command = Commands.slash(normalized, description)
                .setContexts(InteractionContextType.GUILD);

        if (isAccountLinkingAvailable()) {
            command.addOption(OptionType.USER, "user", "Discord user linked to a Minecraft account", false)
                    .addOption(OptionType.STRING, "name", "Minecraft username", false);
        } else {
            command.addOption(OptionType.STRING, "name", "Minecraft username", true);
        }
        return command;
    }

    /**
     * Resolves a player who has played on the server. If resolution fails, sends an ephemeral
     * error response to {@code event} and returns {@code null}.
     */
    public OfflinePlayer resolvePlayer(SlashCommandInteractionEvent event) {
        OptionMapping userOption = event.getOption("user");
        OptionMapping nameOption = event.getOption("name");

        if (userOption != null) {
            User mentionedUser = userOption.getAsUser();
            if (mentionedUser.isBot()) {
                event.reply("`" + mentionedUser.getName() + "` is a bot!")
                        .setEphemeral(true)
                        .queue();
                return null;
            }

            OfflinePlayer linked = getPlayerFromDiscord(mentionedUser.getId());
            if (linked == null) {
                event.reply("`" + mentionedUser.getName() + "` is not linked to a Minecraft account.")
                        .setEphemeral(true)
                        .queue();
                return null;
            }
            return verifyHasPlayed(event, linked, safeName(linked));
        }

        if (nameOption != null) {
            String requestedName = nameOption.getAsString().trim();
            if (requestedName.isEmpty()) {
                event.reply("Please provide a valid Minecraft username.")
                        .setEphemeral(true)
                        .queue();
                return null;
            }

            Player online = Bukkit.getPlayerExact(requestedName);
            if (online != null) {
                return online;
            }

            OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(requestedName);
            if (cached == null) {
                event.reply("`" + requestedName + "` has not played on this server before.")
                        .setEphemeral(true)
                        .queue();
                return null;
            }
            return verifyHasPlayed(event, cached, requestedName);
        }

        // Default to the invoking Discord user
        OfflinePlayer selfLinked = getPlayerFromDiscord(event.getUser().getId());
        if (selfLinked == null) {
            String message = isAccountLinkingAvailable()
                    ? "Your Discord account is not linked! Link your account or specify a `name`."
                    : "Please specify a Minecraft `name`.";
            event.reply(message).setEphemeral(true).queue();
            return null;
        }
        return verifyHasPlayed(event, selfLinked, safeName(selfLinked));
    }

    public static String safeName(OfflinePlayer player) {
        if (player == null) {
            return "Unknown";
        }
        String name = player.getName();
        return (name != null && !name.isBlank()) ? name : player.getUniqueId().toString();
    }

    private OfflinePlayer verifyHasPlayed(SlashCommandInteractionEvent event, OfflinePlayer player, String displayName) {
        if (!player.isOnline() && !player.hasPlayedBefore()) {
            event.reply("`" + displayName + "` has not played on this server before.")
                    .setEphemeral(true)
                    .queue();
            return null;
        }
        return player;
    }

    /**
     * Resolves a Discord user ID to their linked Minecraft OfflinePlayer if DiscordSRV or
     * EssentialsDiscordLink is installed and the user is linked.
     */
    public Optional<OfflinePlayer> resolveLinkedPlayer(String discordId) {
        return Optional.ofNullable(getPlayerFromDiscord(discordId));
    }

    /**
     * Reverse lookup: resolves a Minecraft player UUID to their linked Discord User ID.
     */
    public Optional<String> resolveDiscordId(UUID playerUuid) {
        if (playerUuid == null) {
            return Optional.empty();
        }
        if (Bukkit.getPluginManager().isPluginEnabled("DiscordSRV")) {
            DiscordSRV srv = DiscordSRV.getPlugin();
            if (srv != null && srv.getAccountLinkManager() != null) {
                String id = srv.getAccountLinkManager().getDiscordId(playerUuid);
                if (id != null && !id.isBlank()) {
                    return Optional.of(id);
                }
            }
        }
        if (Bukkit.getPluginManager().isPluginEnabled("EssentialsDiscordLink")) {
            DiscordLinkService linkService = Bukkit.getServicesManager().load(DiscordLinkService.class);
            if (linkService != null) {
                String id = linkService.getDiscordId(playerUuid);
                if (id != null && !id.isBlank()) {
                    return Optional.of(id);
                }
            }
        }
        return Optional.empty();
    }

    private OfflinePlayer getPlayerFromDiscord(String discordId) {
        if (discordId == null || discordId.isBlank()) {
            return null;
        }

        if (Bukkit.getPluginManager().isPluginEnabled("DiscordSRV")) {
            DiscordSRV srv = DiscordSRV.getPlugin();
            if (srv != null && srv.getAccountLinkManager() != null) {
                UUID uuid = srv.getAccountLinkManager().getUuid(discordId);
                if (uuid != null) {
                    return Bukkit.getOfflinePlayer(uuid);
                }
            }
        }

        if (Bukkit.getPluginManager().isPluginEnabled("EssentialsDiscordLink")) {
            DiscordLinkService linkService = Bukkit.getServicesManager().load(DiscordLinkService.class);
            if (linkService != null) {
                UUID uuid = linkService.getUUID(discordId);
                if (uuid != null) {
                    return Bukkit.getOfflinePlayer(uuid);
                }
            }
        }

        return null;
    }
}
