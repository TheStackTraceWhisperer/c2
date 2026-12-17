package catalyst.patch.codec;

import java.util.Arrays;

/**
 * Growable byte buffer supporting indexed back-reference and slice copies without intermediate copies.
 */
final class ByteAccumulator {

  private byte[] buffer;
  private int size;

  ByteAccumulator(int initialCapacity) {
    this.buffer = new byte[Math.max(16, initialCapacity)];
  }

  int size() {
    return size;
  }

  void append(byte b) {
    ensureCapacity(size + 1);
    buffer[size++] = b;
  }

  void appendBackReference(int distance, int length) throws PatchCodecException {
    if (distance <= 0 || distance > size) {
      throw new PatchCodecException(
          "Back-reference distance out of range: distance=" + distance + ", outputSize=" + size);
    }
    ensureCapacity(size + length);
    for (int i = 0; i < length; i++) {
      buffer[size] = buffer[size - distance];
      size++;
    }
  }

  void appendSlice(byte[] source, int offset, int length) throws PatchCodecException {
    if (offset < 0 || length < 0 || (long) offset + length > source.length) {
      throw new PatchCodecException(
          "Source slice out of bounds: offset=" + offset + ", length=" + length
              + ", sourceLength=" + source.length);
    }
    ensureCapacity(size + length);
    System.arraycopy(source, offset, buffer, size, length);
    size += length;
  }

  byte[] toByteArray() {
    return Arrays.copyOf(buffer, size);
  }

  private void ensureCapacity(int required) {
    if (required <= buffer.length) {
      return;
    }
    int next = Math.max(required, buffer.length << 1);
    buffer = Arrays.copyOf(buffer, next);
  }
}
