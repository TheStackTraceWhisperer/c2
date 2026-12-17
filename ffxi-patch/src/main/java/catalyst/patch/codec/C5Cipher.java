package catalyst.patch.codec;

import java.util.Arrays;
import java.util.Optional;

/**
 * PlayOnline {@code *5}-chain block cipher used for {@code patch.ver}.
 */
final class C5Cipher {

  private static final int KEY_WORDS = 32;
  private static final int BLOCK_SIZE = 8;
  private static final long OFFSET_MASK = 0xa165_2347L;

  private final long[] words;
  private int pos;
  private int ck;

  private C5Cipher(byte[] key8) {
    int k0 = readLe32(key8, 0);
    int k1 = readLe32(key8, 4);
    byte[] seed = new byte[BLOCK_SIZE];
    writeLe32(seed, 0, Integer.rotateLeft(k1, 16));
    writeLe32(seed, 4, Integer.rotateLeft(k0, 8));
    seed[0] = (byte) ((seed[0] & 0xFF) + 0x45);
    for (int i = 1; i < BLOCK_SIZE; i++) {
      int t = ((seed[i] & 0xFF) + (seed[i - 1] & 0xFF) - 0x2c) & 0xFF;
      seed[i] = (byte) ((((seed[i - 1] & 0xFF) << 2) & 0xFF) ^ t ^ 0x45);
    }
    this.words = new long[KEY_WORDS];
    this.words[0] = readLe64(seed, 0);
    for (int i = 1; i < KEY_WORDS; i++) {
      this.words[i] = this.words[i - 1] * 5L;
    }
  }

  static byte[] encrypt(byte[] key8, byte[] data) {
    C5Cipher cipher = new C5Cipher(key8);
    int blocks = (data.length + BLOCK_SIZE - 1) / BLOCK_SIZE;
    byte[] out = new byte[(blocks + 1) * BLOCK_SIZE];
    int outPos = 0;
    byte[] blk = new byte[BLOCK_SIZE];
    for (int off = 0; off < data.length; off += BLOCK_SIZE) {
      Arrays.fill(blk, (byte) 0);
      int copyLen = Math.min(BLOCK_SIZE, data.length - off);
      System.arraycopy(data, off, blk, 0, copyLen);
      cipher.encryptBlock(blk, out, outPos);
      outPos += BLOCK_SIZE;
    }
    byte[] tag = new byte[BLOCK_SIZE];
    writeLe32(tag, 0, data.length);
    writeLe32(tag, 4, cipher.ck);
    cipher.encryptBlock(tag, out, outPos);
    return out;
  }

  static Optional<byte[]> decrypt(byte[] key8, byte[] coded) {
    if (coded.length < BLOCK_SIZE || coded.length % BLOCK_SIZE != 0) {
      return Optional.empty();
    }
    C5Cipher cipher = new C5Cipher(key8);
    int bodyLen = coded.length - BLOCK_SIZE;
    byte[] out = new byte[bodyLen];
    for (int off = 0; off < bodyLen; off += BLOCK_SIZE) {
      cipher.decryptBlock(coded, off, out, off);
    }
    int expectedCk = cipher.ck;
    byte[] tagOut = new byte[BLOCK_SIZE];
    cipher.decryptBlock(coded, bodyLen, tagOut, 0);
    return (readLe32(tagOut, 4) == expectedCk) ? Optional.of(out) : Optional.empty();
  }

  private void encryptBlock(byte[] blk, byte[] out, int outOff) {
    ck += (blk[0] & 0xFF) + (blk[4] & 0xFF);
    long w = words[(pos >>> 3) & 31];
    long lo = Integer.toUnsignedLong(readLe32(blk, 0));
    long hi = Integer.toUnsignedLong(readLe32(blk, 4));
    long v = ((hi | (lo << 32)) ^ w) ^ (posMask(pos) + OFFSET_MASK);
    v += w;
    int sub = byteSum(w) + BLOCK_SIZE * 0x88;
    int chain = ((pos >>> 3) ^ 0x45) & 0xFF;
    for (int i = 0; i < BLOCK_SIZE; i++) {
      int x = (int) ((v >>> (i * 8)) & 0xFFL);
      chain ^= ((x + sub) & 0xFF);
      out[outOff + i] = (byte) chain;
    }
    pos += BLOCK_SIZE;
  }

  private void decryptBlock(byte[] in, int inOff, byte[] out, int outOff) {
    long w = words[(pos >>> 3) & 31];
    int sub = byteSum(w) + BLOCK_SIZE * 0x88;
    int prev = ((pos >>> 3) ^ 0x45) & 0xFF;
    byte[] xBytes = new byte[BLOCK_SIZE];
    for (int i = 0; i < BLOCK_SIZE; i++) {
      int c = in[inOff + i] & 0xFF;
      xBytes[i] = (byte) ((c ^ prev) - sub);
      prev = c;
    }
    long v = ((readLe64(xBytes, 0) - w) ^ (posMask(pos) + OFFSET_MASK)) ^ w;
    writeLe32(out, outOff, (int) (v >>> 32));
    writeLe32(out, outOff + 4, (int) v);
    ck += (out[outOff] & 0xFF) + (out[outOff + 4] & 0xFF);
    pos += BLOCK_SIZE;
  }

  private static long posMask(int pos) {
    long p = Integer.toUnsignedLong(pos);
    long c = p;
    for (int i = 0; i < 3; i++) {
      c = (c << 10) | p;
    }
    return c;
  }

  private static int byteSum(long w) {
    int s = 0;
    for (int i = 0; i < BLOCK_SIZE; i++) {
      s += (int) ((w >>> (i * 8)) & 0xFFL);
    }
    return s;
  }

  private static int readLe32(byte[] bytes, int off) {
    return (bytes[off] & 0xFF)
        | ((bytes[off + 1] & 0xFF) << 8)
        | ((bytes[off + 2] & 0xFF) << 16)
        | ((bytes[off + 3] & 0xFF) << 24);
  }

  private static long readLe64(byte[] bytes, int off) {
    return (bytes[off] & 0xFFL)
        | ((bytes[off + 1] & 0xFFL) << 8)
        | ((bytes[off + 2] & 0xFFL) << 16)
        | ((bytes[off + 3] & 0xFFL) << 24)
        | ((bytes[off + 4] & 0xFFL) << 32)
        | ((bytes[off + 5] & 0xFFL) << 40)
        | ((bytes[off + 6] & 0xFFL) << 48)
        | ((bytes[off + 7] & 0xFFL) << 56);
  }

  private static void writeLe32(byte[] bytes, int off, int value) {
    bytes[off] = (byte) value;
    bytes[off + 1] = (byte) (value >>> 8);
    bytes[off + 2] = (byte) (value >>> 16);
    bytes[off + 3] = (byte) (value >>> 24);
  }
}
