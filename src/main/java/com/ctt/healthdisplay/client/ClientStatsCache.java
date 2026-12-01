package com.ctt.healthdisplay.client;

import com.ctt.healthdisplay.stats.TakenSnapshot;
import com.ctt.healthdisplay.stats.KillSnapshot;
import com.ctt.healthdisplay.stats.DamageSnapshot;
import com.ctt.healthdisplay.network.StatsSnapshotPayload;
import com.ctt.healthdisplay.stats.StageKey;
import com.ctt.healthdisplay.stats.LocalStats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 快照的客户端读取入口。单人模式通过公共接口访问本地统计。 */
public final class ClientStatsCache {

    private static final Logger LOGGER = LoggerFactory.getLogger("ctt-stats-cache");

    /** 最近一次收到的 payload；null = 还没收到任何 sync 包（开局或断线后）。 */
    private static volatile StatsSnapshotPayload latest;

    private ClientStatsCache() {}

    // =========================================================================
    //  接收端 / 生命周期
    // =========================================================================

    /** 由 {@code ClientPlayNetworking.registerGlobalReceiver} 在收到包时调用。 */
    public static void update(StatsSnapshotPayload payload) {
        latest = payload;
    }

    /** 切服 / 断线时调；防止悬挂上一局数据。 */
    public static void reset() { latest = null; }

    /**
     * 是否运行在集成服务器（host 端 / 单机本地）。
     * 专用服务器 client 与 LAN 远程 client 永远返回 false。
     */
    public static boolean isIntegrated() {
        return LocalStats.current() != null;
    }

    /** 当前缓存（可能为 null）。供"是否已有数据"判断。 */
    public static StatsSnapshotPayload latest() { return latest; }

    // =========================================================================
    //  全局 session 状态
    // =========================================================================

    /**
     * v6.6.0 · M4 · 净活跃时长。
     *
     * <p>dedicated 模式直接读 payload 里 server 算好的 {@code activeDurationMs}：
     * 1 Hz 推送间隔下 HUD 数字每秒跳一次，体感够用；不试图做"client 端动态追加"
     * （会受 client/server 时钟漂移污染）。
     */
    public static long sessionDurationMs() {
        var local = LocalStats.current();
        if (local != null) return local.sessionDurationMs();
        StatsSnapshotPayload p = latest;
        return p == null ? 0L : p.activeDurationMs();
    }

    /** 同 {@link #sessionDurationMs()}（旧调用风格保留）。 */
    public static long activeDurationMs() { return sessionDurationMs(); }

    public static boolean isLive() {
        var local = LocalStats.current();
        if (local != null) return local.isLive();
        StatsSnapshotPayload p = latest;
        return p != null && p.live();
    }

    public static boolean isFrozen() {
        var local = LocalStats.current();
        if (local != null) return local.isFrozen();
        StatsSnapshotPayload p = latest;
        return p != null && p.frozen();
    }

    // =========================================================================
    //  StageBoundaryDispatcher 镜像
    // =========================================================================

    public static StageKey representativeStageKey() {
        var local = LocalStats.current();
        if (local != null) return local.representativeStageKey();
        StatsSnapshotPayload p = latest;
        if (p != null) return stageAt(p, p.representativeStageIdx());
        // v7.0.10 · 服务端没装 mod 时回退到客户端 ClientStageProbe 探测出来的 stageKey。
        // 让 ClientDamageProbe 等 CDP 流水线在纯客户端环境也能正确分关切片。
        return com.ctt.healthdisplay.hud.ClientStageLocation.clientFallbackStageKey();
    }

