package me.rrs.discordutils.util;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.OfflinePlayer;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Shared YAML-driven card layout engine for Profile, Leaderboard, and BedWars PNG cards.
 *
 * Features:
 * - Auto-generates plugins/DiscordUtils/cards/<name>.yml from bundled defaults
 * - Auto-reloads whenever the YAML file is saved on disk (no /du reload required!)
 * - Renders user-defined Custom-Elements (TEXT with PAPI support, IMAGE, BOX)
 * - Optional Debug-Grid coordinate ruler (50px grid + X/Y pixel labels) for effortless placement
 */
public final class CardLayoutSupport {

    private record CachedImage(BufferedImage image, long fetchedAt) {
        boolean isExpired(long now) {
            return (now - fetchedAt) > 5L * 60L * 1000L;
        }
    }

    private final File pluginDataFolder;
    private final File cardsDir;
    private final File backgroundsDir;
    private final File fontsDir;
    private final String cardName;
    private final Logger logger;

    private volatile YamlDocument cachedDoc;
    private volatile long cachedLastModified = -1L;
    private final Map<String, CachedImage> urlImageCache = new ConcurrentHashMap<>();
    private final Map<String, Font> fontCache = new ConcurrentHashMap<>();

    public CardLayoutSupport(File pluginDataFolder, String cardName, Logger logger) {
        this.pluginDataFolder = pluginDataFolder;
        this.cardsDir = new File(pluginDataFolder, "cards");
        this.backgroundsDir = new File(pluginDataFolder, "backgrounds");
        this.fontsDir = new File(pluginDataFolder, "fonts");
        this.cardName = cardName;
        this.logger = logger;
        ensureDefaultFile();
    }

    private File getLayoutFile() {
        return new File(cardsDir, cardName + ".yml");
    }

    private void ensureDefaultFile() {
        if (!cardsDir.exists()) {
            cardsDir.mkdirs();
        }
        File target = getLayoutFile();
        if (!target.exists()) {
            try (InputStream in = CardLayoutSupport.class.getResourceAsStream("/cards/" + cardName + ".yml")) {
                if (in != null) {
                    Files.copy(in, target.toPath());
                }
            } catch (IOException e) {
                logger.warning("Failed to extract default cards/" + cardName + ".yml: " + e.getMessage());
            }
        }
    }

    /**
     * Returns the parsed layout YAML, automatically reloading if the user edited and saved the file.
     */
    public YamlDocument getLayout() {
        ensureDefaultFile();
        File file = getLayoutFile();
        if (!file.isFile()) {
            return null;
        }
        long mod = file.lastModified();
        if (cachedDoc != null && mod == cachedLastModified) {
            return cachedDoc;
        }
        try {
            YamlDocument doc = YamlDocument.create(file);
            this.cachedDoc = doc;
            this.cachedLastModified = mod;
            return doc;
        } catch (IOException e) {
            logger.warning("Failed to parse cards/" + cardName + ".yml: " + e.getMessage());
            return cachedDoc;
        }
    }

    public void clearCache() {
        cachedDoc = null;
        cachedLastModified = -1L;
        urlImageCache.clear();
        fontCache.clear();
    }

    public int getInt(YamlDocument doc, String path, int def) {
        return doc != null ? doc.getInt(path, def) : def;
    }

    public boolean getBool(YamlDocument doc, String path, boolean def) {
        return doc != null ? doc.getBoolean(path, def) : def;
    }

    public String getString(YamlDocument doc, String path, String def) {
        return doc != null ? doc.getString(path, def) : def;
    }

    public Color getColorWithAlpha(YamlDocument doc, String colorPath, String alphaPath, Color defaultColor, int defaultAlpha) {
        Color base = defaultColor;
        if (doc != null) {
            String raw = doc.getString(colorPath, "");
            if (raw != null && !raw.isBlank()) {
                base = ColorUtil.parseColor(raw, defaultColor);
            }
        }
        int alpha = clamp(getInt(doc, alphaPath, defaultAlpha), 0, 255);
        return new Color(base.getRed(), base.getGreen(), base.getBlue(), alpha);
    }

    public Color getColor(YamlDocument doc, String colorPath, Color defaultColor) {
        if (doc == null) {
            return defaultColor;
        }
        String raw = doc.getString(colorPath, "");
        return (raw == null || raw.isBlank()) ? defaultColor : ColorUtil.parseColor(raw, defaultColor);
    }

