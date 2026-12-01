package me.rrs.discordutils.modules.bedwars;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.discordutils.discord.PlayerResolver;
import me.rrs.discordutils.util.CardLayoutSupport;
import me.rrs.discordutils.util.ColorUtil;
import me.rrs.discordutils.util.FloodgateHook;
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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Renders a modern 900x520 frosted-glass BedWars PNG stats card featuring
 * a 3D player render, 4 highlight ratio cards (FKDR, WLR, KDR, Win Rate), and a 2-column stat grid.
 */
public final class BedWarsCardRenderer {

    private static final int WIDTH = 900;
    private static final int HEIGHT = 520;
    private static final long CACHE_TTL_MS = 5L * 60L * 1000L;

    private record CachedImg(BufferedImage image, long fetchedAt) {
        boolean isExpired(long now) {
            return (now - fetchedAt) > CACHE_TTL_MS;
        }
    }

    private final File pluginDataFolder;
    private final File backgroundsDir;
    private final Logger logger;
    private final CardLayoutSupport layoutSupport;
    private final Map<String, CachedImg> imgCache = new ConcurrentHashMap<>();

    public BedWarsCardRenderer(File pluginDataFolder, Logger logger) {
        this.pluginDataFolder = pluginDataFolder;
        this.backgroundsDir = new File(pluginDataFolder, "backgrounds");
        this.logger = logger;
        this.layoutSupport = new CardLayoutSupport(pluginDataFolder, "bedwars", logger);
    }

    public byte[] renderCard(OfflinePlayer player, String variantLabel,
                             String fkdr, String wlr, String kdr, String winRate,
                             Map<String, String> stats, YamlDocument config) throws IOException {
        YamlDocument layout = layoutSupport.getLayout();
        int canvasW = Math.max(450, Math.min(2000, layoutSupport.getInt(layout, "Canvas.Width", WIDTH)));
        int canvasH = Math.max(300, Math.min(1600, layoutSupport.getInt(layout, "Canvas.Height", HEIGHT)));

        BufferedImage canvas = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();

        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);

            Color accent = ColorUtil.parseColor(config.getString("Embed.Color", "CYAN"), new Color(0x38BDF8));
            Color panelFill = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Fill-Color", "Panel-Style.Fill-Opacity", new Color(0x0F172A), 190);
            Color panelBorder = layoutSupport.getColorWithAlpha(layout, "Panel-Style.Border-Color", "Panel-Style.Border-Opacity", Color.WHITE, 34);
            int panelRadius = layoutSupport.getInt(layout, "Panel-Style.Corner-Radius", 18);

            BufferedImage customBg = loadBackground(config.getString("Card.Background-Image", ""));
            if (customBg != null) {
                drawImageCover(g, customBg, canvasW, canvasH);
                g.setPaint(new GradientPaint(0, 0, new Color(8, 12, 24, 150), 0, canvasH, new Color(8, 12, 24, 220)));
                g.fillRect(0, 0, canvasW, canvasH);
            } else {
                Color gradStart = layoutSupport.getColor(layout, "Canvas.Gradient-Start", new Color(0x0B1120));
                Color gradEnd = layoutSupport.getColor(layout, "Canvas.Gradient-End", new Color(0x1E293B));
                g.setPaint(new GradientPaint(0, 0, gradStart, canvasW, canvasH, gradEnd));
                g.fillRect(0, 0, canvasW, canvasH);
            }

            String playerName = PlayerResolver.safeName(player);
            String encoded = URLEncoder.encode(FloodgateHook.resolveSkinName(player, playerName), StandardCharsets.UTF_8);

