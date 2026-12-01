package me.rrs.discordutils.modules.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight in-memory ring buffer storing up to 96 samples (24 hours at 15-minute intervals)
 * of online player count, TPS, and MSPT with zero database overhead.
 */
public final class StatusMetricsHistory {

    private static final int MAX_SAMPLES = 96;

    public record Sample(Instant timestamp, int players, double tps, double mspt) {
    }

    private final List<Sample> samples = new ArrayList<>(MAX_SAMPLES);

    public synchronized void record(int players, double tps, double mspt) {
        if (samples.size() >= MAX_SAMPLES) {
            samples.removeFirst();
        }
        samples.add(new Sample(Instant.now(), Math.max(0, players), Math.min(20.0, Math.max(0.0, tps)), Math.max(0.0, mspt)));
    }

    public synchronized List<Sample> snapshot() {
        return List.copyOf(samples);
    }
}
