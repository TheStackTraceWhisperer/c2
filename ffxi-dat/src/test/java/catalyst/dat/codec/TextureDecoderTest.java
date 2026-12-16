package catalyst.dat.codec;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static catalyst.dat.codec.TextureTestFixtures.alphaBlock;
import static catalyst.dat.codec.TextureTestFixtures.colorBlock;
import static catalyst.dat.codec.TextureTestFixtures.concat;
import static catalyst.dat.codec.TextureTestFixtures.dxtDat;
import static catalyst.dat.codec.TextureTestFixtures.le32;
import static catalyst.dat.codec.TextureTestFixtures.px;
import static catalyst.dat.codec.TextureTestFixtures.resource;
import static org.assertj.core.api.Assertions.assertThat;

class TextureDecoderTest {

    // ------------------------------------------------------------------- DXT1

    @Test
    void dxt1FourColorBlock() {
        byte[] payload = colorBlock(0xF800, 0x001F, 0xE4, 0xFF, 0x00, 0x55);
        byte[] data = dxtDat(payload);
        byte[] rgba = TextureDecoder.decode(data, resource(0xA1, 4, 4, 0, "1TXD", data.length));

        assertThat(rgba).hasSize(4 * 4 * 4);
        assertThat(px(rgba, 4, 0, 0)).containsExactly(255, 0, 0, 255);
        assertThat(px(rgba, 4, 1, 0)).containsExactly(0, 0, 255, 255);
        assertThat(px(rgba, 4, 2, 0)).containsExactly(170, 0, 85, 255);
        assertThat(px(rgba, 4, 3, 0)).containsExactly(85, 0, 170, 255);
        for (int x = 0; x < 4; x++) {
            assertThat(px(rgba, 4, x, 1)).containsExactly(85, 0, 170, 255);
            assertThat(px(rgba, 4, x, 2)).containsExactly(255, 0, 0, 255);
            assertThat(px(rgba, 4, x, 3)).containsExactly(0, 0, 255, 255);
        }
    }

    @Test
    void dxt1ThreeColorModeHasTransparentIndex3() {
        byte[] payload = colorBlock(0x001F, 0xF800, 0xE4, 0, 0, 0);
        byte[] data = dxtDat(payload);
        byte[] rgba = TextureDecoder.decode(data, resource(0xA1, 4, 4, 0, "1TXD", data.length));

        assertThat(px(rgba, 4, 2, 0)).containsExactly(127, 0, 127, 255);
        assertThat(px(rgba, 4, 3, 0)).containsExactly(0, 0, 0, 0);
    }

    @Test
    void dxt1MultiBlockLayoutPlacesEachBlockAtCorrectGridCoordinates() {
        byte[] b00 = colorBlock(0xF800, 0x0000, 0x00, 0x00, 0x00, 0x00);
        byte[] b10 = colorBlock(0x07E0, 0x0000, 0x00, 0x00, 0x00, 0x00);
        byte[] b01 = colorBlock(0x001F, 0x0000, 0x00, 0x00, 0x00, 0x00);
        byte[] b11 = colorBlock(0xFFFF, 0x0000, 0x00, 0x00, 0x00, 0x00);

        byte[] data = dxtDat(concat(b00, b10, b01, b11));
        byte[] rgba = TextureDecoder.decode(data, resource(0xA1, 8, 8, 0, "1TXD", data.length));
        assertThat(rgba).hasSize(8 * 8 * 4);
        assertThat(px(rgba, 8, 1, 1)).containsExactly(255, 0, 0, 255);
        assertThat(px(rgba, 8, 6, 2)).containsExactly(0, 255, 0, 255);
        assertThat(px(rgba, 8, 2, 5)).containsExactly(0, 0, 255, 255);
        assertThat(px(rgba, 8, 7, 7)).containsExactly(255, 255, 255, 255);
    }

    @Test
    void dxt1NonMultipleOfFourDimensionsAreCropped() {
        byte[] payload = colorBlock(0xF800, 0x001F, 0, 0, 0, 0);
        byte[] data = dxtDat(payload);
        byte[] out = TextureDecoder.decode(data, resource(0xA1, 3, 2, 0, "1TXD", data.length));
        assertThat(out).hasSize(3 * 2 * 4);
        assertThat(px(out, 3, 2, 1)).containsExactly(255, 0, 0, 255);
    }

