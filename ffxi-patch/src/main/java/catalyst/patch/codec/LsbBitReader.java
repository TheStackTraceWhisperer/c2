package catalyst.patch.codec;

/**
 * LSB-first bit stream reader prefixed by a 32-bit little-endian bit count.
 */
final class LsbBitReader {

  private final byte[] data;
  private final int bodyStart;
  private final long totalBits;
  private long bitPos;

  LsbBitReader(byte[] data, int offset, int length) throws PatchCodecException {
    if (offset < 0 || length < 4 || (long) offset + length > data.length) {
      throw new PatchCodecException("Bit stream too short: length=" + length);
    }
    this.data = data;
    this.bodyStart = offset + 4;
    long count = ((long) (data[offset] & 0xFF))
        | ((long) (data[offset + 1] & 0xFF) << 8)
        | ((long) (data[offset + 2] & 0xFF) << 16)
        | ((long) (data[offset + 3] & 0xFF) << 24);
    long availableBits = (long) (length - 4) * 8L;
    if (count > availableBits) {
      throw new PatchCodecException(
          "Bit stream truncated: expectedBits=" + count + ", availableBits=" + availableBits);
    }
    this.totalBits = count;
  }

  boolean hasMore() {
    return bitPos < totalBits;
  }

  int readBit() throws PatchCodecException {
    if (bitPos >= totalBits) {
      throw new PatchCodecException("Unexpected end of bit stream at bit " + bitPos);
    }
    int byteIndex = bodyStart + (int) (bitPos >>> 3);
    int shift = (int) (bitPos & 7L);
    bitPos++;
    return (data[byteIndex] >>> shift) & 1;
  }

  int readBits(int count) throws PatchCodecException {
    int value = 0;
    for (int i = 0; i < count; i++) {
      value |= (readBit() << i);
    }
    return value;
  }
}
