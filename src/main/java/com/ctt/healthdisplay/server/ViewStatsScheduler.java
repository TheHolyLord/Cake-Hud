package com.ctt.healthdisplay.server;

import com.ctt.healthdisplay.config.ServerConfig;
import com.ctt.healthdisplay.network.ViewStatsModePayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 以玩家自己的身份使用地图已经启用的触发器。 */
public final class ViewStatsScheduler {
    private static final long INTERVAL = TimeUnit.SECONDS.toNanos(20);
    private static final Map<UUID, Long> LAST_QUERY = new HashMap<>();
    private static final Set<UUID> ANNOUNCED = new HashSet<>();
    private static final Map<UUID, Long> SNOWBALL_QUERIES = new HashMap<>();
    private static final ViewStatsModePayload ENABLE = new ViewStatsModePayload(ViewStatsModePayload.ENABLE);
    private static final ViewStatsModePayload FINISH = new ViewStatsModePayload(ViewStatsModePayload.FINISH_SNOWBALL_QUERY);
    private static final ScoreHolder MISC = ScoreHolder.forNameOnly("#Misc");
    private static final long QUERY_TIMEOUT = TimeUnit.SECONDS.toNanos(3);
    private static int cursor;
    private static int spacingTicks;

    private ViewStatsScheduler() {}

    public static boolean supportsMap(MinecraftServer server) {
        var scoreboard = server.getScoreboard();
        var trigger = scoreboard.getObjective("ViewStats");
        return trigger != null && trigger.getCriteria() == ObjectiveCriteria.TRIGGER
                && ScoreboardReader.hasObjective(scoreboard, "CTT");
    }

    static boolean isSnowballMode(net.minecraft.world.scores.Scoreboard scoreboard) {
        return ScoreboardReader.readOrZero(scoreboard, "CTT", MISC) == 8;
    }

    public static void tick(MinecraftServer server) {
        if (!ServerConfig.INSTANCE.serverPushStatsEnabled) {
            reset();
            return;
        }
        if (!supportsMap(server)) return;
        var scoreboard = server.getScoreboard();
        var trigger = scoreboard.getObjective("ViewStats");
        var players = server.getPlayerList().getPlayers();
        long now = System.nanoTime();
        for (ServerPlayer player : players) {
            if (!ServerPlayNetworking.canSend(player, ViewStatsModePayload.ID)) continue;
            UUID id = player.getUUID();
            if (ANNOUNCED.add(id)) ServerPlayNetworking.send(player, ENABLE);
            Long pending = SNOWBALL_QUERIES.get(id);
            if (pending == null) continue;
            if (now - pending > QUERY_TIMEOUT) {
                SNOWBALL_QUERIES.remove(id);
            } else {
                var score = scoreboard.getPlayerScoreInfo(player, trigger);
                if (score != null && score.value() == 0 && !score.isLocked()) {
                    SNOWBALL_QUERIES.remove(id);
                    ServerPlayNetworking.send(player, FINISH);
                }
            }
        }

        if (spacingTicks > 0 && --spacingTicks > 0) return;
        int count = players.size();
        for (int checked = 0; checked < count; checked++) {
            if (cursor >= count) cursor = 0;
            ServerPlayer player = players.get(cursor++);
            if (!ServerPlayNetworking.canSend(player, ViewStatsModePayload.ID)) continue;
            UUID id = player.getUUID();
            Long last = LAST_QUERY.get(id);
            if (last != null && now - last < INTERVAL) continue;
            var score = scoreboard.getPlayerScoreInfo(player, trigger);
            // 数据包尚未允许查询，或手动查询还在等待数据包处理。
            if (score == null || score.isLocked() || score.value() != 0) continue;
            boolean snowballMode = isSnowballMode(scoreboard);
            LAST_QUERY.put(id, now);
            if (snowballMode) SNOWBALL_QUERIES.put(id, now);
            ServerPlayNetworking.send(player, new ViewStatsModePayload(snowballMode
                    ? ViewStatsModePayload.BEGIN_SNOWBALL_QUERY : ViewStatsModePayload.AUTOMATIC_QUERY));
            server.getCommands().performPrefixedCommand(player.createCommandSourceStack().withSuppressedOutput(),
                    "trigger ViewStats");
            // 普通队伍间隔半秒。人数很多时缩短间隔，最少每游戏刻一人。
            spacingTicks = Math.clamp(400 / count, 1, 10);
            break;
        }
    }

    public static void disconnect(UUID id) {
        LAST_QUERY.remove(id);
        ANNOUNCED.remove(id);
        SNOWBALL_QUERIES.remove(id);
    }

    public static void reset() {
        LAST_QUERY.clear();
        ANNOUNCED.clear();
        SNOWBALL_QUERIES.clear();
        cursor = 0;
        spacingTicks = 0;
    }
}
