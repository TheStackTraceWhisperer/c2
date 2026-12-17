package catalyst.patch.protocol;

import catalyst.patch.codec.PatchCodecException;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Package-private encoder/decoder for POLP message bodies (version check and chunked file payloads).
 */
final class PolpMessageCodec {

  static final int VERSION_BLOCK_BYTES = 0x40;
  static final int CHUNK_SIZE = 0x10000;

  private PolpMessageCodec() {}

  static byte[] encodeVersionRequest(PatchService service, @Nullable String appliedVersion) {
    byte[] body = new byte[8 + VERSION_BLOCK_BYTES];
    System.arraycopy(service.tags(), 0, body, 0, 8);
    if (appliedVersion != null && !appliedVersion.isEmpty()) {
      byte[] verBytes = appliedVersion.getBytes(StandardCharsets.UTF_8);
      int copyLen = Math.min(verBytes.length, VERSION_BLOCK_BYTES - 1);
      System.arraycopy(verBytes, 0, body, 8, copyLen);
    }
    return body;
  }

  static ServerVersion parseVersionReply(byte[] body) throws PatchCodecException {
    if (body.length < 76) {
      throw new PatchCodecException("Truncated VERSION_REPLY body: " + body.length);
    }
    long released = Integer.toUnsignedLong(PolpFrameCodec.readLe32(body, 0));
    int flags = PolpFrameCodec.readLe32(body, 4);
    String[] block = splitNulStrings(body, 8, VERSION_BLOCK_BYTES);
    int textLen = PolpFrameCodec.readLe32(body, 72);
    if (textLen < 0 || 76L + textLen > body.length) {
      throw new PatchCodecException("Invalid version text length: " + textLen);
    }
    String version = trimTrailingNul(new String(body, 76, textLen, StandardCharsets.UTF_8));
    return new ServerVersion(released, flags, block[0], block[1], block[2], version);
  }

  static byte[] encodeFileRequest(
      PatchService service, byte[] pathBytes, int offset, int requestLength) {
    byte[] req = new byte[4 + 4 + 8 + 4 + pathBytes.length + 1];
    PolpFrameCodec.writeLe32(req, 0, offset);
    PolpFrameCodec.writeLe32(req, 4, requestLength);
    System.arraycopy(service.tags(), 0, req, 8, 8);
    PolpFrameCodec.writeLe32(req, 16, pathBytes.length + 1);
    System.arraycopy(pathBytes, 0, req, 20, pathBytes.length);
    return req;
  }

  static byte[] parseChunkReply(PolpFrame frame, int expectedOffset, String remotePath)
      throws PatchCodecException {
    byte[] body = frame.body();
    if (body.length < 12) {
      throw new PatchCodecException("Truncated FILE_CHUNK for " + remotePath);
    }
    int gotOffset = PolpFrameCodec.readLe32(body, 0);
    int dataLen = PolpFrameCodec.readLe32(body, 4);
    int extra = PolpFrameCodec.readLe32(body, 8);
    if (gotOffset != expectedOffset || dataLen <= 0 || dataLen > CHUNK_SIZE || extra < 0) {
      throw new PatchCodecException(
          "Invalid FILE_CHUNK header for " + remotePath + ": offset=" + gotOffset
              + ", dataLen=" + dataLen + ", extra=" + extra);
    }
    long payloadStart = 12L + extra;
    if (payloadStart + dataLen > body.length) {
      throw new PatchCodecException("Truncated FILE_CHUNK data for " + remotePath);
    }
    return Arrays.copyOfRange(body, (int) payloadStart, (int) payloadStart + dataLen);
  }

  private static String[] splitNulStrings(byte[] body, int offset, int length) {
    String[] parts = new String[] {"", "", ""};
    int start = offset;
    int end = offset + length;
    int partIdx = 0;
    for (int i = offset; i < end && partIdx < 3; i++) {
      if (body[i] == 0) {
        parts[partIdx++] = new String(body, start, i - start, StandardCharsets.UTF_8);
        start = i + 1;
      }
    }
    return parts;
  }

  private static String trimTrailingNul(String value) {
    int nul = value.indexOf('\0');
    return nul >= 0 ? value.substring(0, nul) : value;
  }
}
