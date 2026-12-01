package me.rrs.discordutils.modules.integrations;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.module.PluginModule;
import net.dv8tion.jda.api.interactions.InteractionContextType;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Unified optional third-party plugin integrations module:
 * - LiteBans / LibertyBans / AdvancedBan (+ Vanilla) Moderation Log
 * - GrimAC / Vulcan Anti-Cheat Alerts
 * - NuVotifier Vote Feed
 * - AuraSkills / mcMMO /skills command
 * - zAuctionHouse / AuctionHouse Live Auction Feed
 * - QuickShop-Hikari / ChestShop Offline Chest Shop Sale Feed
 * - SuperiorSkyblock2 / BentoBox / IridiumSkyblock /island command
 * - CoreProtect Staff-Only /lookup command
 * - Tebex / CraftingStore Purchase Feed
 */
public final class IntegrationsModule implements PluginModule {

    private final DiscordUtils plugin;
    private YamlDocument config;
    private ModLogHook modLogHook;
    private AntiCheatHook antiCheatHook;
    private NuVotifierHook nuVotifierHook;
    private AuctionHouseHook auctionHouseHook;
    private ChestShopHook chestShopHook;
    private StoreFeedHook storeFeedHook;
    private SkillsSlashCommand skillsCommand;
    private SkyblockSlashCommand skyblockCommand;
    private CoreProtectSlashCommand coreProtectCommand;
    private boolean enabled;

    public IntegrationsModule(DiscordUtils plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return "integrations";
    }

    @Override
    public String getDisplayName() {
        return "Integrations";
    }

    @Override
    public boolean shouldEnable() {
        return plugin.getConfigManager().getMainConfig().getBoolean("Modules.Integrations", true);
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
            this.config = plugin.getConfigManager().loadModuleConfig("integrations.yml", "integrations.yml");
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load modules/integrations.yml", e);
        }

        this.modLogHook = new ModLogHook(plugin, this);
        this.modLogHook.register();

        this.antiCheatHook = new AntiCheatHook(plugin, this);
        this.antiCheatHook.register();

        this.nuVotifierHook = new NuVotifierHook(plugin, this);
        this.nuVotifierHook.register();

        this.auctionHouseHook = new AuctionHouseHook(plugin, this);
        this.auctionHouseHook.register();

        this.chestShopHook = new ChestShopHook(plugin, this);
        this.chestShopHook.register();

        this.storeFeedHook = new StoreFeedHook(plugin, this);
        this.storeFeedHook.register();

        if (config.getBoolean("Skills.Enabled", true) && SkillsSlashCommand.isAnySkillsPluginPresent()) {
            this.skillsCommand = new SkillsSlashCommand(plugin, this);
            plugin.getBotManager().registerListener(skillsCommand);
        }

        if (config.getBoolean("Skyblock.Enabled", true) && SkyblockSlashCommand.isAnySkyblockPluginPresent()) {
            this.skyblockCommand = new SkyblockSlashCommand(plugin, this);
            plugin.getBotManager().registerListener(skyblockCommand);
        }

        if (config.getBoolean("CoreProtect.Enabled", true) && CoreProtectSlashCommand.isCoreProtectPresent()) {
            this.coreProtectCommand = new CoreProtectSlashCommand(plugin, this);
            plugin.getBotManager().registerListener(coreProtectCommand);
        }

        this.enabled = true;
    }

    @Override
    public void disable() {
        if (!enabled) {
            return;
        }
        if (modLogHook != null) { modLogHook.unregister(); modLogHook = null; }
        if (antiCheatHook != null) { antiCheatHook.unregister(); antiCheatHook = null; }
        if (nuVotifierHook != null) { nuVotifierHook.unregister(); nuVotifierHook = null; }
        if (auctionHouseHook != null) { auctionHouseHook.unregister(); auctionHouseHook = null; }
        if (chestShopHook != null) { chestShopHook.unregister(); chestShopHook = null; }
        if (storeFeedHook != null) { storeFeedHook.unregister(); storeFeedHook = null; }

        if (skillsCommand != null) { plugin.getBotManager().unregisterListener(skillsCommand); skillsCommand = null; }
        if (skyblockCommand != null) { plugin.getBotManager().unregisterListener(skyblockCommand); skyblockCommand = null; }
        if (coreProtectCommand != null) { plugin.getBotManager().unregisterListener(coreProtectCommand); coreProtectCommand = null; }
        this.enabled = false;
    }

    @Override
    public void reload() {
        disable();
        enable();
    }

    @Override
    public List<SlashCommandData> getSlashCommands() {
        List<SlashCommandData> cmds = new ArrayList<>();
        if (config == null) {
            return cmds;
        }
        if (skillsCommand != null) {
            String cmd = config.getString("Skills.Command", "skills");
            cmds.add(plugin.getPlayerResolver().buildPlayerLookupCommand(cmd, "View a player's RPG skills (AuraSkills / mcMMO)"));
        }
        if (skyblockCommand != null) {
            String cmd = config.getString("Skyblock.Command", "island");
            cmds.add(plugin.getPlayerResolver().buildPlayerLookupCommand(cmd, "View a player's Skyblock Island info"));
        }
        if (coreProtectCommand != null) {
            String cmd = config.getString("CoreProtect.Command", "lookup").trim().toLowerCase(Locale.ROOT);
            cmds.add(Commands.slash(cmd, "Staff-only CoreProtect player lookup")
                    .addOption(OptionType.STRING, "player", "Minecraft username to look up", true)
                    .addOption(OptionType.INTEGER, "hours", "Time window in hours (default 24)", false)
                    .setContexts(InteractionContextType.GUILD));
        }
        return cmds;
    }

    public YamlDocument getConfig() {
        return config;
    }

    public StoreFeedHook getStoreFeedHook() {
        return storeFeedHook;
    }
}
