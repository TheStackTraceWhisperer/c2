package catalyst.patch.codec;

/**
 * Decodes PlayOnline {@code .olc} delta patches against an existing base file.
 */
public final class OlcDecoder {

  private OlcDecoder() {}

  public static byte[] decode(byte[] base, byte[] delta) throws PatchCodecException {
    LsbBitReader bits = new LsbBitReader(delta, 0, delta.length);
    ByteAccumulator out = new ByteAccumulator(Math.max(16, base.length));
    while (bits.hasMore()) {
      if (bits.readBit() == 0) {
        out.append((byte) bits.readBits(8));
      } else if (bits.readBit() == 0) {
        int distance = bits.readBits(16);
        int copyLen = bits.readBits(8);
        out.appendBackReference(distance, copyLen);
      } else {
        short signedOffset = (short) bits.readBits(16);
        int copyLen = bits.readBits(8);
        long start = (long) out.size() + signedOffset;
        if (start < 0 || start + copyLen > base.length) {
          throw new PatchCodecException(
              "Delta base copy out of bounds: start=" + start + ", len=" + copyLen
                  + ", baseLen=" + base.length);
        }
        out.appendSlice(base, (int) start, copyLen);
      }
    }
    return out.toByteArray();
  }
}
