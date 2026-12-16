package catalyst.server.zone.engine;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class PendingTransferTrackerTest {

  private static final class MutableClock extends Clock {
    private final AtomicLong millis;

    private MutableClock(long initialMillis) {
      this.millis = new AtomicLong(initialMillis);
    }

    void advanceMillis(long delta) {
      millis.addAndGet(delta);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return Instant.ofEpochMilli(millis.get());
    }

    @Override
    public long millis() {
      return millis.get();
    }
  }

  @Test
  @DisplayName("Blocks movement while transfer is in-flight, expires on timeout, and enforces cooldown")
  void testTransferBlockingTimeoutAndCooldown() {
    MutableClock clock = new MutableClock(10_000L);
    PendingTransferTracker tracker = new PendingTransferTracker(clock, 10_000L, 2_000L);

    assertThat(tracker.isTransferBlocking(1001L)).isFalse();
    assertThat(tracker.isOnCooldown(1001L)).isFalse();

    tracker.startTransfer(55L, 1001L, 231, 1.0f, 2.0f, 3.0f);
    assertThat(tracker.hasPendingTransfer(1001L)).isTrue();
    assertThat(tracker.isTransferBlocking(1001L)).isTrue();

    clock.advanceMillis(9_999L);
    assertThat(tracker.isTransferBlocking(1001L)).isTrue();
    assertThat(tracker.hasPendingTransfer(1001L)).isTrue();

    // Reaching timeout clears pending transfer and assigns cooldown
    clock.advanceMillis(1L);
    assertThat(tracker.isTransferBlocking(1001L)).isFalse();
    assertThat(tracker.hasPendingTransfer(1001L)).isFalse();
    assertThat(tracker.isOnCooldown(1001L)).isTrue();

    clock.advanceMillis(1_999L);
    assertThat(tracker.isOnCooldown(1001L)).isTrue();

    clock.advanceMillis(1L);
    assertThat(tracker.isOnCooldown(1001L)).isFalse();
  }

  @Test
  @DisplayName("Aborts pending transfer returning safe coordinates and clears per-character or all state")
  void testAbortAndClear() {
    MutableClock clock = new MutableClock(5_000L);
    PendingTransferTracker tracker = new PendingTransferTracker(clock, 10_000L, 2_000L);

    tracker.startTransfer(77L, 1001L, 231, 12.5f, -1.0f, 34.5f);
    Optional<PendingTransferTracker.PendingTransfer> aborted = tracker.abortTransfer(1001L);

    assertThat(aborted).isPresent();
    assertThat(aborted.get().sessionId()).isEqualTo(77L);
    assertThat(aborted.get().targetZoneId()).isEqualTo(231);
    assertThat(aborted.get().safeX()).isEqualTo(12.5f);
    assertThat(aborted.get().safeY()).isEqualTo(-1.0f);
    assertThat(aborted.get().safeZ()).isEqualTo(34.5f);
    assertThat(tracker.hasPendingTransfer(1001L)).isFalse();
    assertThat(tracker.isOnCooldown(1001L)).isTrue();

    // Aborting when nothing is pending still refreshes cooldown and returns empty
    clock.advanceMillis(2_500L);
    assertThat(tracker.isOnCooldown(1001L)).isFalse();
    assertThat(tracker.abortTransfer(1001L)).isEmpty();
    assertThat(tracker.isOnCooldown(1001L)).isTrue();

    tracker.clearCharacter(1001L);
    assertThat(tracker.isOnCooldown(1001L)).isFalse();

    tracker.startTransfer(88L, 1002L, 230, 0f, 0f, 0f);
    tracker.abortTransfer(1003L);
    tracker.clearAll();
    assertThat(tracker.hasPendingTransfer(1002L)).isFalse();
    assertThat(tracker.isOnCooldown(1003L)).isFalse();
  }
}
