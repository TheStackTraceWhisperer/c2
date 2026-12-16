package catalyst.server.world.handler;

import catalyst.server.config.WorldServerProperties;
import catalyst.server.core.SessionContext;
import catalyst.server.login.auth.JwtTokenIssuer;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.AccountRecord;
import catalyst.server.entity.CharacterRecord;
import catalyst.data.zoneinstance.ZoneInstanceRecord;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.repository.CharacterRepository;
import catalyst.data.zoneinstance.ZoneInstanceJdbcRepository;
import catalyst.server.support.PostgresTestSupport;
import catalyst.server.support.TestEmbeddedChannelUtil;
import catalyst.protocol.world.JoinWorldRequest;
import catalyst.protocol.world.JoinWorldResponse;
import catalyst.server.world.registry.WorldSessionRegistry;
import catalyst.server.world.registry.ZoneRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Tag("requires-docker")
class JoinWorldRequestHandlerIT {

  private WorldServerProperties properties;
  private WorldSessionRegistry sessionRegistry;
  private ZoneRegistry zoneRegistry;
  private CharacterRepository charRepo;
  private JwtTokenIssuer issuer;
  private JwtTokenVerifier verifier;
  private VirtualThreadTaskDispatcher dispatcher;
  private AccountRecord admin;

  @BeforeEach
  void setUp() {
    PostgresTestSupport.resetMutableTables();
    properties = new WorldServerProperties();
    properties.setHost("127.0.0.1");
    properties.setPort(9001);
    properties.setRealmId(1);

    ZoneInstanceJdbcRepository instanceRepo = PostgresTestSupport.bean(ZoneInstanceJdbcRepository.class);
    ZoneInstanceRecord w1Zone230 = instanceRepo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 230).orElseThrow();
    instanceRepo.updateEndpoint(w1Zone230.id(), "10.0.0.230", 9230, "ONLINE");

    charRepo = PostgresTestSupport.bean(CharacterRepository.class);
    issuer = PostgresTestSupport.bean(JwtTokenIssuer.class);
    verifier = PostgresTestSupport.bean(JwtTokenVerifier.class);
    zoneRegistry = new ZoneRegistry(instanceRepo);
    sessionRegistry = new WorldSessionRegistry();
    dispatcher = new VirtualThreadTaskDispatcher();
    admin = PostgresTestSupport.seedAccount("admin");
  }

  @AfterEach
  void tearDown() {
    dispatcher.shutdown();
  }

  @Test
  @DisplayName("Rejects invalid or expired JWT authToken")
  void testRejectsInvalidToken() {
    CharacterRecord hero = seedCharacter(admin.id(), 1, "BadJwtHero", 230);
    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, verifier
    );

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(10L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(hero.characterId());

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
    CharacterRecord offWorldHero = seedCharacter(admin.id(), 2, "BahamutHero", 234);
    String validJwt = issuer.issueToken(admin.id(), "admin", 15);
    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, verifier
    );

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(11L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(offWorldHero.characterId());

      handler.handle(harness.ctx(), new JoinWorldRequest(validJwt));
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
    AccountRecord otherAccount = PostgresTestSupport.seedAccount("other_owner");
    CharacterRecord otherChar = seedCharacter(otherAccount.id(), 1, "OtherHero", 230);
    String validJwt = issuer.issueToken(admin.id(), "admin", 15);
    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, verifier
    );

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(12L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(otherChar.characterId());

      handler.handle(harness.ctx(), new JoinWorldRequest(validJwt));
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
    String validJwt = issuer.issueToken(admin.id(), "admin", 15);
    CharacterRecord offlineZoneChar = seedCharacter(admin.id(), 1, "OfflineZoneHero", 234);

    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, verifier
    );

    // 1. Missing SessionContext closes channel immediately
    try (var noCtxHarness = TestEmbeddedChannelUtil.createHarness()) {
      handler.handle(noCtxHarness.ctx(), new JoinWorldRequest(validJwt));
      noCtxHarness.drain();
      assertThat(noCtxHarness.channel().isOpen()).isFalse();
      assertThat(noCtxHarness.outbound()).isEmpty();
    }

    // 2. Nonexistent character
    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(14L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(9999L);
      handler.handle(harness.ctx(), new JoinWorldRequest(validJwt));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(harness.outbound()).hasSize(1);
      });
      JoinWorldResponse resp = (JoinWorldResponse) harness.outbound().get(0);
      assertThat(resp.success()).isFalse();
      assertThat(resp.errorMessage()).isEqualTo("Character does not exist");
    }

    // 3. Offline zone (Zone 234 has empty host / PENDING status in Postgres)
    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(15L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(offlineZoneChar.characterId());
      handler.handle(harness.ctx(), new JoinWorldRequest(validJwt));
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
    CharacterRecord hero = seedCharacter(admin.id(), 1, "ValidHero", 230);
    String validJwt = issuer.issueToken(admin.id(), "admin", 15);
    JoinWorldRequestHandler handler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, verifier
    );

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      harness.channel().attr(SessionContext.SESSION_ID).set(13L);
      harness.channel().attr(SessionContext.CHARACTER_ID).set(hero.characterId());

      handler.handle(harness.ctx(), new JoinWorldRequest(validJwt));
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

  private CharacterRecord seedCharacter(long accountId, int worldId, String name, int zoneId) {
    return charRepo.save(new CharacterRecord(
      accountId, 0L, worldId, name, (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      zoneId, 10f, 0f, 10f, 0f, 0f,
      zoneId, 10f, 0f, 10f, Instant.now()
    ));
  }
}
