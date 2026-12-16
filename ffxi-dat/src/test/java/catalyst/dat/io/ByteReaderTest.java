package catalyst.dat.io;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.assertj.core.api.Assertions.assertThat;

class ByteReaderTest {

    @Test
    @DisplayName("Should read unsigned 8-bit integers")
    void testRead8() {
        byte[] data = new byte[]{(byte) 0xFF, (byte) 0x7F, 0x00};
        ByteReader reader = new ByteReader(data);

        assertThat(reader.next8()).isEqualTo(255);
        assertThat((byte) reader.next8()).isEqualTo((byte) 0x7F);
        assertThat(reader.next8()).isEqualTo(0);
        assertThat(reader.hasMore()).isFalse();
    }

    @Test
    @DisplayName("Should read little-endian 16-bit and 32-bit integers")
    void testRead16And32() {
        byte[] data = new byte[]{
                0x01, 0x02,             // 16-bit: 0x0201 = 513
                0x04, 0x03, 0x02, 0x01  // 32-bit: 0x01020304 = 16909060
        };
        ByteReader reader = new ByteReader(data);

        assertThat(reader.next16()).isEqualTo(513);
        assertThat(reader.next32()).isEqualTo(0x01020304);
    }

    @Test
    @DisplayName("Should read IEEE 754 little-endian floats")
    void testReadFloat() {
        ByteBuffer buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        buf.putFloat(12.345f);
        ByteReader reader = new ByteReader(buf.array());

        assertThat(reader.nextFloat()).isEqualTo(12.345f);
    }

    @Test
    @DisplayName("Should read fixed and zero-terminated strings")
    void testReadStrings() {
        byte[] data = "zone\0extra_bytes\0".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ByteReader reader = new ByteReader(data);

        assertThat(reader.nextString(4)).isEqualTo("zone");
        reader.setPosition(0);
        assertThat(reader.nextZeroTerminatedString()).isEqualTo("zone");
        assertThat(reader.nextZeroTerminatedString()).isEqualTo("extra_bytes");
    }

    @Test
    @DisplayName("Should align position to 16-byte boundary")
    void testAlignment() {
        byte[] data = new byte[32];
        ByteReader reader = new ByteReader(data);

        reader.next8();
        reader.align0x10();
        assertThat(reader.getPosition()).isEqualTo(16);

        reader.align0x10();
        assertThat(reader.getPosition()).isEqualTo(16);
    }

    @Test
    @DisplayName("Should slice sub-buffers independently")
    void testSubBuffer() {
        byte[] data = new byte[]{0, 1, 2, 3, 4, 5, 6, 7};
        ByteReader reader = new ByteReader(data);

        ByteReader slice = new ByteReader(reader.subBuffer(2, 4));
        assertThat(slice.remaining()).isEqualTo(4);
        assertThat(slice.next8()).isEqualTo(2);
        assertThat(slice.next8()).isEqualTo(3);
        assertThat(reader.getPosition()).isZero();
    }
}
