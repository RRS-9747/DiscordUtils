package me.rrs.discordutils.modules.integrations;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.plugin.EventExecutor;

import java.awt.Color;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;

/**
 * Zero-dependency Moderation Log hook supporting:
 * - LiteBans (via litebans.api.Events)
 * - LibertyBans (via reflection event bus)
 * - AdvancedBan (via PunishmentEvent / RevokePunishmentEvent)
 * - Vanilla Paper kick/ban fallback
 */
public final class ModLogHook implements Listener {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;
    private Object liteBansListener;

    public ModLogHook(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    public void register() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        hookAdvancedBan();
        hookLiteBans();
        hookLibertyBans();
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
        if (liteBansListener != null) {
            try {
                Class<?> eventsClass = Class.forName("litebans.api.Events");
                Object instance = eventsClass.getMethod("get").invoke(null);
                Class<?> listenerClass = Class.forName("litebans.api.Events$Listener");
                eventsClass.getMethod("unregister", listenerClass).invoke(instance, liteBansListener);
            } catch (Throwable ignored) {
            }
            liteBansListener = null;
        }
    }

    @SuppressWarnings("unchecked")
    private void hookAdvancedBan() {
        if (!Bukkit.getPluginManager().isPluginEnabled("AdvancedBan")) {
            return;
        }
        try {
            Class<? extends Event> punishClass = (Class<? extends Event>) Class.forName("me.leoko.advancedban.bukkit.event.PunishmentEvent");
            EventExecutor exec = (l, e) -> {
                try {
                    Object p = e.getClass().getMethod("getPunishment").invoke(e);
                    String type = String.valueOf(p.getClass().getMethod("getType").invoke(p));
                    String target = String.valueOf(p.getClass().getMethod("getName").invoke(p));
                    String staff = String.valueOf(p.getClass().getMethod("getOperator").invoke(p));
                    String reason = String.valueOf(p.getClass().getMethod("getReason").invoke(p));
                    String duration = String.valueOf(p.getClass().getMethod("getDuration", boolean.class).invoke(p, true));
                    postModEmbed(type, target, staff, reason, duration);
                } catch (Throwable ignored) {
                }
            };
            Bukkit.getPluginManager().registerEvent(punishClass, this, EventPriority.MONITOR, exec, plugin, true);
            plugin.getLogger().info("Integrations hooked into AdvancedBan for Mod-Log.");
        } catch (Throwable ignored) {
        }
    }

