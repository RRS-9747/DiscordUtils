package me.rrs.discordutils.modules.rolesync;

import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.discordutils.util.ColorUtil;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves a player's Minecraft groups/ranks without hard dependencies:
 * 1. LuckPerms API (via safe reflection — supports primary + inherited groups, even offline if loaded)
 * 2. Bukkit permissions (with optional OP guard so OPs don't falsely match every VIP permission)
 * 3. PlaceholderAPI expressions (e.g. %vault_group% == vip)
 */
public final class RankResolver {

    /**
     * Returns all lowercase LuckPerms group names for the given player, or an empty set if LuckPerms
     * is not installed or the user is not loaded.
     */
    public Set<String> getLuckPermsGroups(UUID uuid) {
        if (uuid == null || !Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            return Collections.emptySet();
        }
        try {
            Class<?> providerClass = Class.forName("net.luckperms.api.LuckPermsProvider");
            Object api = providerClass.getMethod("get").invoke(null);
            Object userManager = api.getClass().getMethod("getUserManager").invoke(api);
            Object user = userManager.getClass().getMethod("getUser", UUID.class).invoke(userManager, uuid);
            if (user == null) {
                return Collections.emptySet();
            }

            Set<String> groups = new HashSet<>();
            Object primary = user.getClass().getMethod("getPrimaryGroup").invoke(user);
            if (primary != null && !String.valueOf(primary).isBlank()) {
                groups.add(String.valueOf(primary).trim().toLowerCase(Locale.ROOT));
            }

            // Also read inherited groups via user.getInheritedGroups(user.getQueryOptions())
            Object queryOptions = user.getClass().getMethod("getQueryOptions").invoke(user);
            Method inheritedMethod = null;
            for (Method m : user.getClass().getMethods()) {
                if (m.getName().equals("getInheritedGroups") && m.getParameterCount() == 1) {
                    inheritedMethod = m;
                    break;
                }
            }
            if (inheritedMethod != null && queryOptions != null) {
                Object result = inheritedMethod.invoke(user, queryOptions);
                if (result instanceof Collection<?> col) {
                    for (Object g : col) {
                        if (g != null) {
                            Object name = g.getClass().getMethod("getName").invoke(g);
                            if (name != null) {
                                groups.add(String.valueOf(name).trim().toLowerCase(Locale.ROOT));
                            }
                        }
                    }
                }
            }
            return groups;
        } catch (Throwable ignored) {
            return Collections.emptySet();
        }
    }

    /**
     * Checks whether {@code player} satisfies a mapping entry from modules/rolesync.yml.
     */
    public boolean matchesMapping(OfflinePlayer player, Set<String> lpGroups, Map<?, ?> entry, boolean ignoreOp) {
        String group = str(entry.get("Group"));
        if (!group.isBlank()) {
            String lower = group.toLowerCase(Locale.ROOT);
            if (lpGroups.contains(lower)) {
                return true;
            }
            // Fallback to Bukkit group.<name> permission when LuckPerms isn't present
            if (lpGroups.isEmpty()) {
                Player online = player.getPlayer();
                if (online != null && !(ignoreOp && online.isOp()) && online.hasPermission("group." + lower)) {
                    return true;
                }
            }
        }

        String perm = str(entry.get("Permission"));
        if (!perm.isBlank()) {
            Player online = player.getPlayer();
            if (online != null && !(ignoreOp && online.isOp()) && online.hasPermission(perm)) {
                return true;
            }
        }

        String placeholder = str(entry.get("Placeholder"));
        if (!placeholder.isBlank()) {
            String resolved = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, placeholder)).trim();
            String expected = str(entry.get("Equals"));
            if (!expected.isBlank()) {
                return resolved.equalsIgnoreCase(expected);
            }
            return !resolved.isEmpty() && !resolved.equalsIgnoreCase("false")
                    && !resolved.equals("0") && !resolved.matches("^%.*%$");
        }

        return false;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