    public Font resolveFont(YamlDocument layout, String fallbackFontName, int style, float size) {
        String configured = getString(layout, "Canvas.Font", "");
        if (configured == null || configured.isBlank()) {
            configured = fallbackFontName != null ? fallbackFontName : "";
        }
        if (!configured.isBlank()) {
            String key = configured.trim();
            Font base = fontCache.computeIfAbsent(key, this::loadCustomFont);
            if (base != null) {
                return base.deriveFont(style, size);
            }
        }
        return new Font(Font.SANS_SERIF, style, Math.round(size));
    }

    private Font loadCustomFont(String fileName) {
        Path root = fontsDir.toPath().toAbsolutePath().normalize();
        Path target = root.resolve(fileName.replace('\\', '/')).normalize();
        if (!target.startsWith(root) || !target.toFile().isFile()) {
            return null;
        }
        try {
            return Font.createFont(Font.TRUETYPE_FONT, target.toFile());
        } catch (Exception e) {
            logger.warning("Failed to load custom font '" + fileName + "': " + e.getMessage());
            return null;
        }
    }

    /**
     * Draws all user-defined Custom-Elements (BOX, IMAGE, TEXT) configured in cards/<name>.yml.
     */
    public void drawCustomElements(Graphics2D g, YamlDocument layout, OfflinePlayer player,
                                   Map<String, String> placeholders, String fallbackFontName) {
        if (layout == null) {
            return;
        }
        List<?> list = layout.getList("Custom-Elements");
        if (list == null || list.isEmpty()) {
            return;
        }

        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                continue;
            }
            if (!boolVal(m.get("Visible"), true)) {
                continue;
            }
            String type = strVal(m.get("Type"), "TEXT").toUpperCase(Locale.ROOT);
            int x = intVal(m.get("X"), 0);
            int y = intVal(m.get("Y"), 0);

