package me.rrs.discordutils.modules.rolesync;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.discordutils.DiscordUtils;
import me.rrs.discordutils.discord.PlayerResolver;
import me.rrs.discordutils.util.ColorUtil;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Performs Minecraft <-> Discord role synchronization and Discord nickname syncing
 * with anti-loop guards and strict Discord role-hierarchy checks.
 */
public final class RoleSyncService {

    private static final long LOOP_GUARD_TTL_MS = 12_000L;

    public record SyncOutcome(boolean success, String summary) {
    }

    private final DiscordUtils plugin;
    private final RoleSyncModule module;
    private final RankResolver rankResolver;
    private final Map<String, Long> recentBotRoleChanges = new ConcurrentHashMap<>();

    public RoleSyncService(DiscordUtils plugin, RoleSyncModule module) {
        this.plugin = plugin;
        this.module = module;
        this.rankResolver = new RankResolver();
    }

    public void syncAllOnlinePlayers() {
        YamlDocument config = module.getConfig();
        if (config == null || (!config.getBoolean("Role-Sync.Enabled", true)
                && !config.getBoolean("Nickname-Sync.Enabled", true))) {
            return;
        }
        for (OfflinePlayer player : Bukkit.getOnlinePlayers()) {
            syncPlayer(player, null);
        }
    }

    public void syncPlayer(OfflinePlayer player, Consumer<SyncOutcome> callback) {
        YamlDocument config = module.getConfig();
        if (config == null || player == null) {
            finish(callback, new SyncOutcome(false, "RoleSync is not configured."));
            return;
        }

        Optional<String> discordIdOpt = plugin.getPlayerResolver().resolveDiscordId(player.getUniqueId());
        if (discordIdOpt.isEmpty()) {
            finish(callback, new SyncOutcome(false, plugin.getLangManager().get("common.account_not_linked")));
            return;
        }

        Guild guild = resolveGuild(config);
        if (guild == null) {
            finish(callback, new SyncOutcome(false, "No Discord guild available for RoleSync."));
            return;
        }

        String discordId = discordIdOpt.get();
        guild.retrieveMemberById(discordId).queue(
                member -> plugin.getTaskScheduler().runAsync(() -> applySync(guild, member, player, config, callback)),
                err -> finish(callback, new SyncOutcome(false, "Could not find Discord member in guild: " + err.getMessage()))
        );
    }

    private void applySync(Guild guild, Member member, OfflinePlayer player, YamlDocument config, Consumer<SyncOutcome> callback) {
        List<String> changes = new ArrayList<>();
        Member self = guild.getSelfMember();

        // 1. Minecraft -> Discord Role Sync
        if (config.getBoolean("Role-Sync.Enabled", true)) {
            List<?> mappings = config.getList("Role-Sync.Mappings");
            if (mappings != null && !mappings.isEmpty()) {
                boolean removeUnmatched = config.getBoolean("Role-Sync.Remove-Unmatched-Roles", true);
                boolean ignoreOp = config.getBoolean("Role-Sync.Ignore-Op-For-Permissions", true);
                Set<String> lpGroups = rankResolver.getLuckPermsGroups(player.getUniqueId());

                Set<String> desiredRoleIds = new HashSet<>();
                Set<String> managedRoleIds = new HashSet<>();

                for (Object raw : mappings) {
                    if (!(raw instanceof Map<?, ?> map)) continue;
                    String roleId = str(map.get("Role-ID"));
                    if (roleId.isBlank()) continue;
                    managedRoleIds.add(roleId);
                    if (rankResolver.matchesMapping(player, lpGroups, map, ignoreOp)) {
                        desiredRoleIds.add(roleId);
                    }
                }

                Set<String> currentRoleIds = new HashSet<>();
                for (Role r : member.getRoles()) {
                    currentRoleIds.add(r.getId());
                }

                for (String roleId : managedRoleIds) {
                    Role role = guild.getRoleById(roleId);
                    if (role == null || !self.canInteract(role)) {
                        continue;
                    }
                    boolean shouldHave = desiredRoleIds.contains(roleId);
                    boolean hasNow = currentRoleIds.contains(roleId);
                    if (shouldHave && !hasNow) {
                        markBotRoleChange(member.getId(), roleId);
                        guild.addRoleToMember(member, role).queue(null,
                                e -> plugin.getLogger().fine("RoleSync failed to add role " + role.getName() + ": " + e.getMessage()));
                        changes.add("+" + role.getName());
                    } else if (!shouldHave && hasNow && removeUnmatched) {
                        markBotRoleChange(member.getId(), roleId);
                        guild.removeRoleFromMember(member, role).queue(null,
                                e -> plugin.getLogger().fine("RoleSync failed to remove role " + role.getName() + ": " + e.getMessage()));
                        changes.add("-" + role.getName());
                    }
                }
            }
        }

        // 2. Discord Nickname Sync
        if (config.getBoolean("Nickname-Sync.Enabled", true)) {
            boolean skipAdmins = config.getBoolean("Nickname-Sync.Skip-Admins", true);
            if (!(skipAdmins && member.hasPermission(Permission.ADMINISTRATOR)) && self.canInteract(member)) {
                String format = config.getString("Nickname-Sync.Format", "{player}");
                String targetNick = formatNickname(format, player);
                if (!targetNick.isBlank()) {
                    String currentNick = member.getNickname() != null ? member.getNickname() : member.getUser().getName();
                    if (!targetNick.equals(currentNick)) {
                        member.modifyNickname(targetNick).queue(null,
                                e -> plugin.getLogger().fine("RoleSync failed to update nickname for " + member.getUser().getName() + ": " + e.getMessage()));
                        changes.add("nick -> " + targetNick);
                    }
                }
            }
        }

        String summary = changes.isEmpty()
                ? "Already up to date for **" + PlayerResolver.safeName(player) + "**."
                : "Synced **" + PlayerResolver.safeName(player) + "**: `" + String.join(", ", changes) + "`";
        finish(callback, new SyncOutcome(true, summary));
    }

