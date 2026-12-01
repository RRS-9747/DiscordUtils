package me.rrs.discordutils.modules.status;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Renders an 880x440 dark frosted-glass dual trend chart PNG showing
 * Players Online and Server TPS over the last 24 hours.
 */
public final class StatusGraphRenderer {

    private static final int WIDTH = 880;
    private static final int HEIGHT = 440;

    public byte[] renderGraph(String serverName, List<StatusMetricsHistory.Sample> samples) throws IOException {
        BufferedImage canvas = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();

        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            g.setPaint(new GradientPaint(0, 0, new Color(0x0B1120), WIDTH, HEIGHT, new Color(0x1E293B)));
            g.fillRect(0, 0, WIDTH, HEIGHT);

            // Title bar
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
            g.setColor(Color.WHITE);
            g.drawString(serverName.toUpperCase(Locale.ROOT) + " — 24H PERFORMANCE TREND", 28, 38);

            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.setColor(new Color(148, 163, 184));
            g.drawString(samples.size() + " sample(s) recorded", WIDTH - 170, 36);

            // Top Chart: Players Online
            int peakPlayers = 1;
            for (StatusMetricsHistory.Sample s : samples) {
                peakPlayers = Math.max(peakPlayers, s.players());
            }
            int currentPlayers = samples.isEmpty() ? 0 : samples.getLast().players();
            drawChartPanel(
                    g, 24, 56, WIDTH - 48, 174,
                    "PLAYERS ONLINE",
                    "Current: " + currentPlayers + "  •  Peak: " + (samples.isEmpty() ? 0 : peakPlayers),
                    new Color(0x38BDF8),
                    samples.stream().map(s -> (double) s.players()).toList(),
                    0.0,
                    Math.max(5.0, Math.ceil(peakPlayers * 1.2))
            );

            // Bottom Chart: TPS
            double avgTps = samples.isEmpty() ? 20.0
                    : samples.stream().mapToDouble(StatusMetricsHistory.Sample::tps).average().orElse(20.0);
            double currentTps = samples.isEmpty() ? 20.0 : samples.getLast().tps();
            drawChartPanel(
                    g, 24, 244, WIDTH - 48, 174,
                    "SERVER TPS",
                    String.format(Locale.ROOT, "Current: %.1f  •  Avg: %.1f", currentTps, avgTps),
                    new Color(0x22C55E),
                    samples.stream().map(StatusMetricsHistory.Sample::tps).toList(),
                    0.0,
                    20.5
            );
        } finally {
            g.dispose();
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(canvas, "png", out);
        return out.toByteArray();
    }

    private void drawChartPanel(Graphics2D g, int x, int y, int w, int h,
                                String title, String subtitle, Color lineColor,
                                List<Double> values, double minVal, double maxVal) {
        g.setColor(new Color(15, 23, 42, 195));
        g.fillRoundRect(x, y, w, h, 16, 16);
        g.setColor(new Color(255, 255, 255, 30));
        g.setStroke(new BasicStroke(1.2f));
        g.drawRoundRect(x, y, w, h, 16, 16);

        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        g.setColor(lineColor);
        g.drawString(title, x + 18, y + 24);

        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        g.setColor(new Color(203, 213, 225));
        int sw = g.getFontMetrics().stringWidth(subtitle);
        g.drawString(subtitle, x + w - sw - 18, y + 24);

        int plotX = x + 46;
        int plotY = y + 38;
        int plotW = w - 68;
        int plotH = h - 54;

        // Horizontal gridlines
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        for (int i = 0; i <= 4; i++) {
            int gy = plotY + (int) Math.round(plotH * (i / 4.0));
            g.setColor(new Color(255, 255, 255, 18));
            g.drawLine(plotX, gy, plotX + plotW, gy);
            double labelVal = maxVal - (maxVal - minVal) * (i / 4.0);
            g.setColor(new Color(148, 163, 184));
            g.drawString(String.format(Locale.ROOT, "%.0f", labelVal), x + 14, gy + 4);
        }

        if (values.isEmpty()) {
            return;
        }

        double range = Math.max(0.001, maxVal - minVal);
        Path2D.Double line = new Path2D.Double();
        Path2D.Double area = new Path2D.Double();

        int n = values.size();
        for (int i = 0; i < n; i++) {
            double px = n == 1 ? (plotX + plotW / 2.0) : (plotX + (plotW * i / (double) (n - 1)));
            double norm = Math.min(1.0, Math.max(0.0, (values.get(i) - minVal) / range));
            double py = plotY + plotH - (norm * plotH);

            if (i == 0) {
                line.moveTo(px, py);
                area.moveTo(px, plotY + plotH);
                area.lineTo(px, py);
            } else {
                line.lineTo(px, py);
                area.lineTo(px, py);
            }
            if (i == n - 1) {
                area.lineTo(px, plotY + plotH);
                area.closePath();
            }
        }

        if (n > 1) {
            g.setPaint(new GradientPaint(
                    0, plotY, new Color(lineColor.getRed(), lineColor.getGreen(), lineColor.getBlue(), 75),
                    0, plotY + plotH, new Color(lineColor.getRed(), lineColor.getGreen(), lineColor.getBlue(), 5)
            ));
            g.fill(area);
        }

        g.setColor(lineColor);
        g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(line);

        // Draw dot on latest point
        double lastX = n == 1 ? (plotX + plotW / 2.0) : (plotX + plotW);
        double lastNorm = Math.min(1.0, Math.max(0.0, (values.getLast() - minVal) / range));
        double lastY = plotY + plotH - (lastNorm * plotH);
        g.setColor(Color.WHITE);
        g.fillOval((int) Math.round(lastX) - 4, (int) Math.round(lastY) - 4, 8, 8);
    }
}
