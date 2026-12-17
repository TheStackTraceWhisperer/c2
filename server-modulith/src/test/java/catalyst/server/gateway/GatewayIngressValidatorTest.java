package catalyst.server.gateway;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.system.GatewayErrorResponse;
import catalyst.protocol.ClientEnvelope;
import catalyst.protocol.ClientEnvelopeCodec;
import catalyst.protocol.MessageType;
import catalyst.protocol.ServiceType;
import catalyst.server.config.GatewayProperties;
import catalyst.server.config.LobbyServerProperties;
import catalyst.server.config.LoginServerProperties;
import catalyst.server.gateway.GatewayIngressValidator.IngressRejection;
import catalyst.server.gateway.backend.BackendConnectionManager;
import catalyst.server.gateway.handler.SetSessionAuthStateHandler;
import catalyst.server.gateway.handler.SetSessionCharacterHandler;
import catalyst.server.gateway.handler.SetSessionWorldHandler;
import catalyst.server.gateway.handler.SetSessionZoneHandler;
import catalyst.server.gateway.session.GatewayClientSession;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ResourceLeakDetector;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayIngressValidatorTest {

  @BeforeAll
  static void enableParanoid() {
    ResourceLeakDetector.setLevel(ResourceLeakDetector.Level.PARANOID);
  }

  private static GatewayClientSession session(boolean authenticated, long characterId, long maxBurst) {
    GatewayClientSession session = new GatewayClientSession(100L, null, maxBurst, maxBurst);
    session.setAuthenticated(authenticated);
    session.setCharacterId(characterId);
    return session;
  }

  @Test
  @DisplayName("validate rejects rate-limited session before any other check")
  void testRateLimitRejectionAndPrecedence() {
    GatewayClientSession session = session(false, 0L, 1);
    ClientEnvelope validPing = new ClientEnvelope(ServiceType.AUTH, MessageType.PING, Unpooled.EMPTY_BUFFER);
    assertThat(GatewayIngressValidator.validate(validPing, session)).isEmpty();

    // Even a spoofed packet is caught by rate limit first when bucket is exhausted
    ClientEnvelope spoofed = new ClientEnvelope(ServiceType.GATEWAY, MessageType.CTRL_SET_AUTH_STATE, Unpooled.EMPTY_BUFFER);
    Optional<IngressRejection> rejection = GatewayIngressValidator.validate(spoofed, session);

    assertThat(rejection).isPresent();
    IngressRejection r = rejection.get();
    assertThat(r.error().errorCode()).isEqualTo(GatewayErrorResponse.ERROR_RATE_LIMITED);
    assertThat(r.error().rejectedServiceId()).isEqualTo(ServiceType.GATEWAY);
    assertThat(r.error().rejectedMessageId()).isEqualTo(MessageType.CTRL_SET_AUTH_STATE);
    assertThat(r.logTag()).isEqualTo("GATEWAY-RATELIMIT");
    assertThat(r.severConnection()).isTrue();
  }

  @Test
  @DisplayName("validate rejects GATEWAY service, reserved message IDs (< 50), and SESSION_DISCONNECTED")
  void testSpoofedAndReservedPacketsRejected() {
    GatewayClientSession session = session(true, 42L, 100);
    short[][] spoofed = {
      {ServiceType.GATEWAY, MessageType.LOGIN_REQUEST},
      {ServiceType.AUTH, (short) 0},
      {ServiceType.AUTH, (short) 49},
      {ServiceType.LOBBY, MessageType.CTRL_SET_ZONE},
      {ServiceType.ZONE, MessageType.SESSION_DISCONNECTED}
    };

    for (short[] pair : spoofed) {
      Optional<IngressRejection> rejection = GatewayIngressValidator.validate(
        new ClientEnvelope(pair[0], pair[1], Unpooled.EMPTY_BUFFER),
        session
      );
      assertThat(rejection).isPresent();
      IngressRejection r = rejection.get();
      assertThat(r.error().errorCode()).isEqualTo(GatewayErrorResponse.ERROR_MALFORMED_PAYLOAD);
      assertThat(r.error().rejectedServiceId()).isEqualTo(pair[0]);
      assertThat(r.error().rejectedMessageId()).isEqualTo(pair[1]);
      assertThat(r.logTag()).isEqualTo("GATEWAY-SECURITY");
      assertThat(r.severConnection()).isTrue();
    }
  }

  @Test
  @DisplayName("validate rejects unauthenticated access to LOBBY, WORLD, and ZONE")
  void testAuthenticationRequiredForLobbyWorldZone() {
    GatewayClientSession unauth = session(false, 0L, 100);
    short[][] protectedCalls = {
      {ServiceType.LOBBY, MessageType.CHARACTER_LIST_REQUEST},
      {ServiceType.WORLD, MessageType.JOIN_WORLD_REQUEST},
      {ServiceType.ZONE, MessageType.PLAYER_MOVEMENT_REQUEST}
    };

    for (short[] pair : protectedCalls) {
      for (GatewayClientSession s : new GatewayClientSession[]{null, unauth}) {
        Optional<IngressRejection> rejection = GatewayIngressValidator.validate(
          new ClientEnvelope(pair[0], pair[1], Unpooled.EMPTY_BUFFER),
          s
        );
        assertThat(rejection).isPresent();
        assertThat(rejection.get().error().errorCode()).isEqualTo(GatewayErrorResponse.ERROR_UNAUTHENTICATED);
        assertThat(rejection.get().severConnection()).isTrue();
      }
    }
  }

  @Test
  @DisplayName("validate rejects WORLD and ZONE packets when character is not selected")
  void testCharacterSelectionRequiredForWorldAndZone() {
    GatewayClientSession authNoChar = session(true, 0L, 100);
    short[][] charRequiredCalls = {
      {ServiceType.WORLD, MessageType.JOIN_WORLD_REQUEST},
      {ServiceType.ZONE, MessageType.PLAYER_MOVEMENT_REQUEST}
    };

    for (short[] pair : charRequiredCalls) {
      Optional<IngressRejection> rejection = GatewayIngressValidator.validate(
        new ClientEnvelope(pair[0], pair[1], Unpooled.EMPTY_BUFFER),
        authNoChar
      );
      assertThat(rejection).isPresent();
      assertThat(rejection.get().error().errorCode()).isEqualTo(GatewayErrorResponse.ERROR_INVALID_SESSION_STATE);
      assertThat(rejection.get().severConnection()).isTrue();
    }
  }

  @Test
  @DisplayName("validate allows valid AUTH, LOBBY, WORLD, and ZONE requests matching session state")
  void testValidRequestsPassValidation() {
    assertThat(GatewayIngressValidator.validate(
      new ClientEnvelope(ServiceType.AUTH, MessageType.LOGIN_REQUEST, Unpooled.EMPTY_BUFFER),
      null
    )).isEmpty();

    GatewayClientSession authNoChar = session(true, 0L, 100);
    assertThat(GatewayIngressValidator.validate(
      new ClientEnvelope(ServiceType.LOBBY, MessageType.CHARACTER_LIST_REQUEST, Unpooled.EMPTY_BUFFER),
      authNoChar
    )).isEmpty();

    GatewayClientSession inGame = session(true, 999L, 100);
    assertThat(GatewayIngressValidator.validate(
      new ClientEnvelope(ServiceType.WORLD, MessageType.JOIN_WORLD_REQUEST, Unpooled.EMPTY_BUFFER),
      inGame
    )).isEmpty();
    assertThat(GatewayIngressValidator.validate(
      new ClientEnvelope(ServiceType.ZONE, MessageType.PLAYER_MOVEMENT_REQUEST, Unpooled.EMPTY_BUFFER),
      inGame
    )).isEmpty();
  }

  @Test
  @DisplayName("GatewayInboundStreamHandler rejects rate-limit, unauthenticated, and invalid-state frames with zero ByteBuf leaks")
  void testInboundHandlerRejectionsZeroLeak() {
    BackendConnectionManager connMgr = new BackendConnectionManager(new LoginServerProperties(), new LobbyServerProperties());
    QuicGateway gw = new QuicGateway(
      new GatewayProperties(),
      connMgr,
      new SetSessionAuthStateHandler(),
      new SetSessionCharacterHandler(),
      new SetSessionWorldHandler(),
      new SetSessionZoneHandler(connMgr)
    );

    assertRejectionAndSever(gw, session(false, 0L, 100), ServiceType.LOBBY, MessageType.CHARACTER_LIST_REQUEST,
      GatewayErrorResponse.ERROR_UNAUTHENTICATED);
    assertRejectionAndSever(gw, session(true, 0L, 100), ServiceType.ZONE, MessageType.PLAYER_MOVEMENT_REQUEST,
      GatewayErrorResponse.ERROR_INVALID_SESSION_STATE);

    GatewayClientSession exhausted = session(true, 55L, 1);
    exhausted.getRateLimiter().tryConsume();
    assertRejectionAndSever(gw, exhausted, ServiceType.AUTH, MessageType.PING,
      GatewayErrorResponse.ERROR_RATE_LIMITED);
  }

  private static void assertRejectionAndSever(
      QuicGateway gw,
      GatewayClientSession session,
      short serviceId,
      short messageId,
      short expectedErrorCode) {
    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec(), new GatewayInboundStreamHandler(gw));
    clientChannel.attr(GatewayClientSession.KEY).set(session);
    ByteBuf payload = clientChannel.alloc().buffer(8).writeLong(12345L);
    try {
      assertThat(clientChannel.writeInbound(new ClientEnvelope(serviceId, messageId, payload))).isFalse();
      assertThat(payload.refCnt()).isZero();

      ByteBuf frame = clientChannel.readOutbound();
      assertThat(frame).isNotNull();
      EmbeddedChannel decoder = new EmbeddedChannel(new ClientEnvelopeCodec());
      try {
        assertThat(decoder.writeInbound(frame)).isTrue();
        ClientEnvelope env = decoder.readInbound();
        assertThat(env).isNotNull();
        byte[] bytes = new byte[env.payload().readableBytes()];
        env.payload().readBytes(bytes);
        GatewayErrorResponse err = (GatewayErrorResponse) ForySerializationProvider.get().deserialize(bytes);
        assertThat(err.errorCode()).isEqualTo(expectedErrorCode);
        assertThat(err.rejectedServiceId()).isEqualTo(serviceId);
        assertThat(err.rejectedMessageId()).isEqualTo(messageId);
        assertThat(env.release()).isTrue();
        assertThat(frame.refCnt()).isZero();
      } finally {
        decoder.finishAndReleaseAll();
      }
      assertThat(clientChannel.isOpen()).isFalse();
    } finally {
      clientChannel.finishAndReleaseAll();
    }
  }
}
