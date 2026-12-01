package com.ctt.healthdisplay.network;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;

import java.nio.charset.StandardCharsets;

final class PayloadLimits {
    private PayloadLimits() {}

    static int readCount(FriendlyByteBuf buf, String field, int limit, int minimumBytes) {
        int count = buf.readVarInt();
        if (count < 0 || count > limit || count > buf.readableBytes() / minimumBytes) {
            throw new DecoderException("Invalid " + field + " count: " + count);
        }
        return count;
    }

    static String readString(FriendlyByteBuf buf, int limit) {
        int length = readCount(buf, "UTF-8 bytes", limit, 1);
        String result = buf.toString(buf.readerIndex(), length, StandardCharsets.UTF_8);
        buf.skipBytes(length);
        return result;
    }

    static void writeString(FriendlyByteBuf buf, String value, int limit) {
        byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
        int length = Math.min(bytes.length, limit);
        if (length < bytes.length) {
            while ((bytes[length] & 0xc0) == 0x80) length--;
        }
        buf.writeVarInt(length);
        buf.writeBytes(bytes, 0, length);
    }
}
