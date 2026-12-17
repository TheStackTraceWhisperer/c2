package catalyst.patch.codec;

import java.io.IOException;

/**
 * Thrown when PlayOnline patch payload decompression, framing, or verification fails.
 */
public class PatchCodecException extends IOException {

  public PatchCodecException(String message) {
    super(message);
  }

  public PatchCodecException(String message, Throwable cause) {
    super(message, cause);
  }
}
