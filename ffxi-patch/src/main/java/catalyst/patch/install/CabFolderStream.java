package catalyst.patch.install;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Sequential uncompressed stream over one Microsoft CAB folder (Stored or MSZIP compression).
 */
final class CabFolderStream extends InputStream {

  private static final int COMPRESSION_STORED = 0;
  private static final int COMPRESSION_MSZIP = 1;
  private static final int DICT_MAX = 0x8000;

  private final InputStream source;
  private final int dataReserve;
  private final int compression;
  private final Inflater inflater = new Inflater(true);
  private final byte[] dict = new byte[DICT_MAX];
  private int blocksLeft;
  private int dictLen;
  private byte[] block = new byte[0];
  private int pos;

  CabFolderStream(InputStream source, int blocksLeft, int dataReserve, int compression) {
    this.source = source;
    this.blocksLeft = blocksLeft;
    this.dataReserve = dataReserve;
    this.compression = compression;
  }

  @Override
  public int read() throws IOException {
    byte[] one = new byte[1];
    int n = read(one, 0, 1);
    return n < 0 ? -1 : (one[0] & 0xFF);
  }

  @Override
  public int read(byte[] dst, int off, int len) throws IOException {
    if (len == 0) {
      return 0;
    }
    while (pos >= block.length) {
      if (!loadNextBlock()) {
        return -1;
      }
    }
    int copy = Math.min(len, block.length - pos);
    System.arraycopy(block, pos, dst, off, copy);
    pos += copy;
    return copy;
  }

  @Override
  public void close() {
    inflater.end();
  }

  private boolean loadNextBlock() throws IOException {
    if (blocksLeft <= 0) {
      return false;
    }
    blocksLeft--;
    byte[] hdr = readExact(8);
    int packed = u16le(hdr, 4);
    int unpacked = u16le(hdr, 6);
    if (dataReserve > 0) {
      readExact(dataReserve);
    }
    byte[] data = readExact(packed);
    pos = 0;
    if (compression == COMPRESSION_STORED) {
      block = data;
      return true;
    }
    if (compression == COMPRESSION_MSZIP) {
      block = decodeMszipBlock(data, unpacked);
      return true;
    }
    throw new IOException("Unsupported CAB compression type: " + compression);
  }

  private byte[] decodeMszipBlock(byte[] data, int unpacked) throws IOException {
    if (data.length < 2 || data[0] != 'C' || data[1] != 'K') {
      throw new IOException("Invalid MSZIP block signature");
    }
    inflater.reset();
    try {
      replayDictionary();
      byte[] out = inflateBlock(data, 2, data.length - 2, unpacked);
      updateDictionary(out);
      return out;
    } catch (DataFormatException ex) {
      throw new IOException("Failed inflating MSZIP CAB block", ex);
    }
  }

  private void replayDictionary() throws DataFormatException, IOException {
    if (dictLen <= 0) {
      return;
    }
    byte[] seed = new byte[5 + dictLen];
    seed[0] = 0x00;
    seed[1] = (byte) dictLen;
    seed[2] = (byte) (dictLen >>> 8);
    int inv = ~dictLen & 0xFFFF;
    seed[3] = (byte) inv;
    seed[4] = (byte) (inv >>> 8);
    System.arraycopy(dict, 0, seed, 5, dictLen);

    inflater.setInput(seed);
    byte[] sink = new byte[dictLen];
    int total = 0;
    while (!inflater.needsInput()) {
      int n = inflater.inflate(sink, total, sink.length - total);
      if (n == 0) {
        if (inflater.needsInput() || inflater.finished()) {
          break;
        }
        throw new IOException("Unable to replay MSZIP sliding dictionary");
      }
      total += n;
    }
  }

  private byte[] inflateBlock(byte[] data, int off, int len, int unpacked)
      throws DataFormatException, IOException {
    inflater.setInput(data, off, len);
    byte[] out = new byte[unpacked];
    int total = 0;
    while (!inflater.finished()) {
      int space = out.length - total;
      if (space <= 0) {
        byte[] probe = new byte[256];
        int extra = inflater.inflate(probe);
        if (extra > 0) {
          throw new IOException("MSZIP block exceeded declared unpacked size " + unpacked);
        }
        break;
      }
      int n = inflater.inflate(out, total, space);
      total += n;
      if (n == 0 && inflater.needsInput()) {
        throw new IOException("Truncated MSZIP DEFLATE block");
      }
    }
    if (total != unpacked) {
      throw new IOException("MSZIP block size mismatch: got " + total + ", expected " + unpacked);
    }
    return out;
  }

  private void updateDictionary(byte[] out) {
    int keep = Math.min(DICT_MAX, out.length);
    int srcStart = out.length - keep;
    if (keep == DICT_MAX) {
      System.arraycopy(out, srcStart, dict, 0, DICT_MAX);
      dictLen = DICT_MAX;
      return;
    }
    int overflow = (dictLen + keep) - DICT_MAX;
    if (overflow > 0) {
      int retain = dictLen - overflow;
      System.arraycopy(dict, overflow, dict, 0, retain);
      dictLen = retain;
    }
    System.arraycopy(out, srcStart, dict, dictLen, keep);
    dictLen += keep;
  }

  private byte[] readExact(int len) throws IOException {
    byte[] bytes = source.readNBytes(len);
    if (bytes.length < len) {
      throw new EOFException("Unexpected EOF in CAB block stream: expected " + len + ", got " + bytes.length);
    }
    return Arrays.copyOf(bytes, len);
  }

  private static int u16le(byte[] b, int o) {
    return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
  }
}
