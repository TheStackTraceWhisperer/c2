package catalyst.patch.protocol;

import catalyst.patch.codec.PatchCodecException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PolpFrameCodecTest {

  @Test
  void roundTripsValidFrame() throws IOException {
    byte[] payload = "W20\u00000001".getBytes(StandardCharsets.US_ASCII);
    byte[] encoded = PolpFrameCodec.encode(PolpFrameKind.HELLO, payload);

    PolpFrame decoded = PolpFrameCodec.readFrame(new ByteArrayInputStream(encoded));
    assertThat(decoded.kind()).isEqualTo(PolpFrameKind.HELLO);
    assertThat(decoded.body()).isEqualTo(payload);
  }

  @Test
  void rejectsChecksumMismatchAndBadMagic() {
    byte[] encoded = PolpFrameCodec.encode(PolpFrameKind.VERSION, new byte[] {1, 2, 3, 4});
    byte[] badChecksum = encoded.clone();
    badChecksum[5] ^= 0x01;
    assertThatThrownBy(() -> PolpFrameCodec.readFrame(new ByteArrayInputStream(badChecksum)))
        .isInstanceOf(PatchCodecException.class)
        .hasMessageContaining("checksum");

    byte[] badMagic = encoded.clone();
    badMagic[8] = 'X';
    assertThatThrownBy(() -> PolpFrameCodec.readFrame(new ByteArrayInputStream(badMagic)))
        .isInstanceOf(PatchCodecException.class)
        .hasMessageContaining("magic");
  }

  @Test
  void versionOrderingComparesBase37Stamps() {
    assertThat(VersionOrdering.isUpToDate("30261102_0", "30261102_0")).isTrue();
    assertThat(VersionOrdering.isUpToDate("30261102_0", "30261102_1")).isTrue();
    assertThat(VersionOrdering.isUpToDate("30261102_1", "30261102_0")).isFalse();
    assertThat(VersionOrdering.isUpToDate("30261102_A", "30261102_9")).isFalse();
    assertThat(VersionOrdering.isUpToDate("30261102_0", "")).isFalse();
    assertThat(VersionOrdering.isUpToDate("30261102_0", "30261102_00")).isFalse();
  }
}
