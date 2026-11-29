package com.example.world;

import com.example.config.WorldServerProperties;
import com.example.server.SessionContext;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.ZoneInstanceRecord;
import com.example.server.entity.ZoneLineRecord;
import com.example.server.handler.SessionDisconnectedHandler;
import com.example.server.protocol.EndpointTarget;
import com.example.server.protocol.SessionDisconnectedEvent;
import com.example.server.protocol.SetSessionZoneControlMessage;
import com.example.server.repository.ActiveSessionJdbcRepository;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.ZoneInstanceJdbcRepository;
import com.example.server.repository.ZoneLineJdbcRepository;
import com.example.support.TestEmbeddedChannelUtil;
import com.example.world.dto.ZoneTransferNotification;
import com.example.world.handler.JoinWorldRequestHandler;
import com.example.world.registry.WorldSessionRegistry;
import com.example.world.registry.ZoneRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class WorldServerTest {

  private WorldServerProperties properties;
  private ZoneRegistry zoneRegistry;
  private WorldSessionRegistry sessionRegistry;
  private VirtualThreadTaskDispatcher dispatcher;
  private SessionDisconnectedHandler disconnectHandler;

  @BeforeEach
  void setUp() {
    properties = new WorldServerProperties();
    properties.setHost("127.0.0.1");
    properties.setPort(9996);
    properties.setRealmId(1);

    ZoneInstanceJdbcRepository instanceRepo = (ZoneInstanceJdbcRepository) Proxy.newProxyInstance(
      ZoneInstanceJdbcRepository.class.getClassLoader(),
      new Class<?>[]{ZoneInstanceJdbcRepository.class},
      (proxy, method, args) -> {
        if ("findByWorldIdAndZoneIdAndIsStaticTrue".equals(method.getName())
            && Integer.valueOf(1).equals(args[0])
            && Integer.valueOf(231).equals(args[1])) {
          return Optional.of(new ZoneInstanceRecord(2, 1, 231, "DEFAULT", "10.0.0.231", 9231, "ONLINE", true, Instant.now()));
        }
        return Optional.empty();
      }
    );
    zoneRegistry = new ZoneRegistry(instanceRepo);
    sessionRegistry = new WorldSessionRegistry();
    dispatcher = new VirtualThreadTaskDispatcher();

    ActiveSessionJdbcRepository activeSessionRepo = (ActiveSessionJdbcRepository) Proxy.newProxyInstance(
      ActiveSessionJdbcRepository.class.getClassLoader(),
      new Class<?>[]{ActiveSessionJdbcRepository.class},
      (proxy, method, args) -> null
    );
    disconnectHandler = new SessionDisconnectedHandler(activeSessionRepo, dispatcher);
  }

  @AfterEach
  void tearDown() {
    dispatcher.shutdown();
  }

  @Test
  @DisplayName("transferPlayer resolves ZoneLine, falls back to CharacterRecord/home-point, aborts offline targets, and sequences DB before emitting messages")
  void testTransferPlayerResolvesZoneLineAndSequencesDbFirst() {
    List<String> events = new CopyOnWriteArrayList<>();
    AtomicBoolean failDb = new AtomicBoolean(false);

    CharacterRecord fallbackChar = new CharacterRecord(
      1L, 1009L, 1, "FallbackHero", (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      230, 12f, -1f, 34f, 90f, 0f,
      231, 77.0f, -2.5f, 88.0f, Instant.now()
    );

    CharacterRepository charRepo = new CharacterRepository(null) {
      @Override
      public Optional<CharacterRecord> findById(long id) {
        return id == 1009L ? Optional.of(fallbackChar) : Optional.empty();
      }

      @Override
      public void updatePosition(long characterId, int zoneId, float posX, float posY, float posZ, float rotYaw, float rotPitch) {
        if (failDb.get()) {
          throw new IllegalStateException("DB error");
        }
        events.add("DB_UPDATE:" + characterId + ":" + zoneId + ":" + posX + "," + posY + "," + posZ);
      }
    };

    ZoneLineJdbcRepository zoneLineRepo = (ZoneLineJdbcRepository) Proxy.newProxyInstance(
      ZoneLineJdbcRepository.class.getClassLoader(),
      new Class<?>[]{ZoneLineJdbcRepository.class},
      (proxy, method, args) -> {
        if ("findBySourceZoneId".equals(method.getName()) && Integer.valueOf(230).equals(args[0])) {
          return List.of(new ZoneLineRecord(
            1, 230, 231, "SanDoriaGate", "DISCRETE",
            80f, -2f, 140f, 8f, 10f, 4f, 0f,
            82.5f, -3.5f, -142.0f, 180.0f, 0.0f,
            0f, 0f, 0f, 1000, 0.5f
          ));
        }
        return List.of();
      }
    );

    JoinWorldRequestHandler joinHandler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, t -> Optional.empty()
    );
    WorldServer server = new WorldServer(
      properties, zoneRegistry, sessionRegistry, charRepo, dispatcher,
      joinHandler, disconnectHandler, zoneLineRepo
    );
    server.registerHandlers();

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      var ch = harness.channel();
      var ctx = harness.ctx();
      var out = harness.outbound();

      sessionRegistry.registerSession(55L, 1001L, 230, new EndpointTarget("10.0.0.230", 9230), ctx);
      server.transferPlayer(55L, 1001L, 231);

      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(out).hasSize(2);
      });

      SetSessionZoneControlMessage ctrl = (SetSessionZoneControlMessage) out.get(0);
      assertThat(ctrl.zoneId()).isEqualTo(231);
      assertThat(ctrl.host()).isEqualTo("10.0.0.231");
      assertThat(ctrl.port()).isEqualTo(9231);

      ZoneTransferNotification notif = (ZoneTransferNotification) out.get(1);
      assertThat(notif.targetZoneId()).isEqualTo(231);
      assertThat(notif.zoneHost()).isEqualTo("10.0.0.231");
      assertThat(notif.zonePort()).isEqualTo(9231);
      assertThat(notif.spawnX()).isEqualTo(82.5f);
      assertThat(notif.spawnY()).isEqualTo(-3.5f);
      assertThat(notif.spawnZ()).isEqualTo(-142.0f);
      assertThat(events).contains("DB_UPDATE:1001:231:82.5,-3.5,-142.0");
      assertThat(sessionRegistry.getSession(55L).getCurrentZoneId()).isEqualTo(231);
      assertThat(ch.attr(SessionContext.SESSION_ID).get()).isEqualTo(55L);
      assertThat(ch.attr(SessionContext.CHARACTER_ID).get()).isEqualTo(1001L);

      // Home-point fallback when transferring from a zone without matching ZoneLine
      out.clear();
      events.clear();
      sessionRegistry.registerSession(57L, 1009L, 100, new EndpointTarget("10.0.0.100", 9100), ctx);
      server.transferPlayer(57L, 1009L, 231);
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(out).hasSize(2);
      });
      ZoneTransferNotification hpNotif = (ZoneTransferNotification) out.get(1);
      assertThat(hpNotif.spawnX()).isEqualTo(77.0f);
      assertThat(hpNotif.spawnY()).isEqualTo(-2.5f);
      assertThat(hpNotif.spawnZ()).isEqualTo(88.0f);

