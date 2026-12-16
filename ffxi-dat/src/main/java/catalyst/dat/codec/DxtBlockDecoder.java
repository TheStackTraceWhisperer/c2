package catalyst.dat.codec;

import java.util.Arrays;

/**
 * Package-private DXT1/DXT3/DXT5 block decoder producing top-left-origin RGBA byte arrays.
 */
final class DxtBlockDecoder {

    private DxtBlockDecoder() {
    }

    static byte[] decodeDxt1(byte[] src, int off, int width, int height) {
        return decodeBlocks(src, off, width, height, 8, false, 0);
    }

    static byte[] decodeDxt3(byte[] src, int off, int width, int height) {
        return decodeBlocks(src, off, width, height, 16, true, 3);
    }

    static byte[] decodeDxt5(byte[] src, int off, int width, int height) {
        return decodeBlocks(src, off, width, height, 16, true, 5);
    }

    private static byte[] decodeBlocks(byte[] src, int off, int width, int height,
                                       int blockBytes, boolean alphaBlock, int alphaMode) {
        if (src == null || width <= 0 || height <= 0 || off < 0) {
            throw new IllegalArgumentException("invalid DXT arguments");
        }
        long blocksX = (width + 3L) / 4;
        long blocksY = (height + 3L) / 4;
        long rgbaLength = (long) width * height * 4L;
        if (rgbaLength > Integer.MAX_VALUE || off + blocksX * blocksY * blockBytes > src.length) {
            throw new IllegalArgumentException("DXT source too short");
        }
        byte[] rgba = new byte[(int) rgbaLength];
        int pos = off;
        int stride = blockBytes;
        int[] r = new int[4];
        int[] g = new int[4];
        int[] b = new int[4];
        int[] a = new int[16];
        for (int blockY = 0; blockY < height; blockY += 4) {
            for (int blockX = 0; blockX < width; blockX += 4) {
                decodeBlock(src, pos, alphaBlock, alphaMode, r, g, b, a);
                writeBlockPixels(rgba, width, height, blockX, blockY, r, g, b, a,
                        alphaBlock, src, pos + (alphaBlock ? 8 : 0));
                pos += stride;
            }
        }
        return rgba;
    }

    private static void decodeBlock(byte[] src, int blockPos, boolean alphaBlock, int alphaMode,
                                    int[] r, int[] g, int[] b, int[] a) {
        int colorPos = blockPos;
        if (alphaBlock) {
            decodeAlphaBlock(src, blockPos, alphaMode, a);
            colorPos += 8;
        } else {
            Arrays.fill(a, 255);
        }
        int color0 = readLe16(src, colorPos);
        int color1 = readLe16(src, colorPos + 2);
        decodeRgb565(color0, r, g, b, 0);
        decodeRgb565(color1, r, g, b, 1);
        boolean fourColor = alphaBlock || color0 > color1;
        interpolatePalette(r, g, b, fourColor);
    }

    private static void decodeAlphaBlock(byte[] src, int pos, int alphaMode, int[] a) {
        if (alphaMode == 3) {
            long bits = readLe64(src, pos);
            for (int i = 0; i < 16; i++) {
                int nibble = (int) ((bits >>> (4 * i)) & 0xF);
                a[i] = nibble * 255 / 15;
            }
            return;
        }
        decodeBc3Alpha(src, pos, a);
    }

    private static void interpolatePalette(int[] r, int[] g, int[] b, boolean fourColor) {
        if (fourColor) {
            r[2] = ((2 * r[0]) + r[1]) / 3;
            g[2] = ((2 * g[0]) + g[1]) / 3;
            b[2] = ((2 * b[0]) + b[1]) / 3;
            r[3] = (r[0] + (2 * r[1])) / 3;
            g[3] = (g[0] + (2 * g[1])) / 3;
            b[3] = (b[0] + (2 * b[1])) / 3;
            return;
        }
        r[2] = (r[0] + r[1]) >>> 1;
        g[2] = (g[0] + g[1]) >>> 1;
        b[2] = (b[0] + b[1]) >>> 1;
        r[3] = 0;
        g[3] = 0;
        b[3] = 0;
    }

    private static void writeBlockPixels(byte[] rgba, int width, int height, int blockX, int blockY,
                                         int[] r, int[] g, int[] b, int[] a,
                                         boolean alphaBlock, byte[] src, int colorPos) {
        int color0 = readLe16(src, colorPos);
        int color1 = readLe16(src, colorPos + 2);
        boolean transparent3 = !(alphaBlock || color0 > color1);
        int indices = (src[colorPos + 4] & 0xFF)
                | ((src[colorPos + 5] & 0xFF) << 8)
                | ((src[colorPos + 6] & 0xFF) << 16)
                | ((src[colorPos + 7] & 0xFF) << 24);
        for (int row = 0; row < 4; row++) {
            int y = blockY + row;
            if (y >= height) {
                continue;
            }
            for (int col = 0; col < 4; col++) {
                int x = blockX + col;
                if (x >= width) {
                    continue;
                }
                int pi = row * 4 + col;
                int idx = (indices >>> (2 * pi)) & 0x03;
                int alpha = (transparent3 && idx == 3) ? 0 : a[pi];
                TextureDecoder.writePixel(rgba, width, x, y, r[idx], g[idx], b[idx], alpha);
            }
        }
    }

    private static int readLe16(byte[] src, int pos) {
        return (src[pos] & 0xFF) | ((src[pos + 1] & 0xFF) << 8);
    }

    private static long readLe64(byte[] src, int pos) {
        long v = 0;
        for (int i = 7; i >= 0; i--) {
            v = (v << 8) | (src[pos + i] & 0xFFL);
        }
        return v;
    }

    private static void decodeBc3Alpha(byte[] src, int pos, int[] out) {
        int a0 = src[pos] & 0xFF;
        int a1 = src[pos + 1] & 0xFF;
        int[] pal = buildBc3AlphaPalette(a0, a1);
        long bits = 0;
        for (int i = 5; i >= 0; i--) {
            bits = (bits << 8) | (src[pos + 2 + i] & 0xFFL);
        }
        for (int i = 0; i < 16; i++) {
            out[i] = pal[(int) ((bits >>> (3 * i)) & 0x7)];
        }
    }

    private static int[] buildBc3AlphaPalette(int a0, int a1) {
        int[] pal = new int[8];
        pal[0] = a0;
        pal[1] = a1;
        if (a0 > a1) {
            for (int i = 1; i <= 6; i++) {
                pal[i + 1] = ((7 - i) * a0 + i * a1) / 7;
            }
        } else {
            for (int i = 1; i <= 4; i++) {
                pal[i + 1] = ((5 - i) * a0 + i * a1) / 5;
            }
            pal[6] = 0;
            pal[7] = 255;
        }
        return pal;
    }

    private static void decodeRgb565(int color, int[] r, int[] g, int[] b, int index) {
        r[index] = ((color >>> 11) & 0x1F) * 255 / 31;
        g[index] = ((color >>> 5) & 0x3F) * 255 / 63;
        b[index] = (color & 0x1F) * 255 / 31;
    }
}
