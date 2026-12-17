package catalyst.patch.protocol;

/**
 * POLP wire protocol frame kind constants.
 */
public final class PolpFrameKind {

  public static final int HELLO = 1;
  public static final int MANIFEST = 2;
  public static final int FILE_REQUEST = 3;
  public static final int FILE_CHUNK = 4;
  public static final int REJECT = 5;
  public static final int VERSION = 7;
  public static final int VERSION_REPLY = 8;

  private PolpFrameKind() {}
}
