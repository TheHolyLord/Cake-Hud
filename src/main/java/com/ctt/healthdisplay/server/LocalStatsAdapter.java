package com.ctt.healthdisplay.server;

import com.ctt.healthdisplay.server.filter.PerPlayerWeaponP95Registry;
import com.ctt.healthdisplay.server.filter.WeaponIdResolver;
import com.ctt.healthdisplay.stats.DamageSnapshot;
import com.ctt.healthdisplay.stats.KillSnapshot;
import com.ctt.healthdisplay.stats.LocalStats;
import com.ctt.healthdisplay.stats.StageKey;
import com.ctt.healthdisplay.stats.TakenSnapshot;
import net.minecraft.server.MinecraftServer;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

record LocalStatsAdapter(MinecraftServer server) implements LocalStats {
    @Override
    public long sessionDurationMs() {
        return PlayerKillStats.sessionDurationMs();
    }

    @Override
    public boolean isLive() {
        return PlayerDamageStats.snapshot().live();
    }

    @Override
    public boolean isFrozen() {
        return PlayerDamageStats.isFrozen();
    }

    @Override
    public StageKey representativeStageKey() {
        return StageBoundaryDispatcher.representativeStageKey();
    }

    @Override
    public StageKey lastSeenStageKey(UUID uuid) {
        return StageBoundaryDispatcher.lastSeenStageKey(uuid);
    }

    @Override
    public long stageEnterMs(StageKey key) {
        return StageBoundaryDispatcher.stageEnterMs(key);
    }

    @Override
    public long stageDurationMs(StageKey key) {
        return StageBoundaryDispatcher.stageDurationMs(key);
    }

    @Override
    public boolean isStageInProgress(StageKey key) {
        return StageBoundaryDispatcher.isStageInProgress(key);
    }

    @Override
    public Set<StageKey> recordedStageKeys() {
        Set<StageKey> all = new HashSet<>();
        all.addAll(PlayerDamageStats.recordedStageKeys());
        all.addAll(PlayerKillStats.recordedStageKeys());
        all.addAll(PlayerTakenStats.recordedStageKeys());
        return all;
    }

    @Override
    public long getDealt(UUID uuid) {
        return PlayerDamageStats.getDealt(uuid);
    }

    @Override
    public long getDealtAt(UUID uuid, StageKey key) {
        return PlayerDamageStats.getDealtAt(uuid, key);
    }

    @Override
    public long recent5sSum(UUID uuid) {
        return PlayerDpsTracker.recent5sSum(uuid);
    }

    @Override
    public String currentWeaponId(UUID uuid) {
        return WeaponIdResolver.resolveCurrent(uuid);
    }

    @Override
    public long currentWeaponDpsActive(UUID uuid) {
        String w = WeaponIdResolver.resolveCurrent(uuid);
        return PlayerDpsTracker.dpsActiveByWeapon(uuid, w);
    }

    @Override
    public int currentWeaponP95(UUID uuid) {
        String w = WeaponIdResolver.resolveCurrent(uuid);
        return PerPlayerWeaponP95Registry.p95(uuid, w);
    }

    @Override
    public int currentWeaponP95Samples(UUID uuid) {
        String w = WeaponIdResolver.resolveCurrent(uuid);
        return PerPlayerWeaponP95Registry
                .sampleCount(uuid, w);
    }

    @Override
    public DamageSnapshot damageSnapshot() {
        return PlayerDamageStats.snapshot();
    }

    @Override
    public DamageSnapshot damageSnapshotOf(StageKey key) {
        return PlayerDamageStats.snapshotOf(key);
    }

    @Override
    public int getKills(UUID uuid) {
        return PlayerKillStats.getKills(uuid);
    }

    @Override
    public int getKillsAt(UUID uuid, StageKey key) {
        return PlayerKillStats.getKillsAt(uuid, key);
    }

    @Override
    public int getBossKills(UUID uuid) {
        return PlayerKillStats.getBossKills(uuid);
    }

    @Override
    public int getBossKillsAt(UUID uuid, StageKey key) {
        return PlayerKillStats.getBossKillsAt(uuid, key);
    }

    @Override
    public int getAssists(UUID uuid) {
        return PlayerKillStats.getAssists(uuid);
    }

    @Override
    public int getAssistsAt(UUID uuid, StageKey key) {
        return PlayerKillStats.getAssistsAt(uuid, key);
    }

    @Override
    public KillSnapshot killSnapshot() {
        return PlayerKillStats.snapshot();
    }

    @Override
    public KillSnapshot killSnapshotOf(StageKey key) {
        return PlayerKillStats.snapshotOf(key);
    }

    @Override
    public long getTaken(UUID uuid) {
        return PlayerTakenStats.getTaken(uuid);
    }

    @Override
    public long getTakenAt(UUID uuid, StageKey key) {
        return PlayerTakenStats.getTakenAt(uuid, key);
    }

    @Override
    public int getMaxHit(UUID uuid) {
        return PlayerTakenStats.getMaxHit(uuid);
    }

    @Override
    public TakenSnapshot takenSnapshot() {
        return PlayerTakenStats.snapshot();
    }

    @Override
    public TakenSnapshot takenSnapshotOf(StageKey key) {
        return PlayerTakenStats.snapshotOf(key);
    }

    @Override
    public void clearDamage() {
        server.execute(() -> {
            PlayerDamageStats.clear();
            if (DamageProbe.isSessionActive()) {
                DamageProbe.stopSession();
                DamageProbe.startSession();
            }
        });
    }

    @Override public boolean isProbeActive() { return DamageProbe.isSessionActive(); }
    @Override public long probeTotal() { return DamageProbe.getLiveTotal(); }
    @Override public int probeEvents() { return DamageProbe.getLiveEvents(); }
    @Override public long probeStartMs() { return DamageProbe.getSessionStartMs(); }
}
