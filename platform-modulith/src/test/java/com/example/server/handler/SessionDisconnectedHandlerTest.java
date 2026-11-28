package com.example.server.handler;

import com.example.server.SessionContext;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.protocol.SessionDisconnectedEvent;
import com.example.server.repository.ActiveSessionJdbcRepository;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class SessionDisconnectedHandlerTest {

  @Test
  @DisplayName("Sanitizes sessionId via SessionContext, falls back to packet sessionId, isolates listener failures, and deletes DB row on full disconnect")
  void testSanitizedSessionIdAndZoneTransferSeam() {
    List<Long> deletedSessionIds = new CopyOnWriteArrayList<>();
    ActiveSessionJdbcRepository repo = (ActiveSessionJdbcRepository) Proxy.newProxyInstance(
      ActiveSessionJdbcRepository.class.getClassLoader(),
      new Class<?>[]{ActiveSessionJdbcRepository.class},
      (proxy, method, args) -> {
        if ("deleteBySessionId".equals(method.getName())) {
          deletedSessionIds.add((Long) args[0]);
        }
        return null;
      }
    );

    VirtualThreadTaskDispatcher dispatcher = new VirtualThreadTaskDispatcher();
    SessionDisconnectedHandler handler = new SessionDisconnectedHandler(repo, dispatcher);
    List<SessionDisconnectedEvent> receivedEvents = new CopyOnWriteArrayList<>();
    Consumer<SessionDisconnectedEvent> throwingListener = evt -> { throw new RuntimeException("boom"); };
    handler.onDisconnect(throwingListener);
    handler.onDisconnect(receivedEvents::add);

    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    ch.attr(SessionContext.SESSION_ID).set(9001L);

    try {
      // 1. Zone transfer disconnect: preserves active_sessions row, uses trusted SessionContext.SESSION_ID
      handler.handle(ch.pipeline().firstContext(), new SessionDisconnectedEvent(12345L, 1000L, true));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        assertThat(receivedEvents).hasSize(1);
        assertThat(receivedEvents.get(0).sessionId()).isEqualTo(9001L);
        assertThat(receivedEvents.get(0).zoneTransfer()).isTrue();
      });
      assertThat(deletedSessionIds).isEmpty();

      // 2. Full disconnect: deletes active_sessions row for trusted SessionContext.SESSION_ID (ignoring spoofed 99999L)
      handler.handle(ch.pipeline().firstContext(), new SessionDisconnectedEvent(99999L, 2000L, false));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        assertThat(deletedSessionIds).containsExactly(9001L);
        assertThat(receivedEvents).hasSize(2);
      });

      // 3. Fallback to packet.sessionId() when SessionContext.SESSION_ID is absent, and removeListener removes throwing hook
      handler.removeListener(throwingListener);
      ch.attr(SessionContext.SESSION_ID).set(null);
      handler.handle(ch.pipeline().firstContext(), new SessionDisconnectedEvent(7777L, 3000L, false));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        assertThat(deletedSessionIds).containsExactly(9001L, 7777L);
        assertThat(receivedEvents).hasSize(3);
        assertThat(receivedEvents.get(2).sessionId()).isEqualTo(7777L);
      });
    } finally {
      dispatcher.shutdown();
      ch.finishAndReleaseAll();
    }
  }
}
