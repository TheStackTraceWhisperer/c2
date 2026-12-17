package catalyst.server.gateway.session;

import catalyst.server.core.SessionIdCodec;
import jakarta.inject.Singleton;
import java.util.concurrent.atomic.AtomicLong;

@Singleton
public class SessionIdGenerator {

  private final long nodeId;

  // High 52 bits: timestamp offset, Low 12 bits: sequence
  private final AtomicLong state = new AtomicLong(0L);

  public SessionIdGenerator(long nodeId) {
    if (nodeId < 0 || nodeId > SessionIdCodec.MAX_NODE_ID) {
      throw new IllegalArgumentException("nodeId must be between 0 and " + SessionIdCodec.MAX_NODE_ID);
    }
    this.nodeId = nodeId;
  }

  /**
   * Generates a 64-bit Snowflake session ID via lock-free atomic CAS.
   */
  public long nextSessionId() {
    while (true) {
      long current = state.get();
      long lastTimestamp = current >>> SessionIdCodec.SEQUENCE_BITS;
      long currentSequence = current & SessionIdCodec.MAX_SEQUENCE;

      long now = Math.max(lastTimestamp, System.currentTimeMillis() - SessionIdCodec.CUSTOM_EPOCH);
      long nextSequence = (now == lastTimestamp) ? ((currentSequence + 1) & SessionIdCodec.MAX_SEQUENCE) : 0L;
      long nextTimestamp = (now == lastTimestamp && nextSequence == 0L)
        ? waitForNextMillis(lastTimestamp)
        : now;

      long nextState = (nextTimestamp << SessionIdCodec.SEQUENCE_BITS) | nextSequence;
      if (state.compareAndSet(current, nextState)) {
        return SessionIdCodec.pack(nextTimestamp, nodeId, nextSequence);
      }
      Thread.onSpinWait();
    }
  }

  private static long waitForNextMillis(long lastTimestamp) {
    long now;
    while ((now = System.currentTimeMillis() - SessionIdCodec.CUSTOM_EPOCH) <= lastTimestamp) {
      Thread.onSpinWait();
    }
    return now;
  }
}
