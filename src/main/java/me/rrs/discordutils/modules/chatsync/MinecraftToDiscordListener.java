package me.rrs.discordutils.modules.chatsync;

import dev.dejvokep.boostedyaml.YamlDocument;
import io.papermc.paper.advancement.AdvancementDisplay;
import io.papermc.paper.event.player.AsyncChatEvent;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.MetadataValue;

import java.awt.Color;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * Forwards Minecraft chat (Webhook avatars or bot), join/first-join/quit
 * (with vanish awareness), death, and advancement events to Discord with anti-spam & regex filtering.
 */
public final class MinecraftToDiscordListener implements Listener {

    private final DiscordUtils plugin;
    private final ChatSyncModule module;

    public MinecraftToDiscordListener(DiscordUtils plugin, ChatSyncModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Minecraft-To-Discord.Enabled", true)) {
            return;
        }

        Player player = event.getPlayer();
        if (module.getChatFilter().isRateLimited("mc:" + player.getUniqueId(), config)) {
            return;
        }

        String plainMessage = ColorUtil.stripColors(PlainTextComponentSerializer.plainText().serialize(event.message()));
        if (plainMessage.isBlank()) {
            return;
        }

        String filtered = module.getChatFilter().applyRegexFilter(plainMessage, config);
        if (filtered == null || filtered.isBlank()) {
            return;
        }

        String playerName = player.getName();

        if (config.getBoolean("Minecraft-To-Discord.Webhook.Enabled", false)) {
            String webhookUrl = config.getString("Minecraft-To-Discord.Webhook.URL", "");
            if (webhookUrl != null && !webhookUrl.isBlank()) {
                String username = config.getString("Minecraft-To-Discord.Webhook.Username-Format", "{user}")
                        .replace("{user}", playerName);
                String avatarUrl = resolveAvatarUrl(config, player);
                module.getWebhookClient().sendMessage(webhookUrl, username, avatarUrl, filtered);
                return;
            }
        }

        String format = config.getString("Minecraft-To-Discord.Format", "**{user}**: {message}");
        if (format != null && !format.isBlank()) {
            sendTextToDiscord(config, format
                    .replace("{user}", playerName)
                    .replace("{message}", filtered));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Minecraft-To-Discord.Enabled", true)) {
            return;
        }
        Player player = event.getPlayer();
        if (config.getBoolean("Minecraft-To-Discord.Respect-Vanish", true) && isVanished(player)) {
            return;
        }

        if (!player.hasPlayedBefore() && config.getBoolean("Minecraft-To-Discord.First-Join.Enabled", true)) {
            String text = config.getString("Minecraft-To-Discord.First-Join.Message",
                            "🎉 Welcome **{user}** to the server for the very first time!")
                    .replace("{user}", player.getName());
            Color color = ColorUtil.parseColor(config.getString("Minecraft-To-Discord.First-Join.Color", "#38BDF8"), new Color(0x38BDF8));
            MessageEmbed embed = new EmbedBuilder()
                    .setAuthor(text, null, resolveAvatarUrl(config, player))
                    .setColor(color)
                    .build();
            sendEmbedToDiscord(config, embed);
            return;
        }

