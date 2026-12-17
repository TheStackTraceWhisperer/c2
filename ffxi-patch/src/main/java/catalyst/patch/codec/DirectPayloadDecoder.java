package catalyst.patch.codec;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.InflaterInputStream;

/**
 * Decodes direct POLP file payloads (leading compression flag: 1=raw, 3=zlib, else {@code .slc}).
 */
public final class DirectPayloadDecoder {

  private static final int FLAG_RAW = 1;
  private static final int FLAG_ZLIB = 3;

  private DirectPayloadDecoder() {}

  public static byte[] decode(byte[] payload) throws IOException {
    if (payload.length == 0) {
      throw new PatchCodecException("Direct payload is empty");
    }
    int flag = payload[0] & 0xFF;
    return switch (flag) {
      case FLAG_RAW -> Arrays.copyOfRange(payload, 1, payload.length);
      case FLAG_ZLIB -> inflateZlib(payload, 1, payload.length - 1);
      default -> SlcDecoder.decode(payload, 1, payload.length - 1);
    };
  }

  private static byte[] inflateZlib(byte[] payload, int offset, int length) throws IOException {
    try (ByteArrayInputStream bais = new ByteArrayInputStream(payload, offset, length);
        InflaterInputStream inflater = new InflaterInputStream(bais)) {
      return inflater.readAllBytes();
    } catch (IOException ex) {
      throw new PatchCodecException("Failed to inflate zlib patch payload", ex);
    }
  }
}
