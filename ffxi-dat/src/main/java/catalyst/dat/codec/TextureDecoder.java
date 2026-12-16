package catalyst.dat.codec;

import catalyst.dat.io.ByteReader;
import catalyst.dat.model.TextureResource;

public final class TextureDecoder {
    private static final int TYPE_PALETTE = 0x91;
    private static final int TYPE_DXT = 0xA1;
    private static final int TYPE_PALETTE_ALT = 0xB1;
    private static final int PALETTE_SIZE = 256;

    private TextureDecoder() {
    }

    /**
     * Decodes a raw S20 texture section payload to a top-down RGBA byte array.
     * Follows XIM's TextureSection / PaletteParser / TextureHelper layout exactly.
     *
     * @param data    full DAT byte array
     * @param section parsed TextureResource (provides dataStartPosition = sectionStart + 0x10,
     *                textureType, width, height, bitCount, dxtType)
     * @return RGBA byte[] of length width*height*4, or null if unsupported type
     */
    public static byte[] decode(byte[] data, TextureResource section) {
        if (!hasValidInputs(data, section)) {
            return null;
        }
        int width = section.width();
        int height = section.height();
        long rgbaLength = (long) width * height * 4L;
        if (rgbaLength > Integer.MAX_VALUE) {
            return null;
        }
        int dataStartPosition = section.sectionStart() + 0x10;
        if (dataStartPosition < 0 || dataStartPosition >= data.length) {
            return null;
        }
        try {
            ByteReader reader = new ByteReader(data, section.sectionId());
            reader.setPosition(dataStartPosition);
            advanceTextureHeader(reader);
            return decodePayload(data, reader, section, width, height, rgbaLength);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean hasValidInputs(byte[] data, TextureResource section) {
        return data != null && section != null && section.width() > 0 && section.height() > 0;
    }

    private static byte[] decodePayload(byte[] data, ByteReader reader, TextureResource section,
                                        int width, int height, long rgbaLength) {
        return switch (section.textureType()) {
            case TYPE_PALETTE, TYPE_PALETTE_ALT ->
                    decodePaletteOrDirect(reader, section, width, height, rgbaLength);
            case TYPE_DXT -> decodeDxtPayload(data, reader, section, width, height);
            default -> null;
        };
    }

    private static byte[] decodePaletteOrDirect(ByteReader reader, TextureResource section,
                                                int width, int height, long rgbaLength) {
        boolean alt = section.textureType() == TYPE_PALETTE_ALT;
        int prefix = alt ? 4 : 0;
        if (section.bitCount() == 32) {
            if (!hasBytes(reader, (long) prefix + rgbaLength)) {
                return null;
            }
            if (alt) {
                reader.next32();
            }
            return IndexedTextureDecoder.decodeDirectBgra(reader, width, height);
        }
        if (!hasBytes(reader, prefix + PALETTE_SIZE * 4L + (long) width * height)) {
            return null;
        }
        if (alt) {
            reader.next32();
        }
        return IndexedTextureDecoder.decodePalette(reader, width, height);
    }

    private static byte[] decodeDxtPayload(byte[] data, ByteReader reader, TextureResource section,
                                             int width, int height) {
        advanceDxtHeader(reader);
        String dxt = section.dxtType();
        int blockBytes = switch (dxt) {
            case "1TXD" -> 8;
            case "3TXD", "5TXD" -> 16;
            default -> 0;
        };
        if (blockBytes == 0) {
            return null;
        }
        long blocks = ((width + 3L) / 4) * ((height + 3L) / 4);
        if (!hasBytes(reader, blocks * blockBytes)) {
            return null;
        }
        int off = reader.getPosition();
        return switch (dxt) {
            case "1TXD" -> DxtBlockDecoder.decodeDxt1(data, off, width, height);
            case "3TXD" -> DxtBlockDecoder.decodeDxt3(data, off, width, height);
            default -> DxtBlockDecoder.decodeDxt5(data, off, width, height);
        };
    }

    private static boolean hasBytes(ByteReader reader, long needed) {
        return needed >= 0 && reader.remaining() >= needed;
    }

    private static void advanceTextureHeader(ByteReader reader) {
        reader.next8();
        reader.nextString(0x10);
        reader.next32();
        reader.next32();
        reader.next32();
        reader.next16();
        reader.next16();
        for (int i = 0; i < 5; i++) {
            reader.next32();
        }
        reader.next32();
    }

    private static void advanceDxtHeader(ByteReader reader) {
        reader.nextString(4);
        reader.next32();
        reader.next32();
    }

    static void writePixel(byte[] rgba, int width, int x, int y, int red, int green, int blue, int alpha) {
        int offset = ((y * width) + x) * 4;
        rgba[offset] = (byte) red;
        rgba[offset + 1] = (byte) green;
        rgba[offset + 2] = (byte) blue;
        rgba[offset + 3] = (byte) alpha;
    }
}
