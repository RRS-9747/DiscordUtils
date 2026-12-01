package me.rrs.discordutils.modules.chatsync;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.awt.Color;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Forwards Discord messages (main chat + private staff chat) into Minecraft with:
 * - True Discord highest-role RGB colors
 * - Reply context with hover preview of original message
 * - Clickable attachment links
 * - Clean custom emoji formatting & regex/anti-spam filtering
 */
public final class DiscordToMinecraftListener extends ListenerAdapter {

    private static final Pattern CUSTOM_EMOJI_PATTERN = Pattern.compile("<a?:([a-zA-Z0-9_]+):\\d+>");

    private final ChatSyncModule module;

    public DiscordToMinecraftListener(ChatSyncModule module) {
        this.module = module;
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (event.getAuthor().isBot() || event.isWebhookMessage()) {
            return;
        }

        YamlDocument config = module.getConfig();
        if (config == null) {
            return;
        }

        String channelId = event.getChannel().getId();
        String mainChannelId = safeTrim(config.getString("Channel-ID", ""));
        String staffChannelId = safeTrim(config.getString("Staff-Chat.Channel-ID", ""));

        boolean isMain = !mainChannelId.isEmpty() && channelId.equals(mainChannelId)
                && config.getBoolean("Discord-To-Minecraft.Enabled", true);
        boolean isStaff = !staffChannelId.isEmpty() && channelId.equals(staffChannelId)
                && config.getBoolean("Staff-Chat.Enabled", false);

        if (!isMain && !isStaff) {
            return;
        }

        if (!isStaff && module.getChatFilter().isRateLimited("dc:" + event.getAuthor().getId(), config)) {
            return;
        }

        String rawContent = event.getMessage().getContentDisplay().trim();
        rawContent = CUSTOM_EMOJI_PATTERN.matcher(rawContent).replaceAll(":$1:");

        List<Message.Attachment> attachments = event.getMessage().getAttachments();
        if (rawContent.isEmpty() && attachments.isEmpty()) {
            return;
        }

        if (!isStaff && !rawContent.isEmpty()) {
            String filtered = module.getChatFilter().applyRegexFilter(rawContent, config);
            if (filtered == null) {
                return;
            }
            rawContent = filtered;
        }

        Member member = event.getMember();
        String authorName = member != null ? member.getEffectiveName() : event.getAuthor().getName();
        Role topRole = resolveTopColoredRole(member);
        TextColor roleColor = (topRole != null && topRole.getColors().getPrimary() != null)
                ? TextColor.color(topRole.getColors().getPrimary().getRGB() & 0xFFFFFF)
                : NamedTextColor.GRAY;
        String roleName = topRole != null ? topRole.getName() : "";

        // Build message component + clickable attachments
        Component contentComp = Component.text(rawContent);
        if (!attachments.isEmpty()) {
            for (Message.Attachment att : attachments) {
                String label = att.isImage() ? "[Image: " + att.getFileName() + "]" : "[File: " + att.getFileName() + "]";
                Component attComp = Component.text((rawContent.isEmpty() ? "" : " ") + label, NamedTextColor.AQUA)
                        .clickEvent(ClickEvent.openUrl(att.getUrl()))
                        .hoverEvent(HoverEvent.showText(Component.text("Click to open " + att.getFileName(), NamedTextColor.GRAY)));
                contentComp = contentComp.append(attComp);
            }
        }

        // Optional reply prefix with hover preview
        Component replyPrefix = Component.empty();
        Message referenced = event.getMessage().getReferencedMessage();
        if (referenced != null && config.getBoolean("Discord-To-Minecraft.Show-Replies", true)) {
            String refAuthor = referenced.getMember() != null
                    ? referenced.getMember().getEffectiveName()
                    : referenced.getAuthor().getName();
            String refText = referenced.getContentDisplay().trim();
            if (refText.isEmpty()) {
                refText = referenced.getAttachments().isEmpty() ? "(embed)" : "[Attachment]";
            }
            if (refText.length() > 120) {
                refText = refText.substring(0, 120) + "...";
            }
            replyPrefix = Component.text("↩ " + refAuthor + " ", NamedTextColor.DARK_GRAY)
                    .hoverEvent(HoverEvent.showText(Component.text(refAuthor + ": " + refText, NamedTextColor.GRAY)));
        }

        Component userComp = Component.text(authorName, roleColor);
        Component roleComp = roleName.isEmpty()
                ? Component.empty()
                : Component.text("[" + roleName + "] ", roleColor);

        if (isStaff) {
            String format = config.getString("Staff-Chat.Discord-To-Minecraft-Format", "&c[Staff] &b[Discord] &e{user}&8: &f{message}");
            String permission = config.getString("Staff-Chat.Permission", "discordutils.staffchat");
            Component rendered = replyPrefix.append(formatSafe(format, userComp, roleComp, contentComp));
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.hasPermission(permission)) {
                    online.sendMessage(rendered);
                }
            }
            Bukkit.getConsoleSender().sendMessage(rendered);
        } else {
            String format = config.getString("Discord-To-Minecraft.Format", "&b[Discord] {role}&7{user}&8: &f{message}");
            Component rendered = replyPrefix.append(formatSafe(format, userComp, roleComp, contentComp));
            Bukkit.broadcast(rendered);
        }
    }

    private static Role resolveTopColoredRole(Member member) {
        if (member == null) {
            return null;
        }
        for (Role role : member.getRoles()) {
            Color c = role.getColors().getPrimary();
            if (c != null) {
                return role;
            }
        }
        return member.getRoles().isEmpty() ? null : member.getRoles().getFirst();
    }

    private Component formatSafe(String format, Component user, Component role, Component message) {
        return ColorUtil.fromLegacy(format)
                .replaceText(TextReplacementConfig.builder().matchLiteral("{role}").replacement(role).build())
                .replaceText(TextReplacementConfig.builder().matchLiteral("{user}").replacement(user).build())
                .replaceText(TextReplacementConfig.builder().matchLiteral("{message}").replacement(message).build());
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }
}
