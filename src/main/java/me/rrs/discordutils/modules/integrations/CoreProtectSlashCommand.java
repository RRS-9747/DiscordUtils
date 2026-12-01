package me.rrs.discordutils.modules.integrations;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import org.bukkit.Bukkit;

import java.awt.Color;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

/**
 * Staff-only CoreProtect Quick Lookup (/lookup <player> [hours]) via safe reflection.
 * Executes completely asynchronously so it never blocks the Minecraft main thread.
 */
public final class CoreProtectSlashCommand extends ListenerAdapter {

    private final DiscordUtils plugin;
    private final IntegrationsModule module;

    public CoreProtectSlashCommand(DiscordUtils plugin, IntegrationsModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    public static boolean isCoreProtectPresent() {
        return Bukkit.getPluginManager().isPluginEnabled("CoreProtect");
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("CoreProtect.Enabled", true)) {
            return;
        }
        String cmd = config.getString("CoreProtect.Command", "lookup");
        if (!event.getName().equalsIgnoreCase(cmd)) {
            return;
        }

        if (!isAuthorized(event.getMember(), config)) {
            event.reply(plugin.getLangManager().get("common.no_permission")).setEphemeral(true).queue();
            return;
        }

        OptionMapping playerOpt = event.getOption("player");
        if (playerOpt == null || playerOpt.getAsString().isBlank()) {
            event.reply("Please specify a Minecraft player name.").setEphemeral(true).queue();
            return;
        }
        String target = playerOpt.getAsString().trim();
        int hours = (int) Math.max(1L, Math.min(720L,
                event.getOption("hours") != null ? event.getOption("hours").getAsLong() : config.getInt("CoreProtect.Default-Hours", 24)));
        int maxResults = Math.max(1, Math.min(25, config.getInt("CoreProtect.Max-Results", 15)));
        boolean ephemeral = config.getBoolean("CoreProtect.Ephemeral", true);

        event.deferReply(ephemeral).queue(hook -> plugin.getTaskScheduler().runAsync(() -> {
            try {
                Object cpPlugin = Bukkit.getPluginManager().getPlugin("CoreProtect");
                if (cpPlugin == null) {
                    hook.editOriginal("CoreProtect is not enabled.").queue();
                    return;
                }
                Object api = cpPlugin.getClass().getMethod("getAPI").invoke(cpPlugin);
                if (api == null) {
                    hook.editOriginal("CoreProtect API is unavailable.").queue();
                    return;
                }

                Method lookup = null;
                for (Method m : api.getClass().getMethods()) {
                    if (m.getName().equals("performLookup") && m.getParameterCount() == 8) {
                        lookup = m;
                        break;
                    }
                }
                if (lookup == null) {
                    hook.editOriginal("Unsupported CoreProtect API version.").queue();
                    return;
                }

                int seconds = hours * 3600;
                @SuppressWarnings("unchecked")
                List<String[]> rows = (List<String[]>) lookup.invoke(
                        api, seconds, List.of(target), null, null, null, null, 0, null
                );

                Color color = ColorUtil.parseColor(config.getString("CoreProtect.Color", "#38BDF8"), new Color(0x38BDF8));
                String title = config.getString("CoreProtect.Title", "🔍 CoreProtect Lookup: {player} ({hours}h)")
                        .replace("{player}", target)
                        .replace("{hours}", String.valueOf(hours));

                EmbedBuilder embed = new EmbedBuilder()
                        .setTitle(title)
                        .setColor(color)
                        .setTimestamp(Instant.now());

                if (rows == null || rows.isEmpty()) {
                    embed.setDescription("No CoreProtect records found for **" + target + "** in the last **" + hours + "h**.");
                } else {
                    Method parseMethod = api.getClass().getMethod("parseResult", String[].class);
                    StringBuilder sb = new StringBuilder();
                    int count = 0;
                    for (String[] row : rows) {
                        if (count >= maxResults) break;
                        Object parsed = parseMethod.invoke(api, (Object) row);
                        String action = String.valueOf(parsed.getClass().getMethod("getActionString").invoke(parsed));
                        String type = String.valueOf(parsed.getClass().getMethod("getType").invoke(parsed));
                        int x = ((Number) parsed.getClass().getMethod("getX").invoke(parsed)).intValue();
                        int y = ((Number) parsed.getClass().getMethod("getY").invoke(parsed)).intValue();
                        int z = ((Number) parsed.getClass().getMethod("getZ").invoke(parsed)).intValue();
                        String world = String.valueOf(parsed.getClass().getMethod("worldName").invoke(parsed));
                        sb.append("• **").append(action).append("** `").append(type)
                                .append("` @ `").append(x).append(", ").append(y).append(", ").append(z)
                                .append("` (").append(world).append(")\n");
                        count++;
                    }
                    embed.setDescription(sb.toString().trim());
                    embed.setFooter("Showing " + count + " of " + rows.size() + " matching entries");
                }
                hook.editOriginalEmbeds(embed.build()).queue();
            } catch (Throwable t) {
                hook.editOriginal("CoreProtect lookup failed: " + t.getMessage()).queue();
            }
        }));
    }

    private boolean isAuthorized(Member member, YamlDocument config) {
        if (member == null) return false;
        if (member.hasPermission(Permission.ADMINISTRATOR)) return true;
        List<String> allowed = config.getStringList("CoreProtect.Allowed-Role-IDs");
        if (allowed == null || allowed.isEmpty()) return false;
        for (Role r : member.getRoles()) {
            if (allowed.contains(r.getId())) return true;
        }
        return false;
    }
}
