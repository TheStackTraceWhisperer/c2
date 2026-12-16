package catalyst.client.engine.render;

import catalyst.dat.codec.TextureDecoder;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.TextureResource;
import catalyst.dat.parser.DatParser;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Package-private Shift-JIS glyph mapping table, ROM/0/1.DAT moji decoder, and BufferedImage blitter
 * for {@link FontMojiRenderer}.
 */
final class FontMojiGlyphMapper {

    private static final int FALLBACK_INDEX = '?' - 0x20;

    private static final int[][] BAND_81 = {
            {0x7E, 0x00}, {0xAC, 0x01}, {0xBF, 0x0C}, {0xCE, 0x14}, {0xE8, 0x1F}, {0xF7, 0x26}, {0xFC, 0x2A}
    };
    private static final int[][] BAND_82 = {
            {0x58, 0x0F}, {0x79, 0x16}, {0x9A, 0x1D}, {0xF1, 0x21}
    };
    private static final int[][] BAND_83 = {
            {0x7E, 0x00}, {0x96, 0x01}, {0xB6, 0x09}, {0xD6, 0x11}
    };

    private FontMojiGlyphMapper() {
    }

    static BufferedImage loadMojiImage(Path ffxiRoot) throws IOException {
        Path datPath = ffxiRoot.resolve("ROM/0/1.DAT");
        byte[] data = Files.readAllBytes(datPath);
        DatResourceGraph graph = DatParser.parseResourceGraph(new ByteReader(data, "ROM/0/1.DAT"));
        List<TextureResource> list = new ArrayList<>();
        collectTextures(graph.rootDirectory(), list);

        TextureResource mojiRes = null;
        for (TextureResource tr : list) {
            if ("moji".equalsIgnoreCase(tr.sectionId().trim())) {
                mojiRes = tr;
                break;
            }
        }
        if (mojiRes == null) {
            throw new IllegalStateException("Section 'moji' (font moji) not found in ROM/0/1.DAT");
        }
        byte[] rgba = TextureDecoder.decode(data, mojiRes);
        if (rgba == null) {
            throw new IllegalStateException("Failed to decode 'moji' texture from ROM/0/1.DAT");
        }
        BufferedImage img = new BufferedImage(mojiRes.width(), mojiRes.height(), BufferedImage.TYPE_INT_ARGB);
        int[] px = new int[mojiRes.width() * mojiRes.height()];
        for (int i = 0; i < px.length; i++) {
            int off = i * 4;
            int r = Math.min(255, (rgba[off] & 0xFF) * 2);
            int g = Math.min(255, (rgba[off + 1] & 0xFF) * 2);
            int b = Math.min(255, (rgba[off + 2] & 0xFF) * 2);
            int a = Math.min(255, (rgba[off + 3] & 0xFF) * 2);
            px[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        img.setRGB(0, 0, mojiRes.width(), mojiRes.height(), px, 0, mojiRes.width());
        return img;
    }

    private static void collectTextures(DirectoryResource dir, List<TextureResource> out) {
        if (dir == null) {
            return;
        }
        for (ResourceNode c : dir.children()) {
            if (c instanceof TextureResource tr) {
                out.add(tr);
            } else if (c instanceof DirectoryResource dr) {
                collectTextures(dr, out);
            }
        }
    }

    static int mapCharToIndex(char c) {
        int upper = ((int) c >> 8) & 0xFF;
        int lower = ((int) c) & 0xFF;
        return switch (upper) {
            case 0 -> lower - 0x20;
            case 0x81 -> mapRange(lower, 0x060, BAND_81);
            case 0x82 -> mapRange(lower, 0x0F3, BAND_82);
            case 0x83 -> mapRange(lower, 0x184, BAND_83);
            default -> FALLBACK_INDEX;
        };
    }

    private static int mapRange(int lower, int base, int[][] bands) {
        for (int[] band : bands) {
            if (lower <= band[0]) {
                return base + (lower - 0x40 - band[1]);
            }
        }
        return FALLBACK_INDEX;
    }

    static void drawString(
            BufferedImage mojiTexture,
            int texWidth,
            int texHeight,
            int[][] charWidths,
            BufferedImage dest,
            String text,
            int startX,
            int startY,
            Color color,
            int scale
    ) {
        if (text == null || text.isEmpty() || dest == null) {
            return;
        }
        int curX = startX;
        int curY = startY;
        float[] rgbaScale = {
                color.getRed() / 255.0f,
                color.getGreen() / 255.0f,
                color.getBlue() / 255.0f,
                color.getAlpha() / 255.0f
        };

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\n') {
                curX = startX;
                curY += 16 * scale;
                continue;
            }
            int index = mapCharToIndex(ch);
            if (index < 0) {
                continue;
            }
            int minX = index < charWidths.length ? charWidths[index][0] : 0;
            int maxX = index < charWidths.length ? charWidths[index][1] : 15;
            int gw = (maxX - minX) + 1;
            if (ch != ' ') {
                blitGlyph(mojiTexture, texWidth, texHeight, dest, index, minX, gw, curX, curY, scale, rgbaScale);
            }
            curX += (gw + 1) * scale;
        }
    }

    private static void blitGlyph(
            BufferedImage mojiTexture,
            int texWidth,
            int texHeight,
            BufferedImage dest,
            int index,
            int minX,
            int gw,
            int curX,
            int curY,
            int scale,
            float[] rgbaScale
    ) {
        int gx = (index % 64) * 16;
        int gy = (index / 64) * 16;
        for (int y = 0; y < 16; y++) {
            int srcY = gy + y;
            if (srcY >= texHeight) {
                continue;
            }
            for (int x = 0; x < gw; x++) {
                int srcX = gx + minX + x;
                if (srcX >= texWidth) {
                    continue;
                }
                int srcColor = mojiTexture.getRGB(srcX, srcY);
                if (((srcColor >>> 24) & 0xFF) < 8) {
                    continue;
                }
                stampScaledPixel(dest, curX + x * scale, curY + y * scale, scale, srcColor, rgbaScale);
            }
        }
    }

    private static void stampScaledPixel(
            BufferedImage dest,
            int baseX,
            int baseY,
            int scale,
            int srcColor,
            float[] rgbaScale
    ) {
        int sa = (srcColor >>> 24) & 0xFF;
        float alphaNorm = (sa / 255.0f) * rgbaScale[3];
        int modR = Math.min(255, (int) (((srcColor >>> 16) & 0xFF) * rgbaScale[0]));
        int modG = Math.min(255, (int) (((srcColor >>> 8) & 0xFF) * rgbaScale[1]));
        int modB = Math.min(255, (int) ((srcColor & 0xFF) * rgbaScale[2]));

        for (int dy = 0; dy < scale; dy++) {
            int py = baseY + dy;
            if (py < 0 || py >= dest.getHeight()) {
                continue;
            }
            for (int dx = 0; dx < scale; dx++) {
                int px = baseX + dx;
                if (px < 0 || px >= dest.getWidth()) {
                    continue;
                }
                int dstColor = dest.getRGB(px, py);
                int outR = Math.min(255, (int) (modR * alphaNorm + ((dstColor >>> 16) & 0xFF) * (1.0f - alphaNorm)));
                int outG = Math.min(255, (int) (modG * alphaNorm + ((dstColor >>> 8) & 0xFF) * (1.0f - alphaNorm)));
                int outB = Math.min(255, (int) (modB * alphaNorm + (dstColor & 0xFF) * (1.0f - alphaNorm)));
                dest.setRGB(px, py, (0xFF << 24) | (outR << 16) | (outG << 8) | outB);
            }
        }
    }
}
