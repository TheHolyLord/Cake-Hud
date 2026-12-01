package com.ctt.healthdisplay.server;

import com.ctt.healthdisplay.stats.StageKey;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import com.ctt.healthdisplay.storage.LatestSaveWriter;

/**
 * v6.6.1 · M2 · 三家 stats 的 NBT 持久化层。
 *
 * <h2>文件位置</h2>
 * <p>{@code <worldDir>/data/ctt_stats.dat}（gzip 压缩 NBT，由 {@link NbtIo#writeCompressed} 写）。
 *
 * <h2>NBT schema</h2>
 * <pre>
 * root:
 *   version: int = 1
 *   savedAtMs: long
 *   currentGameId: int       ← 0 = 还没开局
 *   session: CompoundTag
 *     damage: CompoundTag    ← {@link PlayerDamageStats#toNbt}
 *     kill:   CompoundTag    ← {@link PlayerKillStats#toNbt}
 *     taken:  CompoundTag    ← {@link PlayerTakenStats#toNbt}
 *     stage:  CompoundTag    ← {@link StageBoundaryDispatcher#timeTablesToNbt}
 *   history: list&lt;CompoundTag&gt;
 *     ─ 每条形如 {savedAtMs, gameId, session: &lt;同上&gt;}
 *     ─ 上限 {@link #HISTORY_CAP}，超出按"最旧先弃"
 * </pre>
 *
 * <h2>写盘时机</h2>
 * <ol>
 *   <li>SERVER_STARTED 之后立刻 {@link #load(MinecraftServer)}</li>
 *   <li>END_SERVER_TICK 节流（{@link #SAVE_INTERVAL_MS}）{@link #onTickEnd}</li>
 *   <li>过关和会话切换时合并相邻的保存请求，约一秒后取快照。</li>
 *   <li>会话切换时先归档旧数据，再重置统计。</li>
 *   <li>SERVER_STOPPING 收尾 {@link #saveNow}</li>
 * </ol>
 *
 * <h2>线程安全</h2>
 * <p>游戏线程负责统计和快照。后台线程只读已提交的快照，负责压缩和写盘。
 *
 * <h2>归档语义（用户 2026-04-26 拍板）</h2>
 * <ul>
 *   <li>归档触发条件 = "{@code #CTT GameID} 跳变"（最严，T1F1 重进等内部 clear 不归档）</li>
 *   <li>归档时把当前 session 整体（damage/kill/taken/stage）打包推进 {@code history[]}</li>
 *   <li>history[] 上限 20 条（超出弃最早），v1 不暴露 UI</li>
 *   <li>同关多次进出 stage bucket 累加（保持内存默认行为）</li>
 *   <li>9 层归属计数 layerCounts[] 一并持久化（L 键诊断面板重启不丢）</li>
 * </ul>
 */
public final class StatsPersistenceManager {

    private static final Logger LOGGER = LoggerFactory.getLogger("ctt-stats-persist");

    public static final int VERSION = 1;
    /** 周期写盘节流（用户拍板 60s）。 */
    public static final long SAVE_INTERVAL_MS = 60_000L;
    /** history[] 容量上限（用户拍板 20）。 */
    public static final int HISTORY_CAP = 20;
    /** 相对世界根的文件路径（与 plan §4.4 一致）。 */
    public static final String FILE_REL_PATH = "data/ctt_stats.dat";

    private static com.ctt.healthdisplay.storage.SafeFile saveFile;
    private static long lastSaveMs;
    private static long stageSaveDueMs;
    private static LatestSaveWriter writer;

    /**
     * history[] 内存副本。
     * <ul>
     *   <li>load() 时从 NBT 读出</li>
     *   <li>archiveAndReset() 时 push 一条（截断到 HISTORY_CAP）</li>
     *   <li>save() 时整体写回 NBT</li>
     * </ul>
     * 写访问只在 server tick 线程 / lifecycle 线程；用 LinkedList 方便头删。
     */
    private static final LinkedList<CompoundTag> historyCache = new LinkedList<>();

    private StatsPersistenceManager() {}

    // =========================================================================
    //  Lifecycle hooks
    // =========================================================================

