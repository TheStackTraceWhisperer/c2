package catalyst.server.core;

/**
 * Shared 64-bit Snowflake session ID layout codec used by both gateway ID generation
 * and backend services decoding the originating gateway node ID.
 */
public final class SessionIdCodec {

  public static final long NODE_ID_BITS = 10L;
  public static final long SEQUENCE_BITS = 12L;
  public static final long MAX_NODE_ID = (1L << NODE_ID_BITS) - 1; // 1023
  public static final long MAX_SEQUENCE = (1L << SEQUENCE_BITS) - 1; // 4095

  public static final long NODE_ID_SHIFT = SEQUENCE_BITS;
  public static final long TIMESTAMP_SHIFT = SEQUENCE_BITS + NODE_ID_BITS;

  // Custom epoch (Jan 1, 2026 UTC = 1767225600000L)
  public static final long CUSTOM_EPOCH = 1767225600000L;

  private SessionIdCodec() {}

  /**
   * Packs timestamp offset, 10-bit gateway node ID, and 12-bit sequence into a 64-bit Snowflake ID.
   */
  public static long pack(long timestampOffset, long nodeId, long sequence) {
    return (timestampOffset << TIMESTAMP_SHIFT)
        | ((nodeId & MAX_NODE_ID) << NODE_ID_SHIFT)
        | (sequence & MAX_SEQUENCE);
  }

  /**
   * Extracts the 10-bit gateway node ID (0..1023) encoded inside a Snowflake session ID.
   */
  public static int extractGatewayNodeId(long sessionId) {
    return (int) ((sessionId >>> NODE_ID_SHIFT) & MAX_NODE_ID);
  }
}
