package catalyst.patch.codec;

/**
 * Decodes PlayOnline {@code .slc} LZSS-style streams (literals and output back-references).
 */
public final class SlcDecoder {

  private SlcDecoder() {}

  public static byte[] decode(byte[] data) throws PatchCodecException {
    return decode(data, 0, data.length);
  }

  public static byte[] decode(byte[] data, int offset, int length) throws PatchCodecException {
    LsbBitReader bits = new LsbBitReader(data, offset, length);
    ByteAccumulator out = new ByteAccumulator(Math.max(16, length * 2));
    while (bits.hasMore()) {
      if (bits.readBit() == 0) {
        out.append((byte) bits.readBits(8));
      } else {
        int distance = bits.readBits(16);
        int copyLen = bits.readBits(8);
        out.appendBackReference(distance, copyLen);
      }
    }
    return out.toByteArray();
  }
}
