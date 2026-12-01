package me.rrs.discordutils.util;

import me.rrs.discordutils.DiscordUtils;
import net.dv8tion.jda.api.utils.data.DataObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.logging.Level;

/**
 * Performs a single lightweight GitHub Releases API check and compares numeric version segments.
 */
public final class UpdateChecker {

    private static final String REPO_OWNER = "RRS-9747";
    private static final String REPO_NAME = "DiscordUtils";
    private static final String DOWNLOAD_URL = "https://www.spigotmc.org/resources/107771/";

    private final DiscordUtils plugin;
    private final HttpClient httpClient;

    public UpdateChecker(DiscordUtils plugin) {
        this.plugin = plugin;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public void checkForUpdates() {
        String currentVersion = plugin.getPluginMeta().getVersion();
        String latestVersion = fetchLatestReleaseTag(currentVersion);
        if (latestVersion == null || !isNewerVersion(latestVersion, currentVersion)) {
            return;
        }

        plugin.getLogger().info("--------------------------------");
        plugin.getLogger().info("You are using DiscordUtils " + currentVersion);
        plugin.getLogger().info("A newer version (" + latestVersion + ") is available!");
        plugin.getLogger().info("Download: " + DOWNLOAD_URL);
        plugin.getLogger().info("--------------------------------");

        if (plugin.getConfigManager().getMainConfig().getBoolean("Config.Update-Notify", true)) {
            plugin.getTaskScheduler().runGlobal(() -> notifyOnlineAdmins(currentVersion, latestVersion));
        }
    }

    private void notifyOnlineAdmins(String currentVersion, String latestVersion) {
        Component separator = Component.text("--------------------------------", NamedTextColor.GOLD);
        Component line1 = Component.text("You are using DiscordUtils " + currentVersion, NamedTextColor.YELLOW);
        Component line2 = Component.text("A newer version (" + latestVersion + ") is available!", NamedTextColor.GREEN);
        Component line3 = Component.text("Download: " + DOWNLOAD_URL, NamedTextColor.AQUA);

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission("discordutils.notify")) {
                player.sendMessage(separator);
                player.sendMessage(line1);
                player.sendMessage(line2);
                player.sendMessage(line3);
                player.sendMessage(separator);
            }
        }
    }

    private String fetchLatestReleaseTag(String currentVersion) {
        try {
            URI uri = URI.create("https://api.github.com/repos/" + REPO_OWNER + "/" + REPO_NAME + "/releases/latest");
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "DiscordUtils/" + currentVersion)
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return null;
            }

            DataObject json = DataObject.fromJson(response.body());
            return json.getString("tag_name", null);
        } catch (Exception e) {
            plugin.getLogger().log(Level.FINE, "Update check skipped: " + e.getMessage());
            return null;
        }
    }

    /**
     * Returns true only when {@code candidate} is strictly greater than {@code current}.
     */
    static boolean isNewerVersion(String candidate, String current) {
        int[] candParts = parseVersionParts(candidate);
        int[] currParts = parseVersionParts(current);
        int max = Math.max(candParts.length, currParts.length);
        for (int i = 0; i < max; i++) {
            int c1 = i < candParts.length ? candParts[i] : 0;
            int c2 = i < currParts.length ? currParts[i] : 0;
            if (c1 != c2) {
                return c1 > c2;
            }
        }
        return false;
    }

    private static int[] parseVersionParts(String version) {
        if (version == null || version.isBlank()) {
            return new int[]{0};
        }
        String cleaned = version.trim();
        if (cleaned.startsWith("v") || cleaned.startsWith("V")) {
            cleaned = cleaned.substring(1);
        }
        int dashIndex = cleaned.indexOf('-');
        if (dashIndex != -1) {
            cleaned = cleaned.substring(0, dashIndex);
        }
        String[] tokens = cleaned.split("\\.");
        int[] parts = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            try {
                parts[i] = Integer.parseInt(tokens[i].replaceAll("[^0-9]", ""));
            } catch (NumberFormatException ignored) {
                parts[i] = 0;
            }
        }
        return parts;
    }
}
