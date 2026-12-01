package com.ctt.healthdisplay.server.mixin;

import com.ctt.healthdisplay.server.CttStatsServer;
import com.ctt.healthdisplay.server.DamageProbe;
import com.ctt.healthdisplay.server.PlayerFireLog;
import com.ctt.healthdisplay.server.PlayerHitLog;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * v6.0.1/v6.0.4/v6.0.5 · 分派式 scoreboard 写入 Mixin。
 *
 * <h2>分派目标</h2>
 * <ul>
 *   <li>{@code RedHearts} 下降（v6.6.0，可配置）→ {@link DamageProbe#recordFromRedHearts}
 *       —— 以计分板为源的"实扣红血"伤害（默认优先于 DamageShower 粒子线）</li>
 *   <li>{@code DamageShower}（v6.0.1）→ {@link DamageProbe#record}
 *       —— 最终伤害（粒子），{@code useRedHeartsTally} 为真时跳过</li>
 *   <li>{@code MeleeDMG / BulletDMG / ForceDMG / FireDMG / WaterDMG /
 *       IceDMG / DarkDMG / LightDMG / ElectricDMG}（v6.0.4）→
 *       {@link AttackerProbe#record} —— 攻击者归属诊断</li>
 *   <li>任何 criterion = {@code minecraft.custom:minecraft.damage_dealt} 的 objective（v6.0.5）
 *       → {@link PlayerHitLog#record} —— 近战 vanilla hit 信号（70+ 种武器自动覆盖）</li>
 *   <li>任何 criterion = {@code minecraft.used:minecraft.carrot_on_a_stick} 或
 *       {@code minecraft.dropped:minecraft.carrot_on_a_stick} 的 objective（v6.0.5 / v6.7.8）
 *       → {@link PlayerFireLog#record} —— 右键 / Q 丢弃开火信号（远程武器兜底，含按 Q 触发的武器）</li>
 * </ul>
 *
 * <h2>v8.0.0 性能修复</h2>
 * <p>{@link Scoreboard#updateScore} 是<b>所有</b> scoreboard 写入的单一汇聚点：CTT 地图大量
 * 使用 {@code execute as @e[scores={...=1..}]} 类批量赋值，本 mixin 每 tick 可被回调
 * 几百到上千次。原版本每次都做 4-5 次 {@code String.equals} + {@code criterion.getName()}
 * 字符串比较，在专用服务器上是 TPS 下降的明显单点。
 *
 * <p>服务端计分板按实例缓存分类码。删除计分项或退出世界后，缓存不会持有旧实例。
 *
 * <h2>为什么合在一个 Mixin 里</h2>
 * <p>{@link Scoreboard#updateScore} 是所有 scoreboard 写入的单一汇聚点。单入口好维护。
 *
 * <p>Client/Server 双生活：{@code Scoreboard} 基类也被客户端 ClientWorld 实例化。
 * 用 {@code this instanceof ServerScoreboard} 过滤掉客户端副本。
 */
@Mixin(Scoreboard.class)
public class ScoreboardUpdateMixin {

    // v8.0.0 · objective 分类码。0 = 不关心，直接 return（最热路径）。
    private static final byte CLS_IGNORE        = 0;
    private static final byte CLS_REDHEARTS     = 1;
    private static final byte CLS_DAMAGESHOWER  = 2;
    private static final byte CLS_TRACKED_DMG   = 3;
    private static final byte CLS_DAMAGE_DEALT  = 4;
    private static final byte CLS_CARROT        = 5;
    private static final byte CLS_BOW           = 6;

    /** 仅在服务端游戏线程使用。弱键允许删除的计分项被回收。 */
    @org.spongepowered.asm.mixin.Unique
    private Map<Objective, Byte> ctt$objectiveKinds;

    /**
     * 第一次见到某 objective 时跑一遍完整字符串比对，把分类码存入 {@link #OBJ_CLASSIFY}。
     * 之后所有同实例的写入直接走 cache。
     */
    private static byte classify(Objective objective) {
        String objName = objective.getName();
        if ("DamageShower".equals(objName))     return CLS_DAMAGESHOWER;
        // criterion 类匹配：覆盖 70+ 个动态命名的武器 *DMG / used:bow / used:carrot 等 stat objective
        if (PlayerHitLog.isDamageDealtStat(objective)) return CLS_DAMAGE_DEALT;
        if (PlayerFireLog.isRightClickStat(objective)) return CLS_CARROT;
        if (PlayerFireLog.isBowReleaseStat(objective)) return CLS_BOW;
        return CLS_IGNORE;
    }

    @Inject(
            method = "onScoreChanged(Lnet/minecraft/world/scores/ScoreHolder;Lnet/minecraft/world/scores/Objective;Lnet/minecraft/world/scores/Score;)V",
            at = @At("RETURN")
    )
    private void ctt$onScoreUpdate(ScoreHolder holder, Objective objective,
                                   Score score, CallbackInfo ci) {
        if (!((Object) this instanceof ServerScoreboard)) return;

        if (ctt$objectiveKinds == null) ctt$objectiveKinds = new WeakHashMap<>();
        Byte kind = ctt$objectiveKinds.get(objective);
        if (kind == null) {
            kind = classify(objective);
            ctt$objectiveKinds.put(objective, kind);
        }
        byte cls = kind;
        if (cls == CLS_IGNORE) return;

        int value = score.value();
        long tick = DamageProbe.currentTick();
        MinecraftServer server = CttStatsServer.getServer();

        switch (cls) {
            case CLS_DAMAGESHOWER -> DamageProbe.record(holder, value);
            case CLS_DAMAGE_DEALT -> PlayerHitLog.record(server, holder, objective, value, tick);
            case CLS_CARROT -> PlayerFireLog.record(server, holder, objective, value, tick);
            case CLS_BOW -> PlayerFireLog.recordBow(server, holder, objective, value, tick);
            default -> { /* unreachable */ }
        }
    }
}
