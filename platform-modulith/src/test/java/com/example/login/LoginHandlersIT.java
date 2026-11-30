package com.example.login;

import com.example.common.dto.PingMessage;
import com.example.common.dto.PongMessage;
import com.example.login.dto.LoginRequest;
import com.example.login.dto.LoginResponse;
import com.example.login.dto.ReconnectRequest;
import com.example.login.dto.ReconnectResponse;
import com.example.login.handler.LoginRequestHandler;
import com.example.login.handler.PingPacketHandler;
import com.example.login.handler.ReconnectRequestHandler;
import com.example.server.SessionContext;
import com.example.login.auth.JwtTokenIssuer;
import com.example.server.auth.JwtTokenVerifier;
import com.example.server.auth.RsaKeyProvider;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.AccountRecord;
import com.example.server.protocol.SetSessionAuthStateControlMessage;
import com.example.server.protocol.SetSessionCharacterControlMessage;
import com.example.server.repository.AccountRepository;
import com.example.server.repository.ActiveSessionJdbcRepository;
import com.example.server.security.Argon2PasswordEncoder;
import com.example.support.PostgresTestSupport;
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

  @Test
  @DisplayName("LoginRequestHandler validates inputs, verifies passwords/JWT/duplicate logins, and gates auto-register")
  void testLoginRequestHandlerHardening() {
    AccountRepository accounts = PostgresTestSupport.bean(AccountRepository.class);
    ActiveSessionJdbcRepository sessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);
    Argon2PasswordEncoder encoder = PostgresTestSupport.bean(Argon2PasswordEncoder.class);
    RsaKeyProvider keys = PostgresTestSupport.bean(RsaKeyProvider.class);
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
      // Blank username rejected
      autoRegEnabled.handle(ch.pipeline().firstContext(), new LoginRequest("  ", "pw"));
      LoginResponse blankResp = awaitOutbound(ch, LoginResponse.class);
      assertThat(blankResp.success()).isFalse();
      assertThat(blankResp.errorMessage()).isNotBlank();

      // Oversized password (>128) rejected
      autoRegEnabled.handle(ch.pipeline().firstContext(), new LoginRequest("alice", "x".repeat(129)));
      LoginResponse longPwResp = awaitOutbound(ch, LoginResponse.class);
      assertThat(longPwResp.success()).isFalse();
      assertThat(longPwResp.errorMessage()).isNotBlank();

      // Unknown user rejected when auto-register=false
      autoRegDisabled.handle(ch.pipeline().firstContext(), new LoginRequest("newuser", "pw123"));
      LoginResponse disabledRegResp = awaitOutbound(ch, LoginResponse.class);
      assertThat(disabledRegResp.success()).isFalse();
      assertThat(disabledRegResp.errorMessage()).isNotBlank();

      // Auto-register creates account, issues verifiable JWT, emits SetSessionAuthStateControlMessage
      autoRegEnabled.handle(ch.pipeline().firstContext(), new LoginRequest("newuser", "pw123"));
      await().atMost(15, TimeUnit.SECONDS).untilAsserted(() -> {
        ch.runPendingTasks();
        assertThat(ch.outboundMessages()).hasSize(2);
      });
      AccountRecord createdAccount = accounts.findByUsername("newuser").orElseThrow();
      long newUserId = createdAccount.id();

      SetSessionAuthStateControlMessage authCtrl = ch.readOutbound();
      assertThat(authCtrl.authenticated()).isTrue();
      assertThat(authCtrl.accountId()).isEqualTo(newUserId);
      LoginResponse regResp = ch.readOutbound();
      assertThat(regResp.success()).isTrue();
      assertThat(regResp.token()).isNotBlank();
      assertThat(verifier.verify(regResp.token())).isPresent().get()
        .satisfies(claims -> assertThat(claims.accountId()).isEqualTo(newUserId));
      assertThat(sessionRepo.findByAccountId(newUserId)).isPresent();

      // Duplicate concurrent session rejected for already-logged-in account
      EmbeddedChannel dupCh = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
      dupCh.attr(SessionContext.SESSION_ID).set(501L);
      try {
        autoRegEnabled.handle(dupCh.pipeline().firstContext(), new LoginRequest("newuser", "pw123"));
        LoginResponse dupResp = awaitOutbound(dupCh, LoginResponse.class);
        assertThat(dupResp.success()).isFalse();
        assertThat(dupResp.token()).isEmpty();
        assertThat(dupResp.errorMessage()).containsIgnoringCase("already logged in");
      } finally {
        dupCh.finishAndReleaseAll();
      }

      // Existing account password verification rejects wrong password and leaves session unregistered
      sessionRepo.deleteByAccountId(newUserId);
      autoRegEnabled.handle(ch.pipeline().firstContext(), new LoginRequest("newuser", "wrongpw"));
      LoginResponse wrongPwResp = awaitOutbound(ch, LoginResponse.class);
      assertThat(wrongPwResp.success()).isFalse();
      assertThat(wrongPwResp.token()).isEmpty();
      assertThat(wrongPwResp.errorMessage()).contains("Invalid credentials");
      assertThat(sessionRepo.findByAccountId(newUserId)).isEmpty();

      // Suspended account rejected even with matching password
      accounts.save(new AccountRecord(
        null, "banned", "b@x", encoder.encode("pw123"), "SUSPENDED", Instant.now(), Instant.now()
      ));
      autoRegEnabled.handle(ch.pipeline().firstContext(), new LoginRequest("banned", "pw123"));
      LoginResponse bannedResp = awaitOutbound(ch, LoginResponse.class);
      assertThat(bannedResp.success()).isFalse();
      assertThat(bannedResp.errorMessage()).contains("not active");
    } finally {
      ch.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("ReconnectRequestHandler validates JWT, rejects mismatched session, handles null characterId, and restores active characterId")
  void testReconnectRequestHandlerSessionAndCharacterRestoration() {
    ActiveSessionJdbcRepository sessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);
    AccountRecord hero = PostgresTestSupport.seedAccount("hero");
    long accountId = hero.id();

    JwtTokenIssuer issuer = PostgresTestSupport.bean(JwtTokenIssuer.class);
    JwtTokenVerifier verifier = PostgresTestSupport.bean(JwtTokenVerifier.class);

    ReconnectRequestHandler handler = new ReconnectRequestHandler(verifier, sessionRepo, dispatcher);
    String token = issuer.issueToken(accountId, "hero", 15);

    // Existing live session on Session #100 with selected character 1001
    sessionRepo.upsert(accountId, 100L, 1, 1001L, Instant.now(), Instant.now());

    EmbeddedChannel otherCh = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    otherCh.attr(SessionContext.SESSION_ID).set(200L);
    try {
      handler.handle(otherCh.pipeline().firstContext(), new ReconnectRequest(token));
      ReconnectResponse rejected = awaitOutbound(otherCh, ReconnectResponse.class);
      assertThat(rejected.success()).isFalse();
      assertThat(rejected.errorMessage()).isNotBlank();

      // Invalid JWT rejected cleanly
      handler.handle(otherCh.pipeline().firstContext(), new ReconnectRequest("invalid.jwt.token"));
      ReconnectResponse invalidJwt = awaitOutbound(otherCh, ReconnectResponse.class);
      assertThat(invalidJwt.success()).isFalse();
      assertThat(invalidJwt.errorMessage()).isNotBlank();
    } finally {
      otherCh.finishAndReleaseAll();
    }

    // Reconnecting on same Session #100 preserves characterId=1001 and emits SetSessionCharacterControlMessage
    EmbeddedChannel sameCh = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    sameCh.attr(SessionContext.SESSION_ID).set(100L);
    try {
      handler.handle(sameCh.pipeline().firstContext(), new ReconnectRequest(token));
      await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
        sameCh.runPendingTasks();
        assertThat(sameCh.outboundMessages()).hasSize(3);
      });
      SetSessionAuthStateControlMessage authCtrl = sameCh.readOutbound();
      assertThat(authCtrl.authenticated()).isTrue();
      assertThat(authCtrl.accountId()).isEqualTo(accountId);
      SetSessionCharacterControlMessage charCtrl = sameCh.readOutbound();
      assertThat(charCtrl.characterId()).isEqualTo(1001L);
      ReconnectResponse ok = sameCh.readOutbound();
      assertThat(ok.success()).isTrue();
      assertThat(ok.accountId()).isEqualTo(accountId);
      assertThat(ok.characterId()).isEqualTo(1001L);
    } finally {
      sameCh.finishAndReleaseAll();
    }

    // Reconnect without selected character does not emit SetSessionCharacterControlMessage
    sessionRepo.upsert(accountId, 300L, 1, null, Instant.now(), Instant.now());
    EmbeddedChannel noCharCh = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    noCharCh.attr(SessionContext.SESSION_ID).set(300L);
    try {
      handler.handle(noCharCh.pipeline().firstContext(), new ReconnectRequest(token));
      await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
        noCharCh.runPendingTasks();
        assertThat(noCharCh.outboundMessages()).hasSize(2);
      });
      SetSessionAuthStateControlMessage authCtrl = noCharCh.readOutbound();
      assertThat(authCtrl.authenticated()).isTrue();
      assertThat(authCtrl.accountId()).isEqualTo(accountId);
      ReconnectResponse okNoChar = noCharCh.readOutbound();
      assertThat(okNoChar.success()).isTrue();
      assertThat(okNoChar.characterId()).isZero();
    } finally {
      noCharCh.finishAndReleaseAll();
    }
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