    public static StageKey lastSeenStageKey(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.lastSeenStageKey(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return null;
        var e = findPlayer(p, uuid);
        if (e == null) return null;
        return stageAt(p, e.lastSeenStageIdx());
    }

    public static long stageEnterMs(StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.stageEnterMs(key);
        StatsSnapshotPayload p = latest;
        if (p == null) return 0L;
        int idx = stageIndexFor(p, key);
        return idx < 0 ? 0L : p.stages().get(idx).enterMs();
    }

    public static long stageDurationMs(StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.stageDurationMs(key);
        StatsSnapshotPayload p = latest;
        if (p == null) return 0L;
        int idx = stageIndexFor(p, key);
        if (idx < 0) return 0L;
        var s = p.stages().get(idx);
        long endpoint = s.exitMs() > s.enterMs()
                ? (s.inProgress() ? System.currentTimeMillis() : s.exitMs())
                : System.currentTimeMillis();
        return Math.max(0L, endpoint - s.enterMs());
    }

    public static boolean isStageInProgress(StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.isStageInProgress(key);
        StatsSnapshotPayload p = latest;
        if (p == null) return false;
        int idx = stageIndexFor(p, key);
        return idx >= 0 && p.stages().get(idx).inProgress();
    }

    /** 三家 stats 已记录的 stageKey 并集（K 表分关页用）。 */
    public static Set<StageKey> recordedStageKeys() {
        var local = LocalStats.current();
        if (local != null) return local.recordedStageKeys();
        StatsSnapshotPayload p = latest;
        if (p == null) return Collections.emptySet();
        Set<StageKey> out = new HashSet<>(p.stages().size());
        for (var s : p.stages()) out.add(s.toKey());
        return out;
    }

    // =========================================================================
    //  PlayerDamageStats 镜像
    // =========================================================================

    public static long getDealt(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.getDealt(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0L;
        var e = findPlayer(p, uuid);
        return e == null ? 0L : e.dealt();
    }

    public static long getDealtAt(UUID uuid, StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.getDealtAt(uuid, key);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null || key == null) return 0L;
        var e = findPlayer(p, uuid);
        if (e == null) return 0L;
        int idx = stageIndexFor(p, key);
        var r = findRow(e, idx);
        return r == null ? 0L : r.dealt();
    }

    /**
     * v6.6.7 · 该玩家最近 5 秒造成的伤害总量。HUD 关行 DPS = sum / 5。
     * <p>不按 stageKey 切片：滑窗本身只表达"近期手感"，跨关瞬间会同时反映前后两关
     * 末尾 + 开头，5 秒后自然衰减为只剩当前关。
     */
    public static long recent5sSum(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.recent5sSum(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0L;
        var e = findPlayer(p, uuid);
        return e == null ? 0L : e.recent5sSum();
    }

    /** 该玩家"最近 5 秒滑窗 DPS" = recent5sSum / 5。整数四舍五入。 */
    public static int recent5sDps(UUID uuid) {
        return Math.round(recent5sSum(uuid) / (float) LocalStats.DPS_WINDOW_SECONDS);
    }

    /**
     * v8.x · 当前主手武器 ID（"empty" 表空手 / 解析失败）。L 面板顶部摘要数据源。
     */
    public static String currentWeaponId(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.currentWeaponId(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return "";
        var e = findPlayer(p, uuid);
        return e == null ? "" : (e.currentWeaponId() == null ? "" : e.currentWeaponId());
    }

    /**
     * v8.x · 当前主手武器 DPS_active（per-(player, weapon) 桶）。
     * 停打 ≥ 5 秒返回 0。
     */
    public static long currentWeaponDpsActive(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.currentWeaponDpsActive(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0L;
        var e = findPlayer(p, uuid);
        return e == null ? 0L : e.weaponDpsActive();
    }

    /**
     * v8.x · 当前主手武器 P95 值（-1 = 样本不足，AND 关系下 P95 维度跳过判定）。
     */
    public static int currentWeaponP95(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.currentWeaponP95(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return -1;
        var e = findPlayer(p, uuid);
        return e == null ? -1 : e.weaponP95();
    }

    /** v8.x · 当前主手武器 P95 窗口当前样本数（用于 L 面板显示 {@code (87/100)} 进度）。 */
    public static int currentWeaponP95Samples(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.currentWeaponP95Samples(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0;
        var e = findPlayer(p, uuid);
        return e == null ? 0 : e.weaponP95Samples();
    }

    public static DamageSnapshot damageSnapshot() {
        var local = LocalStats.current();
        if (local != null) return local.damageSnapshot();
        return buildDamageSnapshot(latest, /*scope*/ null);
    }

    public static DamageSnapshot damageSnapshotOf(StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.damageSnapshotOf(key);
        return buildDamageSnapshot(latest, key);
    }

    private static DamageSnapshot buildDamageSnapshot(StatsSnapshotPayload p, StageKey scopeKey) {
        int layerLen = LocalStats.DAMAGE_LAYER_TAGS.size();
        if (p == null) {
            return new DamageSnapshot(
                    false, false, 0, 0, 0,
                    Collections.emptyList(),
                    0, 0, 0, 0,
                    0, 0, 0, 0,
                    0, 0, 0,
                    new long[layerLen]
            );
        }

        boolean stageScope = scopeKey != null;
        int scopeIdx = stageScope ? stageIndexFor(p, scopeKey) : -1;
        if (stageScope && scopeIdx < 0) {
            // 该 stageKey 未在 payload 中：返回空切片快照（与 server 端行为一致）
            return emptyDamageSnapshotFromPayload(p, layerLen);
        }

        List<DamageSnapshot.Row> rows = new ArrayList<>();
        long totalConfirmed = 0L;
        int totalEvents = 0;
        int totalMaxHit = 0;
        for (var pe : p.players()) {
            long dealt;
            int events;
            int maxHit;
            if (stageScope) {
                var r = findRow(pe, scopeIdx);
                if (r == null) continue;
                dealt = r.dealt();
                events = r.dealtEvents();
                maxHit = r.dealtMaxHit();
            } else {
                dealt = pe.dealt();
                events = pe.dealtEvents();
                maxHit = pe.dealtMaxHit();
            }
            // 跳过完全无数据的玩家行，与 server 端 snapshot()/snapshotOf() 收敛
            if (dealt == 0 && events == 0 && maxHit == 0) continue;
            rows.add(new DamageSnapshot.Row(
                    pe.uuid(), pe.name() == null ? "?" : pe.name(),
                    dealt, events, maxHit,
                    new int[layerLen]
            ));
            totalConfirmed += dealt;
            totalEvents += events;
            if (maxHit > totalMaxHit) totalMaxHit = maxHit;
        }
        rows.sort(Comparator.comparingLong(DamageSnapshot.Row::confirmed).reversed());

        long durationMs = computeGrossDuration(p);
        return new DamageSnapshot(
                p.live(), p.frozen(),
                p.startTick(), p.startMs(), durationMs,
                Collections.unmodifiableList(rows),
                0, 0, 0, 0,    // unattributed* (dedicated 模式不传，恒 0)
                0, 0, 0, 0,    // unattributed*Events
                totalConfirmed, totalEvents, totalMaxHit,
                new long[layerLen]
        );
    }

    private static DamageSnapshot emptyDamageSnapshotFromPayload(StatsSnapshotPayload p, int layerLen) {
        return new DamageSnapshot(
                p.live(), p.frozen(),
                p.startTick(), p.startMs(), computeGrossDuration(p),
                Collections.emptyList(),
                0, 0, 0, 0,
                0, 0, 0, 0,
                0, 0, 0,
                new long[layerLen]
        );
    }

    // =========================================================================
    //  PlayerKillStats 镜像
    // =========================================================================

    public static int getKills(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.getKills(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0;
        var e = findPlayer(p, uuid);
        return e == null ? 0 : e.kills();
    }

    public static int getKillsAt(UUID uuid, StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.getKillsAt(uuid, key);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null || key == null) return 0;
        var e = findPlayer(p, uuid);
        if (e == null) return 0;
        var r = findRow(e, stageIndexFor(p, key));
        return r == null ? 0 : r.kills();
    }

    public static int getBossKills(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.getBossKills(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0;
        var e = findPlayer(p, uuid);
        return e == null ? 0 : e.bossKills();
    }

    public static int getBossKillsAt(UUID uuid, StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.getBossKillsAt(uuid, key);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null || key == null) return 0;
        var e = findPlayer(p, uuid);
        if (e == null) return 0;
        var r = findRow(e, stageIndexFor(p, key));
        return r == null ? 0 : r.bossKills();
    }

    public static int getAssists(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.getAssists(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0;
        var e = findPlayer(p, uuid);
        return e == null ? 0 : e.assists();
    }

    public static int getAssistsAt(UUID uuid, StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.getAssistsAt(uuid, key);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null || key == null) return 0;
        var e = findPlayer(p, uuid);
        if (e == null) return 0;
        var r = findRow(e, stageIndexFor(p, key));
        return r == null ? 0 : r.assists();
    }

    public static KillSnapshot killSnapshot() {
        var local = LocalStats.current();
        if (local != null) return local.killSnapshot();
        return buildKillSnapshot(latest, /*scope*/ null);
    }

    public static KillSnapshot killSnapshotOf(StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.killSnapshotOf(key);
        return buildKillSnapshot(latest, key);
    }

    private static KillSnapshot buildKillSnapshot(StatsSnapshotPayload p, StageKey scopeKey) {
        int layerLen = LocalStats.DAMAGE_LAYER_TAGS.size();
        if (p == null) {
            return new KillSnapshot(
                    false, false, 0, 0, 0,
                    Collections.emptyList(),
                    0, 0, 0, 0
            );
        }
        boolean stageScope = scopeKey != null;
        int scopeIdx = stageScope ? stageIndexFor(p, scopeKey) : -1;
        if (stageScope && scopeIdx < 0) {
            return new KillSnapshot(
                    p.live(), p.frozen(),
                    p.startTick(), p.startMs(), computeGrossDuration(p),
                    Collections.emptyList(),
                    0, 0, 0, 0
            );
        }

        List<KillSnapshot.Row> rows = new ArrayList<>();
        int totalKills = 0, totalBoss = 0, totalAssists = 0;
        for (var pe : p.players()) {
            int kills, boss, assists;
            if (stageScope) {
                var r = findRow(pe, scopeIdx);
                if (r == null) continue;
                kills = r.kills(); boss = r.bossKills(); assists = r.assists();
            } else {
                kills = pe.kills(); boss = pe.bossKills(); assists = pe.assists();
            }
            if (kills == 0 && boss == 0 && assists == 0) continue;
            rows.add(new KillSnapshot.Row(
                    pe.uuid(), pe.name() == null ? "?" : pe.name(),
                    kills, boss, assists,
                    0L,                  // lastKillTick: 客户端不需精确 tick
                    new int[layerLen]
            ));
            totalKills += kills; totalBoss += boss; totalAssists += assists;
        }
        rows.sort(Comparator.comparingInt(KillSnapshot.Row::kills)
                .thenComparingInt(KillSnapshot.Row::assists).reversed());

        return new KillSnapshot(
                p.live(), p.frozen(),
                p.startTick(), p.startMs(), computeGrossDuration(p),
                Collections.unmodifiableList(rows),
                totalKills, totalBoss, totalAssists,
                stageScope ? 0 : p.unattributedKills()
        );
    }

    // =========================================================================
    //  PlayerTakenStats 镜像
    // =========================================================================

    public static long getTaken(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.getTaken(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0L;
        var e = findPlayer(p, uuid);
        return e == null ? 0L : e.taken();
    }

    public static long getTakenAt(UUID uuid, StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.getTakenAt(uuid, key);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null || key == null) return 0L;
        var e = findPlayer(p, uuid);
        if (e == null) return 0L;
        var r = findRow(e, stageIndexFor(p, key));
        return r == null ? 0L : r.taken();
    }

    public static int getMaxHit(UUID uuid) {
        var local = LocalStats.current();
        if (local != null) return local.getMaxHit(uuid);
        StatsSnapshotPayload p = latest;
        if (p == null || uuid == null) return 0;
        var e = findPlayer(p, uuid);
        return e == null ? 0 : e.takenMaxHit();
    }

    public static TakenSnapshot takenSnapshot() {
        var local = LocalStats.current();
        if (local != null) return local.takenSnapshot();
        return buildTakenSnapshot(latest, /*scope*/ null);
    }

    public static TakenSnapshot takenSnapshotOf(StageKey key) {
        var local = LocalStats.current();
        if (local != null) return local.takenSnapshotOf(key);
        return buildTakenSnapshot(latest, key);
    }

    private static TakenSnapshot buildTakenSnapshot(StatsSnapshotPayload p, StageKey scopeKey) {
        if (p == null) {
            return new TakenSnapshot(
                    false, false, 0, 0, 0,
                    Collections.emptyList(),
                    0, 0, 0
            );
        }
        boolean stageScope = scopeKey != null;
        int scopeIdx = stageScope ? stageIndexFor(p, scopeKey) : -1;
        if (stageScope && scopeIdx < 0) {
            return new TakenSnapshot(
                    p.live(), p.frozen(),
                    p.startTick(), p.startMs(), computeGrossDuration(p),
                    Collections.emptyList(),
                    0, 0, 0
            );
        }

        List<TakenSnapshot.Row> rows = new ArrayList<>();
        long totalTaken = 0L;
        int totalEvents = 0, totalMaxHit = 0;
        for (var pe : p.players()) {
            long taken;
            int events, maxHit;
            if (stageScope) {
                var r = findRow(pe, scopeIdx);
                if (r == null) continue;
                taken = r.taken(); events = r.takenEvents(); maxHit = r.takenMaxHit();
            } else {
                taken = pe.taken(); events = pe.takenEvents(); maxHit = pe.takenMaxHit();
            }
            if (taken == 0 && events == 0 && maxHit == 0) continue;
            rows.add(new TakenSnapshot.Row(
                    pe.uuid(), pe.name() == null ? "?" : pe.name(),
                    taken, events, maxHit,
                    0L                      // lastTakenTick：客户端不需要
            ));
            totalTaken += taken;
            totalEvents += events;
            if (maxHit > totalMaxHit) totalMaxHit = maxHit;
        }
        rows.sort(Comparator.comparingLong(TakenSnapshot.Row::taken).reversed());

        return new TakenSnapshot(
                p.live(), p.frozen(),
                p.startTick(), p.startMs(), computeGrossDuration(p),
                Collections.unmodifiableList(rows),
                totalTaken, totalEvents, totalMaxHit
        );
    }

    // =========================================================================
    //  内部 helpers
    // =========================================================================

    private static StatsSnapshotPayload.PlayerEntry findPlayer(StatsSnapshotPayload p, UUID uuid) {
        if (p == null || uuid == null) return null;
        for (var e : p.players()) {
            if (Objects.equals(e.uuid(), uuid)) return e;
        }
        return null;
    }

    private static StatsSnapshotPayload.StageRow findRow(StatsSnapshotPayload.PlayerEntry e, int stageIdx) {
        if (e == null || stageIdx < 0) return null;
        for (var r : e.stageRows()) {
            if (r.stageIdx() == stageIdx) return r;
        }
        return null;
    }

    private static StageKey stageAt(StatsSnapshotPayload p, int idx) {
        if (p == null || idx < 0 || idx >= p.stages().size()) return null;
        return p.stages().get(idx).toKey();
    }

    private static int stageIndexFor(StatsSnapshotPayload p, StageKey key) {
        if (p == null || key == null) return -1;
        List<StatsSnapshotPayload.StageEntry> stages = p.stages();
        for (int i = 0; i < stages.size(); i++) {
            if (sameStage(stages.get(i).toKey(), key)) return i;
        }
        return -1;
    }

    private static boolean sameStage(StageKey a, StageKey b) {
        if (a == null || b == null) return a == b;
        return Objects.equals(a.gameId(), b.gameId())
            && Objects.equals(a.tier(), b.tier())
            && Objects.equals(a.floor(), b.floor())
            && Objects.equals(a.stageType(), b.stageType())
            && Objects.equals(a.stageNum(), b.stageNum());
    }

    /** 与 server 端 {@code snapshot().durationMs} 一致：gross = now - startMs。 */
    private static long computeGrossDuration(StatsSnapshotPayload p) {
        long startedAt = p.startMs();
        return startedAt > 0 ? Math.max(0L, System.currentTimeMillis() - startedAt) : 0L;
    }
}
