package me.rrs.discordutils.module;

import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;

import java.util.Collections;
import java.util.List;

/**
 * Lifecycle contract implemented by every DiscordUtils feature module.
 */
public interface PluginModule {

    /**
     * Short unique identifier (e.g. "profile", "chatsync", "leaderboard", "bedwars1058").
     */
    String getId();

    /**
     * Human-readable name displayed in logs and /du status.
     */
    String getDisplayName();

    /**
     * Whether this module should be enabled given current config and soft dependencies.
     */
    boolean shouldEnable();

    /**
     * Whether this module is currently active.
     */
    boolean isEnabled();

    /**
     * Loads config, initializes storage/listeners/tasks, and marks the module enabled.
     */
    void enable();

    /**
     * Unregisters Bukkit/JDA listeners, cancels scheduled tasks, and releases module state.
     */
    void disable();

    /**
     * Applies updated configuration while the module is running.
     */
    default void reload() {
        // Modules that need task rescheduling or cache refreshes override this.
    }

    /**
     * Slash commands contributed by this module while enabled.
     */
    default List<SlashCommandData> getSlashCommands() {
        return Collections.emptyList();
    }
}
