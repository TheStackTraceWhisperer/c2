package catalyst.server.zone.engine;

import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks in-flight zone transfers and post-abort/post-timeout zoneline cooldowns per character.
 */
@Slf4j
public class PendingTransferTracker {

  public static final long DEFAULT_ZONELINE_COOLDOWN_MS = 2_000L;
  public static final long DEFAULT_PENDING_TRANSFER_TIMEOUT_MS = 10_000L;

  public record PendingTransfer(
      long sessionId,
      int targetZoneId,
      float safeX,
      float safeY,
      float safeZ,
      long startedAtMs
  ) {}

  private final Clock clock;
  private final long transferTimeoutMs;
  private final long zonelineCooldownMs;
  private final Map<Long, PendingTransfer> pendingTransfers = new ConcurrentHashMap<>();
  private final Map<Long, Long> zonelineCooldownUntilMs = new ConcurrentHashMap<>();

  public PendingTransferTracker() {
    this(Clock.systemUTC(), DEFAULT_PENDING_TRANSFER_TIMEOUT_MS, DEFAULT_ZONELINE_COOLDOWN_MS);
  }

  public PendingTransferTracker(Clock clock) {
    this(clock, DEFAULT_PENDING_TRANSFER_TIMEOUT_MS, DEFAULT_ZONELINE_COOLDOWN_MS);
  }

  public PendingTransferTracker(Clock clock, long transferTimeoutMs, long zonelineCooldownMs) {
    this.clock = Objects.requireNonNull(clock, "clock must not be null");
    this.transferTimeoutMs = transferTimeoutMs;
    this.zonelineCooldownMs = zonelineCooldownMs;
  }

  /**
   * Records a new in-flight zone transfer with the safe fallback coordinates for rollback on abort.
   */
  public void startTransfer(
      long sessionId,
      long characterId,
      int targetZoneId,
      float safeX,
      float safeY,
      float safeZ) {
    pendingTransfers.put(characterId, new PendingTransfer(
        sessionId,
        targetZoneId,
        safeX,
        safeY,
        safeZ,
        clock.millis()
    ));
  }

  /**
   * Returns true if the character has an active (non-expired) transfer blocking movement.
   * Expired transfers are cleared and assigned a zoneline cooldown before returning false.
   */
  public boolean isTransferBlocking(long characterId) {
    PendingTransfer pending = pendingTransfers.get(characterId);
    if (pending == null) {
      return false;
    }
    long nowMs = clock.millis();
    long elapsedMs = nowMs - pending.startedAtMs();
    if (elapsedMs < transferTimeoutMs) {
      return true;
    }
    log.warn("[ZONE-LINE] Pending transfer for Char #{} -> Zone #{} timed out after {}ms; resuming simulation",
        characterId, pending.targetZoneId(), elapsedMs);
    pendingTransfers.remove(characterId, pending);
    zonelineCooldownUntilMs.put(characterId, nowMs + zonelineCooldownMs);
    return false;
  }

  /**
   * Returns true while the character is within the zoneline re-trigger cooldown window.
   */
  public boolean isOnCooldown(long characterId) {
    return clock.millis() < zonelineCooldownUntilMs.getOrDefault(characterId, 0L);
  }

  /**
   * Clears any pending transfer for the character, assigns a zoneline cooldown, and returns the
   * cleared transfer record if one existed.
   */
  public Optional<PendingTransfer> abortTransfer(long characterId) {
    PendingTransfer pending = pendingTransfers.remove(characterId);
    zonelineCooldownUntilMs.put(characterId, clock.millis() + zonelineCooldownMs);
    return Optional.ofNullable(pending);
  }

  public boolean hasPendingTransfer(long characterId) {
    return pendingTransfers.containsKey(characterId);
  }

  public Optional<PendingTransfer> getPendingTransfer(long characterId) {
    return Optional.ofNullable(pendingTransfers.get(characterId));
  }

  public void clearCharacter(long characterId) {
    pendingTransfers.remove(characterId);
    zonelineCooldownUntilMs.remove(characterId);
  }

  public void clearAll() {
    pendingTransfers.clear();
    zonelineCooldownUntilMs.clear();
  }
}
