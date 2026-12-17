package catalyst.patch.codec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.DeflaterOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PatchCodecTest {

  @Test
  void slcDecodesLiteralsAndOverlappingBackReferences() throws IOException {
    // 'A', 'B', then back-reference distance=2, length=5 -> "ABABABA"
    BitBuilder bits = new BitBuilder();
    bits.writeBit(0);
    bits.writeBits('A', 8);
    bits.writeBit(0);
    bits.writeBits('B', 8);
    bits.writeBit(1);
    bits.writeBits(2, 16);
    bits.writeBits(5, 8);

    byte[] decoded = SlcDecoder.decode(bits.build());
    assertThat(new String(decoded, StandardCharsets.US_ASCII)).isEqualTo("ABABABA");
  }

  @Test
  void slcRejectsInvalidBackReferenceDistance() {
    BitBuilder bits = new BitBuilder();
    bits.writeBit(1);
    bits.writeBits(4, 16);
    bits.writeBits(2, 8);

    assertThatThrownBy(() -> SlcDecoder.decode(bits.build()))
        .isInstanceOf(PatchCodecException.class);
  }

  @Test
  void olcDecodesBaseCopiesOutputBackRefsAndLiterals() throws IOException {
    byte[] base = "0123456789".getBytes(StandardCharsets.US_ASCII);
    // out starts empty:
    // 1) base copy (1,1) offset=+2, len=4 -> "2345" (outSize=4)
    // 2) literal '!' -> "2345!" (outSize=5)
    // 3) output back-ref (1,0) dist=3, len=2 -> "45" -> "2345!45" (outSize=7)
    // 4) base copy (1,1) signed offset=-1 (from outSize 7 -> base index 6), len=3 -> "678"
    BitBuilder bits = new BitBuilder();
    bits.writeBit(1);
    bits.writeBit(1);
    bits.writeBits(2, 16);
    bits.writeBits(4, 8);

    bits.writeBit(0);
    bits.writeBits('!', 8);

    bits.writeBit(1);
    bits.writeBit(0);
    bits.writeBits(3, 16);
    bits.writeBits(2, 8);

    bits.writeBit(1);
    bits.writeBit(1);
    bits.writeBits(0xFFFF, 16);
    bits.writeBits(3, 8);

    byte[] decoded = OlcDecoder.decode(base, bits.build());
    assertThat(new String(decoded, StandardCharsets.US_ASCII)).isEqualTo("2345!45678");
  }

  @Test
  void directPayloadSupportsStoredZlibAndSlc() throws IOException {
    byte[] sample = "ffxi-patch-payload".getBytes(StandardCharsets.US_ASCII);

    byte[] stored = new byte[1 + sample.length];
    stored[0] = 1;
    System.arraycopy(sample, 0, stored, 1, sample.length);
    assertThat(DirectPayloadDecoder.decode(stored)).isEqualTo(sample);

    ByteArrayOutputStream zlibOut = new ByteArrayOutputStream();
    zlibOut.write(3);
    try (DeflaterOutputStream def = new DeflaterOutputStream(zlibOut)) {
      def.write(sample);
    }
    assertThat(DirectPayloadDecoder.decode(zlibOut.toByteArray())).isEqualTo(sample);

    BitBuilder slc = new BitBuilder();
    for (byte b : sample) {
      slc.writeBit(0);
      slc.writeBits(b & 0xFF, 8);
    }
    byte[] slcRaw = slc.build();
    byte[] slcPayload = new byte[1 + slcRaw.length];
    slcPayload[0] = 0;
    System.arraycopy(slcRaw, 0, slcPayload, 1, slcRaw.length);
    assertThat(DirectPayloadDecoder.decode(slcPayload)).isEqualTo(sample);
  }

  @Test
  void fileSignatureMatchesSignedBytesAndStreamedFile(@TempDir Path tempDir) throws IOException {
    byte[] data = new byte[] {(byte) 0xFF, 0x01, (byte) 0x80, 0x7F};
    // signed sum: -1 + 1 - 128 + 127 = -1
    FileSignature memSig = FileSignature.of(data);
    Path file = tempDir.resolve("sig.bin");
    Files.write(file, data);
    FileSignature diskSig = FileSignature.ofFile(file);

    assertThat(memSig.length()).isEqualTo(4L);
    assertThat(memSig.signedByteSum()).isEqualTo(-1);
    assertThat(diskSig).isEqualTo(memSig);
  }

  private static final class BitBuilder {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private int cur;
    private int bitIdx;
    private int totalBits;

    void writeBit(int bit) {
      if ((bit & 1) != 0) {
        cur |= (1 << bitIdx);
      }
      bitIdx++;
      totalBits++;
      if (bitIdx == 8) {
        out.write(cur);
        cur = 0;
        bitIdx = 0;
      }
    }

    void writeBits(int val, int count) {
      for (int i = 0; i < count; i++) {
        writeBit((val >>> i) & 1);
      }
    }

    byte[] build() {
      if (bitIdx > 0) {
        out.write(cur);
        cur = 0;
        bitIdx = 0;
      }
      byte[] body = out.toByteArray();
      byte[] full = new byte[4 + body.length];
      full[0] = (byte) totalBits;
      full[1] = (byte) (totalBits >>> 8);
      full[2] = (byte) (totalBits >>> 16);
      full[3] = (byte) (totalBits >>> 24);
      System.arraycopy(body, 0, full, 4, body.length);
      return full;
    }
  }
}
