package me.rrs.discordutils.modules.integrations;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.EventExecutor;

import java.awt.Color;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.Locale;

/**
 * Zero-dependency Auction House Live Feed hook for zAuctionHouse and AuctionHouse.
 */
public final class AuctionHouseHook implements Listener {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;

    public AuctionHouseHook(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    public void register() {
        hookZAuctionHouse();
        hookAuctionHouse();
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    @SuppressWarnings("unchecked")
    private void hookZAuctionHouse() {
        if (!Bukkit.getPluginManager().isPluginEnabled("zAuctionHouseV3")
                && !Bukkit.getPluginManager().isPluginEnabled("zAuctionHouse")) {
            return;
        }
        try {
            Class<? extends Event> sellClass = (Class<? extends Event>) Class.forName("fr.maxlego08.zauctionhouse.api.event.events.AuctionSellEvent");
            EventExecutor sellExec = (l, e) -> {
                try {
                    Object playerObj = e.getClass().getMethod("getPlayer").invoke(e);
                    String seller = extractName(playerObj);
                    Object item = e.getClass().getMethod("getAuctionItem").invoke(e);
                    double price = extractNumber(item, "getPrice");
                    String itemName = extractItemName(item, "getItemStack");
                    postListing(seller, itemName, price);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(sellClass, this, EventPriority.MONITOR, sellExec, plugin, true);

            Class<? extends Event> buyClass = (Class<? extends Event>) Class.forName("fr.maxlego08.zauctionhouse.api.event.events.AuctionPostBuyEvent");
            EventExecutor buyExec = (l, e) -> {
                try {
                    String buyer = extractName(e.getClass().getMethod("getPlayer").invoke(e));
                    Object item = e.getClass().getMethod("getAuctionItem").invoke(e);
                    String seller = extractName(item.getClass().getMethod("getSeller").invoke(item));
                    double price = extractNumber(item, "getPrice");
                    String itemName = extractItemName(item, "getItemStack");
                    postSale(seller, buyer, itemName, price);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(buyClass, this, EventPriority.MONITOR, buyExec, plugin, true);
            plugin.getLogger().info("Integrations hooked into zAuctionHouse for Live Auction Feed.");
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private void hookAuctionHouse() {
        if (!Bukkit.getPluginManager().isPluginEnabled("AuctionHouse")) {
            return;
        }
        try {
            Class<? extends Event> listClass = (Class<? extends Event>) Class.forName("com.spawnchunk.auctionhouse.events.ListItemEvent");
            EventExecutor listExec = (l, e) -> {
                try {
                    String seller = extractName(e.getClass().getMethod("getSeller").invoke(e));
                    double price = extractNumber(e, "getPrice");
                    String itemName = extractItemName(e, "getItem");
                    postListing(seller, itemName, price);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(listClass, this, EventPriority.MONITOR, listExec, plugin, true);

            Class<? extends Event> buyClass = (Class<? extends Event>) Class.forName("com.spawnchunk.auctionhouse.events.PurchaseItemEvent");
            EventExecutor buyExec = (l, e) -> {
                try {
                    String seller = extractName(e.getClass().getMethod("getSeller").invoke(e));
                    String buyer = extractName(e.getClass().getMethod("getBuyer").invoke(e));
                    double price = extractNumber(e, "getPrice");
                    String itemName = extractItemName(e, "getItem");
                    postSale(seller, buyer, itemName, price);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(buyClass, this, EventPriority.MONITOR, buyExec, plugin, true);
            plugin.getLogger().info("Integrations hooked into AuctionHouse for Live Auction Feed.");
        } catch (Throwable ignored) {
        }
    }

    private void postListing(String seller, String itemName, double price) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Auction-House.Enabled", false)
                || !config.getBoolean("Auction-House.Post-Listings", true)) {
            return;
        }
        if (price < config.getDouble("Auction-House.Min-Price", 0.0)) {
            return;
        }
        GuildMessageChannel channel = resolveChannel(config);
        if (channel == null) {
            return;
        }

        String currency = config.getString("Auction-House.Currency-Symbol", "$");
        String formattedPrice = currency + NumberFormat.getNumberInstance(Locale.US).format(price);
        Color color = ColorUtil.parseColor(config.getString("Auction-House.Listing-Color", "#38BDF8"), new Color(0x38BDF8));
        String title = config.getString("Auction-House.Listing-Title", "🏷️ New Auction Listing");
        String encoded = URLEncoder.encode(seller, StandardCharsets.UTF_8);

        EmbedBuilder embed = new EmbedBuilder()
                .setTitle(title)
                .setThumbnail("https://minotar.net/helm/" + encoded + "/100.png")
                .addField(config.getString("Auction-House.Seller-Label", "👤 Seller"), "`" + seller + "`", true)
                .addField(config.getString("Auction-House.Item-Label", "📦 Item"), "`" + itemName + "`", true)
                .addField(config.getString("Auction-House.Price-Label", "💰 Price"), "`" + formattedPrice + "`", true)
                .setColor(color)
                .setTimestamp(Instant.now());

        channel.sendMessageEmbeds(embed.build()).queue(null,
                e -> plugin.getLogger().fine("AuctionHouse listing embed failed: " + e.getMessage()));
    }

    private void postSale(String seller, String buyer, String itemName, double price) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Auction-House.Enabled", false)
                || !config.getBoolean("Auction-House.Post-Sales", true)) {
            return;
        }
        if (price < config.getDouble("Auction-House.Min-Price", 0.0)) {
            return;
        }
        GuildMessageChannel channel = resolveChannel(config);
        if (channel == null) {
            return;
        }

        String currency = config.getString("Auction-House.Currency-Symbol", "$");
        String formattedPrice = currency + NumberFormat.getNumberInstance(Locale.US).format(price);
        Color color = ColorUtil.parseColor(config.getString("Auction-House.Sale-Color", "#22C55E"), new Color(0x22C55E));
        String title = config.getString("Auction-House.Sale-Title", "🤝 Auction Item Sold!");
        String encoded = URLEncoder.encode(buyer, StandardCharsets.UTF_8);

        EmbedBuilder embed = new EmbedBuilder()
                .setTitle(title)
                .setThumbnail("https://minotar.net/helm/" + encoded + "/100.png")
                .addField(config.getString("Auction-House.Buyer-Label", "🛒 Buyer"), "`" + buyer + "`", true)
                .addField(config.getString("Auction-House.Seller-Label", "👤 Seller"), "`" + seller + "`", true)
                .addField(config.getString("Auction-House.Price-Label", "💰 Price"), "`" + formattedPrice + "`", true)
                .addField(config.getString("Auction-House.Item-Label", "📦 Item"), "`" + itemName + "`", false)
                .setColor(color)
                .setTimestamp(Instant.now());

        channel.sendMessageEmbeds(embed.build()).queue(null,
                e -> plugin.getLogger().fine("AuctionHouse sale embed failed: " + e.getMessage()));
    }

    private GuildMessageChannel resolveChannel(YamlDocument config) {
        String id = config.getString("Auction-House.Channel-ID", "");
        if (id == null || id.isBlank()) return null;
        JDA jda = plugin.getBotManager().getJda();
        return jda != null ? jda.getChannelById(GuildMessageChannel.class, id.trim()) : null;
    }

    private static String extractName(Object obj) {
        if (obj == null) return "Unknown";
        if (obj instanceof OfflinePlayer p && p.getName() != null) return p.getName();
        try {
            Object n = obj.getClass().getMethod("getName").invoke(obj);
            if (n != null) return String.valueOf(n);
        } catch (Throwable ignored) {
        }
        return String.valueOf(obj);
    }

    private static double extractNumber(Object obj, String method) {
        if (obj == null) return 0.0;
        try {
            Object val = obj.getClass().getMethod(method).invoke(obj);
            if (val instanceof Number n) return n.doubleValue();
        } catch (Throwable ignored) {
        }
        return 0.0;
    }

    private static String extractItemName(Object obj, String method) {
        if (obj == null) return "Item";
        try {
            Object val = obj.getClass().getMethod(method).invoke(obj);
            if (val instanceof ItemStack stack) {
                return formatItemStack(stack);
            }
        } catch (Throwable ignored) {
        }
        return "Item";
    }

    static String formatItemStack(ItemStack stack) {
        if (stack == null) return "Item";
        String name = stack.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        String[] parts = name.split(" ");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return stack.getAmount() > 1 ? sb + " x" + stack.getAmount() : sb.toString();
    }
}
