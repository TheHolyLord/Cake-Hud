package com.ctt.healthdisplay.stats;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 客户端可查询的本地世界统计。实现只在单人服务器运行时提供。 */
public interface LocalStats {
    int DPS_WINDOW_SECONDS = 5;
    List<String> DAMAGE_LAYER_TAGS = List.of("L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8", "L9-NONE", "L9-FILT", "L9-HEAL");

    static LocalStats current() { return Holder.current; }
    static void setCurrent(LocalStats stats) { Holder.current = stats; }

    final class Holder {
        private static volatile LocalStats current;
        private Holder() {}
    }

    long sessionDurationMs();
    boolean isLive();
    boolean isFrozen();
    StageKey representativeStageKey();
    StageKey lastSeenStageKey(UUID uuid);
    long stageEnterMs(StageKey key);
    long stageDurationMs(StageKey key);
    boolean isStageInProgress(StageKey key);
    Set<StageKey> recordedStageKeys();
    long getDealt(UUID uuid);
    long getDealtAt(UUID uuid, StageKey key);
    long recent5sSum(UUID uuid);
    String currentWeaponId(UUID uuid);
    long currentWeaponDpsActive(UUID uuid);
    int currentWeaponP95(UUID uuid);
    int currentWeaponP95Samples(UUID uuid);
    DamageSnapshot damageSnapshot();
    DamageSnapshot damageSnapshotOf(StageKey key);
    int getKills(UUID uuid);
    int getKillsAt(UUID uuid, StageKey key);
    int getBossKills(UUID uuid);
    int getBossKillsAt(UUID uuid, StageKey key);
    int getAssists(UUID uuid);
    int getAssistsAt(UUID uuid, StageKey key);
    KillSnapshot killSnapshot();
    KillSnapshot killSnapshotOf(StageKey key);
    long getTaken(UUID uuid);
    long getTakenAt(UUID uuid, StageKey key);
    int getMaxHit(UUID uuid);
    TakenSnapshot takenSnapshot();
    TakenSnapshot takenSnapshotOf(StageKey key);
    void clearDamage();
    boolean isProbeActive();
    long probeTotal();
    int probeEvents();
    long probeStartMs();
}
