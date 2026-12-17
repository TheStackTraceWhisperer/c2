package catalyst.server.login.handler;

import catalyst.protocol.system.PingMessage;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.handler.PacketHandler;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.core.SessionContext;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import io.micronaut.core.annotation.Nullable;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Singleton
public class PingPacketHandler implements PacketHandler<PingMessage> {

  private static final long LEASE_TOUCH_INTERVAL_MS = 15_000L;
  private static final int MAX_TRACKED_SESSIONS = 4096;

  @Nullable private final ActiveSessionJdbcRepository activeSessionRepository;
  @Nullable private final VirtualThreadTaskDispatcher dispatcher;
  private final Map<Long, Long> lastTouchAtMs = new ConcurrentHashMap<>();

  public PingPacketHandler() {
    this(null, null);
  }

  @Inject
  public PingPacketHandler(
      @Nullable ActiveSessionJdbcRepository activeSessionRepository,
      @Nullable VirtualThreadTaskDispatcher dispatcher) {
    this.activeSessionRepository = activeSessionRepository;
    this.dispatcher = dispatcher;
  }

  @Override
  public void handle(ChannelHandlerContext ctx, PingMessage packet) {
    Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    log.debug("[LOGIN-SERVER] Received PING from Session #{}: {} (ts: {})", sessionId, packet.message(), packet.timestamp());

    if (ctx.channel().isActive()) {
      log.debug("[LOGIN-SERVER] Replying PONG to Session #{}", sessionId);
      ctx.writeAndFlush(new PongMessage(packet.timestamp(), "PONG"));
    }

    maybeRefreshLease(sessionId);
  }

  private void maybeRefreshLease(@Nullable Long sessionId) {
    if (sessionId == null || sessionId <= 0L || activeSessionRepository == null || dispatcher == null) {
      return;
    }
    long nowMs = System.currentTimeMillis();
    Long previous = lastTouchAtMs.get(sessionId);
    if (previous != null && (nowMs - previous) < LEASE_TOUCH_INTERVAL_MS) {
      return;
    }
    if (lastTouchAtMs.size() >= MAX_TRACKED_SESSIONS) {
      lastTouchAtMs.clear();
    }
    lastTouchAtMs.put(sessionId, nowMs);
    dispatcher.dispatch(() -> {
      try {
        activeSessionRepository.updateLastPing(sessionId, Instant.ofEpochMilli(nowMs));
      } catch (Exception e) {
        log.debug("[LOGIN-SERVER] Failed to refresh last_ping for Session #{}: {}", sessionId, e.getMessage());
      }
    });
  }
}