package me.rrs.discordutils.modules.chatsync;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.module.PluginModule;
import me.rrs.discordutils.util.AfkHook;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.HandlerList;

import java.io.IOException;

/**
 * Bidirectional Minecraft <-> Discord chat synchronization module with Webhook avatars,
 * death/advancement embeds, and a private Staff Chat bridge (/sc).
 */
public final class ChatSyncModule implements PluginModule {

    private final DiscordUtils plugin;
    private YamlDocument config;
    private DiscordWebhookClient webhookClient;
    private ChatFilter chatFilter;
    private MinecraftToDiscordListener minecraftListener;
    private DiscordToMinecraftListener discordListener;
    private VanishHook vanishHook;
    private AfkHook afkHook;
    private boolean enabled;

    public ChatSyncModule(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return "chatsync";
    }

    @Override
    public String getDisplayName() {
        return "ChatSync";
    }

    @Override
    public boolean shouldEnable() {
        return plugin.getConfigManager().getMainConfig().getBoolean("Modules.ChatSync", true);
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void enable() {
        if (enabled) {
            return;
        }
        try {
            this.config = plugin.getConfigManager().loadModuleConfig("chat.yml", "chat.yml");
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load modules/chat.yml", e);
        }

        this.webhookClient = new DiscordWebhookClient(plugin.getLogger());
        this.chatFilter = new ChatFilter();
        this.minecraftListener = new MinecraftToDiscordListener(plugin, this);
        this.discordListener = new DiscordToMinecraftListener(this);
        this.vanishHook = new VanishHook(plugin, this);
        this.afkHook = new AfkHook(plugin, this);

        PluginCommand staffCmd = plugin.getCommand("staffchat");
        if (staffCmd != null) {
            staffCmd.setExecutor(new StaffChatCommand(plugin, this));
        }

        Bukkit.getPluginManager().registerEvents(minecraftListener, plugin);
        plugin.getBotManager().registerListener(discordListener);
        this.vanishHook.register();
        this.afkHook.register();
        this.enabled = true;
    }

    @Override
    public void disable() {
        if (!enabled) {
            return;
        }
        if (afkHook != null) {
            afkHook.unregister();
            afkHook = null;
        }
        if (vanishHook != null) {
            vanishHook.unregister();
            vanishHook = null;
        }
        if (minecraftListener != null) {
            HandlerList.unregisterAll(minecraftListener);
            minecraftListener = null;
        }
        if (discordListener != null) {
            plugin.getBotManager().unregisterListener(discordListener);
            discordListener = null;
        }
        this.enabled = false;
    }

    public YamlDocument getConfig() {
        return config;
    }

    public DiscordWebhookClient getWebhookClient() {
        return webhookClient;
    }

    public ChatFilter getChatFilter() {
        return chatFilter;
    }
}