        String format = config.getString("Minecraft-To-Discord.Join-Message", "**{user}** joined the server");
        if (format == null || format.isBlank()) {
            return;
        }
        sendTextToDiscord(config, format.replace("{user}", player.getName()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Minecraft-To-Discord.Enabled", true)) {
            return;
        }
        Player player = event.getPlayer();
        if (config.getBoolean("Minecraft-To-Discord.Respect-Vanish", true) && isVanished(player)) {
            return;
        }
        String format = config.getString("Minecraft-To-Discord.Leave-Message", "**{user}** left the server");
        if (format == null || format.isBlank()) {
            return;
        }
        sendTextToDiscord(config, format.replace("{user}", player.getName()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Minecraft-To-Discord.Death-Messages.Enabled", true)) {
            return;
        }

        Component deathComp = event.deathMessage();
        String deathText = deathComp != null
                ? ColorUtil.stripColors(PlainTextComponentSerializer.plainText().serialize(deathComp)).trim()
                : event.getPlayer().getName() + " died";
        if (deathText.isBlank()) {
            return;
        }

        Player player = event.getPlayer();
        Color color = ColorUtil.parseColor(config.getString("Minecraft-To-Discord.Death-Messages.Color", "#EF4444"), new Color(0xEF4444));
        MessageEmbed embed = new EmbedBuilder()
                .setAuthor("💀 " + deathText, null, resolveAvatarUrl(config, player))
                .setColor(color)
                .build();

        sendEmbedToDiscord(config, embed);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Minecraft-To-Discord.Advancements.Enabled", true)) {
            return;
        }

        AdvancementDisplay display = event.getAdvancement().getDisplay();
        if (display == null || !display.doesAnnounceToChat()) {
            return;
        }

        Player player = event.getPlayer();
        String title = ColorUtil.stripColors(PlainTextComponentSerializer.plainText().serialize(display.title())).trim();
        String description = ColorUtil.stripColors(PlainTextComponentSerializer.plainText().serialize(display.description())).trim();
        if (title.isBlank()) {
            return;
        }

        Color color = switch (display.frame()) {
            case CHALLENGE -> ColorUtil.parseColor(config.getString("Minecraft-To-Discord.Advancements.Challenge-Color", "#A855F7"), new Color(0xA855F7));
            case GOAL -> ColorUtil.parseColor(config.getString("Minecraft-To-Discord.Advancements.Goal-Color", "#38BDF8"), new Color(0x38BDF8));
            default -> ColorUtil.parseColor(config.getString("Minecraft-To-Discord.Advancements.Task-Color", "#F59E0B"), new Color(0xF59E0B));
        };

        EmbedBuilder embed = new EmbedBuilder()
                .setAuthor("🏆 " + player.getName() + " earned [" + title + "]", null, resolveAvatarUrl(config, player))
                .setColor(color);
        if (!description.isBlank()) {
            embed.setDescription(description);
        }

        sendEmbedToDiscord(config, embed.build());
    }

    private static boolean isVanished(Player player) {
        for (MetadataValue meta : player.getMetadata("vanished")) {
            if (meta.asBoolean()) {
                return true;
            }
        }
        return false;
    }

    private String resolveAvatarUrl(YamlDocument config, Player player) {
        String encoded = URLEncoder.encode(player.getName(), StandardCharsets.UTF_8);
        return config.getString("Minecraft-To-Discord.Webhook.Avatar-URL", "https://minotar.net/helm/{PLAYER}/128.png")
                .replace("{PLAYER}", encoded)
                .replace("{UUID}", player.getUniqueId().toString());
    }

    private void sendTextToDiscord(YamlDocument config, String content) {
        GuildMessageChannel channel = resolveChannel(config);
        if (channel == null) {
            return;
        }
        channel.sendMessage(content)
                .setAllowedMentions(Collections.emptyList())
                .queue(null, error -> plugin.getLogger().warning("ChatSync failed to send message: " + error.getMessage()));
    }

    private void sendEmbedToDiscord(YamlDocument config, MessageEmbed embed) {
        GuildMessageChannel channel = resolveChannel(config);
        if (channel == null) {
            return;
        }
        channel.sendMessageEmbeds(embed)
                .queue(null, error -> plugin.getLogger().warning("ChatSync failed to send embed: " + error.getMessage()));
    }

    private GuildMessageChannel resolveChannel(YamlDocument config) {
        String channelId = config.getString("Channel-ID", "");
        if (channelId == null || channelId.isBlank()) {
            return null;
        }
        JDA jda = plugin.getBotManager().getJda();
        return jda != null ? jda.getChannelById(GuildMessageChannel.class, channelId.trim()) : null;
    }
}
