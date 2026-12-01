package me.rrs.discordutils.modules.profile;

/**
 * Immutable profile stat definition persisted in SQL and grouped by category tab.
 */
public record ProfileStat(String category, String title, String placeholder, int displayOrder) {
}
