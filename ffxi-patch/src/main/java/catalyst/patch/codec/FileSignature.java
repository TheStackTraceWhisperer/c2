package catalyst.patch.codec;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * File integrity signature matching the PlayOnline manifest triplet
 * ({@code length}, wrapping sum of signed bytes, little-endian first 32-bit word of MD5).
 */
public record FileSignature(long length, int signedByteSum, int md5FirstWordLe) {

  private static final int BUFFER_SIZE = 64 * 1024;

  public static FileSignature of(byte[] data) {
    int sum = 0;
    for (byte b : data) {
      sum += b;
    }
    MessageDigest md5 = newMd5();
    md5.update(data);
    byte[] digest = md5.digest();
    return new FileSignature(data.length, sum, readLe32(digest));
  }

  public static FileSignature ofFile(Path path) throws IOException {
    MessageDigest md5 = newMd5();
    byte[] buffer = new byte[BUFFER_SIZE];
    long total = 0L;
    int sum = 0;
    try (InputStream in = Files.newInputStream(path)) {
      int read;
      while ((read = in.read(buffer)) >= 0) {
        total += read;
        for (int i = 0; i < read; i++) {
          sum += buffer[i];
        }
        md5.update(buffer, 0, read);
      }
    }
    return new FileSignature(total, sum, readLe32(md5.digest()));
  }

  public String formatManifestMd5() {
    return Integer.toString(md5FirstWordLe);
  }

  public static MessageDigest newMd5() {
    try {
      return MessageDigest.getInstance("MD5");
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("MD5 algorithm unavailable", ex);
    }
  }

  private static int readLe32(byte[] bytes) {
    return (bytes[0] & 0xFF)
        | ((bytes[1] & 0xFF) << 8)
        | ((bytes[2] & 0xFF) << 16)
        | ((bytes[3] & 0xFF) << 24);
  }
}
