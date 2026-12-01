package me.rrs.discordutils.modules.leaderboard;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.modules.leaderboard.provider.LeaderboardRow;
import me.rrs.discordutils.modules.leaderboard.provider.LeaderboardTimeframe;
import me.rrs.discordutils.modules.leaderboard.provider.PlayerRankInfo;
import me.rrs.discordutils.util.CardLayoutSupport;
import me.rrs.discordutils.util.ColorUtil;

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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Renders a modern 900x560 frosted-glass PNG Leaderboard Card with a Top-3 podium on Page 1
 * (featuring cached Minecraft head avatars) and clean ranked glass rows.
 */
public final class LeaderboardCardRenderer {

    private static final int WIDTH = 900;
    private static final int HEIGHT = 560;
    private static final long HEAD_CACHE_TTL_MS = 5L * 60L * 1000L;
    private static final int MAX_CACHED_HEADS = 96;

    private static final Color GOLD = new Color(0xFACC15);
    private static final Color SILVER = new Color(0xCBD5E1);
    private static final Color BRONZE = new Color(0xFB923C);

    private record CachedHead(BufferedImage image, long fetchedAt) {
        boolean isExpired(long now) {
            return (now - fetchedAt) > HEAD_CACHE_TTL_MS;
        }
    }

    private record CachedLocalBg(BufferedImage image, long lastModified) {
    }

    private final File pluginDataFolder;
    private final File backgroundsDir;
    private final Logger logger;
    private final CardLayoutSupport layoutSupport;
    private final Map<String, CachedHead> headCache = new ConcurrentHashMap<>();
    private final Map<String, CachedLocalBg> localBgCache = new ConcurrentHashMap<>();

    public LeaderboardCardRenderer(File pluginDataFolder, Logger logger) {
        this.pluginDataFolder = pluginDataFolder;
        this.backgroundsDir = new File(pluginDataFolder, "backgrounds");
        this.logger = logger;
        this.layoutSupport = new CardLayoutSupport(pluginDataFolder, "leaderboard", logger);
    }

    public void clearCache() {
        headCache.clear();
        localBgCache.clear();
        layoutSupport.clearCache();
    }

    public byte[] renderCard(String title, LeaderboardTimeframe timeframe, int page, int totalPages,
                             List<LeaderboardRow> rows, String extension, String viewerName,
                             Optional<PlayerRankInfo> selfRank, YamlDocument config) throws IOException {
        YamlDocument layout = layoutSupport.getLayout();
        int canvasW = Math.max(450, Math.min(2000, layoutSupport.getInt(layout, "Canvas.Width", WIDTH)));
        int canvasH = Math.max(300, Math.min(1600, layoutSupport.getInt(layout, "Canvas.Height", HEIGHT)));

        BufferedImage canvas = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();

        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

            Color accent = ColorUtil.parseColor(config.getString("Embed.Color", "#FFD700"), GOLD);
            Color panelFill = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Fill-Color", "Panel-Style.Fill-Opacity", new Color(0x0F172A), 200);
            Color panelBorder = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Border-Color", "Panel-Style.Border-Opacity", Color.WHITE, 36);
            int panelRadius = layoutSupport.getInt(layout, "Panel-Style.Corner-Radius", 16);

            // Custom background image or gradient
            BufferedImage customBg = loadCustomBackground(config.getString("Card.Background-Image", ""));
            if (customBg != null) {
                drawImageCover(g, customBg, canvasW, canvasH);
                int dimPercent = Math.max(0, Math.min(100, config.getInt("Card.Background-Dim", 60)));
                int topAlpha = Math.min(255, Math.round(dimPercent * 2.1f));
                int bottomAlpha = Math.min(255, Math.round(dimPercent * 2.55f));
                g.setPaint(new GradientPaint(0, 0, new Color(8, 12, 24, topAlpha), 0, canvasH, new Color(8, 12, 24, bottomAlpha)));
                g.fillRect(0, 0, canvasW, canvasH);
            } else {
                Color gradStart = layoutSupport.getColor(layout, "Canvas.Gradient-Start", new Color(0x0B1120));
                Color gradEnd = layoutSupport.getColor(layout, "Canvas.Gradient-End", new Color(0x1E293B));
                g.setPaint(new GradientPaint(0, 0, gradStart, canvasW, canvasH, gradEnd));
                g.fillRect(0, 0, canvasW, canvasH);
                g.setPaint(new RadialGradientPaint(canvasW / 2f, 0f, 450f,
                        new float[]{0f, 1f},
                        new Color[]{new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 45), new Color(0, 0, 0, 0)}));
                g.fillRect(0, 0, canvasW, 260);
            }