    // ------------------------------------------------------------------- DXT3

    @Test
    void dxt3AlphaRowOrderAndMaxAlpha() {
        byte[] alpha = {(byte) 0xFF, (byte) 0xFF, 0x00, 0x00, (byte) 0x88, (byte) 0x88, 0x10, 0x32};
        byte[] payload = concat(alpha, colorBlock(0xFFFF, 0xFFFF, 0, 0, 0, 0));
        byte[] data = dxtDat(payload);
        byte[] rgba = TextureDecoder.decode(data, resource(0xA1, 4, 4, 0, "3TXD", data.length));

        assertThat(rgba).hasSize(64);
        for (int x = 0; x < 4; x++) {
            assertThat(px(rgba, 4, x, 0)[3]).as("row0 alpha 0xF -> 255").isEqualTo(255);
            assertThat(px(rgba, 4, x, 1)[3]).as("row1 alpha 0").isEqualTo(0);
            assertThat(px(rgba, 4, x, 2)[3]).as("row2 alpha 8").isEqualTo(8 * 255 / 15);
            assertThat(px(rgba, 4, x, 3)[3]).as("row3 col " + x).isEqualTo(x * 255 / 15);
        }
        assertThat(px(rgba, 4, 0, 0)).startsWith(255, 255, 255);
    }

    @Test
    void dxt3EveryNibbleMapsToItsOwnPixel() {
        long bits = 0;
        for (int i = 0; i < 16; i++) {
            bits |= ((long) i) << (4 * i);
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        le32(o, (int) bits);
        le32(o, (int) (bits >>> 32));
        byte[] payload = concat(o.toByteArray(), colorBlock(0, 0, 0, 0, 0, 0));
        byte[] data = dxtDat(payload);
        byte[] rgba = TextureDecoder.decode(data, resource(0xA1, 4, 4, 0, "3TXD", data.length));
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                int nibble = r * 4 + c;
                assertThat(px(rgba, 4, c, r)[3]).isEqualTo(nibble * 255 / 15);
            }
        }
    }

    // ------------------------------------------------------------------- DXT5

    @Test
    void dxt5EightInterpolatedAlphas() {
        byte[] alpha = alphaBlock(255, 0, idx -> idx % 8);
        byte[] payload = concat(alpha, colorBlock(0xFFFF, 0xFFFF, 0, 0, 0, 0));
        byte[] data = dxtDat(payload);
        byte[] rgba = TextureDecoder.decode(data, resource(0xA1, 4, 4, 0, "5TXD", data.length));

        int[] expected = {255, 0, 218, 182, 145, 109, 72, 36};
        for (int i = 0; i < 16; i++) {
            assertThat(px(rgba, 4, i % 4, i / 4)[3]).as("pixel " + i).isEqualTo(expected[i % 8]);
        }
        assertThat(px(rgba, 4, 0, 0)).startsWith(255, 255, 255);
    }

    @Test
    void dxt5SixInterpolatedAlphasWithZeroAndOpaqueEndpoints() {
        byte[] alpha = alphaBlock(100, 200, idx -> idx % 8);
        byte[] payload = concat(alpha, colorBlock(0xFFFF, 0xFFFF, 0, 0, 0, 0));
        byte[] data = dxtDat(payload);
        byte[] rgba = TextureDecoder.decode(data, resource(0xA1, 4, 4, 0, "5TXD", data.length));

        int[] expected = {100, 200, 120, 140, 160, 180, 0, 255};
        for (int i = 0; i < 16; i++) {
            assertThat(px(rgba, 4, i % 4, i / 4)[3]).as("pixel " + i).isEqualTo(expected[i % 8]);
        }
    }

    @Test
    void dxt5ColourBlockAlwaysUsesFourColourMode() {
        byte[] payload = concat(alphaBlock(255, 255, idx -> 0), colorBlock(0x001F, 0xF800, 0xE4, 0, 0, 0));
        byte[] data = dxtDat(payload);
        byte[] rgba = TextureDecoder.decode(data, resource(0xA1, 4, 4, 0, "5TXD", data.length));
        assertThat(px(rgba, 4, 2, 0)).containsExactly(85, 0, 170, 255);
        assertThat(px(rgba, 4, 3, 0)).containsExactly(170, 0, 85, 255);
    }
}
