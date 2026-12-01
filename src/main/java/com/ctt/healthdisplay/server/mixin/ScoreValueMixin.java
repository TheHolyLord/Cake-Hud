package com.ctt.healthdisplay.server.mixin;

import com.ctt.healthdisplay.config.ServerConfig;
import com.ctt.healthdisplay.server.AttackerProbe;
import com.ctt.healthdisplay.server.CttStatsServer;
import com.ctt.healthdisplay.server.DamageProbe;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** 从计分板本身取写入前的值，兼容长时间闲置及从存档加载的分数。 */
@Mixin(targets = "net.minecraft.world.scores.Scoreboard$1")
abstract class ScoreValueMixin {
    @Shadow @Final private Scoreboard this$0;
    @Shadow @Final private Objective val$objective;
    @Shadow @Final private ScoreHolder val$scoreHolder;

    @WrapOperation(method = "set(I)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/scores/Score;value(I)V"))
    private void ctt$recordDelta(Score score, int value, Operation<Void> original) {
        int previous = score.value();
        original.call(score, value);
        if (!(this$0 instanceof ServerScoreboard)) return;
        var server = CttStatsServer.getServer();
        if (server == null || server.getScoreboard() != this$0) return;

        String objective = val$objective.getName();
        long delta = (long) value - previous;
        if ("RedHearts".equals(objective)) {
            if (delta < 0 && ServerConfig.INSTANCE.useRedHeartsTally) {
                DamageProbe.recordFromRedHearts(server, val$scoreHolder,
                        (int) Math.min(-delta, Integer.MAX_VALUE), DamageProbe.currentTick());
            }
        } else if (delta > 0 && AttackerProbe.isTracked(objective)) {
            AttackerProbe.record(server, objective, val$scoreHolder, (int) Math.min(delta, Integer.MAX_VALUE));
        }
    }
}