            // Header glass bar
            if (layoutSupport.getBool(layout, "Elements.Header.Visible", true)) {
                int hx = layoutSupport.getInt(layout, "Elements.Header.X", 24);
                int hy = layoutSupport.getInt(layout, "Elements.Header.Y", 18);
                int hw = layoutSupport.getInt(layout, "Elements.Header.Width", canvasW - 48);
                int hh = layoutSupport.getInt(layout, "Elements.Header.Height", 66);
                int titleSize = Math.max(12, layoutSupport.getInt(layout, "Elements.Header.Title-Font-Size", 24));
                Color titleColor = layoutSupport.getColor(layout, "Elements.Header.Title-Color", Color.WHITE);

                drawGlassPanel(g, hx, hy, hw, hh, panelRadius, panelFill, panelBorder);
                g.setFont(layoutSupport.resolveFont(layout, "", Font.BOLD, titleSize));
                g.setColor(titleColor);
                g.drawString(clipText(g, title.toUpperCase(Locale.ROOT), Math.max(120, hw - 220)), hx + 18, hy + (hh / 2) + (titleSize / 3));

                if (layoutSupport.getBool(layout, "Elements.Header.Show-Timeframe-Pill", true)) {
                    String tfLabel = timeframe.getDisplayName().toUpperCase(Locale.ROOT);
                    g.setFont(layoutSupport.resolveFont(layout, "", Font.BOLD, 12));
                    int tfW = g.getFontMetrics().stringWidth(tfLabel) + 24;
                    int tfX = hx + hw - 18 - tfW;
                    int tfY = hy + (hh - 28) / 2;
                    g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 40));
                    g.fillRoundRect(tfX, tfY, tfW, 28, 14, 14);
                    g.setColor(accent);
                    g.setStroke(new BasicStroke(1.3f));
                    g.drawRoundRect(tfX, tfY, tfW, 28, 14, 14);
                    g.drawString(tfLabel, tfX + 12, tfY + 18);
                }
            }

            boolean showPodium = layoutSupport.getBool(layout, "Elements.Podium.Visible", true);
            boolean showRows = layoutSupport.getBool(layout, "Elements.Rows.Visible", true);
            int rowsX = layoutSupport.getInt(layout, "Elements.Rows.X", 24);
            int rowsW = layoutSupport.getInt(layout, "Elements.Rows.Width", canvasW - 48);

            if (rows.isEmpty()) {
                int ry = layoutSupport.getInt(layout, "Elements.Rows.Y-Full", 102);
                int rh = layoutSupport.getInt(layout, "Elements.Rows.Height-Full", 406);
                drawGlassPanel(g, rowsX, ry, rowsW, rh, panelRadius, panelFill, panelBorder);
                g.setFont(layoutSupport.resolveFont(layout, "", Font.PLAIN, 18));
                g.setColor(new Color(148, 163, 184));
                String empty = config.getString("Embed.Description.Empty", "No records to display yet.");
                int ew = g.getFontMetrics().stringWidth(empty);
                g.drawString(empty, rowsX + (rowsW - ew) / 2, ry + rh / 2);
            } else if (showPodium && page == 1 && rows.getFirst().rank() == 1) {
                drawPodiumSection(g, rows, extension, layout, panelRadius, panelFill);
                if (showRows) {
                    List<LeaderboardRow> remaining = rows.size() > 3 ? rows.subList(3, Math.min(rows.size(), 11)) : List.of();
                    int ry = layoutSupport.getInt(layout, "Elements.Rows.Y-With-Podium", 276);
                    int rh = layoutSupport.getInt(layout, "Elements.Rows.Height-With-Podium", 232);
                    drawListSection(g, remaining, extension, viewerName, accent, rowsX, rowsW, ry, rh, panelRadius, panelFill, panelBorder);
                }
            } else if (showRows) {
                List<LeaderboardRow> pageRows = rows.subList(0, Math.min(rows.size(), 12));
                int ry = layoutSupport.getInt(layout, "Elements.Rows.Y-Full", 102);
                int rh = layoutSupport.getInt(layout, "Elements.Rows.Height-Full", 406);
                drawListSection(g, pageRows, extension, viewerName, accent, rowsX, rowsW, ry, rh, panelRadius, panelFill, panelBorder);
            }

            // Footer bar
            if (layoutSupport.getBool(layout, "Elements.Footer.Visible", true)) {
                int fy = layoutSupport.getInt(layout, "Elements.Footer.Y", canvasH - 18);
                int fSize = Math.max(9, layoutSupport.getInt(layout, "Elements.Footer.Font-Size", 12));
                Color fColor = layoutSupport.getColor(layout, "Elements.Footer.Color", new Color(148, 163, 184));
                g.setFont(layoutSupport.resolveFont(layout, "", Font.BOLD, fSize));
                g.setColor(fColor);
                g.drawString("PAGE " + page + " / " + Math.max(page, totalPages), 30, fy);

                if (layoutSupport.getBool(layout, "Elements.Footer.Show-Self-Rank", true) && selfRank.isPresent()) {
                    PlayerRankInfo info = selfRank.get();
                    String selfText = "YOUR RANK: #" + info.rank() + "  •  " + appendExtension(info.formattedScore(), extension);
                    int sw = g.getFontMetrics().stringWidth(selfText);
                    g.setColor(accent);
                    g.drawString(selfText, canvasW - 30 - sw, fy);
                }
            }

            layoutSupport.drawCustomElements(g, layout, null, Map.of(
                    "TITLE", title,
                    "TIMEFRAME", timeframe.getDisplayName(),
                    "PAGE", String.valueOf(page),
                    "PAGES", String.valueOf(Math.max(page, totalPages))
            ), "");
            layoutSupport.drawDebugGrid(g, canvasW, canvasH, layout);
        } finally {
            g.dispose();
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(canvas, "png", out);
        return out.toByteArray();
    }

    private void drawPodiumSection(Graphics2D g, List<LeaderboardRow> rows, String extension,
                                   YamlDocument layout, int panelRadius, Color panelFill) {
        if (rows.size() >= 2) {
            int x = layoutSupport.getInt(layout, "Elements.Podium.Second.X", 24);
            int y = layoutSupport.getInt(layout, "Elements.Podium.Second.Y", 118);
            int w = layoutSupport.getInt(layout, "Elements.Podium.Second.Width", 266);
            int h = layoutSupport.getInt(layout, "Elements.Podium.Second.Height", 144);
            Color c = layoutSupport.getColor(layout, "Elements.Podium.Second.Color", SILVER);
            drawPodiumCard(g, rows.get(1), extension, x, y, w, h, c, panelRadius, panelFill);
        }
        if (!rows.isEmpty()) {
            int x = layoutSupport.getInt(layout, "Elements.Podium.First.X", 304);
            int y = layoutSupport.getInt(layout, "Elements.Podium.First.Y", 98);
            int w = layoutSupport.getInt(layout, "Elements.Podium.First.Width", 292);
            int h = layoutSupport.getInt(layout, "Elements.Podium.First.Height", 164);
            Color c = layoutSupport.getColor(layout, "Elements.Podium.First.Color", GOLD);
            drawPodiumCard(g, rows.get(0), extension, x, y, w, h, c, panelRadius, panelFill);
        }
        if (rows.size() >= 3) {
            int x = layoutSupport.getInt(layout, "Elements.Podium.Third.X", 610);
            int y = layoutSupport.getInt(layout, "Elements.Podium.Third.Y", 126);
            int w = layoutSupport.getInt(layout, "Elements.Podium.Third.Width", 266);
            int h = layoutSupport.getInt(layout, "Elements.Podium.Third.Height", 136);
            Color c = layoutSupport.getColor(layout, "Elements.Podium.Third.Color", BRONZE);
            drawPodiumCard(g, rows.get(2), extension, x, y, w, h, c, panelRadius, panelFill);
        }
    }

    private void drawPodiumCard(Graphics2D g, LeaderboardRow row, String extension,
                                int x, int y, int w, int h, Color medalColor, int panelRadius, Color panelFill) {
        drawGlassPanel(g, x, y, w, h, panelRadius, panelFill,
                new Color(medalColor.getRed(), medalColor.getGreen(), medalColor.getBlue(), 160));

        // Top medal accent line
        g.setColor(medalColor);
        g.fillRoundRect(x + 16, y + 6, w - 32, 4, 4, 4);

        // Rank badge
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
        g.setColor(medalColor);
        g.drawString("#" + row.rank(), x + 16, y + 32);

        // Head avatar centered
        int headSize = row.rank() == 1 ? 56 : 48;
        int hx = x + (w - headSize) / 2;
        int hy = y + 20;
        BufferedImage head = fetchHead(row.playerName());
        if (head != null) {
            Shape prev = g.getClip();
            g.setClip(new RoundRectangle2D.Float(hx, hy, headSize, headSize, 12, 12));
            g.drawImage(head, hx, hy, headSize, headSize, null);
            g.setClip(prev);
        } else {
            g.setColor(new Color(51, 65, 85));
            g.fillRoundRect(hx, hy, headSize, headSize, 12, 12);
        }
        g.setColor(medalColor);
        g.setStroke(new BasicStroke(1.5f));
        g.drawRoundRect(hx, hy, headSize, headSize, 12, 12);

        // Player name
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, row.rank() == 1 ? 18 : 16));
        String name = clipText(g, row.playerName(), w - 28);
        int nw = g.getFontMetrics().stringWidth(name);
        g.setColor(Color.WHITE);
        g.drawString(name, x + (w - nw) / 2, hy + headSize + 24);

        // Score
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        String score = clipText(g, appendExtension(row.formattedScore(), extension), w - 28);
        int sw = g.getFontMetrics().stringWidth(score);
        g.setColor(medalColor);
        g.drawString(score, x + (w - sw) / 2, hy + headSize + 46);
    }

    private void drawListSection(Graphics2D g, List<LeaderboardRow> rows, String extension,
                                 String viewerName, Color accent, int startX, int panelW, int startY, int totalH,
                                 int panelRadius, Color panelFill, Color panelBorder) {
        if (rows.isEmpty()) {
            return;
        }
        drawGlassPanel(g, startX, startY, panelW, totalH, panelRadius, panelFill, panelBorder);

        int cols = 2;
        int rowCount = Math.max(1, (rows.size() + 1) / cols);
        int padX = 16;
        int padY = 14;
        int gapX = 14;
        int gapY = 8;
        int tileW = (panelW - (padX * 2) - gapX) / cols;
        int tileH = Math.min(54, Math.max(36, (totalH - (padY * 2) - (gapY * (rowCount - 1))) / rowCount));

        for (int i = 0; i < rows.size(); i++) {
            LeaderboardRow row = rows.get(i);
            int col = i % cols;
            int r = i / cols;
            int tx = startX + padX + col * (tileW + gapX);
            int ty = startY + padY + r * (tileH + gapY);

            boolean isSelf = viewerName != null && viewerName.equalsIgnoreCase(row.playerName());
            Color border = isSelf
                    ? new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 200)
                    : new Color(255, 255, 255, 22);
            Color fill = isSelf
                    ? new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 34)
                    : new Color(30, 41, 59, 175);

            drawGlassPanel(g, tx, ty, tileW, tileH, 10, fill, border);

            int textY = ty + (tileH / 2) + 5;

            // Rank
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            g.setColor(isSelf ? accent : new Color(148, 163, 184));
            g.drawString("#" + row.rank(), tx + 14, textY);

            // Score right-aligned
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            String score = clipText(g, appendExtension(row.formattedScore(), extension), 140);
            int sw = g.getFontMetrics().stringWidth(score);
            g.setColor(accent);
            g.drawString(score, tx + tileW - 14 - sw, textY);

            // Player name
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
            String name = clipText(g, row.playerName(), Math.max(80, tileW - sw - 86));
            g.setColor(Color.WHITE);
            g.drawString(name, tx + 62, textY);
        }
    }

    private BufferedImage loadCustomBackground(String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        String trimmed = source.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return fetchImageUrl(trimmed);
        }

        Path bgRoot = backgroundsDir.toPath().toAbsolutePath().normalize();
        Path dataRoot = pluginDataFolder.toPath().toAbsolutePath().normalize();
        String norm = trimmed.replace('\\', '/');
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
        if (file == null) {
            return null;
        }
        String key = file.getAbsolutePath();
        long mod = file.lastModified();
        CachedLocalBg cached = localBgCache.get(key);
        if (cached != null && cached.lastModified() == mod) {
            return cached.image();
        }
        try {
            BufferedImage img = ImageIO.read(file);
            if (img != null) {
                localBgCache.put(key, new CachedLocalBg(img, mod));
            }
            return img;
        } catch (IOException e) {
            logger.fine("Failed to load leaderboard background '" + file.getName() + "': " + e.getMessage());
            return cached != null ? cached.image() : null;
        }
    }

    private BufferedImage fetchImageUrl(String url) {
        long now = System.currentTimeMillis();
        CachedHead cached = headCache.get(url);
        if (cached != null && !cached.isExpired(now)) {
            return cached.image();
        }
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestProperty("User-Agent", "DiscordUtils/26.2");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            try {
                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    return null;
                }
                try (InputStream in = conn.getInputStream()) {
                    BufferedImage img = ImageIO.read(in);
                    if (img != null) {
                        headCache.put(url, new CachedHead(img, now));
                    }
                    return img;
                }
            } finally {
                conn.disconnect();
            }
        } catch (Exception e) {
            return cached != null ? cached.image() : null;
        }
    }

    private void drawImageCover(Graphics2D g, BufferedImage img, int targetW, int targetH) {
        int imgW = img.getWidth();
        int imgH = img.getHeight();
        if (imgW <= 0 || imgH <= 0) return;
        double targetRatio = (double) targetW / targetH;
        double imgRatio = (double) imgW / imgH;
        int sx, sy, sw, sh;
        if (imgRatio > targetRatio) {
            sh = imgH;
            sw = (int) Math.round(imgH * targetRatio);
            sx = (imgW - sw) / 2;
            sy = 0;
        } else {
            sw = imgW;
            sh = (int) Math.round(imgW / targetRatio);
            sx = 0;
            sy = (imgH - sh) / 2;
        }
        g.drawImage(img, 0, 0, targetW, targetH, sx, sy, sx + sw, sy + sh, null);
    }

    private BufferedImage fetchHead(String playerName) {
        String encoded = URLEncoder.encode(playerName, StandardCharsets.UTF_8);
        String url = "https://minotar.net/helm/" + encoded + "/64.png";
        long now = System.currentTimeMillis();
        CachedHead cached = headCache.get(url);
        if (cached != null && !cached.isExpired(now)) {
            return cached.image();
        }
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestProperty("User-Agent", "DiscordUtils/26.2");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            try {
                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    return null;
                }
                try (InputStream in = conn.getInputStream()) {
                    BufferedImage img = ImageIO.read(in);
                    if (img != null) {
                        if (headCache.size() >= MAX_CACHED_HEADS) {
                            headCache.entrySet().removeIf(e -> e.getValue().isExpired(now));
                            if (headCache.size() >= MAX_CACHED_HEADS) {
                                headCache.clear();
                            }
                        }
                        headCache.put(url, new CachedHead(img, now));
                    }
                    return img;
                }
            } finally {
                conn.disconnect();
            }
        } catch (Exception e) {
            logger.fine("Could not fetch head for " + playerName + ": " + e.getMessage());
            return cached != null ? cached.image() : null;
        }
    }

    private void drawGlassPanel(Graphics2D g, int x, int y, int w, int h, int arc, Color fill, Color border) {
        g.setColor(fill);
        g.fillRoundRect(x, y, w, h, arc, arc);
        g.setColor(border);
        g.setStroke(new BasicStroke(1.2f));
        g.drawRoundRect(x, y, w, h, arc, arc);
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

    private static String appendExtension(String score, String extension) {
        return (extension != null && !extension.isBlank()) ? score + " " + extension.trim() : score;
    }
}
