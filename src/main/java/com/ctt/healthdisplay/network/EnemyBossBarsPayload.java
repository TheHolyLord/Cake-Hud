package com.ctt.healthdisplay.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 每个地图敌人栏的编号及其当前目标是否为 Boss。 */
public record EnemyBossBarsPayload(Map<UUID, Boolean> bars) implements CustomPacketPayload {
    public static final int MAX_BARS = 64;
    public static final Type<EnemyBossBarsPayload> ID = new Type<>(
            Identifier.fromNamespaceAndPath("ctt-health-display", "enemy_boss_bars"));
    public static final StreamCodec<RegistryFriendlyByteBuf, EnemyBossBarsPayload> CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.bars().size());
                for (var entry : payload.bars().entrySet()) {
                    buf.writeUUID(entry.getKey());
                    buf.writeBoolean(entry.getValue());
                }
            }, buf -> {
                int size = buf.readVarInt();
                if (size < 0 || size > MAX_BARS || size > buf.readableBytes() / 17) {
                    buf.skipBytes(buf.readableBytes());
                    return new EnemyBossBarsPayload(Map.of());
                }
                Map<UUID, Boolean> bars = new HashMap<>();
                for (int i = 0; i < size; i++) bars.put(buf.readUUID(), buf.readBoolean());
                return new EnemyBossBarsPayload(Map.copyOf(bars));
            });

    @Override
    public Type<EnemyBossBarsPayload> type() {
        return ID;
    }
}
