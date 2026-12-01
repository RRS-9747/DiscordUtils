package me.rrs.discordutils.modules.chatsync;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.util.ColorUtil;
import me.rrs.discordutils.util.MessageUtil;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;

/**
 * In-game /sc (/staffchat) command bridging Minecraft staff chat with a private Discord staff channel.
 */
public final class StaffChatCommand implements CommandExecutor {

    private final DiscordUtils plugin;
    private final ChatSyncModule module;

    public StaffChatCommand(DiscordUtils plugin, ChatSyncModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        YamlDocument config = module.getConfig();
        if (!module.isEnabled() || config == null || !config.getBoolean("Staff-Chat.Enabled", false)) {
            MessageUtil.error(sender, "Staff Chat is currently disabled.");
            return true;
        }

        String permission = config.getString("Staff-Chat.Permission", "discordutils.staffchat");
        if (!sender.hasPermission(permission)) {
            MessageUtil.error(sender, "You don't have permission to use staff chat!");
            return true;
        }

        if (args.length == 0) {
            MessageUtil.error(sender, "Usage: /" + label + " <message>");
            return true;
        }

        String rawMessage = String.join(" ", args);
        String senderName = sender.getName();

        // Broadcast to online staff + console in Minecraft
        String mcFormat = config.getString("Staff-Chat.Minecraft-Format", "&c[Staff] &e{user}&8: &f{message}");
        Component rendered = ColorUtil.fromLegacy(mcFormat)
                .replaceText(TextReplacementConfig.builder()
                        .matchLiteral("{user}")
                        .replacement(Component.text(senderName))
                        .build())
                .replaceText(TextReplacementConfig.builder()
                        .matchLiteral("{message}")
                        .replacement(Component.text(rawMessage))
                        .build());

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission(permission)) {
                online.sendMessage(rendered);
            }
        }
        Bukkit.getConsoleSender().sendMessage(rendered);

        // Forward to Discord staff channel
        String staffChannelId = config.getString("Staff-Chat.Channel-ID", "");
        if (staffChannelId != null && !staffChannelId.isBlank()) {
            JDA jda = plugin.getBotManager().getJda();
            if (jda != null) {
                GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, staffChannelId.trim());
                if (channel != null) {
                    String discordFormat = config.getString("Staff-Chat.Discord-Format", "🛡️ **{user}**: {message}");
                    String formatted = discordFormat
                            .replace("{user}", senderName)
                            .replace("{message}", ColorUtil.stripColors(rawMessage));
                    channel.sendMessage(formatted)
                            .setAllowedMentions(Collections.emptyList())
                            .queue(null, err -> plugin.getLogger().warning("StaffChat Discord send failed: " + err.getMessage()));
                }
            }
        }
        return true;
    }
}
