package catalyst.patch.protocol;

import java.util.Arrays;

/**
 * Decoded POLP frame containing frame kind and payload body.
 */
public record PolpFrame(int kind, byte[] body) {

  public PolpFrame {
    body = Arrays.copyOf(body, body.length);
  }

  @Override
  public byte[] body() {
    return Arrays.copyOf(body, body.length);
  }
}
