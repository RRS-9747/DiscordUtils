package me.rrs.discordutils.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;

/**
 * Consistent Adventure-based messaging for Minecraft commands and notifications.
 */
public final class MessageUtil {

    private static final Component PREFIX_INFO = Component.text("[DiscordUtils] ", NamedTextColor.AQUA);
    private static final Component PREFIX_SUCCESS = Component.text("[DiscordUtils] ", NamedTextColor.GREEN);
    private static final Component PREFIX_ERROR = Component.text("[DiscordUtils] ", NamedTextColor.RED);

    private MessageUtil() {
    }

    public static void info(CommandSender sender, String message) {
        sender.sendMessage(PREFIX_INFO.append(Component.text(message, NamedTextColor.WHITE)));
    }

    public static void success(CommandSender sender, String message) {
        sender.sendMessage(PREFIX_SUCCESS.append(Component.text(message, NamedTextColor.WHITE)));
    }

    public static void error(CommandSender sender, String message) {
        sender.sendMessage(PREFIX_ERROR.append(Component.text(message, NamedTextColor.RED)));
    }
}