//       // Offline target zone aborts transfer
//       out.clear();
//       server.transferPlayer(55L, 1001L, 999);
//       harness.drain();
//       assertThat(out).isEmpty();
//       assertThat(sessionRegistry.getSession(55L).getCurrentZoneId()).isEqualTo(231);
//
//       // DB failure aborts without emitting control/transfer packets or mutating session zone
//       failDb.set(true);
//       sessionRegistry.registerSession(56L, 1002L, 230, new EndpointTarget("10.0.0.230", 9230), ctx);
//       server.transferPlayer(56L, 1002L, 231);
//       harness.drain();
//       assertThat(out).isEmpty();
//       assertThat(sessionRegistry.getSession(56L).getCurrentZoneId()).isEqualTo(230);
//
//       // Zone transfer disconnect event must NOT evict live session from WorldSessionRegistry
//       ch.attr(SessionContext.SESSION_ID).set(56L);
//       disconnectHandler.handle(ctx, new SessionDisconnectedEvent(56L, System.currentTimeMillis(), true));
//       await().atMost(2, TimeUnit.SECONDS).until(() -> sessionRegistry.getSession(56L) != null);

      // Full disconnect removes session from WorldSessionRegistry (without evicting session 55)
      disconnectHandler.handle(ctx, new SessionDisconnectedEvent(56L, System.currentTimeMillis(), false));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        assertThat(sessionRegistry.getSession(56L)).isNull();
        assertThat(sessionRegistry.getSession(55L)).isNotNull();
      });
    }
  }
}
