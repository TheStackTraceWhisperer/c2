package com.ffxi;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Shared binary DAT framing and little-endian buffer utilities for unit tests in {@code com.ffxi}.
 */
public final class DatTestBuilder {

    private DatTestBuilder() {}

    public static void writeBe32(byte[] buf, int off, int v) {
        buf[off] = (byte) ((v >>> 24) & 0xFF);
        buf[off + 1] = (byte) ((v >>> 16) & 0xFF);
        buf[off + 2] = (byte) ((v >>> 8) & 0xFF);
        buf[off + 3] = (byte) (v & 0xFF);
    }

    public static void le16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
    }

    public static void le32(ByteArrayOutputStream o, int v) {
        le16(o, v & 0xFFFF);
        le16(o, v >>> 16);
    }

    public static void leFloat(ByteArrayOutputStream o, float f) {
        le32(o, Float.floatToRawIntBits(f));
    }

    public static void fixedAscii(ByteArrayOutputStream o, String s, int len) {
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < len; i++) {
            o.write(i < b.length ? b[i] : 0);
        }
    }

    /** Wraps payload (padded to 0x10 boundary) in a section header with the given 4-char ID and 7-bit type code. */
    public static byte[] section(String id, int typeCode, byte[] payload) {
        int paddedPayload = (payload.length + 0x0F) & ~0x0F;
        int totalSize = 0x10 + paddedPayload;
        int meta = (typeCode & 0x7F) | (((totalSize / 0x10) & 0xFFFFF) << 7);
        ByteArrayOutputStream o = new ByteArrayOutputStream(totalSize);
        fixedAscii(o, id, 4);
        le32(o, meta);
        le32(o, 0);
        le32(o, 0);
        o.writeBytes(payload);
        while (o.size() < totalSize) {
            o.write(0);
        }
        return o.toByteArray();
    }

    public static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            o.writeBytes(p);
        }
        return o.toByteArray();
    }
}
