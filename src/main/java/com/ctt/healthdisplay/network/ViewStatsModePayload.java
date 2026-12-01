package com.ctt.healthdisplay.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 通知客户端由服务器安排 ViewStats，或即将收到一次自动查询的输出。 */
public record ViewStatsModePayload(byte action) implements CustomPacketPayload {
    public static final byte ENABLE = 0;
    public static final byte AUTOMATIC_QUERY = 1;
    public static final byte BEGIN_SNOWBALL_QUERY = 2;
    public static final byte FINISH_SNOWBALL_QUERY = 3;

    public static final Type<ViewStatsModePayload> ID = new Type<>(
            Identifier.fromNamespaceAndPath("ctt-health-display", "view_stats_mode"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ViewStatsModePayload> CODEC = StreamCodec.of(
            (buf, payload) -> buf.writeByte(payload.action()),
            buf -> new ViewStatsModePayload(buf.readByte()));

    @Override
    public Type<ViewStatsModePayload> type() {
        return ID;
    }
}
