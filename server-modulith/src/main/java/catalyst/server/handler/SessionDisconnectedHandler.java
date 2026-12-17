package catalyst.server.handler;

import catalyst.protocol.handler.PacketHandler;
import catalyst.server.core.SessionContext;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.protocol.SessionDisconnectedEvent;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import io.micronaut.context.annotation.Value;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

@Slf4j
@Singleton
public class SessionDisconnectedHandler implements PacketHandler<SessionDisconnectedEvent> {

  private final ActiveSessionJdbcRepository activeSessionRepository;
  private final VirtualThreadTaskDispatcher dispatcher;
  private final boolean evictActiveSession;
  private final List<Consumer<SessionDisconnectedEvent>> disconnectListeners = new CopyOnWriteArrayList<>();

  public SessionDisconnectedHandler(
      ActiveSessionJdbcRepository activeSessionRepository,
      VirtualThreadTaskDispatcher dispatcher) {
    this(activeSessionRepository, dispatcher, true);
  }

  @Inject
  public SessionDisconnectedHandler(
      ActiveSessionJdbcRepository activeSessionRepository,
      VirtualThreadTaskDispatcher dispatcher,
      @Value("${app.session.evict-active-session-on-disconnect:true}") boolean evictActiveSession) {
    this.activeSessionRepository = activeSessionRepository;
    this.dispatcher = dispatcher;
    this.evictActiveSession = evictActiveSession;
  }

  public void onDisconnect(Consumer<SessionDisconnectedEvent> listener) {
    disconnectListeners.add(listener);
  }

  @Override
  public void handle(ChannelHandlerContext ctx, SessionDisconnectedEvent packet) {
    Long sessionId = (ctx != null && ctx.channel() != null)
      ? ctx.channel().attr(SessionContext.SESSION_ID).get()
      : null;
    long targetSessionId = (sessionId != null && sessionId > 0L) ? sessionId : packet.sessionId();

    if (evictActiveSession && !packet.zoneTransfer()) {
      log.info("[BACKEND-CLEANUP] Evicting active session lock for Session #{} (ts: {})",
        targetSessionId, packet.timestamp());

      dispatcher.dispatch(() -> {
        try {
          activeSessionRepository.deleteBySessionId(targetSessionId);
        } catch (Exception e) {
          log.warn("[BACKEND-CLEANUP] Active session eviction failed: {}", e.getMessage());
        }
      });
    } else if (packet.zoneTransfer()) {
      log.info("[BACKEND-CLEANUP] Zone-transfer disconnect for Session #{} (ts: {}); keeping active session row",
        targetSessionId, packet.timestamp());
    }

    SessionDisconnectedEvent sanitized = new SessionDisconnectedEvent(
      targetSessionId,
      packet.timestamp(),
      packet.zoneTransfer()
    );

    for (Consumer<SessionDisconnectedEvent> listener : disconnectListeners) {
      try {
        listener.accept(sanitized);
      } catch (Exception e) {
        log.error("Error invoking disconnect listener", e);
      }
    }
  }
}