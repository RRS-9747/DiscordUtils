package me.rrs.discordutils.discord;

import dev.dejvokep.boostedyaml.YamlDocument;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.OnlineStatus;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.requests.GatewayIntent;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Manages the JDA client connection, presence, event listener registration, and slash commands.
 */
public final class BotManager {

    private final JavaPlugin plugin;
    private final Set<Object> registeredListeners = ConcurrentHashMap.newKeySet();
    private volatile JDA jda;

    public BotManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean connect(YamlDocument mainConfig) {
        String token = mainConfig.getString("Bot.Token", "");
        if (token == null || token.isBlank()) {
            plugin.getLogger().warning("Bot.Token is empty in config.yml. Set your Discord bot token and restart the server.");
            return false;
        }

        OnlineStatus status = parseStatus(mainConfig.getString("Bot.Status", "ONLINE"));
        Activity activity = parseActivity(
                mainConfig.getString("Bot.Activity.Type", "PLAYING"),
                mainConfig.getString("Bot.Activity.Name", "Minecraft")
        );

        try {
            plugin.getLogger().info("Connecting to Discord...");
            JDA built = JDABuilder.createDefault(token.trim())
                    .enableIntents(GatewayIntent.MESSAGE_CONTENT)
                    .setAutoReconnect(true)
                    .setStatus(status)
                    .setActivity(activity)
                    .build();
            built.awaitReady();
            this.jda = built;
            plugin.getLogger().info("Connected to Discord as " + built.getSelfUser().getName() + ".");
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            plugin.getLogger().log(Level.WARNING, "Interrupted while waiting for Discord bot to connect.", e);
            return false;
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to connect to Discord. Check Bot.Token and intents in config.yml.", e);
            return false;
        }
    }

    public void updatePresence(YamlDocument mainConfig) {
        JDA client = this.jda;
        if (client == null) {
            return;
        }
        OnlineStatus status = parseStatus(mainConfig.getString("Bot.Status", "ONLINE"));
        Activity activity = parseActivity(
                mainConfig.getString("Bot.Activity.Type", "PLAYING"),
                mainConfig.getString("Bot.Activity.Name", "Minecraft")
        );
        client.getPresence().setPresence(status, activity);
    }

    public void registerListener(Object listener) {
        JDA client = this.jda;
        if (client == null || listener == null) {
            return;
        }
        if (registeredListeners.add(listener)) {
            client.addEventListener(listener);
        }
    }

    public void unregisterListener(Object listener) {
        JDA client = this.jda;
        if (listener == null) {
            return;
        }
        registeredListeners.remove(listener);
        if (client != null) {
            client.removeEventListener(listener);
        }
    }

    public void syncSlashCommands(Collection<SlashCommandData> commands) {
        JDA client = this.jda;
        if (client == null) {
            return;
        }

        // Deduplicate by lowercase command name to avoid JDA registration conflicts
        Map<String, SlashCommandData> unique = new LinkedHashMap<>();
        for (SlashCommandData cmd : commands) {
            String key = cmd.getName().toLowerCase(Locale.ROOT);
            if (unique.containsKey(key)) {
                plugin.getLogger().warning("Duplicate Discord slash command '/" + key + "' ignored.");
                continue;
            }
            unique.put(key, cmd);
        }

        client.updateCommands()
                .addCommands(unique.values())
                .queue(
                        registered -> plugin.getLogger().info("Registered " + registered.size() + " Discord slash command(s)."),
                        error -> plugin.getLogger().log(Level.WARNING, "Failed to register Discord slash commands.", error)
                );
    }

    public JDA getJda() {
        return jda;
    }

    public boolean isConnected() {
        JDA client = this.jda;
        return client != null && client.getStatus() == JDA.Status.CONNECTED;
    }

    public void shutdown() {
        JDA client = this.jda;
        this.jda = null;
        if (client == null) {
            registeredListeners.clear();
            return;
        }

        for (Object listener : registeredListeners) {
            client.removeEventListener(listener);
        }
        registeredListeners.clear();

        client.shutdown();
        try {
            if (!client.awaitShutdown(Duration.ofSeconds(5))) {
                client.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            client.shutdownNow();
        }
    }

    private OnlineStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return OnlineStatus.ONLINE;
        }
        try {
            return OnlineStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Invalid Bot.Status '" + raw + "' in config.yml. Falling back to ONLINE.");
            return OnlineStatus.ONLINE;
        }
    }

    private Activity parseActivity(String rawType, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Activity.ActivityType type = Activity.ActivityType.PLAYING;
        if (rawType != null && !rawType.isBlank()) {
            try {
                type = Activity.ActivityType.valueOf(rawType.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Invalid Bot.Activity.Type '" + rawType + "' in config.yml. Falling back to PLAYING.");
            }
        }
        return Activity.of(type, name);
    }
}
