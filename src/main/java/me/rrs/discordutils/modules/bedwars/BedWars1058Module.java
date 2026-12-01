package me.rrs.discordutils.modules.bedwars;

import com.andrei1058.bedwars.api.BedWars;
import com.andrei1058.bedwars.api.events.gameplay.GameEndEvent;
import com.andrei1058.bedwars.api.levels.Level;
import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.discordutils.DiscordUtils;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * BedWars1058 integration with async offline stat caching on player quit.
 */
public final class BedWars1058Module extends AbstractBedWarsModule implements Listener {

    private BedWars bedWarsApi;
    private BedWars1058Repository repository;

    public BedWars1058Module(DiscordUtils plugin) {
        super(plugin);
    }

    @Override
    public String getId() {
        return "bedwars1058";
    }

    @Override
    public String getDisplayName() {
        return "BedWars1058";
    }

    @Override
    protected String getDependencyPluginName() {
        return "BedWars1058";
    }

    @Override
    protected String getConfigFileName() {
        return "bedwars1058.yml";
    }

    @Override
    protected String getConfigResourceName() {
        return "bedwars1058.yml";
    }

    @Override
    protected void onModuleEnable() {
        RegisteredServiceProvider<BedWars> registration = Bukkit.getServicesManager().getRegistration(BedWars.class);
        if (registration == null || registration.getProvider() == null) {
            throw new IllegalStateException("BedWars1058 API service is not registered.");
        }
        this.bedWarsApi = registration.getProvider();
        this.repository = new BedWars1058Repository(plugin.getDatabaseManager(), plugin.getLogger());
        this.repository.initialize();

        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @Override
    protected void onModuleDisable() {
        HandlerList.unregisterAll(this);
        this.bedWarsApi = null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (bedWarsApi == null || repository == null) {
            return;
        }
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        BedWars1058Stats snapshot = snapshotOnlinePlayer(player);

        plugin.getTaskScheduler().runAsync(() -> repository.upsertStats(uuid, name, snapshot));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onGameEnd(GameEndEvent event) {
        if (event.getArena() == null) {
            return;
        }
        String arenaName = event.getArena().getDisplayName();
        String teamName = event.getTeamWinner() != null ? event.getTeamWinner().getName() : "Draw";
        List<String> winnerNames = new ArrayList<>();
        if (event.getWinners() != null) {
            for (UUID uid : event.getWinners()) {
                OfflinePlayer p = Bukkit.getOfflinePlayer(uid);
                if (p.getName() != null) {
                    winnerNames.add(p.getName());
                }
            }
        }
        postMatchResult(arenaName, teamName, winnerNames);
    }

    @Override
    protected void handleStatsCommand(SlashCommandInteractionEvent event, OfflinePlayer player, YamlDocument cfg) {
        event.deferReply().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            BedWars1058Stats stats;
            Player online = player.getPlayer();
            if (online != null && online.isOnline()) {
                stats = snapshotOnlinePlayer(online);
            } else {
                stats = repository.findByUuid(player.getUniqueId()).orElse(BedWars1058Stats.EMPTY);
            }

            String fkdr = formatRatio(stats.finalKills(), stats.finalDeaths());
            String wlr = formatRatio(stats.wins(), stats.losses());
            String kdr = formatRatio(stats.kills(), stats.deaths());
            String winRate = formatWinRate(stats.wins(), stats.losses());

            EmbedBuilder embed = createBaseEmbed(player, cfg);
            addStatField(embed, cfg, "Level", "{LEVEL}", String.valueOf(stats.level()));
            addStatField(embed, cfg, "BedDestroyed", "{BEDDESTROYED}", String.valueOf(stats.bedsDestroyed()));
            addStatField(embed, cfg, "GamePlayed", "{GAMEPLAYED}", String.valueOf(stats.gamesPlayed()));
            addStatField(embed, cfg, "Kills", "{KILLS}", String.valueOf(stats.kills()));
            addStatField(embed, cfg, "Death", "{DEATH}", String.valueOf(stats.deaths()));
            addStatField(embed, cfg, "Win", "{WIN}", String.valueOf(stats.wins()));
            addStatField(embed, cfg, "FinalKills", "{FINALKILLS}", String.valueOf(stats.finalKills()));
            addStatField(embed, cfg, "FinalDeath", "{FINALDEATH}", String.valueOf(stats.finalDeaths()));
            addStatField(embed, cfg, "Losses", "{LOSSES}", String.valueOf(stats.losses()));
            embed.addField("📊 FKDR", "```" + fkdr + "```", true);
            embed.addField("🏆 WLR / Win%", "```" + wlr + " (" + winRate + ")```", true);

            if (isWinStreakInstalled()) {
                addStatField(embed, cfg, "WinStreak", "{WINSTREAK}", String.valueOf(stats.winStreak()));
                addStatField(embed, cfg, "BestWinStreak", "{BESTWINSTREAK}", String.valueOf(stats.bestWinStreak()));
            }

            Map<String, String> cardStats = new LinkedHashMap<>();
            cardStats.put("Level", String.valueOf(stats.level()));
            cardStats.put("Wins", String.valueOf(stats.wins()));
            cardStats.put("Losses", String.valueOf(stats.losses()));
            cardStats.put("Final Kills", String.valueOf(stats.finalKills()));
            cardStats.put("Final Deaths", String.valueOf(stats.finalDeaths()));
            cardStats.put("Beds Broken", String.valueOf(stats.bedsDestroyed()));
            cardStats.put("Kills", String.valueOf(stats.kills()));
            cardStats.put("Games Played", String.valueOf(stats.gamesPlayed()));

            sendStatsView(hook, player, cfg, fkdr, wlr, kdr, winRate, cardStats, embed);
        }));
    }

    private BedWars1058Stats snapshotOnlinePlayer(Player player) {
        BedWars.IStats statUtil = bedWarsApi.getStatsUtil();
        Level levelUtil = bedWarsApi.getLevelsUtil();
        UUID uuid = player.getUniqueId();

        int winStreak = 0;
        int bestWinStreak = 0;
        if (isWinStreakInstalled()) {
            winStreak = parseIntSafe(PlaceholderAPI.setPlaceholders(player, "%winstreak_streak%"));
            bestWinStreak = parseIntSafe(PlaceholderAPI.setPlaceholders(player, "%winstreak_best_streak%"));
        }

        return new BedWars1058Stats(
                statUtil.getPlayerBedsDestroyed(uuid),
                statUtil.getPlayerDeaths(uuid),
                statUtil.getPlayerFinalKills(uuid),
                statUtil.getPlayerFinalDeaths(uuid),
                statUtil.getPlayerGamesPlayed(uuid),
                statUtil.getPlayerKills(uuid),
                statUtil.getPlayerLoses(uuid),
                statUtil.getPlayerWins(uuid),
                levelUtil.getPlayerLevel(player),
                winStreak,
                bestWinStreak
        );
    }

    private boolean isWinStreakInstalled() {
        return Bukkit.getPluginManager().isPluginEnabled("BedWars1058-WinStreak");
    }

    private static int parseIntSafe(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
