package com.ctt.healthdisplay.stats;

import java.util.List;
import java.util.UUID;

public record DamageSnapshot(
        boolean live, boolean frozen, long startTick, long startMs, long durationMs,
        List<Row> players,
        long unattributedNone, long unattributedFiltered, long unattributedHeal, long unattributedCarry,
        int unattributedNoneEvents, int unattributedFilteredEvents, int unattributedHealEvents, int unattributedCarryEvents,
        long totalConfirmed, int totalEvents, int totalMaxHit, long[] globalLayerCounts
) {
    public long grandTotal() { return totalConfirmed; }

    public long unattributedAll() {
        return unattributedNone + unattributedFiltered + unattributedHeal + unattributedCarry;
    }

    public long filteredTotal() { return unattributedFiltered + unattributedHeal; }

    public int unattributedAllEvents() {
        return unattributedNoneEvents + unattributedFilteredEvents + unattributedHealEvents + unattributedCarryEvents;
    }

    public record Row(UUID uuid, String name, long confirmed, int events, int maxHit, int[] layerCounts) {
        public double percent(long grandTotal) {
            return grandTotal > 0 ? 100.0 * confirmed / grandTotal : 0.0;
        }
    }
}