            // Header panel
            if (layoutSupport.getBool(layout, "Elements.Header.Visible", true)) {
                int hx = layoutSupport.getInt(layout, "Elements.Header.X", 24);
                int hy = layoutSupport.getInt(layout, "Elements.Header.Y", 20);
                int hw = layoutSupport.getInt(layout, "Elements.Header.Width", canvasW - 48);
                int hh = layoutSupport.getInt(layout, "Elements.Header.Height", 84);
                drawGlassPanel(g, hx, hy, hw, hh, panelRadius, panelFill, panelBorder);

                boolean showAvatar = layoutSupport.getBool(layout, "Elements.Header.Show-Avatar", true);
                int avSize = Math.max(24, layoutSupport.getInt(layout, "Elements.Header.Avatar-Size", 60));
                int avX = hx + 16;
                int avY = hy + (hh - avSize) / 2;
                if (showAvatar) {
                    BufferedImage head = fetchUrl("https://minotar.net/helm/" + encoded + "/100.png");
                    if (head != null) {
                        Shape prev = g.getClip();
                        g.setClip(new RoundRectangle2D.Float(avX, avY, avSize, avSize, 14, 14));
                        g.drawImage(head, avX, avY, avSize, avSize, null);
                        g.setClip(prev);
                    }
                    g.setColor(new Color(255, 255, 255, 70));
                    g.setStroke(new BasicStroke(1.5f));
                    g.drawRoundRect(avX, avY, avSize, avSize, 14, 14);
                }

                int textX = showAvatar ? (avX + avSize + 16) : (hx + 20);
                int titleSize = Math.max(14, layoutSupport.getInt(layout, "Elements.Header.Title-Font-Size", 28));
                Color titleColor = layoutSupport.getColor(layout, "Elements.Header.Title-Color", Color.WHITE);
                g.setFont(layoutSupport.resolveFont(layout, "", Font.BOLD, titleSize));
                g.setColor(titleColor);
                g.drawString(clipText(g, playerName, Math.max(120, hw - 260)), textX, hy + 42);

                if (layoutSupport.getBool(layout, "Elements.Header.Show-Badge", true)) {
                    g.setFont(layoutSupport.resolveFont(layout, "", Font.BOLD, 11));
                    String badge = variantLabel.toUpperCase(Locale.ROOT);
                    int bw = g.getFontMetrics().stringWidth(badge) + 18;
                    g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 45));
                    g.fillRoundRect(textX, hy + 50, bw, 20, 10, 10);
                    g.setColor(accent);
                    g.drawRoundRect(textX, hy + 50, bw, 20, 10, 10);
                    g.drawString(badge, textX + 9, hy + 64);
                }

                if (layoutSupport.getBool(layout, "Elements.Header.Show-Status-Pill", true)) {
                    boolean online = player.isOnline();
                    Color statusColor = online ? new Color(0x22C55E) : new Color(0xEF4444);
                    String statusText = online ? "ONLINE" : "OFFLINE";
                    g.setFont(layoutSupport.resolveFont(layout, "", Font.BOLD, 13));
                    int pw = g.getFontMetrics().stringWidth(statusText) + 42;
                    int px = hx + hw - 18 - pw;
                    int py = hy + (hh - 32) / 2;
                    g.setColor(new Color(statusColor.getRed(), statusColor.getGreen(), statusColor.getBlue(), 36));
                    g.fillRoundRect(px, py, pw, 32, 16, 16);
                    g.setColor(statusColor);
                    g.drawRoundRect(px, py, pw, 32, 16, 16);
                    g.fillOval(px + 12, py + 11, 10, 10);
                    g.setColor(Color.WHITE);
                    g.drawString(statusText, px + 29, py + 21);
                }
            }

            // Left 3D skin panel
            if (layoutSupport.getBool(layout, "Elements.Character.Visible", true)) {
                int cx = layoutSupport.getInt(layout, "Elements.Character.X", 24);
                int cy = layoutSupport.getInt(layout, "Elements.Character.Y", 120);
                int cw = layoutSupport.getInt(layout, "Elements.Character.Width", 260);
                int ch = layoutSupport.getInt(layout, "Elements.Character.Height", canvasH - cy - 24);
                drawGlassPanel(g, cx, cy, cw, ch, panelRadius, panelFill, panelBorder);
                BufferedImage body = fetchUrl("https://mc-heads.net/body/" + encoded + "/right");
                if (body != null && body.getHeight() > 0) {
                    int maxH = Math.max(60, ch - 56);
                    int maxW = Math.max(40, cw - 50);
                    double scale = Math.min((double) maxH / body.getHeight(), (double) maxW / body.getWidth());
                    int tw = Math.max(1, (int) Math.round(body.getWidth() * scale));
                    int th = Math.max(1, (int) Math.round(body.getHeight() * scale));
                    int sx = cx + (cw - tw) / 2;
                    int sy = cy + 28 + (maxH - th) / 2;
                    g.drawImage(body, sx, sy, tw, th, null);
                }
            }

            // Right Ratio Highlights (4 cards across top)
            if (layoutSupport.getBool(layout, "Elements.Ratios.Visible", true)) {
                int rx = layoutSupport.getInt(layout, "Elements.Ratios.X", 300);
                int ry = layoutSupport.getInt(layout, "Elements.Ratios.Y", 120);
                int rw = layoutSupport.getInt(layout, "Elements.Ratios.Width", canvasW - rx - 24);
                int rh = layoutSupport.getInt(layout, "Elements.Ratios.Height", 74);
                int gap = Math.max(4, layoutSupport.getInt(layout, "Elements.Ratios.Gap", 10));
                int ratioW = Math.max(40, (rw - gap * 3) / 4);
                Color cFkdr = layoutSupport.getColor(layout, "Elements.Ratios.FKDR-Color", new Color(0xF59E0B));
                Color cWlr = layoutSupport.getColor(layout, "Elements.Ratios.WLR-Color", new Color(0x22C55E));
                Color cKdr = layoutSupport.getColor(layout, "Elements.Ratios.KDR-Color", new Color(0x38BDF8));
                Color cWin = layoutSupport.getColor(layout, "Elements.Ratios.WinRate-Color", new Color(0xA855F7));
                drawRatioTile(g, rx, ry, ratioW, rh, "FKDR", fkdr, cFkdr);
                drawRatioTile(g, rx + (ratioW + gap), ry, ratioW, rh, "WLR", wlr, cWlr);
                drawRatioTile(g, rx + (ratioW + gap) * 2, ry, ratioW, rh, "KDR", kdr, cKdr);
                drawRatioTile(g, rx + (ratioW + gap) * 3, ry, ratioW, rh, "WIN RATE", winRate, cWin);
            }

            // Right Stat Grid
            if (layoutSupport.getBool(layout, "Elements.Stats.Visible", true)) {
                int gx = layoutSupport.getInt(layout, "Elements.Stats.X", 300);
                int gy = layoutSupport.getInt(layout, "Elements.Stats.Y", 208);
                int gw = layoutSupport.getInt(layout, "Elements.Stats.Width", canvasW - gx - 24);
                int gh = layoutSupport.getInt(layout, "Elements.Stats.Height", canvasH - gy - 24);
                drawGlassPanel(g, gx, gy, gw, gh, panelRadius, panelFill, panelBorder);

                int cols = Math.max(1, Math.min(3, layoutSupport.getInt(layout, "Elements.Stats.Columns", 2)));
                int maxStats = Math.max(1, Math.min(18, layoutSupport.getInt(layout, "Elements.Stats.Max-Stats", 8)));
                int gapX = Math.max(4, layoutSupport.getInt(layout, "Elements.Stats.Gap-X", 14));
                int gapY = Math.max(4, layoutSupport.getInt(layout, "Elements.Stats.Gap-Y", 10));
                int tileRadius = Math.max(0, layoutSupport.getInt(layout, "Elements.Stats.Tile-Radius", 12));
                Color tileFill = layoutSupport.getColorWithAlpha(layout, "Elements.Stats.Tile-Fill-Color", "Elements.Stats.Tile-Fill-Opacity", new Color(0x1E293B), 175);
                Color labelColor = layoutSupport.getColor(layout, "Elements.Stats.Label-Color", new Color(148, 163, 184));
                Color valueColor = layoutSupport.getColor(layout, "Elements.Stats.Value-Color", Color.WHITE);

                int count = Math.min(stats.size(), maxStats);
                int rowCount = Math.max(1, (count + cols - 1) / cols);
                int tileW = Math.max(60, (gw - 40 - gapX * (cols - 1)) / cols);
                int tileH = Math.min(62, Math.max(42, (gh - 36 - gapY * (rowCount - 1)) / rowCount));

                int idx = 0;
                for (Map.Entry<String, String> entry : stats.entrySet()) {
                    if (idx >= maxStats) break;
                    int col = idx % cols;
                    int row = idx / cols;
                    int tx = gx + 20 + col * (tileW + gapX);
                    int ty = gy + 18 + row * (tileH + gapY);

                    drawGlassPanel(g, tx, ty, tileW, tileH, tileRadius, tileFill, new Color(255, 255, 255, 22));
                    g.setColor(accent);
                    g.fillRoundRect(tx + 8, ty + 10, 4, tileH - 20, 4, 4);

                    g.setFont(layoutSupport.resolveFont(layout, "", Font.BOLD, 11));
                    g.setColor(labelColor);
                    g.drawString(clipText(g, entry.getKey().toUpperCase(Locale.ROOT), tileW - 30), tx + 22, ty + 20);

                    g.setFont(layoutSupport.resolveFont(layout, "", Font.BOLD, 18));
                    g.setColor(valueColor);
                    g.drawString(clipText(g, entry.getValue(), tileW - 30), tx + 22, ty + tileH - 12);
                    idx++;
                }
            }

            layoutSupport.drawCustomElements(g, layout, player, Map.of(
                    "PLAYER", playerName,
                    "FKDR", fkdr != null ? fkdr : "0.00",
                    "WLR", wlr != null ? wlr : "0.00",
                    "KDR", kdr != null ? kdr : "0.00",
                    "WINRATE", winRate != null ? winRate : "0%"
            ), "");
            layoutSupport.drawDebugGrid(g, canvasW, canvasH, layout);
        } finally {
            g.dispose();
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(canvas, "png", out);
        return out.toByteArray();
    }

    private void drawRatioTile(Graphics2D g, int x, int y, int w, int h, String label, String value, Color color) {
        drawGlassPanel(g, x, y, w, h, 14, new Color(15, 23, 42, 195),
                new Color(color.getRed(), color.getGreen(), color.getBlue(), 140));
        g.setColor(color);
        g.fillRoundRect(x + 14, y + 6, w - 28, 3, 3, 3);

        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        g.setColor(new Color(148, 163, 184));
        int lw = g.getFontMetrics().stringWidth(label);
        g.drawString(label, x + (w - lw) / 2, y + 28);

        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
        g.setColor(color);
        String v = value != null && !value.isBlank() ? value : "0.00";
        int vw = g.getFontMetrics().stringWidth(v);
        g.drawString(v, x + (w - vw) / 2, y + 58);
    }

    private BufferedImage loadBackground(String source) {
        if (source == null || source.isBlank()) return null;
        String trimmed = source.trim();
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("http")) {
            return fetchUrl(trimmed);
        }
        Path bgRoot = backgroundsDir.toPath().toAbsolutePath().normalize();
        Path dataRoot = pluginDataFolder.toPath().toAbsolutePath().normalize();
        String norm = trimmed.replace('\\', '/');
        File file = null;
        Path inBg = bgRoot.resolve(norm).normalize();
        if (inBg.startsWith(bgRoot) && inBg.toFile().isFile()) file = inBg.toFile();
        else {
            Path inData = dataRoot.resolve(norm).normalize();
            if (inData.startsWith(dataRoot) && inData.toFile().isFile()) file = inData.toFile();
        }
        if (file == null) return null;
        try {
            return ImageIO.read(file);
        } catch (IOException e) {
            return null;
        }
    }

    private BufferedImage fetchUrl(String url) {
        long now = System.currentTimeMillis();
        CachedImg cached = imgCache.get(url);
        if (cached != null && !cached.isExpired(now)) return cached.image();
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestProperty("User-Agent", "DiscordUtils/26.2");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            try {
                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
                try (InputStream in = conn.getInputStream()) {
                    BufferedImage img = ImageIO.read(in);
                    if (img != null) {
                        if (imgCache.size() > 64) imgCache.clear();
                        imgCache.put(url, new CachedImg(img, now));
                    }
                    return img;
                }
            } finally {
                conn.disconnect();
            }
        } catch (Exception e) {
            logger.fine("BedWars card image fetch failed: " + e.getMessage());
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

    private String clipText(Graphics2D g, String text, int maxWidth) {
        FontMetrics fm = g.getFontMetrics();
        if (fm.stringWidth(text) <= maxWidth) return text;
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
