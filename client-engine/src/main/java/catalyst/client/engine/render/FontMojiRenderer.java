package catalyst.client.engine.render;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Exact reproduction of FFXI / XIM authentic in-game font rendering.
 * Loads and decodes the authentic retail "font moji" (1024x2048) texture from ROM/0/1.DAT,
 * applying the exact proportional character widths, Shift-JIS / ASCII indexing,
 * and 2x color modulation from XIM (FontMojiHelper.kt and XimUiShader.kt).
 */
public final class FontMojiRenderer {

    public static final Color COLOR_WHITE = new Color(240, 245, 255);
    public static final Color COLOR_GOLD = new Color(255, 220, 100);
    public static final Color COLOR_INFO_BLUE = new Color(130, 195, 255);
    public static final Color COLOR_GREEN = new Color(140, 230, 140);
    public static final Color COLOR_RED = new Color(255, 120, 120);
    public static final Color COLOR_GREY = new Color(160, 170, 185);

    // Exact character width bounds (minX, maxX) from XIM FontMojiHelper.kt
    private static final int[][] CHAR_WIDTHS = new int[][]{
            {0, 4}, {0, 4}, {0, 4}, {0, 8}, {0, 7}, {0, 11}, {0, 11}, {0, 3}, {0, 7}, {0, 7},
            {0, 7}, {1, 7}, {0, 3}, {1, 6}, {1, 2}, {0, 7}, {0, 7}, {0, 7}, {0, 7}, {0, 7},
            {0, 7}, {0, 7}, {0, 7}, {0, 7}, {0, 7}, {0, 7}, {0, 4}, {0, 3}, {1, 7}, {1, 7},
            {1, 7}, {0, 7}, {0, 11}, {0, 9}, {0, 9}, {0, 8}, {1, 10}, {0, 8}, {0, 7}, {0, 9},
            {0, 9}, {0, 5}, {0, 8}, {0, 9}, {1, 8}, {0, 11}, {0, 8}, {0, 9}, {0, 8}, {0, 11},
            {0, 9}, {0, 8}, {0, 8}, {0, 8}, {0, 9}, {0, 12}, {0, 9}, {0, 8}, {0, 8}, {0, 7},
            {0, 7}, {0, 7}, {0, 7}, {0, 7}, {0, 5}, {0, 7}, {0, 7}, {0, 7}, {0, 7}, {0, 7},
            {0, 5}, {0, 7}, {0, 7}, {0, 3}, {0, 4}, {0, 7}, {0, 4}, {0, 10}, {0, 7}, {0, 8},
            {0, 7}, {0, 7}, {0, 5}, {0, 7}, {0, 5}, {0, 7}, {0, 7}, {0, 9}, {0, 7}, {0, 7},
            {0, 7}, {0, 5}, {1, 2}, {0, 7}, {0, 11}, {16, 0}, {16, 0}, {0, 4}, {0, 7}, {1, 4},
            {1, 4}, {6, 9}, {6, 8}, {6, 8}, {4, 12}, {6, 11}, {0, 7}, {1, 7}, {0, 7}, {0, 5},
            {0, 7}, {0, 7}, {0, 15}, {0, 15}, {4, 11}, {4, 13}, {4, 12}, {4, 15}, {4, 11}, {0, 15},
            {0, 12}, {0, 13}, {0, 15}, {1, 14}, {0, 15}, {6, 10}, {0, 15}, {0, 15}
    };

    public record GlyphQuad(
            float x0,
            float y0,
            float x1,
            float y1,
            float u0,
            float v0,
            float u1,
            float v1
    ) {
    }

    private final BufferedImage mojiTexture;
    private final int texWidth;
    private final int texHeight;

    public FontMojiRenderer(BufferedImage mojiTexture) {
        this.mojiTexture = mojiTexture;
        this.texWidth = mojiTexture.getWidth();
        this.texHeight = mojiTexture.getHeight();
    }

    public int getTexWidth() {
        return texWidth;
    }

    public int getTexHeight() {
        return texHeight;
    }

