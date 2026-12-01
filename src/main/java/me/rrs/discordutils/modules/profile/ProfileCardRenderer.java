package me.rrs.discordutils.modules.profile;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.discordutils.discord.PlayerResolver;
import me.rrs.discordutils.util.AfkHook;
import me.rrs.discordutils.util.CardLayoutSupport;
import me.rrs.discordutils.util.ColorUtil;
import me.rrs.discordutils.util.FloodgateHook;
import me.rrs.discordutils.util.SocialGroupHook;
import org.bukkit.OfflinePlayer;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Renders a modern 900x520 frosted-glass PNG profile card with 3D skin
 * showcase,
 * avatar head, online/offline status pill, active category badge, and a
 * 2-column stat tile grid.
 * Includes a 5-minute in-memory skin/image cache so category switches and mode
 * toggles feel instant.
 */
public final class ProfileCardRenderer {

    private static final int WIDTH = 900;
    private static final int HEIGHT = 520;
    private static final long IMAGE_CACHE_TTL_MS = 5L * 60L * 1000L;
    private static final int MAX_CACHED_IMAGES = 64;
    private static final DateTimeFormatter JOINED_FMT = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    private record CachedImage(BufferedImage image, long fetchedAt) {
        boolean isExpired(long now) {
            return (now - fetchedAt) > IMAGE_CACHE_TTL_MS;
        }
    }

    private record CachedLocalImage(BufferedImage image, long lastModified) {
    }

    private final File pluginDataFolder;
    private final File backgroundsDir;
    private final File fontsDir;
    private final Logger logger;
    private final CardLayoutSupport layoutSupport;
    private final Map<String, CachedImage> imageCache = new ConcurrentHashMap<>();
    private final Map<String, CachedLocalImage> localImageCache = new ConcurrentHashMap<>();
    private volatile BufferedImage bundledBackground;
    private volatile Font cachedCustomFont;
    private volatile String cachedFontName = "";

    public ProfileCardRenderer(File pluginDataFolder, Logger logger) {
        this.pluginDataFolder = pluginDataFolder;
        this.backgroundsDir = new File(pluginDataFolder, "backgrounds");
        this.fontsDir = new File(pluginDataFolder, "fonts");
        this.logger = logger;
        if (!backgroundsDir.exists()) {
            backgroundsDir.mkdirs();
        }
        if (!fontsDir.exists()) {
            fontsDir.mkdirs();
        }
        this.layoutSupport = new CardLayoutSupport(pluginDataFolder, "profile", logger);
        loadBundledBackground();
    }

    public File getBackgroundsDir() {
        return backgroundsDir;
    }

    public void clearBackgroundCache() {
        imageCache.clear();
        localImageCache.clear();
        cachedCustomFont = null;
        cachedFontName = "";
        layoutSupport.clearCache();
    }

    private Font font(YamlDocument config, int style, float size) {
        String configured = config != null ? config.getString("Card.Font", "") : "";
        if (configured != null && !configured.isBlank()) {
            String trimmed = configured.trim();
            if (!trimmed.equals(cachedFontName)) {
                cachedFontName = trimmed;
                cachedCustomFont = loadCustomFont(trimmed);
            }
            if (cachedCustomFont != null) {
                return cachedCustomFont.deriveFont(style, size);
            }
        }
        return new Font(Font.SANS_SERIF, style, Math.round(size));
    }

    private Font loadCustomFont(String fileName) {
        Path root = fontsDir.toPath().toAbsolutePath().normalize();
        Path target = root.resolve(fileName.replace('\\', '/')).normalize();
        if (!target.startsWith(root) || !target.toFile().isFile()) {
            logger.fine("Custom font not found in plugins/DiscordUtils/fonts/: " + fileName);
            return null;
        }
        try {
            return Font.createFont(Font.TRUETYPE_FONT, target.toFile());
        } catch (Exception e) {
            logger.warning("Failed to load custom font '" + fileName + "': " + e.getMessage());
            return null;
        }
    }

    private void loadBundledBackground() {
        try (InputStream stream = ProfileCardRenderer.class.getResourceAsStream("/minecraft_rpg_background.png")) {
            if (stream != null) {
                this.bundledBackground = ImageIO.read(stream);
            }
        } catch (Exception e) {
            logger.fine("Bundled profile card background not loaded: " + e.getMessage());
        }
    }

    public byte[] renderCard(OfflinePlayer player, String category, List<ResolvedStat> stats,
            String bio, String requesterName, ProfileTheme theme, YamlDocument config) throws IOException {
        YamlDocument layout = layoutSupport.getLayout();
        int canvasW = Math.max(400, Math.min(2000, layoutSupport.getInt(layout, "Canvas.Width", WIDTH)));
        int canvasH = Math.max(250, Math.min(1600, layoutSupport.getInt(layout, "Canvas.Height", HEIGHT)));

        BufferedImage canvas = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();

        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

            ProfileTheme effective = theme != null ? theme : ProfileTheme.FALLBACK;
            Color accent = effective.accent();

            drawBackground(g, canvasW, canvasH, effective, config);
            if (layoutSupport.getBool(layout, "Elements.Header.Visible", true)) {
                drawHeaderCard(g, player, category, accent, config, layout, canvasW);
            }
            if (layoutSupport.getBool(layout, "Elements.Character.Visible", true)) {
                drawCharacterCard(g, player, bio, accent, config, layout, canvasH);
            }
            if (layoutSupport.getBool(layout, "Elements.Stats.Visible", true)) {
                drawStatsCard(g, category, stats, requesterName, accent, config, layout, canvasW, canvasH);
            }

            layoutSupport.drawCustomElements(g, layout, player, Map.of(
                    "PLAYER", PlayerResolver.safeName(player),
                    "CATEGORY", category,
                    "AUTHOR", requesterName != null ? requesterName : ""), config.getString("Card.Font", ""));
            layoutSupport.drawDebugGrid(g, canvasW, canvasH, layout);
        } finally {
            g.dispose();
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(canvas, "png", out);
        return out.toByteArray();
    }

