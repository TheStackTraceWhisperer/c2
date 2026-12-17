package catalyst.server;

import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.sdk.handler.CharacterListResponseHandler;
import catalyst.client.sdk.handler.CreateCharacterResponseHandler;
import catalyst.client.sdk.handler.GatewayErrorResponseHandler;
import catalyst.client.sdk.handler.JoinWorldResponseHandler;
import catalyst.client.sdk.handler.LoginResponseHandler;
import catalyst.client.sdk.handler.PlayerMovementResponseHandler;
import catalyst.client.sdk.handler.PongPacketHandler;
import catalyst.client.sdk.handler.ReconnectResponseHandler;
import catalyst.client.sdk.handler.SelectCharacterResponseHandler;
import catalyst.client.sdk.handler.ZoneStateDeltaHandler;
import catalyst.client.sdk.handler.ZoneTransferNotificationHandler;
import catalyst.client.sdk.handler.ZoneTransferRejectedNotificationHandler;
import catalyst.client.sdk.net.GatewayDirectoryClient;
import catalyst.client.sdk.net.QuicClient;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.domain.character.MovementFlags;
import catalyst.protocol.MessageType;
import catalyst.protocol.lobby.SelectCharacterRequest;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.ReconnectResponse;
import catalyst.protocol.world.JoinWorldRequest;
import catalyst.protocol.zone.PlayerMovementRequest;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.server.lobby.handler.NationStartingLocation;
import catalyst.server.support.BaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

public class GatewayFailoverIT extends BaseIntegrationTest {

  private static final int GATEWAY_0_PORT = 8888;
  private static final int GATEWAY_1_PORT = 8889;

  @Test
  @DisplayName("Gateway Directory advertises both healthy Gateway pods (8888 and 8889)")
  void directoryDiscoveryListsBothGateways() {
    String directoryUrl = System.getProperty("client.gateway.directory-url", "http://127.0.0.1:8081/api/gateways");
    GatewayDirectoryClient directoryClient = new GatewayDirectoryClient();

    List<GatewayDirectoryClient.DirectoryEntry> entries = directoryClient.fetchEntries(directoryUrl);
    assertThat(entries).hasSizeGreaterThanOrEqualTo(2);
    assertThat(entries).extracting(GatewayDirectoryClient.DirectoryEntry::nodeId).contains(0, 1);
    assertThat(entries).extracting(GatewayDirectoryClient.DirectoryEntry::port).contains(GATEWAY_0_PORT, GATEWAY_1_PORT);
  }

  @Test
  @DisplayName("Players concurrently use gateway-0 & gateway-1 in Zone 230 and reconnect across gateways")
  void concurrentPlayersAcrossTwoGatewaysAndFailoverReconnect() throws Exception {
    NationStartingLocation sandoria = NationStartingLocation.SANDORIA;
    QuicClient gw0Client = createClientForPort(GATEWAY_0_PORT);
    QuicClient gw1Client = createClientForPort(GATEWAY_1_PORT);
    QuicClient reconnectClient = null;
    try {
      gw0Client.connect().sync();
      gw1Client.connect().sync();

      authenticateAndJoinZone(gw0Client, TEST_USERNAME, TEST_PASSWORD, TEST_ACCOUNT_ID, 1001L, 0);
      authenticateAndJoinZone(gw1Client, TEST_USERNAME_2, TEST_PASSWORD_2, TEST_ACCOUNT_ID_2, 1002L, 1);

      sendIdleMovementAndAwaitAck(gw1Client, sandoria.posX + 2.0f, sandoria, 1002L);
      float movedX = sandoria.posX + 0.8f;
      gw0Client.send(new PlayerMovementRequest(
        movedX, sandoria.posY, sandoria.posZ, 2.0f, 0.0f, 0.0f,
        sandoria.rotYaw, sandoria.rotPitch, MovementFlags.FORWARD, 2L));

      await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
        ClientState.RemoteEntityState observed = gw1Client.getState().getRemoteEntities().get(1001L);
        assertThat(observed).isNotNull();
        assertThat(observed.x()).isCloseTo(movedX, org.assertj.core.data.Offset.offset(0.05f));
      });

      String savedJwt = gw0Client.getState().getAuthToken();
      gw0Client.close();
      await().atMost(5, TimeUnit.SECONDS)
        .until(() -> activeSessionRepository.findByAccountId(TEST_ACCOUNT_ID).isEmpty());

