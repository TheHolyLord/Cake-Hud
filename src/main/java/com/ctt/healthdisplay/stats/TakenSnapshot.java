package com.ctt.healthdisplay.stats;

import java.util.List;
import java.util.UUID;

public record TakenSnapshot(
        boolean live, boolean frozen, long startTick, long startMs, long durationMs,
        List<Row> players, long totalTaken, int totalEvents, int totalMaxHit
) {
    public record Row(UUID uuid, String name, long taken, int events, int maxHit, long lastTakenTick) {
        public double avg() { return events > 0 ? (double) taken / events : 0.0; }
    }
}