            switch (type) {
                case "BOX" -> {
                    int w = Math.max(1, intVal(m.get("Width"), 100));
                    int h = Math.max(1, intVal(m.get("Height"), 50));
                    int r = Math.max(0, intVal(m.get("Corner-Radius"), 12));
                    Color fillBase = ColorUtil.parseColor(strVal(m.get("Fill-Color"), "#0F172A"), new Color(0x0F172A));
                    int fillAlpha = clamp(intVal(m.get("Fill-Opacity"), 180), 0, 255);
                    Color borderBase = ColorUtil.parseColor(strVal(m.get("Border-Color"), "#FFFFFF"), Color.WHITE);
                    int borderAlpha = clamp(intVal(m.get("Border-Opacity"), 36), 0, 255);

                    g.setColor(new Color(fillBase.getRed(), fillBase.getGreen(), fillBase.getBlue(), fillAlpha));
                    g.fillRoundRect(x, y, w, h, r, r);
                    if (borderAlpha > 0) {
                        g.setColor(new Color(borderBase.getRed(), borderBase.getGreen(), borderBase.getBlue(), borderAlpha));
                        g.setStroke(new BasicStroke(1.2f));
                        g.drawRoundRect(x, y, w, h, r, r);
                    }
                }
                case "IMAGE" -> {
                    String source = strVal(m.get("Source"), "");
                    if (source.isBlank()) continue;
                    int w = Math.max(1, intVal(m.get("Width"), 64));
                    int h = Math.max(1, intVal(m.get("Height"), 64));
                    int r = Math.max(0, intVal(m.get("Corner-Radius"), 0));
                    BufferedImage img = loadImage(source);
                    if (img != null) {
                        Shape oldClip = g.getClip();
                        if (r > 0) {
                            g.setClip(new RoundRectangle2D.Float(x, y, w, h, r, r));
                        }
                        g.drawImage(img, x, y, w, h, null);
                        g.setClip(oldClip);
                    }
                }
                default -> { // TEXT
                    String rawText = strVal(m.get("Text"), "");
                    if (rawText.isBlank()) continue;
                    String resolved = resolvePlaceholders(rawText, player, placeholders);
                    int fontSize = Math.max(6, intVal(m.get("Font-Size"), 14));
                    boolean bold = boolVal(m.get("Bold"), false);
                    boolean italic = boolVal(m.get("Italic"), false);
                    int style = (bold ? Font.BOLD : Font.PLAIN) | (italic ? Font.ITALIC : Font.PLAIN);
                    Color color = ColorUtil.parseColor(strVal(m.get("Color"), "#FFFFFF"), Color.WHITE);
                    String align = strVal(m.get("Align"), "LEFT").toUpperCase(Locale.ROOT);

                    g.setFont(resolveFont(layout, fallbackFontName, style, fontSize));
                    int tw = g.getFontMetrics().stringWidth(resolved);
                    int drawX = switch (align) {
                        case "CENTER" -> x - (tw / 2);
                        case "RIGHT" -> x - tw;
                        default -> x;
                    };
                    g.setColor(new Color(0, 0, 0, 120));
                    g.drawString(resolved, drawX + 1, y + 1);
                    g.setColor(color);
                    g.drawString(resolved, drawX, y);
                }
            }
        }
    }

    /**
     * When Debug-Grid: true is enabled in the layout YAML, draws a crisp 50px coordinate ruler
     * with X/Y pixel labels directly over the card so admins can place elements effortlessly.
     */
    public void drawDebugGrid(Graphics2D g, int width, int height, YamlDocument layout) {
        if (!getBool(layout, "Debug-Grid", false)) {
            return;
        }
        Stroke prevStroke = g.getStroke();
        g.setStroke(new BasicStroke(1f));
        g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 10));

        for (int x = 0; x <= width; x += 50) {
            boolean major = (x % 100 == 0);
            g.setColor(major ? new Color(56, 189, 248, 120) : new Color(255, 255, 255, 45));
            g.drawLine(x, 0, x, height);
            if (major && x > 0) {
                g.setColor(new Color(15, 23, 42, 200));
                g.fillRect(x + 2, 2, 28, 13);
                g.setColor(new Color(56, 189, 248));
                g.drawString(String.valueOf(x), x + 4, 12);
            }
        }
        for (int y = 0; y <= height; y += 50) {
            boolean major = (y % 100 == 0);
            g.setColor(major ? new Color(250, 204, 21, 120) : new Color(255, 255, 255, 45));
            g.drawLine(0, y, width, y);
            if (major && y > 0) {
                g.setColor(new Color(15, 23, 42, 200));
                g.fillRect(2, y + 2, 28, 13);
                g.setColor(new Color(250, 204, 21));
                g.drawString(String.valueOf(y), 4, y + 12);
            }
        }
        g.setStroke(prevStroke);
    }

    private String resolvePlaceholders(String text, OfflinePlayer player, Map<String, String> placeholders) {
        String out = text;
        if (placeholders != null) {
            for (Map.Entry<String, String> e : placeholders.entrySet()) {
                out = out.replace("{" + e.getKey() + "}", e.getValue() != null ? e.getValue() : "");
            }
        }
        if (player != null && out.contains("%")) {
            out = ColorUtil.stripColors(PlaceholderAPI.setPlaceholders(player, out));
        }
        return out;
    }

    public BufferedImage loadImage(String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        String trimmed = source.trim();
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("http")) {
            long now = System.currentTimeMillis();
            CachedImage cached = urlImageCache.get(trimmed);
            if (cached != null && !cached.isExpired(now)) {
                return cached.image();
            }
            try {
                HttpURLConnection conn = (HttpURLConnection) URI.create(trimmed).toURL().openConnection();
                conn.setRequestProperty("User-Agent", "DiscordUtils/26.2");
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                try {
                    if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
                    try (InputStream in = conn.getInputStream()) {
                        BufferedImage img = ImageIO.read(in);
                        if (img != null) {
                            if (urlImageCache.size() > 32) urlImageCache.clear();
                            urlImageCache.put(trimmed, new CachedImage(img, now));
                        }
                        return img;
                    }
                } finally {
                    conn.disconnect();
                }
            } catch (Exception e) {
                return null;
            }
        }

        String norm = trimmed.replace('\\', '/');
        Path bgRoot = backgroundsDir.toPath().toAbsolutePath().normalize();
        Path dataRoot = pluginDataFolder.toPath().toAbsolutePath().normalize();
        File file = null;
        Path inBg = bgRoot.resolve(norm).normalize();
        if (inBg.startsWith(bgRoot) && inBg.toFile().isFile()) {
            file = inBg.toFile();
        } else {
            Path inData = dataRoot.resolve(norm).normalize();
            if (inData.startsWith(dataRoot) && inData.toFile().isFile()) {
                file = inData.toFile();
            }
        }
        if (file == null) return null;
        try {
            return ImageIO.read(file);
        } catch (IOException e) {
            return null;
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static int intVal(Object o, int def) {
        if (o instanceof Number n) return n.intValue();
        if (o == null) return def;
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static boolean boolVal(Object o, boolean def) {
        if (o instanceof Boolean b) return b;
        if (o == null) return def;
        return Boolean.parseBoolean(String.valueOf(o).trim());
    }

    private static String strVal(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }
}