      reconnectClient = createClientForPort(GATEWAY_1_PORT);
      reconnectClient.connect().sync();
      reconnectToGatewayOneAndVerifyMovement(reconnectClient, savedJwt, sandoria);
    } finally {
      gw0Client.close();
      gw1Client.close();
      if (reconnectClient != null) {
        reconnectClient.close();
      }
    }
  }

  private void authenticateAndJoinZone(
      QuicClient qc, String username, String password, long accountId, long characterId, int expectedNode) {
    qc.send(new LoginRequest(username, password));
    await().atMost(LOGIN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
      .until(() -> qc.getState().getConnectionState() == ClientConnectionState.AUTHENTICATED);
    assertThat(activeSessionRepository.findByAccountId(accountId))
      .isPresent()
      .get()
      .satisfies(rec -> assertThat(rec.gatewayNode()).isEqualTo(expectedNode));

    qc.send(new SelectCharacterRequest(qc.getState().getAuthToken(), characterId));
    await().atMost(5, TimeUnit.SECONDS)
      .until(() -> qc.getState().getConnectionState() == ClientConnectionState.IN_WORLD);

    qc.send(new JoinWorldRequest(qc.getState().getAuthToken()));
    await().atMost(5, TimeUnit.SECONDS)
      .until(() -> qc.getState().getConnectionState() == ClientConnectionState.IN_ZONE);
    assertThat(qc.getState().getCurrentZoneId()).isEqualTo(230);
  }

  private void reconnectToGatewayOneAndVerifyMovement(
      QuicClient reconnectClient, String savedJwt, NationStartingLocation sandoria) throws Exception {
    CompletableFuture<ReconnectResponse> reconnectFuture = new CompletableFuture<>();
    reconnectClient.on(MessageType.RECONNECT_RESPONSE, (ctx, pkt) -> reconnectFuture.complete((ReconnectResponse) pkt));
    reconnectClient.send(new ReconnectRequest(savedJwt));

    ReconnectResponse resp = reconnectFuture.get(5, TimeUnit.SECONDS);
    assertThat(resp.success()).isTrue();
    assertThat(resp.accountId()).isEqualTo(TEST_ACCOUNT_ID);
    assertThat(activeSessionRepository.findByAccountId(TEST_ACCOUNT_ID))
      .isPresent()
      .get()
      .satisfies(rec -> assertThat(rec.gatewayNode()).isEqualTo(1));

    reconnectClient.send(new SelectCharacterRequest(savedJwt, 1001L));
    await().atMost(5, TimeUnit.SECONDS)
      .until(() -> reconnectClient.getState().getConnectionState() == ClientConnectionState.IN_WORLD);
    reconnectClient.send(new JoinWorldRequest(savedJwt));
    await().atMost(5, TimeUnit.SECONDS)
      .until(() -> reconnectClient.getState().getConnectionState() == ClientConnectionState.IN_ZONE);

    sendIdleMovementAndAwaitAck(reconnectClient, sandoria.posX, sandoria, 1001L);
  }

  private static void sendIdleMovementAndAwaitAck(
      QuicClient qc, float x, NationStartingLocation loc, long expectedCharacterId) throws Exception {
    CompletableFuture<PlayerMovementResponse> moveFuture = new CompletableFuture<>();
    qc.on(MessageType.PLAYER_MOVEMENT_RESPONSE, (ctx, pkt) -> moveFuture.complete((PlayerMovementResponse) pkt));
    qc.send(new PlayerMovementRequest(
      x, loc.posY, loc.posZ, 0f, 0f, 0f, loc.rotYaw, loc.rotPitch, MovementFlags.IDLE, 1L));
    PlayerMovementResponse ack = moveFuture.get(5, TimeUnit.SECONDS);
    assertThat(ack.characterId()).isEqualTo(expectedCharacterId);
    assertThat(ack.reconciled()).isFalse();
  }

  private QuicClient createClientForPort(int port) {
    ClientConfiguration cfg = new ClientConfiguration();
    cfg.getGateway().setHostname(System.getProperty("app.gateway.host", "127.0.0.1"));
    cfg.getGateway().setPort(port);
    cfg.getGateway().setTrustCertPath(System.getProperty("client.gateway.trust-cert-path", ""));
    ClientState state = new ClientState();
    QuicClient qc = new QuicClient(
      cfg,
      state,
      new LoginResponseHandler(state),
      new CharacterListResponseHandler(state),
      new CreateCharacterResponseHandler(state),
      new PongPacketHandler(state),
      new SelectCharacterResponseHandler(state),
      new ReconnectResponseHandler(state),
      new JoinWorldResponseHandler(state),
      new ZoneTransferNotificationHandler(state),
      new ZoneTransferRejectedNotificationHandler(state),
      new PlayerMovementResponseHandler(state),
      new ZoneStateDeltaHandler(state),
      new GatewayErrorResponseHandler(state)
    );
    qc.registerDefaultHandlers();
    return qc;
  }
}
