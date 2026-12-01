package com.ctt.healthdisplay.server;

import com.ctt.healthdisplay.network.EnemyBossBarsPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.bossevents.CustomBossEvent;
import net.minecraft.world.entity.Entity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 地图用同一个栏显示 Boss 或普通敌人，按数据包已经选好的目标判断。 */
public final class EnemyBossBarBroadcaster {
    private static final Map<UUID, Map<UUID, Boolean>> LAST_SENT = new HashMap<>();
    private static final Map<String, String> TARGET_TAGS = targetTags();

    private EnemyBossBarBroadcaster() {}

    private static Map<String, String> targetTags() {
        Map<String, String> tags = new HashMap<>();
        tags.put("Targetting", "targetting");
        for (int slot = 1001; slot <= 1010; slot++) tags.put("HealthBar" + slot, "targetting_" + slot);
        return Map.copyOf(tags);
    }

    public static void tick(MinecraftServer server) {
        if ((server.getTickCount() & 3) != 0) return;
        var players = server.getPlayerList().getPlayers();
        if (players.stream().noneMatch(player -> ServerPlayNetworking.canSend(player, EnemyBossBarsPayload.ID))) return;
        var events = server.getCustomBossEvents();
        Map<String, CustomBossEvent> targetBars = new HashMap<>();
        for (String path : TARGET_TAGS.values()) {
            var bar = events.get(Identifier.withDefaultNamespace(path));
            if (bar != null && bar.isVisible() && !bar.getPlayers().isEmpty()) targetBars.put(path, bar);
        }

        Map<String, Boolean> targets = new HashMap<>();
        if (!targetBars.isEmpty()) {
            for (var level : server.getAllLevels()) {
                for (Entity entity : level.getAllEntities()) {
                    if (!entity.isAlive()) continue;
                    var tags = entity.entityTags();
                    for (String tag : tags) {
                        String path = TARGET_TAGS.get(tag);
                        if (path != null && targetBars.containsKey(path)) {
                            targets.merge(path, tags.contains("Boss"), (first, second) -> first || second);
                        }
                    }
                }
            }
        }

        var daredevil = events.get(Identifier.withDefaultNamespace("daredevil"));
        for (var player : players) {
            if (!ServerPlayNetworking.canSend(player, EnemyBossBarsPayload.ID)) continue;
            Map<UUID, Boolean> bars = new HashMap<>();
            for (var target : targets.entrySet()) {
                var bar = targetBars.get(target.getKey());
                if (bar.getPlayers().contains(player)) bars.put(bar.getId(), target.getValue());
            }
            if (daredevil != null && daredevil.isVisible() && daredevil.getPlayers().contains(player)) {
                bars.put(daredevil.getId(), true);
            }
            Map<UUID, Boolean> previous = LAST_SENT.get(player.getUUID());
            if (bars.equals(previous) || (previous == null && bars.isEmpty())) continue;
            var snapshot = Map.copyOf(bars);
            ServerPlayNetworking.send(player, new EnemyBossBarsPayload(snapshot));
            LAST_SENT.put(player.getUUID(), snapshot);
        }
    }

    public static void disconnect(UUID player) {
        LAST_SENT.remove(player);
    }

    public static void reset() {
        LAST_SENT.clear();
    }
}
