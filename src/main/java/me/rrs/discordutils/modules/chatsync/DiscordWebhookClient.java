package me.rrs.discordutils.modules.chatsync;

import net.dv8tion.jda.api.utils.data.DataArray;
import net.dv8tion.jda.api.utils.data.DataObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.logging.Logger;

/**
 * Lightweight asynchronous Discord Webhook client with all mentions disabled by default.
 */
public final class DiscordWebhookClient {

    private final HttpClient httpClient;
    private final Logger logger;

    public DiscordWebhookClient(Logger logger) {
        this.logger = logger;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public void sendMessage(String webhookUrl, String username, String avatarUrl, String content) {
        if (webhookUrl == null || webhookUrl.isBlank() || content == null || content.isBlank()) {
            return;
        }

        DataObject payload = DataObject.empty()
                .put("content", content)
                .put("allowed_mentions", DataObject.empty().put("parse", DataArray.empty()));

        if (username != null && !username.isBlank()) {
            payload.put("username", username.length() > 80 ? username.substring(0, 80) : username);
        }
        if (avatarUrl != null && !avatarUrl.isBlank()) {
            payload.put("avatar_url", avatarUrl);
        }

        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(webhookUrl.trim()))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "DiscordUtils/26.1")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                    .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                    .thenAccept(response -> {
                        if (response.statusCode() >= 400) {
                            logger.warning("ChatSync webhook returned HTTP " + response.statusCode());
                        }
                    })
                    .exceptionally(ex -> {
                        logger.warning("ChatSync webhook failed: " + ex.getMessage());
                        return null;
                    });
        } catch (IllegalArgumentException e) {
            logger.warning("Invalid ChatSync webhook URL: " + e.getMessage());
        }
    }
}
