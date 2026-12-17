package catalyst.patch.protocol;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * PlayOnline patch endpoint descriptor and 8-byte service tag.
 */
public record PatchService(
    String name,
    String host,
    int port,
    String platform,
    int titleId,
    byte[] tags) {

  public static final PatchService GAME = new PatchService(
      "ffxi", "pc001.pol.com", 53001, "W20", 1, buildTags("W20", "0001"));

  public static final PatchService VIEWER = new PatchService(
      "viewer", "pt008.pol.com", 54000, "W20", 1000, buildTags("W20", "1000"));

  public PatchService {
    if (tags.length != 8) {
      throw new IllegalArgumentException("POLP service tag must be 8 bytes, got " + tags.length);
    }
    tags = Arrays.copyOf(tags, tags.length);
  }

  public PatchService withEndpoint(String newHost, int newPort) {
    return new PatchService(name, newHost, newPort, platform, titleId, tags);
  }

  @Override
  public byte[] tags() {
    return Arrays.copyOf(tags, tags.length);
  }

  private static byte[] buildTags(String platform, String titleCode) {
    byte[] out = new byte[8];
    byte[] p = platform.getBytes(StandardCharsets.US_ASCII);
    byte[] t = titleCode.getBytes(StandardCharsets.US_ASCII);
    System.arraycopy(p, 0, out, 0, Math.min(3, p.length));
    out[3] = 0;
    System.arraycopy(t, 0, out, 4, Math.min(4, t.length));
    return out;
  }
}
