package com.example.world.handler;

import com.example.config.WorldServerProperties;
import com.example.server.SessionContext;
import com.example.server.auth.TokenClaims;
import com.example.server.auth.TokenVerifier;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.ZoneInstanceRecord;
import com.example.server.protocol.SetSessionZoneControlMessage;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.ZoneInstanceJdbcRepository;
import com.example.support.TestEmbeddedChannelUtil;
import com.example.world.dto.JoinWorldRequest;
import com.example.world.dto.JoinWorldResponse;
import com.example.world.registry.WorldSessionRegistry;
import com.example.world.registry.ZoneRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class JoinWorldRequestHandlerTest {

  private WorldServerProperties properties;
  private WorldSessionRegistry sessionRegistry;
  private ZoneRegistry zoneRegistry;
  private VirtualThreadTaskDispatcher dispatcher;

  @BeforeEach
  void setUp() {
    properties = new WorldServerProperties();
    properties.setHost("127.0.0.1");
    properties.setPort(9001);
    properties.setRealmId(1);

    sessionRegistry = new WorldSessionRegistry();

    ZoneInstanceJdbcRepository instanceRepo = (ZoneInstanceJdbcRepository) Proxy.newProxyInstance(
      ZoneInstanceJdbcRepository.class.getClassLoader(),
      new Class<?>[]{ZoneInstanceJdbcRepository.class},
      (proxy, method, args) -> {
        if ("findByWorldIdAndZoneIdAndIsStaticTrue".equals(method.getName())
            && Integer.valueOf(1).equals(args[0])
            && Integer.valueOf(230).equals(args[1])) {
          return Optional.of(new ZoneInstanceRecord(1, 1, 230, "DEFAULT", "10.0.0.230", 9230, "ONLINE", true, Instant.now()));
        }
        return Optional.empty();
      }
    );
    zoneRegistry = new ZoneRegistry(instanceRepo);
    dispatcher = new VirtualThreadTaskDispatcher();
  }

  @AfterEach
  void tearDown() {
    dispatcher.shutdown();
  }

  @Test
  @DisplayName("Rejects invalid or expired JWT authToken")
  void testRejectsInvalidToken() {
    CharacterRepository charRepo = charRepoReturning(character(1001L, 42L, 1, 230));
    TokenVerifier rejectAll = token -> Optional.empty();

    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, rejectAll
    );

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(10L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(1001L);

      handler.handle(harness.ctx(), new JoinWorldRequest("bad-jwt"));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(harness.outbound()).hasSize(1);
      });

      JoinWorldResponse resp = (JoinWorldResponse) harness.outbound().get(0);
      assertThat(resp.success()).isFalse();
      assertThat(resp.errorMessage()).isEqualTo("Unauthorized");
      assertThat(sessionRegistry.getSession(10L)).isNull();
    }
  }

  @Test
  @DisplayName("Rejects character belonging to a different world/realm than WorldServerProperties.realmId")
  void testRejectsRealmMismatch() {
    CharacterRepository charRepo = charRepoReturning(character(1003L, 42L, 2, 234));
    TokenVerifier validVerifier = token -> Optional.of(new TokenClaims(42L, "admin", Instant.now().getEpochSecond() + 300));

    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, validVerifier
    );

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(11L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(1003L);

      handler.handle(harness.ctx(), new JoinWorldRequest("valid-jwt"));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(harness.outbound()).hasSize(1);
      });

      JoinWorldResponse resp = (JoinWorldResponse) harness.outbound().get(0);
      assertThat(resp.success()).isFalse();
      assertThat(resp.errorMessage()).contains("different world");
      assertThat(sessionRegistry.getSession(11L)).isNull();
    }
  }

  @Test
  @DisplayName("Rejects character owned by a different account than JWT subject")
  void testRejectsAccountMismatch() {
    CharacterRepository charRepo = charRepoReturning(character(1001L, 99L, 1, 230));
    TokenVerifier validVerifier = token -> Optional.of(new TokenClaims(42L, "admin", Instant.now().getEpochSecond() + 300));

    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, validVerifier
    );

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(12L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(1001L);

      handler.handle(harness.ctx(), new JoinWorldRequest("valid-jwt"));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(harness.outbound()).hasSize(1);
      });

      JoinWorldResponse resp = (JoinWorldResponse) harness.outbound().get(0);
      assertThat(resp.success()).isFalse();
      assertThat(resp.errorMessage()).contains("access denied");
      assertThat(sessionRegistry.getSession(12L)).isNull();
    }
  }

  @Test
  @DisplayName("Closes channel when SessionContext missing, rejects nonexistent character, and rejects offline target zone")
  void testFailureAndSecurityBranches() {
    TokenVerifier validVerifier = token -> Optional.of(new TokenClaims(42L, "admin", Instant.now().getEpochSecond() + 300));

    // 1. Missing SessionContext closes channel immediately
    JoinWorldRequestHandler missingCharHandler = new JoinWorldRequestHandler(
      charRepoReturning(null), zoneRegistry, sessionRegistry, dispatcher, properties, validVerifier
    );
    try (var noCtxHarness = TestEmbeddedChannelUtil.createHarness()) {
      missingCharHandler.handle(noCtxHarness.ctx(), new JoinWorldRequest("valid-jwt"));
      noCtxHarness.drain();
      assertThat(noCtxHarness.channel().isOpen()).isFalse();
      assertThat(noCtxHarness.outbound()).isEmpty();
    }

    // 2. Nonexistent character
    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(14L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(9999L);
      missingCharHandler.handle(harness.ctx(), new JoinWorldRequest("valid-jwt"));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(harness.outbound()).hasSize(1);
      });
      JoinWorldResponse resp = (JoinWorldResponse) harness.outbound().get(0);
      assertThat(resp.success()).isFalse();
      assertThat(resp.errorMessage()).isEqualTo("Character does not exist");
    }

    // 3. Offline zone (Zone 234 has no ONLINE instance in ZoneRegistry)
    JoinWorldRequestHandler offlineZoneHandler = new JoinWorldRequestHandler(
      charRepoReturning(character(1002L, 42L, 1, 234)), zoneRegistry, sessionRegistry, dispatcher, properties, validVerifier
    );
    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(15L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(1002L);
      offlineZoneHandler.handle(harness.ctx(), new JoinWorldRequest("valid-jwt"));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(harness.outbound()).hasSize(1);
      });
      JoinWorldResponse resp = (JoinWorldResponse) harness.outbound().get(0);
      assertThat(resp.success()).isFalse();
      assertThat(resp.errorMessage()).isEqualTo("Target zone unavailable");
    }
  }

  @Test
  @DisplayName("Valid JWT + matching realm + matching account registers session and emits SetSessionZoneControlMessage + JoinWorldResponse")
  void testValidJoinWorldSucceeds() {
    CharacterRepository charRepo = charRepoReturning(character(1001L, 42L, 1, 230));
    TokenVerifier validVerifier = token -> Optional.of(new TokenClaims(42L, "admin", Instant.now().getEpochSecond() + 300));

    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, validVerifier
    );

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(13L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(1001L);

      handler.handle(harness.ctx(), new JoinWorldRequest("valid-jwt"));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(harness.outbound()).hasSize(2);
      });

      SetSessionZoneControlMessage ctrl = (SetSessionZoneControlMessage) harness.outbound().get(0);
      assertThat(ctrl.zoneId()).isEqualTo(230);
      assertThat(ctrl.host()).isEqualTo("10.0.0.230");
      assertThat(ctrl.port()).isEqualTo(9230);

      JoinWorldResponse resp = (JoinWorldResponse) harness.outbound().get(1);
      assertThat(resp.success()).isTrue();
      assertThat(resp.initialZoneId()).isEqualTo(230);
      assertThat(resp.zoneHost()).isEqualTo("10.0.0.230");
      assertThat(resp.zonePort()).isEqualTo(9230);

      assertThat(sessionRegistry.getSession(13L)).isNotNull();
      assertThat(sessionRegistry.getSession(13L).getCurrentZoneId()).isEqualTo(230);
    }
  }

  private static CharacterRepository charRepoReturning(CharacterRecord record) {
    return new CharacterRepository(null) {
      @Override
      public Optional<CharacterRecord> findById(long characterId) {
        return record != null && record.characterId() == characterId ? Optional.of(record) : Optional.empty();
      }
    };
  }

  private static CharacterRecord character(long charId, long accountId, int worldId, int zoneId) {
    return new CharacterRecord(
      accountId, charId, worldId, "Hero", (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      zoneId, 10f, 0f, 10f, 0f, 0f,
      zoneId, 10f, 0f, 10f, Instant.now()
    );
  }
}
