package catalyst.patch.protocol;

import catalyst.patch.codec.FileSignature;
import catalyst.patch.codec.PatchCodecException;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Encodes and decodes 16-byte header POLP TCP frames ({@code [len][md5_0..4]["POLP"][kind][body]}).
 */
public final class PolpFrameCodec {

  public static final int HEADER_BYTES = 16;
  public static final int MAX_FRAME_BYTES = 1 << 30;
  private static final byte[] MAGIC = "POLP".getBytes(StandardCharsets.US_ASCII);

  private PolpFrameCodec() {}

  public static byte[] encode(int kind, byte[] body) {
    int totalLen = HEADER_BYTES + body.length;
    byte[] frame = new byte[totalLen];
    writeLe32(frame, 0, totalLen);
    System.arraycopy(MAGIC, 0, frame, 8, MAGIC.length);
    writeLe32(frame, 12, kind);
    System.arraycopy(body, 0, frame, HEADER_BYTES, body.length);

    MessageDigest md5 = FileSignature.newMd5();
    md5.update(frame, 8, totalLen - 8);
    byte[] digest = md5.digest();
    System.arraycopy(digest, 0, frame, 4, 4);
    return frame;
  }

  public static PolpFrame readFrame(InputStream in) throws IOException {
    byte[] header = in.readNBytes(HEADER_BYTES);
    if (header.length < HEADER_BYTES) {
      throw new EOFException("Truncated POLP frame header: " + header.length + " bytes");
    }
    int totalLen = readLe32(header, 0);
    if (totalLen < HEADER_BYTES || totalLen > MAX_FRAME_BYTES) {
      throw new PatchCodecException("Invalid POLP frame length: " + totalLen);
    }
    if (!Arrays.equals(header, 8, 12, MAGIC, 0, 4)) {
      throw new PatchCodecException("Invalid POLP magic bytes");
    }
    int kind = readLe32(header, 12);
    int bodyLen = totalLen - HEADER_BYTES;
    byte[] body = in.readNBytes(bodyLen);
    if (body.length < bodyLen) {
      throw new EOFException("Truncated POLP frame body: expected " + bodyLen + ", got " + body.length);
    }
    verifyChecksum(header, body);
    return new PolpFrame(kind, body);
  }

  static int readLe32(byte[] data, int offset) {
    return (data[offset] & 0xFF)
        | ((data[offset + 1] & 0xFF) << 8)
        | ((data[offset + 2] & 0xFF) << 16)
        | ((data[offset + 3] & 0xFF) << 24);
  }

  static void writeLe32(byte[] data, int offset, int value) {
    data[offset] = (byte) value;
    data[offset + 1] = (byte) (value >>> 8);
    data[offset + 2] = (byte) (value >>> 16);
    data[offset + 3] = (byte) (value >>> 24);
  }

  private static void verifyChecksum(byte[] header, byte[] body) throws PatchCodecException {
    MessageDigest md5 = FileSignature.newMd5();
    md5.update(header, 8, 8);
    md5.update(body);
    byte[] digest = md5.digest();
    for (int i = 0; i < 4; i++) {
      if (digest[i] != header[4 + i]) {
        throw new PatchCodecException("POLP frame MD5 checksum mismatch");
      }
    }
  }
}
