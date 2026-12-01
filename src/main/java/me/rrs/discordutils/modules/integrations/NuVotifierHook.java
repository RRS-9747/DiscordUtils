package me.rrs.discordutils.modules.integrations;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;

import java.awt.Color;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Zero-dependency NuVotifier hook that posts celebratory Vote Feed embeds to Discord.
 */
public final class NuVotifierHook implements Listener {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;

    public NuVotifierHook(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    @SuppressWarnings("unchecked")
    public void register() {
        if (!Bukkit.getPluginManager().isPluginEnabled("Votifier")
                && !Bukkit.getPluginManager().isPluginEnabled("NuVotifier")) {
            return;
        }
        try {
            Class<? extends Event> voteEventClass = (Class<? extends Event>) Class.forName("com.vexsoftware.votifier.model.VotifierEvent");
            EventExecutor exec = (l, e) -> {
                try {
                    Object vote = e.getClass().getMethod("getVote").invoke(e);
                    String username = String.valueOf(vote.getClass().getMethod("getUsername").invoke(vote));
                    String service = String.valueOf(vote.getClass().getMethod("getServiceName").invoke(vote));
                    postVoteEmbed(username, service);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(voteEventClass, this, EventPriority.MONITOR, exec, plugin, true);
            plugin.getLogger().info("Integrations hooked into NuVotifier for Vote Feed.");
        } catch (Throwable ignored) {
        }
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    private void postVoteEmbed(String username, String service) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Vote-Feed.Enabled", false)) {
            return;
        }
        String channelId = config.getString("Vote-Feed.Channel-ID", "");
        if (channelId == null || channelId.isBlank()) {
            return;
        }
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null) {
            return;
        }
        GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, channelId.trim());
        if (channel == null) {
            return;
        }

        String title = config.getString("Vote-Feed.Title", "New Server Vote!")
                .replace("{player}", username)
                .replace("{service}", service);
        String desc = config.getString("Vote-Feed.Message", "🗳️ **{player}** just voted on **{service}**! Thank you for supporting the server!")
                .replace("{player}", username)
                .replace("{service}", service);
        Color color = ColorUtil.parseColor(config.getString("Vote-Feed.Color", "#22C55E"), new Color(0x22C55E));
        String encoded = URLEncoder.encode(username, StandardCharsets.UTF_8);
        String avatar = config.getString("Vote-Feed.Avatar-URL", "https://minotar.net/helm/{PLAYER}/100.png")
                .replace("{PLAYER}", encoded);

        EmbedBuilder embed = new EmbedBuilder()
                .setAuthor(title, null, avatar.isBlank() ? null : avatar)
                .setDescription(desc)
                .setColor(color)
                .setTimestamp(Instant.now());
        String footer = config.getString("Vote-Feed.Footer", "");
        if (footer != null && !footer.isBlank()) {
            embed.setFooter(footer.replace("{player}", username).replace("{service}", service));
        }

        channel.sendMessageEmbeds(embed.build()).queue(null,
                e -> plugin.getLogger().fine("Vote-Feed failed: " + e.getMessage()));
    }
}
