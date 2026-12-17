package catalyst.patch.sync;

import java.io.ByteArrayOutputStream;

/**
 * Test utility producing valid LSB-first {@code .slc} and {@code .olc} streams.
 */
final class SlcTestEncoder {

  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private int currentByte;
  private int bitInByte;
  private int totalBits;

  void writeBit(int bit) {
    if ((bit & 1) != 0) {
      currentByte |= (1 << bitInByte);
    }
    bitInByte++;
    totalBits++;
    if (bitInByte == 8) {
      bytes.write(currentByte);
      currentByte = 0;
      bitInByte = 0;
    }
  }

  void writeBits(int value, int count) {
    for (int i = 0; i < count; i++) {
      writeBit((value >>> i) & 1);
    }
  }

  byte[] finish() {
    if (bitInByte > 0) {
      bytes.write(currentByte);
      currentByte = 0;
      bitInByte = 0;
    }
    byte[] body = bytes.toByteArray();
    byte[] out = new byte[4 + body.length];
    out[0] = (byte) totalBits;
    out[1] = (byte) (totalBits >>> 8);
    out[2] = (byte) (totalBits >>> 16);
    out[3] = (byte) (totalBits >>> 24);
    System.arraycopy(body, 0, out, 4, body.length);
    return out;
  }

  static byte[] encodeSlcLiterals(byte[] raw) {
    SlcTestEncoder enc = new SlcTestEncoder();
    for (byte b : raw) {
      enc.writeBit(0);
      enc.writeBits(b & 0xFF, 8);
    }
    return enc.finish();
  }
}
