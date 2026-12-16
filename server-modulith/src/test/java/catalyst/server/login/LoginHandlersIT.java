package catalyst.server.login;

import catalyst.protocol.system.PingMessage;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.login.LoginResponse;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.ReconnectResponse;
import catalyst.server.login.handler.LoginRequestHandler;
import catalyst.server.login.handler.PingPacketHandler;
import catalyst.server.login.handler.ReconnectRequestHandler;
import catalyst.server.core.SessionContext;
import catalyst.server.login.auth.JwtTokenIssuer;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.auth.RsaKeyProvider;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.AccountRecord;
import catalyst.server.protocol.SetSessionAuthStateControlMessage;
import catalyst.server.protocol.SetSessionCharacterControlMessage;
import catalyst.server.repository.AccountRepository;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.security.Argon2PasswordEncoder;
import catalyst.server.support.PostgresTestSupport;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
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
class LoginHandlersIT {

  private VirtualThreadTaskDispatcher dispatcher;

  @BeforeEach
  void setUp() {
    PostgresTestSupport.resetMutableTables();
    dispatcher = new VirtualThreadTaskDispatcher();
  }

  @AfterEach
  void tearDown() {
    dispatcher.shutdown();
  }

  private static <T> T awaitOutbound(EmbeddedChannel ch, Class<T> type) {
    await().atMost(15, TimeUnit.SECONDS).untilAsserted(() -> {
      ch.runPendingTasks();
      assertThat(ch.outboundMessages()).anyMatch(type::isInstance);
    });
    return type.cast(ch.readOutbound());
  }

  private void assertRejectedLogin(LoginRequestHandler handler, EmbeddedChannel ch, String user, String pass, String expectedFragment) {
    handler.handle(ch.pipeline().firstContext(), new LoginRequest(user, pass));
    LoginResponse resp = awaitOutbound(ch, LoginResponse.class);
    assertThat(resp.success()).isFalse();
    assertThat(resp.token()).isEmpty();
    assertThat(resp.errorMessage()).isNotBlank();
    if (expectedFragment != null) {
      assertThat(resp.errorMessage()).containsIgnoringCase(expectedFragment);
    }
  }

  @Test
  @DisplayName("LoginRequestHandler validates inputs, verifies passwords/JWT/duplicate logins, and gates auto-register")
  void testLoginRequestHandlerHardening() {
    AccountRepository accounts = PostgresTestSupport.bean(AccountRepository.class);
    ActiveSessionJdbcRepository sessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);
    Argon2PasswordEncoder encoder = PostgresTestSupport.bean(Argon2PasswordEncoder.class);
    JwtTokenIssuer issuer = PostgresTestSupport.bean(JwtTokenIssuer.class);
    JwtTokenVerifier verifier = PostgresTestSupport.bean(JwtTokenVerifier.class);

