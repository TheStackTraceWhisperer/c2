package catalyst.patch.codec;

import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * Encodes and decodes PlayOnline {@code patch.ver} files (288 bytes under {@link C5Cipher}).
 */
public final class PatchVerCodec {

  public static final int FILE_LENGTH = 0x120;
  public static final int TITLE_GAME = 1;
  public static final int TITLE_VIEWER = 1000;

  private static final int PAYLOAD_LENGTH = FILE_LENGTH - 8;
  private static final int VERSION_OFFSET = 0x18;

  private PatchVerCodec() {}

  public static Optional<String> decode(
      byte[] coded, int titleId, @Nullable String registryValue) {
    if (coded.length < FILE_LENGTH) {
      return Optional.empty();
    }
    byte[] slice = Arrays.copyOf(coded, FILE_LENGTH);
    Optional<byte[]> decoded = Optional.empty();
    if (registryValue != null) {
      decoded = C5Cipher.decrypt(deriveKey(titleId, registryValue), slice);
    }
    if (decoded.isEmpty()) {
      decoded = C5Cipher.decrypt(deriveKey(titleId, null), slice);
    }
    return decoded.flatMap(PatchVerCodec::extractVersionString);
  }

  public static byte[] encode(String version, int titleId) {
    byte[] payload = new byte[PAYLOAD_LENGTH];
    byte[] versionBytes = version.getBytes(StandardCharsets.UTF_8);
    int maxLen = PAYLOAD_LENGTH - VERSION_OFFSET - 1;
    int copyLen = Math.min(versionBytes.length, maxLen);
    System.arraycopy(versionBytes, 0, payload, VERSION_OFFSET, copyLen);
    return C5Cipher.encrypt(deriveKey(titleId, null), payload);
  }

  private static Optional<String> extractVersionString(byte[] data) {
    for (int i = VERSION_OFFSET; i < PAYLOAD_LENGTH; i++) {
      if (data[i] == 0) {
        return Optional.of(new String(data, VERSION_OFFSET, i - VERSION_OFFSET, StandardCharsets.UTF_8));
      }
    }
    return Optional.empty();
  }

  private static byte[] deriveKey(int titleId, @Nullable String registryValue) {
    byte[] lanes = new byte[8];
    if (registryValue != null) {
      byte[] bytes = registryValue.getBytes(StandardCharsets.UTF_8);
      for (int i = 0; i < bytes.length; i++) {
        lanes[i & 7] = (byte) ((lanes[i & 7] & 0xFF) + (bytes[i] & 0xFF));
      }
    }
    long laneValue = 0L;
    for (int i = 0; i < 8; i++) {
      laneValue |= ((lanes[i] & 0xFFL) << (i * 8));
    }
    long keyVal = laneValue + Integer.toUnsignedLong(titleId);
    byte[] key = new byte[8];
    for (int i = 0; i < 8; i++) {
      key[i] = (byte) (keyVal >>> (i * 8));
    }
    return key;
  }
}