    public byte[] renderCompareCard(OfflinePlayer p1, OfflinePlayer p2, String category,
            List<ResolvedStat> stats1, List<ResolvedStat> stats2,
            String requesterName, YamlDocument config) throws IOException {
        int cw = 960;
        int ch = 540;
        BufferedImage canvas = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();

        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

            ProfileTheme theme = ProfileTheme.resolve(config, "default");
            Color accent = theme.accent();
            Color gold = new Color(0xFACC15);

            drawBackground(g, cw, ch, theme, config);

            // Header glass panel
            drawGlassPanel(g, 24, 20, cw - 48, 92, 18, new Color(15, 23, 42, 190), new Color(255, 255, 255, 38));
            String name1 = PlayerResolver.safeName(p1);
            String name2 = PlayerResolver.safeName(p2);

            drawAvatarBox(g, p1, 40, 36, 60, config);
            drawAvatarBox(g, p2, cw - 100, 36, 60, config);

            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 24));
            g.setColor(Color.WHITE);
            g.drawString(clipText(g, name1, 280), 114, 68);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.setColor(p1.isOnline() ? new Color(0x22C55E) : new Color(0x94A3B8));
            g.drawString(p1.isOnline() ? "ONLINE" : "OFFLINE", 114, 88);

            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 24));
            String clipped2 = clipText(g, name2, 280);
            int w2 = g.getFontMetrics().stringWidth(clipped2);
            g.setColor(Color.WHITE);
            g.drawString(clipped2, cw - 114 - w2, 68);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            String status2 = p2.isOnline() ? "ONLINE" : "OFFLINE";
            int sw2 = g.getFontMetrics().stringWidth(status2);
            g.setColor(p2.isOnline() ? new Color(0x22C55E) : new Color(0x94A3B8));
            g.drawString(status2, cw - 114 - sw2, 88);

            // Center VS + Category badge
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 26));
            g.setColor(accent);
            String vs = "VS";
            int vsw = g.getFontMetrics().stringWidth(vs);
            g.drawString(vs, (cw - vsw) / 2, 66);

            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
            String catUpper = category.toUpperCase(Locale.ROOT);
            int catW = g.getFontMetrics().stringWidth(catUpper) + 18;
            int catX = (cw - catW) / 2;
            g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 45));
            g.fillRoundRect(catX, 76, catW, 20, 10, 10);
            g.setColor(accent);
            g.drawRoundRect(catX, 76, catW, 20, 10, 10);
            g.drawString(catUpper, catX + 9, 90);

            // Main comparison rows panel
            int py = 128;
            int ph = ch - py - 24;
            drawGlassPanel(g, 24, py, cw - 48, ph, 18, new Color(15, 23, 42, 180), new Color(255, 255, 255, 34));

            int maxRows = Math.min(8, Math.min(stats1.size(), stats2.size()));
            if (maxRows == 0) {
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 16));
                g.setColor(new Color(203, 213, 225));
                g.drawString("No stats configured in category '" + category + "'.", 48, py + 60);
            } else {
                int wins1 = 0;
                int wins2 = 0;
                int rowGap = 8;
                int topPad = 18;
                int availH = ph - 54;
                int rowH = Math.min(44, Math.max(32, (availH - rowGap * (maxRows - 1)) / maxRows));

                for (int i = 0; i < maxRows; i++) {
                    ResolvedStat s1 = stats1.get(i);
                    ResolvedStat s2 = stats2.get(i);
                    int cmp = ProfileEmbedRenderer.compareNumeric(s1.value(), s2.value());
                    if (cmp > 0)
                        wins1++;
                    if (cmp < 0)
                        wins2++;

                    int ry = py + topPad + i * (rowH + rowGap);
                    drawGlassPanel(g, 42, ry, cw - 84, rowH, 10, new Color(30, 41, 59, 170),
                            new Color(255, 255, 255, 22));

                    // Highlight winning side bar
                    if (cmp > 0) {
                        g.setColor(gold);
                        g.fillRoundRect(46, ry + 6, 4, rowH - 12, 4, 4);
                    } else if (cmp < 0) {
                        g.setColor(gold);
                        g.fillRoundRect(cw - 50, ry + 6, 4, rowH - 12, 4, 4);
                    }

                    // Center label
                    g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
                    String lbl = clipText(g, s1.label().toUpperCase(Locale.ROOT), 220);
                    int lw = g.getFontMetrics().stringWidth(lbl);
                    g.setColor(new Color(148, 163, 184));
                    g.drawString(lbl, (cw - lw) / 2, ry + (rowH / 2) + 5);

                    // Left value (P1)
                    g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
                    g.setColor(cmp > 0 ? gold : Color.WHITE);
                    g.drawString(clipText(g, s1.value(), 280), 62, ry + (rowH / 2) + 6);

                    // Right value (P2)
                    String v2 = clipText(g, s2.value(), 280);
                    int vw2 = g.getFontMetrics().stringWidth(v2);
                    g.setColor(cmp < 0 ? gold : Color.WHITE);
                    g.drawString(v2, cw - 62 - vw2, ry + (rowH / 2) + 6);
                }

                // Bottom score & requester bar
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
                g.setColor(gold);
                String scoreStr = "SCORE: " + name1 + " " + wins1 + " - " + wins2 + " " + name2;
                g.drawString(scoreStr, 44, py + ph - 14);
            }

            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            g.setColor(new Color(148, 163, 184));
            String footer = "Requested by " + requesterName;
            int fw = g.getFontMetrics().stringWidth(footer);
            g.drawString(footer, cw - 44 - fw, py + ph - 14);
        } finally {
            g.dispose();
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(canvas, "png", out);
        return out.toByteArray();
    }

    private void drawAvatarBox(Graphics2D g, OfflinePlayer player, int x, int y, int size, YamlDocument config) {
        String encodedName = URLEncoder.encode(PlayerResolver.safeName(player), StandardCharsets.UTF_8);
        String headUrl = config.getString("Embed.Thumbnail", "https://minotar.net/helm/{PLAYER}/100.png")
                .replace("{PLAYER}", encodedName)
                .replace("{UUID}", player.getUniqueId().toString());
        BufferedImage head = fetchCachedImage(headUrl);
        if (head != null) {
            Shape oldClip = g.getClip();
            g.setClip(new RoundRectangle2D.Float(x, y, size, size, 14, 14));
            g.drawImage(head, x, y, size, size, null);
            g.setClip(oldClip);
        } else {
            g.setColor(new Color(51, 65, 85));
            g.fillRoundRect(x, y, size, size, 14, 14);
        }
        g.setColor(new Color(255, 255, 255, 70));
        g.setStroke(new BasicStroke(1.5f));
        g.drawRoundRect(x, y, size, size, 14, 14);
    }

    private void drawBackground(Graphics2D g, int w, int h, ProfileTheme theme, YamlDocument config) {
        BufferedImage bg = null;

        // 1. Per-theme custom background image (local file or URL)
        if (theme.backgroundImage() != null && !theme.backgroundImage().isBlank()) {
            bg = loadCustomBackground(theme.backgroundImage());
        }

        // 2. Global admin custom background image (local file or URL)
        if (bg == null) {
            String globalCustom = config.getString("Card.Background-Image", "");
            if (globalCustom != null && !globalCustom.isBlank()) {
                bg = loadCustomBackground(globalCustom);
            }
        }

        // 3. Bundled RPG background if enabled
        if (bg == null && theme.useBundledBackground() && config.getBoolean("Card.Use-Bundled-Background", true)) {
            bg = bundledBackground;
        }

        if (bg != null) {
            drawImageCover(g, bg, w, h);
        } else {
            g.setPaint(new GradientPaint(0, 0, theme.backgroundStart(), w, h, theme.backgroundEnd()));
            g.fillRect(0, 0, w, h);
        }

        // Configurable dark glass scrim (0-100) for text legibility over custom images
        int dimPercent = Math.max(0, Math.min(100, config.getInt("Card.Background-Dim", 55)));
        int topAlpha = Math.min(255, Math.round(dimPercent * 2.1f));
        int bottomAlpha = Math.min(255, Math.round(dimPercent * 2.55f));
        if (dimPercent > 0) {
            g.setPaint(
                    new GradientPaint(0, 0, new Color(8, 12, 24, topAlpha), 0, h, new Color(8, 12, 24, bottomAlpha)));
            g.fillRect(0, 0, w, h);
        }
    }

    /**
     * Loads a custom background image from either an HTTP(S) URL or a local file
     * inside plugins/DiscordUtils/backgrounds/ (or plugins/DiscordUtils/).
     */
    private BufferedImage loadCustomBackground(String source) {
        String trimmed = source.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return fetchCachedImage(trimmed);
        }

        File file = resolveLocalBackgroundFile(trimmed);
        if (file == null || !file.isFile()) {
            logger.fine("Custom profile background file not found: " + trimmed);
            return null;
        }

        String key = file.getAbsolutePath();
        long modified = file.lastModified();
        CachedLocalImage cached = localImageCache.get(key);
        if (cached != null && cached.lastModified() == modified) {
            return cached.image();
        }

        try {
            BufferedImage img = ImageIO.read(file);
            if (img != null) {
                localImageCache.put(key, new CachedLocalImage(img, modified));
            }
            return img;
        } catch (IOException e) {
            logger.warning("Failed to read custom profile background '" + file.getName() + "': " + e.getMessage());
            return cached != null ? cached.image() : null;
        }
    }

    /**
     * Resolves a local image path safely inside plugins/DiscordUtils/backgrounds/
     * or plugins/DiscordUtils/.
     */
    public File resolveLocalBackgroundFile(String pathSpec) {
        if (pathSpec == null || pathSpec.isBlank()) {
            return null;
        }
        String normalized = pathSpec.trim().replace('\\', '/');
        Path dataRoot = pluginDataFolder.toPath().toAbsolutePath().normalize();
        Path bgRoot = backgroundsDir.toPath().toAbsolutePath().normalize();

        // First check plugins/DiscordUtils/backgrounds/<name>
        Path inBgDir = bgRoot.resolve(normalized).normalize();
        if (inBgDir.startsWith(bgRoot) && inBgDir.toFile().isFile()) {
            return inBgDir.toFile();
        }

        // Next check plugins/DiscordUtils/<path> (e.g. "backgrounds/banner.png" or
        // "banner.png")
        Path inDataDir = dataRoot.resolve(normalized).normalize();
        if (inDataDir.startsWith(dataRoot) && inDataDir.toFile().isFile()) {
            return inDataDir.toFile();
        }
        return null;
    }

    /**
     * Draws {@code img} to fill (w x h) preserving aspect ratio via center-cropping
     * (CSS object-fit: cover).
     */
    private void drawImageCover(Graphics2D g, BufferedImage img, int targetW, int targetH) {
        int imgW = img.getWidth();
        int imgH = img.getHeight();
        if (imgW <= 0 || imgH <= 0) {
            return;
        }
        double targetRatio = (double) targetW / targetH;
        double imgRatio = (double) imgW / imgH;

        int sx, sy, sw, sh;
        if (imgRatio > targetRatio) {
            // Image is wider than canvas -> crop left/right
            sh = imgH;
            sw = (int) Math.round(imgH * targetRatio);
            sx = (imgW - sw) / 2;
            sy = 0;
        } else {
            // Image is taller than canvas -> crop top/bottom
            sw = imgW;
            sh = (int) Math.round(imgW / targetRatio);
            sx = 0;
            sy = (imgH - sh) / 2;
        }
        g.drawImage(img, 0, 0, targetW, targetH, sx, sy, sx + sw, sy + sh, null);
    }

    private void drawHeaderCard(Graphics2D g, OfflinePlayer player, String category, Color accent,
            YamlDocument config, YamlDocument layout, int canvasW) {
        int x = layoutSupport.getInt(layout, "Elements.Header.X", 24);
        int y = layoutSupport.getInt(layout, "Elements.Header.Y", 20);
        int w = layoutSupport.getInt(layout, "Elements.Header.Width", canvasW - 48);
        int h = layoutSupport.getInt(layout, "Elements.Header.Height", 88);
        int radius = layoutSupport.getInt(layout, "Panel-Style.Corner-Radius", 18);
        Color panelFill = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Fill-Color", "Panel-Style.Fill-Opacity",
                new Color(0x0F172A), 185);
        Color panelBorder = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Border-Color",
                "Panel-Style.Border-Opacity", Color.WHITE, 38);

        drawGlassPanel(g, x, y, w, h, radius, panelFill, panelBorder);

        String playerName = PlayerResolver.safeName(player);
        String encodedName = URLEncoder.encode(FloodgateHook.resolveSkinName(player, playerName),
                StandardCharsets.UTF_8);
        String headUrl = config.getString("Embed.Thumbnail", "https://minotar.net/helm/{PLAYER}/100.png")
                .replace("{PLAYER}", encodedName)
                .replace("{UUID}", player.getUniqueId().toString());

        boolean showAvatar = layoutSupport.getBool(layout, "Elements.Header.Show-Avatar", true);
        int avatarX = x + 16;
        int avatarSize = Math.max(24, layoutSupport.getInt(layout, "Elements.Header.Avatar-Size", 60));
        int avatarY = y + (h - avatarSize) / 2;
        if (showAvatar) {
            BufferedImage head = fetchCachedImage(headUrl);
            if (head != null) {
                Shape oldClip = g.getClip();
                g.setClip(new RoundRectangle2D.Float(avatarX, avatarY, avatarSize, avatarSize, 14, 14));
                g.drawImage(head, avatarX, avatarY, avatarSize, avatarSize, null);
                g.setClip(oldClip);
            } else {
                g.setColor(new Color(51, 65, 85));
                g.fillRoundRect(avatarX, avatarY, avatarSize, avatarSize, 14, 14);
            }
            g.setColor(new Color(255, 255, 255, 70));
            g.setStroke(new BasicStroke(1.5f));
            g.drawRoundRect(avatarX, avatarY, avatarSize, avatarSize, 14, 14);
        }

        // Status pill on right
        int pillX = x + w - 18;
        if (layoutSupport.getBool(layout, "Elements.Header.Show-Status-Pill", true)) {
            boolean online = player.isOnline();
            boolean afk = online && AfkHook.isAfk(player);
            String stateKey = afk ? "Afk" : (online ? "Online" : "Offline");
            String defaultLabel = afk ? "AFK" : (online ? "ONLINE" : "OFFLINE");
            Color defaultColor = afk ? new Color(0xF59E0B) : (online ? new Color(0x22C55E) : new Color(0xEF4444));
            String statusLabel = ColorUtil.stripColors(config.getString("Embed.Status." + stateKey, defaultLabel))
                    .replace("●", "")
                    .replace("○", "")
                    .trim()
                    .toUpperCase(Locale.ROOT);
            Color statusColor = ColorUtil.parseColor(
                    config.getString("Embed.Status." + stateKey + "Color"),
                    defaultColor
            );

            g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.BOLD, 13));
            FontMetrics statusFm = g.getFontMetrics();
            int pillW = statusFm.stringWidth(statusLabel) + 42;
            int pillH = 32;
            pillX = x + w - pillW - 18;
            int pillY = y + (h - pillH) / 2;

            g.setColor(new Color(statusColor.getRed(), statusColor.getGreen(), statusColor.getBlue(), 36));
            g.fillRoundRect(pillX, pillY, pillW, pillH, 16, 16);
            g.setColor(new Color(statusColor.getRed(), statusColor.getGreen(), statusColor.getBlue(), 180));
            g.setStroke(new BasicStroke(1.5f));
            g.drawRoundRect(pillX, pillY, pillW, pillH, 16, 16);

            g.setColor(statusColor);
            g.fillOval(pillX + 12, pillY + 11, 10, 10);
            g.setColor(Color.WHITE);
            g.drawString(statusLabel, pillX + 29, pillY + 21);
        }

        // Player name
        int textX = showAvatar ? (avatarX + avatarSize + 18) : (x + 20);
        int maxNameW = Math.max(120, pillX - textX - 20);
        int titleSize = Math.max(14, layoutSupport.getInt(layout, "Elements.Header.Title-Font-Size", 30));
        Color titleColor = layoutSupport.getColor(layout, "Elements.Header.Title-Color", Color.WHITE);
        g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.BOLD, titleSize));
        String clippedName = clipText(g, playerName, maxNameW);
        g.setColor(new Color(0, 0, 0, 140));
        g.drawString(clippedName, textX + 2, y + 46);
        g.setColor(titleColor);
        g.drawString(clippedName, textX, y + 44);

        // Category badge + custom condition badges + optional subtitle placeholder
        int cursorX = textX;
        int badgeY = y + 54;
        if (layoutSupport.getBool(layout, "Elements.Header.Show-Category-Badge", true)) {
            cursorX = drawBadgePill(g, config, category.toUpperCase(Locale.ROOT), accent, cursorX, badgeY, pillX - 16);
        }

        // Auto Bedrock badge (Geyser / Floodgate)
        if (config.getBoolean("Card.Auto-Badges.Bedrock.Enabled", true) && FloodgateHook.isBedrockPlayer(player)) {
            String bLabel = config.getString("Card.Auto-Badges.Bedrock.Label", "BEDROCK");
            Color bColor = ColorUtil.parseColor(config.getString("Card.Auto-Badges.Bedrock.Color", "#06B6D4"),
                    new Color(0x06B6D4));
            cursorX = drawBadgePill(g, config, bLabel.toUpperCase(Locale.ROOT), bColor, cursorX, badgeY, pillX - 16);
        }

        // Auto Social Group badge (Lands / Towny / SimpleClans)
        if (config.getBoolean("Card.Auto-Badges.Social-Group.Enabled", true)) {
            var socialBadge = SocialGroupHook.resolveBadge(player);
            if (socialBadge.isPresent()) {
                Color override = ColorUtil.parseColor(config.getString("Card.Auto-Badges.Social-Group.Color", ""),
                        socialBadge.get().color());
                cursorX = drawBadgePill(g, config, socialBadge.get().label().toUpperCase(Locale.ROOT),
                        override, cursorX, badgeY, pillX - 16);
            }
        }

        // Render up to 3 custom badges from Card.Badges
        if (layoutSupport.getBool(layout, "Elements.Header.Show-Custom-Badges", true)) {
            List<?> badgeList = config.getList("Card.Badges");
            if (badgeList != null) {
                int drawnBadges = 0;
                for (Object rawBadge : badgeList) {
                    if (drawnBadges >= 3 || cursorX >= pillX - 60) {
                        break;
                    }
                    if (!(rawBadge instanceof Map<?, ?> bm)) {
                        continue;
                    }
                    if (!matchesBadgeCondition(player, bm)) {
                        continue;
                    }
                    String bLabel = bm.containsKey("Label") ? String.valueOf(bm.get("Label")) : "";
                    if (bLabel.isBlank()) {
                        continue;
                    }
                    Color bColor = ColorUtil
                            .parseColor(bm.containsKey("Color") ? String.valueOf(bm.get("Color")) : null, accent);
                    cursorX = drawBadgePill(g, config, bLabel.toUpperCase(Locale.ROOT), bColor, cursorX, badgeY,
                            pillX - 16);
                    drawnBadges++;
                }
            }
        }

        if (layoutSupport.getBool(layout, "Elements.Header.Show-Subtitle", true)) {
            String subtitlePlaceholder = config.getString("Card.Subtitle-Placeholder", "");
            if (subtitlePlaceholder != null && !subtitlePlaceholder.isBlank() && cursorX < pillX - 50) {
                String subtitle = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, subtitlePlaceholder))
                        .trim();
                if (!subtitle.isEmpty() && !subtitle.matches("^%.*%$")) {
                    g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.PLAIN, 13));
                    g.setColor(new Color(203, 213, 225));
                    String clippedSub = clipText(g, subtitle, Math.max(40, pillX - cursorX - 14));
                    g.drawString(clippedSub, cursorX + 4, badgeY + 15);
                }
            }
        }
    }

    private int drawBadgePill(Graphics2D g, YamlDocument config, String label, Color color, int x, int y, int maxX) {
        g.setFont(font(config, Font.BOLD, 11));
        int badgeW = g.getFontMetrics().stringWidth(label) + 18;
        if (x + badgeW > maxX) {
            return x;
        }
        g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 45));
        g.fillRoundRect(x, y, badgeW, 20, 10, 10);
        g.setColor(color);
        g.setStroke(new BasicStroke(1f));
        g.drawRoundRect(x, y, badgeW, 20, 10, 10);
        g.drawString(label, x + 9, y + 14);
        return x + badgeW + 8;
    }

    private boolean matchesBadgeCondition(OfflinePlayer player, Map<?, ?> bm) {
        Object permObj = bm.get("Permission");
        if (permObj != null && !String.valueOf(permObj).isBlank()) {
            org.bukkit.entity.Player online = player.getPlayer();
            if (online != null && online.hasPermission(String.valueOf(permObj).trim())) {
                return true;
            }
        }
        Object papiObj = bm.get("Placeholder");
        if (papiObj != null && !String.valueOf(papiObj).isBlank()) {
            String resolved = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, String.valueOf(papiObj)))
                    .trim();
            Object equalsObj = bm.get("Equals");
            if (equalsObj != null) {
                return resolved.equalsIgnoreCase(String.valueOf(equalsObj).trim());
            }
            return !resolved.isEmpty() && !resolved.equalsIgnoreCase("false") && !resolved.equals("0")
                    && !resolved.matches("^%.*%$");
        }
        return false;
    }

    private void drawCharacterCard(Graphics2D g, OfflinePlayer player, String bio, Color accent,
            YamlDocument config, YamlDocument layout, int canvasH) {
        int x = layoutSupport.getInt(layout, "Elements.Character.X", 24);
        int y = layoutSupport.getInt(layout, "Elements.Character.Y", 124);
        int w = layoutSupport.getInt(layout, "Elements.Character.Width", 268);
        int h = layoutSupport.getInt(layout, "Elements.Character.Height", canvasH - y - 24);
        int radius = layoutSupport.getInt(layout, "Panel-Style.Corner-Radius", 18);
        Color panelFill = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Fill-Color", "Panel-Style.Fill-Opacity",
                new Color(0x0F172A), 180);
        Color panelBorder = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Border-Color",
                "Panel-Style.Border-Opacity", Color.WHITE, 34);

        drawGlassPanel(g, x, y, w, h, radius, panelFill, panelBorder);

        String charLabel = layoutSupport.getString(layout, "Elements.Character.Label", "CHARACTER");
        if (charLabel != null && !charLabel.isBlank()) {
            g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.BOLD, 11));
            g.setColor(new Color(148, 163, 184));
            g.drawString(charLabel, x + 18, y + 26);
        }

        String playerName = PlayerResolver.safeName(player);
        String encodedName = URLEncoder.encode(FloodgateHook.resolveSkinName(player, playerName),
                StandardCharsets.UTF_8);
        String skinUrl = config.getString("Card.Body-Render-URL", "https://mc-heads.net/body/{PLAYER}/right")
                .replace("{PLAYER}", encodedName)
                .replace("{UUID}", player.getUniqueId().toString());

        boolean showBio = layoutSupport.getBool(layout, "Elements.Character.Show-Bio", true);
        boolean showJoined = layoutSupport.getBool(layout, "Elements.Character.Show-Joined-Info", true);
        boolean hasBio = showBio && bio != null && !bio.isBlank();
        BufferedImage body = fetchCachedImage(skinUrl);
        if (body != null && body.getHeight() > 0) {
            int maxH = Math.max(60, hasBio ? h - 102 : (showJoined ? h - 78 : h - 52));
            int maxW = Math.max(40, w - 48);
            double scale = Math.min((double) maxH / body.getHeight(), (double) maxW / body.getWidth());
            int targetW = Math.max(1, (int) Math.round(body.getWidth() * scale));
            int targetH = Math.max(1, (int) Math.round(body.getHeight() * scale));

            int sx = x + (w - targetW) / 2;
            int sy = y + 34 + (maxH - targetH) / 2;

            if (layoutSupport.getBool(layout, "Elements.Character.Show-Glow", true)) {
                g.setPaint(new RadialGradientPaint(
                        sx + targetW / 2f,
                        sy + targetH / 2f,
                        135f,
                        new float[] { 0f, 1f },
                        new Color[] { new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 55),
                                new Color(0, 0, 0, 0) }));
                g.fillOval(sx - 40, sy - 20, targetW + 80, targetH + 40);
            }
            g.drawImage(body, sx, sy, targetW, targetH, null);
        }

        if (hasBio) {
            g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.ITALIC, 12));
            String clippedBio = clipText(g, "\"" + bio.trim() + "\"", w - 32);
            int bw = g.getFontMetrics().stringWidth(clippedBio);
            g.setColor(new Color(226, 232, 240));
            g.drawString(clippedBio, x + (w - bw) / 2, y + h - (showJoined ? 36 : 16));
        }

        if (showJoined) {
            String footerInfo;
            if (!player.isOnline() && player.getLastSeen() > 0) {
                footerInfo = "Last seen " + formatRelativeTime(player.getLastSeen());
            } else if (player.getFirstPlayed() > 0) {
                footerInfo = "Joined "
                        + JOINED_FMT.format(Instant.ofEpochMilli(player.getFirstPlayed()).atZone(ZoneOffset.UTC));
            } else {
                footerInfo = "Server Member";
            }
            g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.PLAIN, 12));
            g.setColor(new Color(148, 163, 184));
            int jw = g.getFontMetrics().stringWidth(footerInfo);
            g.drawString(footerInfo, x + (w - jw) / 2, y + h - 16);
        }
    }

    private static String formatRelativeTime(long epochMillis) {
        long diffSec = Math.max(0L, (System.currentTimeMillis() - epochMillis) / 1000L);
        if (diffSec < 60)
            return "just now";
        long mins = diffSec / 60;
        if (mins < 60)
            return mins + "m ago";
        long hours = mins / 60;
        if (hours < 24)
            return hours + "h ago";
        return (hours / 24) + "d ago";
    }

    private void drawStatsCard(Graphics2D g, String category, List<ResolvedStat> stats,
            String requesterName, Color accent, YamlDocument config,
            YamlDocument layout, int canvasW, int canvasH) {
        int x = layoutSupport.getInt(layout, "Elements.Stats.X", 308);
        int y = layoutSupport.getInt(layout, "Elements.Stats.Y", 124);
        int w = layoutSupport.getInt(layout, "Elements.Stats.Width", canvasW - x - 24);
        int h = layoutSupport.getInt(layout, "Elements.Stats.Height", canvasH - y - 24);
        int radius = layoutSupport.getInt(layout, "Panel-Style.Corner-Radius", 18);
        Color panelFill = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Fill-Color", "Panel-Style.Fill-Opacity",
                new Color(0x0F172A), 180);
        Color panelBorder = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Border-Color",
                "Panel-Style.Border-Opacity", Color.WHITE, 34);

        drawGlassPanel(g, x, y, w, h, radius, panelFill, panelBorder);

        String headerLabel = layoutSupport.getString(layout, "Elements.Stats.Label-Format", "STATISTICS • {CATEGORY}")
                .replace("{CATEGORY}", category.toUpperCase(Locale.ROOT));
        if (!headerLabel.isBlank()) {
            g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.BOLD, 11));
            g.setColor(new Color(148, 163, 184));
            g.drawString(headerLabel, x + 20, y + 26);
        }

        int maxStats = Math.max(1, Math.min(config.getInt("Card.Max-Stats", 10), 18));
        int count = Math.min(stats.size(), maxStats);

        if (count == 0) {
            g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.PLAIN, 15));
            g.setColor(new Color(203, 213, 225));
            g.drawString("No stats in this category yet.", x + 22, y + 72);
            g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.PLAIN, 13));
            g.setColor(new Color(148, 163, 184));
            g.drawString("Admins can add stats with /profile add or /profile preset survival", x + 22, y + 96);
        } else {
            int cols = Math.max(1, Math.min(3, layoutSupport.getInt(layout, "Elements.Stats.Columns", 2)));
            int rows = Math.max(1, (count + cols - 1) / cols);
            int padX = 20;
            int gapX = Math.max(4, layoutSupport.getInt(layout, "Elements.Stats.Gap-X", 14));
            int gapY = Math.max(4, layoutSupport.getInt(layout, "Elements.Stats.Gap-Y", 10));
            int gridTop = y + 40;
            boolean showFooter = layoutSupport.getBool(layout, "Elements.Stats.Show-Footer", true);
            int gridBottom = y + h - (showFooter ? 34 : 18);
            int availH = Math.max(60, gridBottom - gridTop);

            int tileW = Math.max(60, (w - (padX * 2) - gapX * (cols - 1)) / cols);
            int tileH = Math.min(68, Math.max(44, (availH - (gapY * (rows - 1))) / rows));
            int tileRadius = Math.max(0, layoutSupport.getInt(layout, "Elements.Stats.Tile-Radius", 12));
            Color tileFill = layoutSupport.getColorWithAlpha(layout, "Elements.Stats.Tile-Fill-Color",
                    "Elements.Stats.Tile-Fill-Opacity", new Color(0x1E293B), 170);
            Color labelColor = layoutSupport.getColor(layout, "Elements.Stats.Label-Color", new Color(148, 163, 184));
            Color valueColor = layoutSupport.getColor(layout, "Elements.Stats.Value-Color", Color.WHITE);
            boolean showAccentBar = layoutSupport.getBool(layout, "Elements.Stats.Show-Accent-Bar", true);
            boolean showProgress = layoutSupport.getBool(layout, "Elements.Stats.Show-Progress-Bars", true);

            for (int i = 0; i < count; i++) {
                ResolvedStat stat = stats.get(i);
                int col = i % cols;
                int row = i / cols;
                int tx = x + padX + col * (tileW + gapX);
                int ty = gridTop + row * (tileH + gapY);

                drawGlassPanel(g, tx, ty, tileW, tileH, tileRadius, tileFill, new Color(255, 255, 255, 24));

                if (showAccentBar) {
                    g.setColor(accent);
                    g.fillRoundRect(tx + 8, ty + 10, 4, tileH - 20, 4, 4);
                }

                int textOffX = showAccentBar ? 22 : 14;
                g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.BOLD, 11));
                g.setColor(labelColor);
                String clippedLabel = clipText(g, stat.label().toUpperCase(Locale.ROOT), tileW - textOffX - 10);
                g.drawString(clippedLabel, tx + textOffX, ty + 20);

                double progress = showProgress ? parseProgressRatio(stat.value()) : -1.0;
                if (progress >= 0.0) {
                    g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.BOLD,
                            tileH >= 58 ? 16 : 14));
                    String clippedVal = clipText(g, stat.value(), tileW - textOffX - 10);
                    g.setColor(valueColor);
                    g.drawString(clippedVal, tx + textOffX, ty + tileH - 20);

                    int barX = tx + textOffX;
                    int barY = ty + tileH - 12;
                    int barW = tileW - textOffX - 14;
                    int barH = 6;
                    g.setColor(new Color(15, 23, 42, 200));
                    g.fillRoundRect(barX, barY, barW, barH, 4, 4);
                    int fillW = Math.max(4, (int) Math.round(barW * Math.min(1.0, progress)));
                    g.setColor(accent);
                    g.fillRoundRect(barX, barY, fillW, barH, 4, 4);
                } else {
                    g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.BOLD,
                            tileH >= 58 ? 20 : 17));
                    String clippedVal = clipText(g, stat.value(), tileW - textOffX - 10);
                    int valY = ty + tileH - 13;
                    g.setColor(new Color(0, 0, 0, 130));
                    g.drawString(clippedVal, tx + textOffX + 1, valY + 1);
                    g.setColor(valueColor);
                    g.drawString(clippedVal, tx + textOffX, valY);
                }
            }
        }

        if (layoutSupport.getBool(layout, "Elements.Stats.Show-Footer", true)) {
            String footer = config.getString("Card.Footer", "Requested by {AUTHOR}")
                    .replace("{AUTHOR}", requesterName)
                    .replace("{CATEGORY}", category);
            g.setFont(layoutSupport.resolveFont(layout, config.getString("Card.Font", ""), Font.PLAIN, 11));
            g.setColor(new Color(148, 163, 184));
            int fw = g.getFontMetrics().stringWidth(footer);
            g.drawString(footer, x + w - fw - 20, y + h - 12);
        }
    }

    private void drawGlassPanel(Graphics2D g, int x, int y, int w, int h, int arc, Color fill, Color border) {
        g.setColor(fill);
        g.fillRoundRect(x, y, w, h, arc, arc);
        g.setColor(border);
        g.setStroke(new BasicStroke(1.2f));
        g.drawRoundRect(x, y, w, h, arc, arc);
    }

    private BufferedImage fetchCachedImage(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        long now = System.currentTimeMillis();
        CachedImage cached = imageCache.get(url);
        if (cached != null && !cached.isExpired(now)) {
            return cached.image();
        }

        try {
            BufferedImage fetched = downloadImage(url);
            if (fetched != null) {
                if (imageCache.size() >= MAX_CACHED_IMAGES) {
                    imageCache.entrySet().removeIf(e -> e.getValue().isExpired(now));
                    if (imageCache.size() >= MAX_CACHED_IMAGES) {
                        imageCache.clear();
                    }
                }
                imageCache.put(url, new CachedImage(fetched, now));
            }
            return fetched;
        } catch (Exception e) {
            logger.fine("Could not fetch image '" + url + "': " + e.getMessage());
            return cached != null ? cached.image() : null;
        }
    }

    private BufferedImage downloadImage(String urlStr) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) URI.create(urlStr).toURL().openConnection();
        conn.setRequestProperty("User-Agent", "DiscordUtils/26.2");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        try {
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            try (InputStream in = conn.getInputStream()) {
                return ImageIO.read(in);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static double parseProgressRatio(String value) {
        if (value == null || value.isBlank()) {
            return -1.0;
        }
        String trimmed = value.trim();
        if (trimmed.endsWith("%")) {
            try {
                double pct = Double.parseDouble(trimmed.substring(0, trimmed.length() - 1).trim());
                if (pct >= 0 && pct <= 100) {
                    return pct / 100.0;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        int slash = trimmed.indexOf('/');
        if (slash > 0 && slash < trimmed.length() - 1) {
            try {
                double cur = Double.parseDouble(trimmed.substring(0, slash).replace(",", "").trim());
                double max = Double.parseDouble(trimmed.substring(slash + 1).replace(",", "").trim());
                if (max > 0 && cur >= 0) {
                    return Math.min(1.0, cur / max);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return -1.0;
    }

    private String clipText(Graphics2D g, String text, int maxWidth) {
        FontMetrics fm = g.getFontMetrics();
        if (fm.stringWidth(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "...";
        int limit = Math.max(0, maxWidth - fm.stringWidth(ellipsis));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            sb.append(text.charAt(i));
            if (fm.stringWidth(sb.toString()) > limit) {
                sb.setLength(Math.max(0, sb.length() - 1));
                break;
            }
        }
        return sb + ellipsis;
    }
}
