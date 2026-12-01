package com.ctt.healthdisplay.stats;

import java.util.List;
import java.util.UUID;

public record KillSnapshot(
        boolean live, boolean frozen, long startTick, long startMs, long durationMs,
        List<Row> players, int totalKills, int totalBossKills, int totalAssists, int unattributedKills
) {
    public record Row(UUID uuid, String name, int kills, int bossKills, int assists,
                      long lastKillTick, int[] layerCounts) {}
}