    /**
     * Loads and initializes the authentic font renderer directly from ROM/0/1.DAT.
     */
    public static FontMojiRenderer load(Path ffxiRoot) throws IOException {
        return new FontMojiRenderer(FontMojiGlyphMapper.loadMojiImage(ffxiRoot));
    }

    public BufferedImage getTexture() {
        return mojiTexture;
    }

    /**
     * Maps character to glyph index in font moji grid (matches FontMojiHelper.mapShiftJisToIndex).
     */
    public static int mapCharToIndex(char c) {
        return FontMojiGlyphMapper.mapCharToIndex(c);
    }

    /**
     * Calculates floating-point width of the first text line in pixels.
     */
    public float measureStringWidth(String text, float scale) {
        if (text == null || text.isEmpty() || scale <= 0.0f || !Float.isFinite(scale)) {
            return 0.0f;
        }
        float width = 0.0f;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\n') {
                break;
            }
            int index = mapCharToIndex(ch);
            if (index < 0) {
                continue;
            }
            int gw = (glyphMaxX(index) - glyphMinX(index)) + 1;
            width += (gw + 1) * scale;
        }
        return width;
    }

    /**
     * Computes screen-pixel quads and normalized texture coordinates for GPU text batching.
     */
    public List<GlyphQuad> layoutString(String text, float startX, float startY, float scale) {
        if (text == null || text.isEmpty() || scale <= 0.0f || !Float.isFinite(scale)
                || texWidth <= 0 || texHeight <= 0) {
            return List.of();
        }
        List<GlyphQuad> quads = new ArrayList<>(text.length());
        float curX = startX;
        float curY = startY;
        final int gh = 16;

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\n') {
                curX = startX;
                curY += 16.0f * scale;
                continue;
            }
            int index = mapCharToIndex(ch);
            if (index < 0) {
                continue;
            }
            int minX = glyphMinX(index);
            int maxX = glyphMaxX(index);
            int gw = (maxX - minX) + 1;
            int gx = (index % 64) * 16;
            int gy = (index / 64) * 16;

            if (ch != ' ' && gx + minX >= 0 && gx + minX + gw <= texWidth && gy >= 0 && gy + gh <= texHeight) {
                float u0 = (gx + minX) / (float) texWidth;
                float v0 = gy / (float) texHeight;
                float u1 = (gx + minX + gw) / (float) texWidth;
                float v1 = (gy + gh) / (float) texHeight;
                quads.add(new GlyphQuad(curX, curY, curX + gw * scale, curY + gh * scale, u0, v0, u1, v1));
            }
            curX += (gw + 1) * scale;
        }
        return quads;
    }

    /**
     * Packs the decoded atlas into top-to-bottom RGBA8888 bytes for OpenGL texture upload.
     */
    public byte[] toRgbaBytes() {
        int[] argb = new int[texWidth * texHeight];
        mojiTexture.getRGB(0, 0, texWidth, texHeight, argb, 0, texWidth);
        byte[] rgba = new byte[argb.length * 4];
        for (int i = 0; i < argb.length; i++) {
            int px = argb[i];
            int base = i * 4;
            rgba[base] = (byte) ((px >>> 16) & 0xFF);
            rgba[base + 1] = (byte) ((px >>> 8) & 0xFF);
            rgba[base + 2] = (byte) (px & 0xFF);
            rgba[base + 3] = (byte) ((px >>> 24) & 0xFF);
        }
        return rgba;
    }

    private static int glyphMinX(int index) {
        return index < CHAR_WIDTHS.length ? CHAR_WIDTHS[index][0] : 0;
    }

    private static int glyphMaxX(int index) {
        return index < CHAR_WIDTHS.length ? CHAR_WIDTHS[index][1] : 15;
    }

    /**
     * Renders authentic FFXI text string directly onto the destination image.
     */
    public void drawString(BufferedImage dest, String text, int startX, int startY, Color color, int scale) {
        FontMojiGlyphMapper.drawString(
                mojiTexture, texWidth, texHeight, CHAR_WIDTHS, dest, text, startX, startY, color, scale);
    }
}