    /**
     * Optional reverse sync (Discord -> Minecraft): runs Grant/Revoke commands when a linked
     * member gains or loses a mapped Discord role.
     */
    public void handleDiscordRoleChange(Member member, List<Role> changedRoles, boolean added) {
        YamlDocument config = module.getConfig();
        if (config == null || !config.getBoolean("Discord-To-Minecraft.Enabled", false)) {
            return;
        }
        List<?> mappings = config.getList("Role-Sync.Mappings");
        if (mappings == null || mappings.isEmpty()) {
            return;
        }

        Optional<OfflinePlayer> linkedOpt = plugin.getPlayerResolver().resolveLinkedPlayer(member.getId());
        if (linkedOpt.isEmpty()) {
            return;
        }
        String playerName = PlayerResolver.safeName(linkedOpt.get());

        String cmdTemplate = added
                ? config.getString("Discord-To-Minecraft.Grant-Command", "lp user {player} parent add {group}")
                : config.getString("Discord-To-Minecraft.Revoke-Command", "lp user {player} parent remove {group}");
        if (cmdTemplate == null || cmdTemplate.isBlank()) {
            return;
        }

        for (Role role : changedRoles) {
            if (wasRecentlyChangedByBot(member.getId(), role.getId())) {
                continue;
            }
            for (Object raw : mappings) {
                if (!(raw instanceof Map<?, ?> map)) continue;
                String mappedRoleId = str(map.get("Role-ID"));
                String group = str(map.get("Group"));
                if (mappedRoleId.equals(role.getId()) && !group.isBlank()) {
                    String cmd = cmdTemplate
                            .replace("{player}", playerName)
                            .replace("{group}", group)
                            .replace("{role}", role.getName());
                    plugin.getTaskScheduler().runGlobal(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd));
                }
            }
        }
    }

    private String formatNickname(String format, OfflinePlayer player) {
        String name = PlayerResolver.safeName(player);
        String result = format.replace("{player}", name);
        if (result.contains("%")) {
            result = PlaceholderAPI.setPlaceholders(player, result);
        }
        result = ColorUtil.stripColors(result).replaceAll("\\s+", " ").trim();
        // Strip unresolved placeholders like %vault_prefix%
        result = result.replaceAll("%[a-zA-Z0-9_]+%", "").replaceAll("\\s+", " ").trim();
        if (result.isEmpty()) {
            result = name;
        }
        return result.length() > 32 ? result.substring(0, 32).trim() : result;
    }

    private Guild resolveGuild(YamlDocument config) {
        JDA jda = plugin.getBotManager().getJda();
        if (jda == null) {
            return null;
        }
        String guildId = config.getString("Guild-ID", "");
        if (guildId != null && !guildId.isBlank()) {
            return jda.getGuildById(guildId.trim());
        }
        List<Guild> guilds = jda.getGuilds();
        return guilds.isEmpty() ? null : guilds.getFirst();
    }

    private void markBotRoleChange(String memberId, String roleId) {
        long now = System.currentTimeMillis();
        recentBotRoleChanges.entrySet().removeIf(e -> (now - e.getValue()) > LOOP_GUARD_TTL_MS);
        recentBotRoleChanges.put(memberId + ":" + roleId, now);
    }

    private boolean wasRecentlyChangedByBot(String memberId, String roleId) {
        Long ts = recentBotRoleChanges.get(memberId + ":" + roleId);
        return ts != null && (System.currentTimeMillis() - ts) <= LOOP_GUARD_TTL_MS;
    }

    private static void finish(Consumer<SyncOutcome> callback, SyncOutcome outcome) {
        if (callback != null) {
            callback.accept(outcome);
        }
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
