package me.rrs.discordutils.modules.bedwars;

import de.marcely.bedwars.api.event.arena.RoundEndEvent;
import de.marcely.bedwars.api.player.DefaultPlayerStatSet;
import de.marcely.bedwars.api.player.PlayerDataAPI;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Marcely's BedWars (MBedWars) stats integration with PNG Card, auto-ratios, and Live Match Result Feed.
 */
public final class MBedWarsModule extends AbstractBedWarsModule implements Listener {

    public MBedWarsModule(DiscordUtils plugin) {
        super(plugin);
    }

    @Override
    public String getId() {
        return "mbedwars";
    }

    @Override
    public String getDisplayName() {
        return "MBedWars";
    }

    @Override
    protected String getDependencyPluginName() {
        return "MBedwars";
    }

    @Override
    protected String getConfigFileName() {
        return "mbedwars.yml";
    }

    @Override
    protected String getConfigResourceName() {
        return "mbedwars.yml";
    }

    @Override
    protected void onModuleEnable() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @Override
    protected void onModuleDisable() {
        HandlerList.unregisterAll(this);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRoundEnd(RoundEndEvent event) {
        if (event.getArena() == null) {
            return;
        }
        String arenaName = event.getArena().getDisplayName();
        String teamName = event.isTie() ? "Tie"
                : (event.getWinnerTeam() != null ? event.getWinnerTeam().getDisplayName() : "Winners");
        List<String> winners = new ArrayList<>();
        if (event.getWinners() != null) {
            for (Player p : event.getWinners()) {
                winners.add(p.getName());
            }
        }
        postMatchResult(arenaName, teamName, winners);
    }

    @Override
    protected void handleStatsCommand(SlashCommandInteractionEvent event, OfflinePlayer player, YamlDocument cfg) {
        event.deferReply().queue(hook -> PlayerDataAPI.get().getStats(player, stats -> {
            if (stats == null) {
                hook.editOriginal("No BedWars statistics found for this player.").queue();
                return;
            }

            String winsStr = DefaultPlayerStatSet.WINS.getDisplayedValue(stats);
            String lossesStr = DefaultPlayerStatSet.LOSES.getDisplayedValue(stats);
            String fkdr = DefaultPlayerStatSet.FINAL_K_D.getDisplayedValue(stats);
            String wlr = DefaultPlayerStatSet.W_L.getDisplayedValue(stats);
            String kdr = DefaultPlayerStatSet.K_D.getDisplayedValue(stats);
            String winRate = formatWinRate(parseSafeInt(winsStr), parseSafeInt(lossesStr));

            EmbedBuilder embed = createBaseEmbed(player, cfg);
            addStatField(embed, cfg, "Rank", "{RANK}", DefaultPlayerStatSet.RANK.getDisplayedValue(stats));
            addStatField(embed, cfg, "BedDestroyed", "{BEDDESTROYED}", DefaultPlayerStatSet.BEDS_DESTROYED.getDisplayedValue(stats));
            addStatField(embed, cfg, "BedsLost", "{BEDSLOST}", DefaultPlayerStatSet.BEDS_LOST.getDisplayedValue(stats));
            addStatField(embed, cfg, "Kills", "{KILLS}", DefaultPlayerStatSet.KILLS.getDisplayedValue(stats));
            addStatField(embed, cfg, "FinalKills", "{FINALKILLS}", DefaultPlayerStatSet.FINAL_KILLS.getDisplayedValue(stats));
            addStatField(embed, cfg, "Death", "{DEATH}", DefaultPlayerStatSet.DEATHS.getDisplayedValue(stats));
            addStatField(embed, cfg, "FinalDeath", "{FINALDEATH}", DefaultPlayerStatSet.FINAL_DEATHS.getDisplayedValue(stats));
            addStatField(embed, cfg, "KDR", "{KDR}", kdr);
            addStatField(embed, cfg, "FinalKDR", "{FINALKDR}", fkdr);
            addStatField(embed, cfg, "KillStreak", "{KILLSTREAK}", DefaultPlayerStatSet.KILL_STREAK.getDisplayedValue(stats));
            addStatField(embed, cfg, "TopKillStreak", "{TOPKILLSTREAK}", DefaultPlayerStatSet.TOP_KILL_STREAK.getDisplayedValue(stats));
            addStatField(embed, cfg, "Win", "{WIN}", winsStr);
            addStatField(embed, cfg, "Losses", "{LOSSES}", lossesStr);
            addStatField(embed, cfg, "WL", "{WL}", wlr);
            addStatField(embed, cfg, "WinStreak", "{WINSTREAK}", DefaultPlayerStatSet.WIN_STREAK.getDisplayedValue(stats));
            addStatField(embed, cfg, "TopWinStreak", "{TOPWINSTREAK}", DefaultPlayerStatSet.TOP_WIN_STREAK.getDisplayedValue(stats));
            addStatField(embed, cfg, "RoundsPlayed", "{ROUNDSPLAYED}", DefaultPlayerStatSet.ROUNDS_PLAYED.getDisplayedValue(stats));
            addStatField(embed, cfg, "PlayTime", "{PLAYTIME}", DefaultPlayerStatSet.PLAY_TIME.getDisplayedValue(stats));

            Map<String, String> cardStats = new LinkedHashMap<>();
            cardStats.put("Rank", DefaultPlayerStatSet.RANK.getDisplayedValue(stats));
            cardStats.put("Wins", winsStr);
            cardStats.put("Losses", lossesStr);
            cardStats.put("Kills", DefaultPlayerStatSet.KILLS.getDisplayedValue(stats));
            cardStats.put("Final Kills", DefaultPlayerStatSet.FINAL_KILLS.getDisplayedValue(stats));
            cardStats.put("Beds Broken", DefaultPlayerStatSet.BEDS_DESTROYED.getDisplayedValue(stats));
            cardStats.put("Rounds", DefaultPlayerStatSet.ROUNDS_PLAYED.getDisplayedValue(stats));
            cardStats.put("Play Time", DefaultPlayerStatSet.PLAY_TIME.getDisplayedValue(stats));

            plugin.getTaskScheduler().runAsync(() ->
                    sendStatsView(hook, player, cfg, fkdr, wlr, kdr, winRate, cardStats, embed));
        }));
    }

    private static int parseSafeInt(String raw) {
        if (raw == null) return 0;
        try {
            return Integer.parseInt(raw.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
