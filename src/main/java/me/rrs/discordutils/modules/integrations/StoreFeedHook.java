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
 * Store Purchase Feed for Tebex, CraftingStore, and any webstore:
 * - Hooks CraftingStore's DonationReceivedEvent automatically if installed
 * - Exposes postPurchase(player, pkg, price) for /du purchase <player> <package> [price]
 *   (paste into Tebex or CraftingStore package commands!)
 */
public final class StoreFeedHook implements Listener {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;

    public StoreFeedHook(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    @SuppressWarnings("unchecked")
    public void register() {
        if (!Bukkit.getPluginManager().isPluginEnabled("CraftingStore")) {
            return;
        }
        try {
            Class<? extends Event> eventClass = (Class<? extends Event>) Class.forName("net.craftingstore.bukkit.events.DonationReceivedEvent");
            EventExecutor exec = (l, e) -> {
                try {
                    Object donation = e.getClass().getMethod("getDonation").invoke(e);
                    Object playerObj = donation.getClass().getMethod("getPlayer").invoke(donation);
                    Object pkgObj = donation.getClass().getMethod("getPackage").invoke(donation);
                    String username = String.valueOf(playerObj.getClass().getMethod("getUsername").invoke(playerObj));
                    String pkgName = String.valueOf(pkgObj.getClass().getMethod("getName").invoke(pkgObj));
                    String price = String.valueOf(pkgObj.getClass().getMethod("getPriceInCents").invoke(pkgObj));
                    postPurchase(username, pkgName, price);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(eventClass, this, EventPriority.MONITOR, exec, plugin, true);
            plugin.getLogger().info("Integrations hooked into CraftingStore for Store Purchase Feed.");
        } catch (Throwable ignored) {
        }
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    public boolean postPurchase(String playerName, String packageName, String price) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Store-Feed.Enabled", false)) {
            return false;
        }
        String channelId = config.getString("Store-Feed.Channel-ID", "");
        if (channelId == null || channelId.isBlank()) {
            return false;
        }
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null) {
            return false;
        }
        GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, channelId.trim());
        if (channel == null) {
            return false;
        }

        String safePlayer = playerName != null ? ColorUtil.stripColors(playerName) : "Player";
        String safePkg = packageName != null ? ColorUtil.stripColors(packageName) : "Store Package";
        String safePrice = (price != null && !price.isBlank()) ? ColorUtil.stripColors(price) : "";

        String title = config.getString("Store-Feed.Title", "💎 New Store Purchase!")
                .replace("{player}", safePlayer)
                .replace("{package}", safePkg)
                .replace("{price}", safePrice);
        String msg = config.getString("Store-Feed.Message", "Thank you **{player}** for supporting the server with **{package}**!")
                .replace("{player}", safePlayer)
                .replace("{package}", safePkg)
                .replace("{price}", safePrice);
        Color color = ColorUtil.parseColor(config.getString("Store-Feed.Color", "#F59E0B"), new Color(0xF59E0B));
        String encoded = URLEncoder.encode(safePlayer, StandardCharsets.UTF_8);
        String avatar = config.getString("Store-Feed.Avatar-URL", "https://minotar.net/helm/{PLAYER}/100.png")
                .replace("{PLAYER}", encoded);

        EmbedBuilder embed = new EmbedBuilder()
                .setAuthor(title, null, avatar.isBlank() ? null : avatar)
                .setDescription(msg)
                .setColor(color)
                .setTimestamp(Instant.now());
        if (!safePrice.isBlank()) {
            embed.addField(config.getString("Store-Feed.Price-Label", "💰 Amount"), "`" + safePrice + "`", true);
        }
        String footer = config.getString("Store-Feed.Footer", "Thank you for supporting our community!");
        if (footer != null && !footer.isBlank()) {
            embed.setFooter(footer);
        }

        channel.sendMessageEmbeds(embed.build()).queue(null,
                e -> plugin.getLogger().fine("Store-Feed embed failed: " + e.getMessage()));
        return true;
    }
}
