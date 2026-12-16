package catalyst.dat.parser;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ModelInfoParserTest {

    @Test
    @DisplayName("parseSizeInfo ignores null and short buffers cleanly")
    void testParseSizeInfoEmptyGuards() {
        assertThat(ModelInfoParser.parseSizeInfo(null))
                .containsExactly(0xFF, 0xFF, 0xFF, 0xFF);
        assertThat(ModelInfoParser.parseSizeInfo(new byte[16]))
                .containsExactly(0xFF, 0xFF, 0xFF, 0xFF);
    }

    @Test
    @DisplayName("mergeSizeInfo uses first-file-wins while preferSizeInfo lets variant override base")
    void testMergeAndPreferSizeInfo() {
        int[] dest = new int[]{0xFF, 95, 0xFF, 0xFF};
        int[] fallback = new int[]{90, 100, 105, 106};
        ModelInfoParser.mergeSizeInfo(dest, fallback);
        assertThat(dest).containsExactly(90, 95, 105, 106);

        int[] preferred = new int[]{0xFF, 87, 0xFF, 110};
        ModelInfoParser.preferSizeInfo(dest, preferred);
        assertThat(dest).containsExactly(90, 87, 105, 110);
    }

    @Test
    @DisplayName("resolveScale maps valid percentages and guards UNSET, sentinel (<10), and out-of-range indices")
    void testResolveScaleEdgeCases() {
        int[] info = new int[]{82, 87, 92, 0};
        assertThat(ModelInfoParser.resolveScale(info, 0)).isCloseTo(0.82f, within(1e-5f));
        assertThat(ModelInfoParser.resolveScale(info, 1)).isCloseTo(0.87f, within(1e-5f));
        assertThat(ModelInfoParser.resolveScale(info, 2)).isCloseTo(0.92f, within(1e-5f));
        // Slot 3 for playable races carries mount-rider variant index (0/1), not a percentage scale
        assertThat(ModelInfoParser.resolveScale(info, 3)).isCloseTo(1.00f, within(1e-5f));

        assertThat(ModelInfoParser.resolveScale(new int[]{0xFF, 0xFF, 0xFF, 0xFF}, 1)).isCloseTo(1.00f, within(1e-5f));
        assertThat(ModelInfoParser.resolveScale(info, -1)).isCloseTo(1.00f, within(1e-5f));
        assertThat(ModelInfoParser.resolveScale(info, 4)).isCloseTo(1.00f, within(1e-5f));
        assertThat(ModelInfoParser.resolveScale(null, 1)).isCloseTo(1.00f, within(1e-5f));
    }
}