    LoginRequestHandler autoRegDisabled = new LoginRequestHandler(
      accounts, sessionRepo, encoder, issuer, dispatcher, false
    );
    LoginRequestHandler autoRegEnabled = new LoginRequestHandler(
      accounts, sessionRepo, encoder, issuer, dispatcher, true
    );

    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    ch.attr(SessionContext.SESSION_ID).set(500L);
    try {
      assertRejectedLogin(autoRegEnabled, ch, "  ", "pw", null);
      assertRejectedLogin(autoRegEnabled, ch, "alice", "x".repeat(129), null);
      assertRejectedLogin(autoRegDisabled, ch, "newuser", "pw123", null);

      // Auto-register creates account, issues verifiable JWT, emits SetSessionAuthStateControlMessage
      autoRegEnabled.handle(ch.pipeline().firstContext(), new LoginRequest("newuser", "pw123"));
      await().atMost(15, TimeUnit.SECONDS).untilAsserted(() -> {
        ch.runPendingTasks();
        assertThat(ch.outboundMessages()).hasSize(2);
      });
      long newUserId = accounts.findByUsername("newuser").orElseThrow().id();

      SetSessionAuthStateControlMessage authCtrl = ch.readOutbound();
      assertThat(authCtrl.authenticated()).isTrue();
      assertThat(authCtrl.accountId()).isEqualTo(newUserId);
      LoginResponse regResp = ch.readOutbound();
      assertThat(regResp.success()).isTrue();
      assertThat(verifier.verify(regResp.token())).isPresent().get()
        .satisfies(claims -> assertThat(claims.accountId()).isEqualTo(newUserId));
      assertThat(sessionRepo.findByAccountId(newUserId)).isPresent();

      EmbeddedChannel dupCh = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
      dupCh.attr(SessionContext.SESSION_ID).set(501L);
      try {
        assertRejectedLogin(autoRegEnabled, dupCh, "newuser", "pw123", "already logged in");
      } finally {
        dupCh.finishAndReleaseAll();
      }

      sessionRepo.deleteByAccountId(newUserId);
      assertRejectedLogin(autoRegEnabled, ch, "newuser", "wrongpw", "Invalid credentials");
      assertThat(sessionRepo.findByAccountId(newUserId)).isEmpty();

      accounts.save(new AccountRecord(
        null, "banned", "b@x", encoder.encode("pw123"), "SUSPENDED", Instant.now(), Instant.now()
      ));
      assertRejectedLogin(autoRegEnabled, ch, "banned", "pw123", "not active");
    } finally {
      ch.finishAndReleaseAll();
    }
  }

  private void assertReconnectRejected(ReconnectRequestHandler handler, EmbeddedChannel ch, String token) {
    handler.handle(ch.pipeline().firstContext(), new ReconnectRequest(token));
    ReconnectResponse resp = awaitOutbound(ch, ReconnectResponse.class);
    assertThat(resp.success()).isFalse();
    assertThat(resp.errorMessage()).isNotBlank();
  }

  private void assertReconnectSucceeded(
      ReconnectRequestHandler handler, String token, long sessionId, long accountId, long expectedCharId) {
    int expectedMessages = expectedCharId > 0L ? 3 : 2;
    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    ch.attr(SessionContext.SESSION_ID).set(sessionId);
    try {
      handler.handle(ch.pipeline().firstContext(), new ReconnectRequest(token));
      await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
        ch.runPendingTasks();
        assertThat(ch.outboundMessages()).hasSize(expectedMessages);
      });
      SetSessionAuthStateControlMessage authCtrl = ch.readOutbound();
      assertThat(authCtrl.authenticated()).isTrue();
      assertThat(authCtrl.accountId()).isEqualTo(accountId);
      if (expectedCharId > 0L) {
        SetSessionCharacterControlMessage charCtrl = ch.readOutbound();
        assertThat(charCtrl.characterId()).isEqualTo(expectedCharId);
      }
      ReconnectResponse ok = ch.readOutbound();
      assertThat(ok.success()).isTrue();
      assertThat(ok.accountId()).isEqualTo(accountId);
      assertThat(ok.characterId()).isEqualTo(expectedCharId);
    } finally {
      ch.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("ReconnectRequestHandler validates JWT, rejects mismatched session, handles null characterId, and restores active characterId")
  void testReconnectRequestHandlerSessionAndCharacterRestoration() {
    ActiveSessionJdbcRepository sessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);
    long accountId = PostgresTestSupport.seedAccount("hero").id();
    JwtTokenIssuer issuer = PostgresTestSupport.bean(JwtTokenIssuer.class);
    JwtTokenVerifier verifier = PostgresTestSupport.bean(JwtTokenVerifier.class);

    ReconnectRequestHandler handler = new ReconnectRequestHandler(verifier, sessionRepo, dispatcher);
    String token = issuer.issueToken(accountId, "hero", 15);
    sessionRepo.upsert(accountId, 100L, 1, 1001L, Instant.now(), Instant.now());

    EmbeddedChannel otherCh = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    otherCh.attr(SessionContext.SESSION_ID).set(200L);
    try {
      assertReconnectRejected(handler, otherCh, token);
      assertReconnectRejected(handler, otherCh, "invalid.jwt.token");
    } finally {
      otherCh.finishAndReleaseAll();
    }

    assertReconnectSucceeded(handler, token, 100L, accountId, 1001L);

    sessionRepo.upsert(accountId, 300L, 1, null, Instant.now(), Instant.now());
    assertReconnectSucceeded(handler, token, 300L, accountId, 0L);
  }

  @Test
  @DisplayName("PingPacketHandler responds immediately when active and skips when inactive")
  void testPingPacketHandlerImmediateAndActiveCheck() {
    PingPacketHandler handler = new PingPacketHandler();
    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    ch.attr(SessionContext.SESSION_ID).set(1L);
    ChannelHandlerContext ctx = ch.pipeline().firstContext();
    try {
      handler.handle(ctx, new PingMessage(42L, "ping"));
      PongMessage pong = ch.readOutbound();
      assertThat(pong).isNotNull();
      assertThat(pong.timestamp()).isEqualTo(42L);
      assertThat(pong.message()).isEqualTo("PONG");

      ch.close().syncUninterruptibly();
      handler.handle(ctx, new PingMessage(43L, "ping"));
      assertThat((Object) ch.readOutbound()).isNull();
    } finally {
      ch.finishAndReleaseAll();
    }
  }
}
