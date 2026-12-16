package catalyst.dat.codec;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import static catalyst.dat.codec.TextureTestFixtures.SECTION_START;
import static catalyst.dat.codec.TextureTestFixtures.dat;
import static catalyst.dat.codec.TextureTestFixtures.dxtDat;
import static catalyst.dat.codec.TextureTestFixtures.le32;
import static catalyst.dat.codec.TextureTestFixtures.palettePayload;
import static catalyst.dat.codec.TextureTestFixtures.px;
import static catalyst.dat.codec.TextureTestFixtures.resource;
import static org.assertj.core.api.Assertions.assertThat;

class TextureDecoderPaletteTest {

    @Test
    void palette0x91DecodesAndFlipsVertically() {
        int[] palette = {0xFF112233, 0x80445566, 0x00778899};
        byte[] data = dat(0, palettePayload(0, palette, new byte[]{0, 1, 2, 0}));
        byte[] rgba = TextureDecoder.decode(data, resource(0x91, 2, 2, 8, "", data.length));

        assertThat(rgba).hasSize(16);
        assertThat(px(rgba, 2, 0, 0)).containsExactly(0x77, 0x88, 0x99, 0x00);
        assertThat(px(rgba, 2, 1, 0)).containsExactly(0x11, 0x22, 0x33, 0xFF);
        assertThat(px(rgba, 2, 0, 1)).containsExactly(0x11, 0x22, 0x33, 0xFF);
        assertThat(px(rgba, 2, 1, 1)).containsExactly(0x44, 0x55, 0x66, 0x80);
    }

    @Test
    void paletteAlt0xB1With8BitSkipsPrefixThenReadsPalette() {
        int[] palette = {0xFFAABBCC, 0xFF010203};
        byte[] data = dat(0, palettePayload(4, palette, new byte[]{1, 0}));
        byte[] rgba = TextureDecoder.decode(data, resource(0xB1, 2, 1, 8, "", data.length));

        assertThat(px(rgba, 2, 0, 0)).containsExactly(0x01, 0x02, 0x03, 0xFF);
        assertThat(px(rgba, 2, 1, 0)).containsExactly(0xAA, 0xBB, 0xCC, 0xFF);
    }

    @Test
    void paletteAlt0xB1With32BitSkipsFourBytePrefixBeforeDirectBgra() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        le32(o, 0xDEADBEEF);
        le32(o, 0x80102030);
        le32(o, 0xFF405060);
        byte[] data = dat(0, o.toByteArray());
        byte[] rgba = TextureDecoder.decode(data, resource(0xB1, 2, 1, 32, "", data.length));

        assertThat(rgba).isNotNull();
        assertThat(px(rgba, 2, 0, 0)).containsExactly(0x10, 0x20, 0x30, 0x80);
        assertThat(px(rgba, 2, 1, 0)).containsExactly(0x40, 0x50, 0x60, 0xFF);
    }

    @Test
    void palette0x91With32BitHasNoPrefix() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        le32(o, 0x80102030);
        byte[] data = dat(0, o.toByteArray());
        byte[] rgba = TextureDecoder.decode(data, resource(0x91, 1, 1, 32, "", data.length));
        assertThat(px(rgba, 1, 0, 0)).containsExactly(0x10, 0x20, 0x30, 0x80);
    }

    @Test
    void truncatedDataReturnsNullInsteadOfThrowing() {
        byte[] full = dxtDat(new byte[4 * 8]);
        byte[] truncated = Arrays.copyOf(full, full.length - 1);
        assertThat(TextureDecoder.decode(truncated, resource(0xA1, 8, 8, 0, "1TXD", truncated.length))).isNull();

        byte[] pal = dat(0, new byte[100]);
        assertThat(TextureDecoder.decode(pal, resource(0x91, 4, 4, 8, "", pal.length))).isNull();

        byte[] direct = dat(0, new byte[7]);
        assertThat(TextureDecoder.decode(direct, resource(0xB1, 2, 1, 32, "", direct.length))).isNull();

        byte[] tiny = new byte[SECTION_START + 0x10 + 5];
        assertThat(TextureDecoder.decode(tiny, resource(0x91, 2, 2, 8, "", tiny.length))).isNull();
    }

    @Test
    void absurdDimensionsOnSmallDataReturnNullWithoutAllocating() {
        byte[] data = dxtDat(new byte[8]);
        assertThat(TextureDecoder.decode(data, resource(0xA1, 30000, 30000, 0, "1TXD", data.length))).isNull();
        assertThat(TextureDecoder.decode(data, resource(0xA1, Integer.MAX_VALUE, Integer.MAX_VALUE, 0, "1TXD", data.length)))
                .isNull();
    }

    @Test
    void unsupportedTypesAndArgumentsReturnNull() {
        byte[] data = dxtDat(new byte[16]);
        assertThat(TextureDecoder.decode(data, resource(0xA1, 4, 4, 0, "9TXD", data.length))).isNull();
        assertThat(TextureDecoder.decode(data, resource(0x42, 4, 4, 0, "", data.length))).isNull();
        assertThat(TextureDecoder.decode(null, resource(0xA1, 4, 4, 0, "1TXD", 10))).isNull();
        assertThat(TextureDecoder.decode(data, null)).isNull();
        assertThat(TextureDecoder.decode(data, resource(0xA1, 0, 4, 0, "1TXD", data.length))).isNull();
    }
}
