package me.rrs.discordutils.modules.bedwars;

import dev.dejvokep.boostedyaml.YamlDocument;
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
import org.screamingsandals.bedwars.api.BedwarsAPI;
import org.screamingsandals.bedwars.api.events.BedwarsGameEndingEvent;
import org.screamingsandals.bedwars.api.statistics.PlayerStatistic;
import org.screamingsandals.bedwars.api.statistics.PlayerStatisticsManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ScreamingBedWars stats integration with PNG Card, auto-ratios, and Live Match Result Feed.
 */
public final class ScreamingBedWarsModule extends AbstractBedWarsModule implements Listener {

    private PlayerStatisticsManager statisticsManager;

    public ScreamingBedWarsModule(DiscordUtils plugin) {
        super(plugin);
    }

    @Override
    public String getId() {
        return "screamingbw";
    }

    @Override
    public String getDisplayName() {
        return "ScreamingBedWars";
    }

    @Override
    protected String getDependencyPluginName() {
        return "BedWars";
    }

    @Override
    protected String getConfigFileName() {
        return "screamingbw.yml";
    }

    @Override
    protected String getConfigResourceName() {
        return "screamingbw.yml";
    }

    @Override
    protected void onModuleEnable() {
        BedwarsAPI api = BedwarsAPI.getInstance();
        if (api == null || api.getStatisticsManager() == null) {
            throw new IllegalStateException("ScreamingBedWars statistics manager is not enabled.");
        }
        this.statisticsManager = api.getStatisticsManager();
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @Override
    protected void onModuleDisable() {
        HandlerList.unregisterAll(this);
        this.statisticsManager = null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onGameEnding(BedwarsGameEndingEvent event) {
        if (event.getGame() == null) {
            return;
        }
        String arenaName = event.getGame().getName();
        String teamName = event.getWinningTeam() != null ? event.getWinningTeam().getName() : "Draw";
        List<String> winners = new ArrayList<>();
        if (event.getWinningTeam() != null && event.getWinningTeam().getConnectedPlayers() != null) {
            for (Player p : event.getWinningTeam().getConnectedPlayers()) {
                winners.add(p.getName());
            }
        }
        postMatchResult(arenaName, teamName, winners);
    }

    @Override
    protected void handleStatsCommand(SlashCommandInteractionEvent event, OfflinePlayer player, YamlDocument cfg) {
        event.deferReply().queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            if (statisticsManager == null) {
                hook.editOriginal("ScreamingBedWars statistics are currently unavailable.").queue();
                return;
            }

            PlayerStatistic stat = statisticsManager.loadStatistic(player.getUniqueId());
            if (stat == null) {
                hook.editOriginal("No BedWars statistics found for this player.").queue();
                return;
            }

            String kdr = String.format(Locale.ROOT, "%.2f", stat.getKD());
            String wlr = formatRatio(stat.getWins(), stat.getLoses());
            String winRate = formatWinRate(stat.getWins(), stat.getLoses());

            EmbedBuilder embed = createBaseEmbed(player, cfg);
            addStatField(embed, cfg, "Kills", "{KILLS}", String.valueOf(stat.getKills()));
            addStatField(embed, cfg, "Death", "{DEATH}", String.valueOf(stat.getDeaths()));
            addStatField(embed, cfg, "KD", "{KD}", kdr);
            addStatField(embed, cfg, "Win", "{WIN}", String.valueOf(stat.getWins()));
            addStatField(embed, cfg, "Losses", "{LOSSES}", String.valueOf(stat.getLoses()));
            addStatField(embed, cfg, "RoundsPlayed", "{ROUNDSPLAYED}", String.valueOf(stat.getGames()));
            addStatField(embed, cfg, "BedDestroyed", "{BEDDESTROYED}", String.valueOf(stat.getDestroyedBeds()));
            addStatField(embed, cfg, "Score", "{SCORE}", String.valueOf(stat.getScore()));
            embed.addField("🏆 WLR / Win%", "```" + wlr + " (" + winRate + ")```", true);

            Map<String, String> cardStats = new LinkedHashMap<>();
            cardStats.put("Wins", String.valueOf(stat.getWins()));
            cardStats.put("Losses", String.valueOf(stat.getLoses()));
            cardStats.put("Kills", String.valueOf(stat.getKills()));
            cardStats.put("Deaths", String.valueOf(stat.getDeaths()));
            cardStats.put("Beds Broken", String.valueOf(stat.getDestroyedBeds()));
            cardStats.put("Rounds", String.valueOf(stat.getGames()));
            cardStats.put("Score", String.valueOf(stat.getScore()));

            sendStatsView(hook, player, cfg, kdr, wlr, kdr, winRate, cardStats, embed);
        }));
    }
}