    /**
     * 服务端启动后调用：读 NBT，把 sessionId / 三家 stats / 时间表全部还原到内存。
     * 文件不存在 / 损坏 → 留 stats 为空（CttStatsServer 已经在 SERVER_STARTED 里 start() 过 +
     * setFrozen(true)，玩家进战斗关 dispatcher 会自动解冻）。
     */
    public static void load(MinecraftServer s) {
        historyCache.clear();
        StageBoundaryDispatcher.resetForWorld();
        lastSaveMs = System.currentTimeMillis();
        stageSaveDueMs = 0;
        Path f = filePath(s);
        saveFile = f == null ? null : new com.ctt.healthdisplay.storage.SafeFile(f);
        if (saveFile == null) return;
        try {
            saveFile.load(path -> {
                CompoundTag root = NbtIo.readCompressed(path, NbtAccounter.create(64L * 1024 * 1024));
                if (root == null || root.getCompound("session").isEmpty()) {
                    throw new IOException("缺少有效的统计会话数据");
                }
                restore(root);
                return root;
            });
        } catch (IOException ex) {
            LOGGER.warn(ex.getMessage(), ex);
            historyCache.clear();
            StageBoundaryDispatcher.restoreGameId(0);
            restoreSession(new CompoundTag());
        }
    }

    private static void restore(CompoundTag root) {
            int v = root.contains("version") ? root.getIntOr("version", 0) : 0;
            if (v != VERSION) {
                LOGGER.warn("[CTT Persist] ctt_stats.dat version {} ≠ expected {}; reading best-effort.", v, VERSION);
            }
            int gid = root.contains("currentGameId") ? root.getIntOr("currentGameId", 0) : 0;
            StageBoundaryDispatcher.restoreGameId(gid);

            restoreSession(root.getCompoundOrEmpty("session"));
            ListTag hist = root.getListOrEmpty("history");
            for (int i = Math.max(0, hist.size() - HISTORY_CAP); i < hist.size(); i++) {
                historyCache.add(hist.getCompoundOrEmpty(i).copy());
            }
            LOGGER.info("[CTT Persist] loaded ctt_stats.dat: version={}, gameId={}, history={}",
                    v, gid, historyCache.size());
    }

    private static void restoreSession(CompoundTag session) {
        PlayerDamageStats.fromNbt(session.getCompoundOrEmpty("damage"));
        PlayerKillStats.fromNbt(session.getCompoundOrEmpty("kill"));
        PlayerTakenStats.fromNbt(session.getCompoundOrEmpty("taken"));
        StageBoundaryDispatcher.timeTablesFromNbt(session.getCompoundOrEmpty("stage"));
    }

    /**
     * 定期保存。关卡切换时等过场开始后再取快照，并合并临近的保存请求。
     */
    public static void onTickEnd(MinecraftServer s) {
        if (saveFile == null) return;
        long now = System.currentTimeMillis();
        if (stageSaveDueMs != 0 ? now >= stageSaveDueMs : now - lastSaveMs >= SAVE_INTERVAL_MS) {
            saveNow();
        }
    }

    public static void onStageExit(StageKey key) {
        requestSave();
    }

    private static void requestSave() {
        if (stageSaveDueMs == 0) stageSaveDueMs = System.currentTimeMillis() + 1_000;
    }

    /**
     * GameID 跳变 → 把当前 session 数据归档进 history[]，然后 reset 三家 stats，
     * 立即写盘。由 {@link StageBoundaryDispatcher#onSessionChange} 注册的 listener 调用。
     */
    public static void onSessionChange() {
        archiveAndReset();
        requestSave();
    }

    /**
     * SERVER_STOPPING 收尾写盘。
     *
     * <p>v8.0.0 · 必须等异步队列清空，否则刚提交的最后一次写还在 executor 队列里，
     * shutdown 时会被丢弃 → 最后一段数据丢失。最长等 5s（写盘几 KB 通常 &lt;100ms，
     * 5s 已经足够覆盖最差的杀软介入场景）。
     */
    public static void onServerStopping(MinecraftServer s) {
        try {
            saveNow();
        } finally {
            if (writer != null && !writer.close()) LOGGER.warn("统计保存未能在服务器关闭前完成");
            writer = null;
            saveFile = null;
            historyCache.clear();
        }
    }

    // =========================================================================
    //  Save / archive
    // =========================================================================

    /**
     * 立即写盘。
     *
     * <p><b>v8.0.0 异步化</b>：主线程只做 {@link #buildRoot}（必须，因为三家 stats 由
     * 主线程独占读，跨线程访问会脏读），gzip + 磁盘 I/O 全丢给单线程 executor。
     * 主线程不再为 SSD/HDD 抖动 / 杀软扫描卡 tick。
     *
     * <p>顺序保证：单线程 executor 串行执行写任务，提交顺序 = 落盘顺序，
     * 不会发生两次写并发 corrupt 文件。失败仅日志，不阻断游戏。
     */
    public static synchronized void saveNow() {
        var file = saveFile;
        if (file == null) return;

        // ─── 主线程：构造 NBT 快照（必须同步，stats 只能在主线程读）
        lastSaveMs = System.currentTimeMillis();
        stageSaveDueMs = 0;
        final CompoundTag root;
        try {
            root = buildRoot();
        } catch (Throwable t) {
            LOGGER.warn("[CTT Persist] buildRoot threw: {}", t.toString());
            return;
        }

        if (writer == null) writer = new LatestSaveWriter("ctt-stats-persist-io");
        writer.submit(() -> file.save(path -> NbtIo.writeCompressed(root, path)));
    }

