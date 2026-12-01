package me.rrs.discordutils.modules.chatsync;

import dev.dejvokep.boostedyaml.YamlDocument;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Shared Anti-Spam rate limiter and configurable Regex filter for ChatSync.
 */
public final class ChatFilter {

    private final Map<String, Long> lastMessageTimes = new ConcurrentHashMap<>();
    private final Map<String, Pattern> compiledPatterns = new ConcurrentHashMap<>();

    public boolean isRateLimited(String senderKey, YamlDocument config) {
        long cooldownMs = config.getLong("Anti-Spam.Cooldown-Ms", 1000L);
        if (cooldownMs <= 0) {
            return false;
        }
        long now = System.currentTimeMillis();
        Long last = lastMessageTimes.get(senderKey);
        if (last != null && (now - last) < cooldownMs) {
            return true;
        }
        lastMessageTimes.put(senderKey, now);
        return false;
    }

    /**
     * Filters {@code text} according to Filter.Blocked-Regex and Filter.Action (BLOCK or CENSOR).
     * Returns {@code null} if the message should be dropped completely.
     */
    public String applyRegexFilter(String text, YamlDocument config) {
        if (text == null || !config.getBoolean("Filter.Enabled", true)) {
            return text;
        }
        List<String> regexList = config.getStringList("Filter.Blocked-Regex");
        if (regexList == null || regexList.isEmpty()) {
            return text;
        }

        String action = config.getString("Filter.Action", "CENSOR").trim().toUpperCase(Locale.ROOT);
        String replacement = config.getString("Filter.Replacement", "[filtered]");
        String result = text;

        for (String rawRegex : regexList) {
            if (rawRegex == null || rawRegex.isBlank()) {
                continue;
            }
            Pattern pattern = compiledPatterns.computeIfAbsent(rawRegex, r -> {
                try {
                    return Pattern.compile(r, Pattern.CASE_INSENSITIVE);
                } catch (PatternSyntaxException ignored) {
                    return null;
                }
            });
            if (pattern == null) {
                continue;
            }
            if (pattern.matcher(result).find()) {
                if ("BLOCK".equals(action)) {
                    return null;
                }
                result = pattern.matcher(result).replaceAll(replacement);
            }
        }
        return result;
    }
}
