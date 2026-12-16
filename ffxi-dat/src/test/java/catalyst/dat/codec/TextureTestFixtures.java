package catalyst.dat.codec;

import catalyst.dat.model.TextureResource;

import java.io.ByteArrayOutputStream;
import java.util.function.IntUnaryOperator;

final class TextureTestFixtures {

    static final int SECTION_START = 0x20;
    /** Bytes consumed by the common texture header after the 0x10 section header. */
    static final int TEXTURE_HEADER = 57;
    static final int DXT_HEADER = 12;

    private TextureTestFixtures() {
    }

    static byte[] dat(int extraHeader, byte[] payload) {
        byte[] data = new byte[SECTION_START + 0x10 + TEXTURE_HEADER + extraHeader + payload.length];
        System.arraycopy(payload, 0, data, SECTION_START + 0x10 + TEXTURE_HEADER + extraHeader, payload.length);
        return data;
    }

    static byte[] dxtDat(byte[] payload) {
        return dat(DXT_HEADER, payload);
    }

    static TextureResource resource(int type, int w, int h, int bitCount, String dxt, int total) {
        return new TextureResource("TEX0", "S20_Texture", SECTION_START, total - SECTION_START, total - SECTION_START - 0x10,
                type, "tex", -1, w, h, bitCount, dxt);
    }

    static int[] px(byte[] rgba, int w, int x, int y) {
        int o = (y * w + x) * 4;
        return new int[]{rgba[o] & 0xFF, rgba[o + 1] & 0xFF, rgba[o + 2] & 0xFF, rgba[o + 3] & 0xFF};
    }

    static void le16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
    }

    static void le32(ByteArrayOutputStream o, int v) {
        le16(o, v & 0xFFFF);
        le16(o, v >>> 16);
    }

    static byte[] colorBlock(int c0, int c1, int... rowBytes) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        le16(o, c0);
        le16(o, c1);
        for (int b : rowBytes) {
            o.write(b);
        }
        return o.toByteArray();
    }

    static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            o.writeBytes(p);
        }
        return o.toByteArray();
    }

    static byte[] alphaBlock(int a0, int a1, IntUnaryOperator indexOf) {
        long bits = 0;
        for (int i = 0; i < 16; i++) {
            bits |= ((long) (indexOf.applyAsInt(i) & 7)) << (3 * i);
        }
        byte[] b = new byte[8];
        b[0] = (byte) a0;
        b[1] = (byte) a1;
        for (int i = 0; i < 6; i++) {
            b[2 + i] = (byte) (bits >>> (8 * i));
        }
        return b;
    }

    static byte[] palettePayload(int prefix, int[] colorsBgra, byte[] indices) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (prefix > 0) {
            le32(o, 0x01);
        }
        for (int i = 0; i < 256; i++) {
            le32(o, i < colorsBgra.length ? colorsBgra[i] : 0);
        }
        o.writeBytes(indices);
        return o.toByteArray();
    }
}