    /**
     * 归档：当前 session 整体（damage/kill/taken/stage）打包成 {@code history[]} 一条，
     * 截断到 {@link #HISTORY_CAP}；然后 reset 三家 stats（保持 live=true / frozen=由 dispatcher 重新评估）。
     */
    private static synchronized void archiveAndReset() {
        CompoundTag entry = new CompoundTag();
        entry.putLong("savedAtMs", System.currentTimeMillis());
        // 归档时使用"上一段"的 gameId（即 dispatcher.lastSeenGameId 跳变前的旧值）。
        // 但 dispatcher 已经把 currentGameId 推进新值了，旧 gameId 我们从 session 数据里取
        // —— 任意一个 stageKey 的 gameId 都行，没数据时存 0。
        int oldGid = guessOldGameId();
        entry.putInt("gameId", oldGid);

        CompoundTag session = new CompoundTag();
        session.put("damage", PlayerDamageStats.toNbt());
        session.put("kill",   PlayerKillStats.toNbt());
        session.put("taken",  PlayerTakenStats.toNbt());
        session.put("stage",  StageBoundaryDispatcher.timeTablesToNbt());
        entry.put("session", session);

        historyCache.addLast(entry);
        while (historyCache.size() > HISTORY_CAP) historyCache.removeFirst();

        // 三家 stats reset：clear() 会把 live=true / frozen=false / 时长归零，
        // 与 SERVER_STARTED 后玩家首次进战斗关之前的状态等价；frozen 会由
        // StageBoundaryDispatcher.updateGlobalFrozenFromPlayers 立刻按当前玩家分布重设。
        PlayerDamageStats.clear();
        StageBoundaryDispatcher.clearStageTimeTables();

        LOGGER.info("[CTT Persist] archived old session (oldGameId={}), history={}", oldGid, historyCache.size());
    }

    private static int guessOldGameId() {
        // 走当前 session entries 的任意 stageKey 找 gameId（应当全部相同；找不到就 0）。
        for (StageKey k : PlayerDamageStats.recordedStageKeys()) {
            String g = k.gameId();
            if (g != null) {
                try { return Integer.parseInt(g); }
                catch (NumberFormatException ignored) { /* fall through */ }
            }
        }
        return 0;
    }

    // =========================================================================
    //  Internal · NBT root construction
    // =========================================================================

    private static CompoundTag buildRoot() {
        CompoundTag root = new CompoundTag();
        root.putInt("version", VERSION);
        root.putLong("savedAtMs", System.currentTimeMillis());
        root.putInt("currentGameId", StageBoundaryDispatcher.currentGameIdInt());

        CompoundTag session = new CompoundTag();
        session.put("damage", PlayerDamageStats.toNbt());
        session.put("kill",   PlayerKillStats.toNbt());
        session.put("taken",  PlayerTakenStats.toNbt());
        session.put("stage",  StageBoundaryDispatcher.timeTablesToNbt());
        root.put("session", session);

        ListTag hist = new ListTag();
        // 归档写成后不再修改。快照只复制列表，后台与游戏线程可同时读取归档条目。
        for (CompoundTag e : historyCache) hist.add(e);
        root.put("history", hist);

        return root;
    }

    // =========================================================================
    //  Internal · path helper
    // =========================================================================

    private static Path filePath(MinecraftServer s) {
        try {
            return s.getWorldPath(LevelResource.ROOT).resolve(FILE_REL_PATH);
        } catch (Throwable t) {
            LOGGER.warn("[CTT Persist] resolve save path failed: {}", t.toString());
            return null;
        }
    }

    /** 仅供测试 / 诊断：history[] 当前大小。 */
    public static int historySize() { return historyCache.size(); }

    /** 仅供测试 / 诊断：history[] 不可变只读视图（NBT 副本）。 */
    public static List<CompoundTag> historyView() {
        ArrayList<CompoundTag> out = new ArrayList<>(historyCache.size());
        for (CompoundTag e : historyCache) out.add(e.copy());
        return Collections.unmodifiableList(out);
    }
}