    private void hookLiteBans() {
        if (!Bukkit.getPluginManager().isPluginEnabled("LiteBans")) {
            return;
        }
        try {
            Class<?> eventsClass = Class.forName("litebans.api.Events");
            Class<?> listenerClass = Class.forName("litebans.api.Events$Listener");
            if (listenerClass.isInterface()) {
                Object proxy = Proxy.newProxyInstance(listenerClass.getClassLoader(), new Class<?>[]{listenerClass}, (p, m, args) -> {
                    if ("entryAdded".equals(m.getName()) && args != null && args.length == 1 && args[0] != null) {
                        handleLiteBansEntry(args[0], false);
                    } else if ("entryRemoved".equals(m.getName()) && args != null && args.length == 1 && args[0] != null) {
                        handleLiteBansEntry(args[0], true);
                    }
                    return null;
                });
                Object instance = eventsClass.getMethod("get").invoke(null);
                eventsClass.getMethod("register", listenerClass).invoke(instance, proxy);
                this.liteBansListener = proxy;
                plugin.getLogger().info("Integrations hooked into LiteBans for Mod-Log.");
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleLiteBansEntry(Object entry, boolean removed) {
        try {
            String rawType = String.valueOf(entry.getClass().getMethod("getType").invoke(entry));
            String type = removed ? "UN" + rawType.toUpperCase(Locale.ROOT) : rawType.toUpperCase(Locale.ROOT);
            String target = String.valueOf(entry.getClass().getMethod("getUuid").invoke(entry));
            try {
                Object name = entry.getClass().getMethod("getTargetName").invoke(entry);
                if (name != null) target = String.valueOf(name);
            } catch (NoSuchMethodException ignored) {
            }
            String staff = String.valueOf(entry.getClass().getMethod("getExecutorName").invoke(entry));
            String reason = String.valueOf(entry.getClass().getMethod("getReason").invoke(entry));
            String duration = String.valueOf(entry.getClass().getMethod("getDurationString").invoke(entry));
            postModEmbed(type, target, staff, reason, duration);
        } catch (Throwable ignored) {
        }
    }

    private void hookLibertyBans() {
        if (!Bukkit.getPluginManager().isPluginEnabled("LibertyBans")) {
            return;
        }
        try {
            Class<?> omnibusClass = Class.forName("space.arim.omnibus.OmnibusProvider");
            Object omnibus = omnibusClass.getMethod("getOmnibus").invoke(null);
            Object eventBus = omnibus.getClass().getMethod("getEventBus").invoke(omnibus);
            Class<?> punishEventClass = Class.forName("space.arim.libertybans.api.event.PostPunishEvent");
            Class<?> consumerClass = Class.forName("space.arim.omnibus.events.EventConsumer");
            Object consumer = Proxy.newProxyInstance(consumerClass.getClassLoader(), new Class<?>[]{consumerClass}, (p, m, args) -> {
                if ("accept".equals(m.getName()) && args != null && args.length == 1 && args[0] != null) {
                    try {
                        Object punishment = args[0].getClass().getMethod("getPunishment").invoke(args[0]);
                        String type = String.valueOf(punishment.getClass().getMethod("getType").invoke(punishment));
                        String reason = String.valueOf(punishment.getClass().getMethod("getReason").invoke(punishment));
                        String victim = String.valueOf(punishment.getClass().getMethod("getVictim").invoke(punishment));
                        String operator = String.valueOf(punishment.getClass().getMethod("getOperator").invoke(punishment));
                        postModEmbed(type, victim, operator, reason, "Check panel");
                    } catch (Throwable ignored) {
                    }
                }
                return null;
            });
            for (Method method : eventBus.getClass().getMethods()) {
                if (method.getName().equals("registerListener") && method.getParameterCount() == 3) {
                    Class<?> priorityEnum = method.getParameterTypes()[1];
                    Object normal = priorityEnum.getEnumConstants()[0];
                    method.invoke(eventBus, punishEventClass, normal, consumer);
                    plugin.getLogger().info("Integrations hooked into LibertyBans for Mod-Log.");
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVanillaKick(PlayerKickEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Mod-Log.Enabled", false)
                || !config.getBoolean("Mod-Log.Log-Vanilla-Kicks", true)) {
            return;
        }
        String reason = ColorUtil.stripColors(PlainTextComponentSerializer.plainText().serialize(event.reason())).trim();
        String type = event.getCause().name().contains("BANNED") ? "BAN" : "KICK";
        postModEmbed(type, event.getPlayer().getName(), "Server", reason.isEmpty() ? "No reason provided" : reason, "N/A");
    }

    public void postModEmbed(String rawType, String target, String staff, String reason, String duration) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Mod-Log.Enabled", false)) {
            return;
        }
        String channelId = config.getString("Mod-Log.Channel-ID", "");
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

        String type = rawType != null ? rawType.toUpperCase(Locale.ROOT) : "PUNISHMENT";
        Color color;
        String emoji;
        if (type.startsWith("UN")) {
            color = ColorUtil.parseColor(config.getString("Mod-Log.Colors.Unpunish", "#22C55E"), new Color(0x22C55E));
            emoji = "✅";
        } else if (type.contains("BAN")) {
            color = ColorUtil.parseColor(config.getString("Mod-Log.Colors.Ban", "#EF4444"), new Color(0xEF4444));
            emoji = "🔨";
        } else if (type.contains("MUTE")) {
            color = ColorUtil.parseColor(config.getString("Mod-Log.Colors.Mute", "#F59E0B"), new Color(0xF59E0B));
            emoji = "🔇";
        } else if (type.contains("WARN")) {
            color = ColorUtil.parseColor(config.getString("Mod-Log.Colors.Warn", "#EAB308"), new Color(0xEAB308));
            emoji = "⚠️";
        } else {
            color = ColorUtil.parseColor(config.getString("Mod-Log.Colors.Kick", "#F97316"), new Color(0xF97316));
            emoji = "👢";
        }

        String safeTarget = target != null ? ColorUtil.stripColors(target) : "Unknown";
        String safeStaff = staff != null ? ColorUtil.stripColors(staff) : "Console";
        String safeDuration = (duration != null && !duration.isBlank()) ? duration : "Permanent";
        String safeReason = (reason != null && !reason.isBlank()) ? ColorUtil.stripColors(reason) : "No reason";
        String encoded = URLEncoder.encode(safeTarget, StandardCharsets.UTF_8);

        String title = config.getString("Mod-Log.Embed.Title", "{emoji} Moderation Action: {type}")
                .replace("{emoji}", emoji)
                .replace("{type}", type)
                .replace("{player}", safeTarget)
                .replace("{staff}", safeStaff);
        String thumb = config.getString("Mod-Log.Embed.Thumbnail", "https://minotar.net/helm/{PLAYER}/100.png")
                .replace("{PLAYER}", encoded);

        EmbedBuilder embed = new EmbedBuilder()
                .setTitle(title)
                .addField(config.getString("Mod-Log.Embed.Player-Label", "👤 Player"), "`" + safeTarget + "`", true)
                .addField(config.getString("Mod-Log.Embed.Staff-Label", "🛡️ Staff"), "`" + safeStaff + "`", true)
                .addField(config.getString("Mod-Log.Embed.Duration-Label", "⏱️ Duration"), "`" + safeDuration + "`", true)
                .addField(config.getString("Mod-Log.Embed.Reason-Label", "📝 Reason"), "```" + safeReason + "```", false)
                .setColor(color)
                .setTimestamp(Instant.now());
        if (thumb != null && !thumb.isBlank()) {
            embed.setThumbnail(thumb);
        }
        String footer = config.getString("Mod-Log.Embed.Footer", "");
        if (footer != null && !footer.isBlank()) {
            embed.setFooter(footer.replace("{type}", type).replace("{staff}", safeStaff));
        }

        channel.sendMessageEmbeds(embed.build()).queue(null,
                e -> plugin.getLogger().fine("Mod-Log failed to send embed: " + e.getMessage()));
    }
}
