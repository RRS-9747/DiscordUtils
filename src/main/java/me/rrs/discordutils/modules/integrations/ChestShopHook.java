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
import java.util.Optional;
import java.util.UUID;

/**
 * Zero-dependency Offline Chest Shop Sale Feed hook for QuickShop-Hikari and ChestShop.
 * Posts sales to a configured Discord channel (and optionally @mentions the linked shop owner).
 */
public final class ChestShopHook implements Listener {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;

    public ChestShopHook(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    public void register() {
        hookQuickShop();
        hookChestShop();
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    @SuppressWarnings("unchecked")
    private void hookQuickShop() {
        if (!Bukkit.getPluginManager().isPluginEnabled("QuickShop-Hikari")
                && !Bukkit.getPluginManager().isPluginEnabled("QuickShop")) {
            return;
        }
        String[] candidates = {
                "com.ghostchu.quickshop.api.event.economy.ShopSuccessPurchaseEvent",
                "org.maxgamer.quickshop.api.event.ShopSuccessPurchaseEvent"
        };
        for (String cls : candidates) {
            try {
                Class<? extends Event> eventClass = (Class<? extends Event>) Class.forName(cls);
                EventExecutor exec = (l, e) -> {
                    try {
                        Object shop = e.getClass().getMethod("getShop").invoke(e);
                        Object ownerObj = shop.getClass().getMethod("getOwner").invoke(shop);
                        OfflinePlayer owner = resolveOwner(ownerObj);
                        int amount = ((Number) e.getClass().getMethod("getAmount").invoke(e)).intValue();
                        double total = ((Number) e.getClass().getMethod("getBalance").invoke(e)).doubleValue();
                        ItemStack item = (ItemStack) shop.getClass().getMethod("getItem").invoke(shop);
                        String buyer = resolveBuyerName(e);
                        handleShopSale(owner, buyer, AuctionHouseHook.formatItemStack(item), amount, total);
                    } catch (Throwable ignored) {
                    }
                };
                Bukkit.getPluginManager().registerEvent(eventClass, this, EventPriority.MONITOR, exec, plugin, true);
                plugin.getLogger().info("Integrations hooked into QuickShop for Chest Shop Sale Feed.");
                return;
            } catch (Throwable ignored) {
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void hookChestShop() {
        if (!Bukkit.getPluginManager().isPluginEnabled("ChestShop")) {
            return;
        }
        try {
            Class<? extends Event> eventClass = (Class<? extends Event>) Class.forName("com.Acrobot.ChestShop.Events.TransactionEvent");
            EventExecutor exec = (l, e) -> {
                try {
                    OfflinePlayer owner = (OfflinePlayer) e.getClass().getMethod("getOwner").invoke(e);
                    OfflinePlayer client = (OfflinePlayer) e.getClass().getMethod("getClient").invoke(e);
                    double total = ((Number) e.getClass().getMethod("getExactPrice").invoke(e)).doubleValue();
                    ItemStack[] stock = (ItemStack[]) e.getClass().getMethod("getStock").invoke(e);
                    int amount = 0;
                    String itemName = "Item";
                    if (stock != null && stock.length > 0 && stock[0] != null) {
                        itemName = AuctionHouseHook.formatItemStack(stock[0]);
                        for (ItemStack s : stock) {
                            if (s != null) amount += s.getAmount();
                        }
                    }
                    String buyer = (client != null && client.getName() != null) ? client.getName() : "Player";
                    handleShopSale(owner, buyer, itemName, Math.max(1, amount), total);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(eventClass, this, EventPriority.MONITOR, exec, plugin, true);
            plugin.getLogger().info("Integrations hooked into ChestShop for Chest Shop Sale Feed.");
        } catch (Throwable ignored) {
        }
    }

    private void handleShopSale(OfflinePlayer owner, String buyer, String itemName, int amount, double price) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Chest-Shop.Enabled", false)) {
            return;
        }
        if (owner == null) {
            return;
        }
        if (config.getBoolean("Chest-Shop.Only-When-Owner-Offline", true) && owner.isOnline()) {
            return;
        }
        if (price < config.getDouble("Chest-Shop.Min-Price", 0.0)) {
            return;
        }
        String channelId = config.getString("Chest-Shop.Channel-ID", "");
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

        String ownerName = owner.getName() != null ? owner.getName() : "Shop Owner";
        String currency = config.getString("Chest-Shop.Currency-Symbol", "$");
        String formattedPrice = currency + NumberFormat.getNumberInstance(Locale.US).format(price);
        Color color = ColorUtil.parseColor(config.getString("Chest-Shop.Color", "#10B981"), new Color(0x10B981));
        String title = config.getString("Chest-Shop.Title", "🏪 Chest Shop Sale");
        String encoded = URLEncoder.encode(ownerName, StandardCharsets.UTF_8);

        EmbedBuilder embed = new EmbedBuilder()
                .setTitle(title)
                .setThumbnail("https://minotar.net/helm/" + encoded + "/100.png")
                .addField(config.getString("Chest-Shop.Owner-Label", "👤 Shop Owner"), "`" + ownerName + "`", true)
                .addField(config.getString("Chest-Shop.Buyer-Label", "🛒 Buyer"), "`" + buyer + "`", true)
                .addField(config.getString("Chest-Shop.Price-Label", "💰 Total"), "`" + formattedPrice + "`", true)
                .addField(config.getString("Chest-Shop.Item-Label", "📦 Item"), "`" + itemName + " (x" + amount + ")`", false)
                .setColor(color)
                .setTimestamp(Instant.now());

        String pingContent = "";
        if (config.getBoolean("Chest-Shop.Mention-Linked-Owner", true)) {
            Optional<String> discordId = plugin.getPlayerResolver().resolveDiscordId(owner.getUniqueId());
            if (discordId.isPresent()) {
                pingContent = "<@" + discordId.get() + ">";
            }
        }

        if (!pingContent.isEmpty()) {
            channel.sendMessage(pingContent).setEmbeds(embed.build()).queue(null,
                    e -> plugin.getLogger().fine("Chest-Shop sale embed failed: " + e.getMessage()));
        } else {
            channel.sendMessageEmbeds(embed.build()).queue(null,
                    e -> plugin.getLogger().fine("Chest-Shop sale embed failed: " + e.getMessage()));
        }
    }

    private static OfflinePlayer resolveOwner(Object ownerObj) {
        if (ownerObj instanceof OfflinePlayer p) return p;
        if (ownerObj instanceof UUID u) return Bukkit.getOfflinePlayer(u);
        if (ownerObj != null) {
            try {
                Object u = ownerObj.getClass().getMethod("getUniqueId").invoke(ownerObj);
                if (u instanceof UUID uuid) return Bukkit.getOfflinePlayer(uuid);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String resolveBuyerName(Event e) {
        try {
            Object p = e.getClass().getMethod("getPurchaser").invoke(e);
            if (p instanceof OfflinePlayer op && op.getName() != null) return op.getName();
            if (p instanceof UUID u) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(u);
                return op.getName() != null ? op.getName() : u.toString();
            }
            if (p != null) {
                Object name = p.getClass().getMethod("getUsername").invoke(p);
                if (name != null) return String.valueOf(name);
            }
        } catch (Throwable ignored) {
        }
        return "Player";
    }
}
