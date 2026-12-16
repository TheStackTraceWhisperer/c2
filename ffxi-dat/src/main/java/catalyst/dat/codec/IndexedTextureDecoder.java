package catalyst.dat.codec;

import catalyst.dat.io.ByteReader;

/**
 * Package-private decoder for palette-indexed and direct 32-bit BGRA FFXI textures.
 */
final class IndexedTextureDecoder {

    private static final int PALETTE_SIZE = 256;

    private IndexedTextureDecoder() {
    }

    static byte[] decodePalette(ByteReader reader, int width, int height) {
        int[][] palette = new int[PALETTE_SIZE][4];
        for (int i = 0; i < PALETTE_SIZE; i++) {
            int bgra = reader.next32();
            palette[i][0] = (bgra >>> 16) & 0xFF;
            palette[i][1] = (bgra >>> 8) & 0xFF;
            palette[i][2] = bgra & 0xFF;
            palette[i][3] = (bgra >>> 24) & 0xFF;
        }

        byte[] rgba = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            int destY = height - 1 - y;
            for (int x = 0; x < width; x++) {
                int[] color = palette[reader.next8()];
                TextureDecoder.writePixel(rgba, width, x, destY, color[0], color[1], color[2], color[3]);
            }
        }
        return rgba;
    }

    static byte[] decodeDirectBgra(ByteReader reader, int width, int height) {
        byte[] rgba = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            int destY = height - 1 - y;
            for (int x = 0; x < width; x++) {
                int bgra = reader.next32();
                TextureDecoder.writePixel(rgba, width, x, destY,
                        (bgra >>> 16) & 0xFF, (bgra >>> 8) & 0xFF, bgra & 0xFF, (bgra >>> 24) & 0xFF);
            }
        }
        return rgba;
    }
}
