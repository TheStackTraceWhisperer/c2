package catalyst.server;

import catalyst.client.sdk.net.QuicClient;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.MessageType;
import catalyst.domain.character.MovementFlags;
import catalyst.server.lobby.handler.NationStartingLocation;
import catalyst.protocol.lobby.SelectCharacterRequest;
import catalyst.protocol.login.LoginRequest;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.support.BaseIntegrationTest;
import catalyst.protocol.world.JoinWorldRequest;
import catalyst.protocol.world.WorldWarpRequest;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import catalyst.protocol.zone.PlayerMovementRequest;
import catalyst.protocol.zone.PlayerMovementResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

public class ZoneSimulationIT extends BaseIntegrationTest {

  @Test
  @DisplayName("Persistence Checkpoint: Moving in S. San d'Oria (230) persists dirty state to PostgreSQL")
  void testMovementPersistedToPostgresOnDisconnect() throws Exception {
    client.send(new LoginRequest(TEST_USERNAME, TEST_PASSWORD));
    await().atMost(LOGIN_TIMEOUT_SECONDS, TimeUnit.SECONDS).until(() ->
      client.getState().getConnectionState() == ClientConnectionState.AUTHENTICATED
    );

    client.send(new SelectCharacterRequest(client.getState().getAuthToken(), 1001L));
    await().atMost(5, TimeUnit.SECONDS).until(() ->
      client.getState().getConnectionState() == ClientConnectionState.IN_WORLD
    );

    client.send(new JoinWorldRequest(client.getState().getAuthToken()));
    await().atMost(5, TimeUnit.SECONDS).until(() ->
      client.getState().getConnectionState() == ClientConnectionState.IN_ZONE
    );
    assertThat(client.getState().getCurrentZoneId()).isEqualTo(230);

    CompletableFuture<PlayerMovementResponse> moveFuture = new CompletableFuture<>();
    client.on(MessageType.PLAYER_MOVEMENT_RESPONSE, (ctx, packet) -> moveFuture.complete((PlayerMovementResponse) packet));

    NationStartingLocation sandoria = NationStartingLocation.SANDORIA;
    float targetX = sandoria.posX + 0.5f;
    float expectedX = targetX + 1.0f * 0.05f;
    client.send(new PlayerMovementRequest(
      targetX, sandoria.posY, sandoria.posZ,
      1.0f, 0.0f, 0.0f,
      sandoria.rotYaw, sandoria.rotPitch,
      MovementFlags.FORWARD, 1L
    ));
    PlayerMovementResponse moveResp = moveFuture.get(5, TimeUnit.SECONDS);
    assertThat(moveResp.characterId()).isEqualTo(1001L);
    assertThat(moveResp.reconciled()).isFalse();
    assertThat(moveResp.x()).isCloseTo(expectedX, org.assertj.core.data.Offset.offset(0.01f));

    client.close();

    await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
      Optional<CharacterRecord> record = characterRepository.findById(1001L);
      assertThat(record).isPresent();
      assertThat(record.get().posX()).isCloseTo(expectedX, org.assertj.core.data.Offset.offset(0.01f));
      assertThat(record.get().posY()).isEqualTo(sandoria.posY);
      assertThat(record.get().posZ()).isEqualTo(sandoria.posZ);
      assertThat(record.get().zoneId()).isEqualTo(sandoria.zoneId);
    });
  }

  @Test
  @DisplayName("20 Hz Multiplayer AoI: Moving in S. San d'Oria streams updates to distinct account observer")
  void testMultiplayerSpatialAoIBroadcast() throws Exception {
    NationStartingLocation sandoria = NationStartingLocation.SANDORIA;

    // 1. Client A (Account 1: admin, Character 1001: Elvaan WAR at NationStartingLocation.SANDORIA)
    client.send(new LoginRequest(TEST_USERNAME, TEST_PASSWORD));
    await().atMost(LOGIN_TIMEOUT_SECONDS, TimeUnit.SECONDS).until(() -> client.getState().getConnectionState() == ClientConnectionState.AUTHENTICATED);
    client.send(new SelectCharacterRequest(client.getState().getAuthToken(), 1001L));
    await().atMost(5, TimeUnit.SECONDS).until(() -> client.getState().getConnectionState() == ClientConnectionState.IN_WORLD);
    client.send(new JoinWorldRequest(client.getState().getAuthToken()));
    await().atMost(5, TimeUnit.SECONDS).until(() -> client.getState().getConnectionState() == ClientConnectionState.IN_ZONE);

    CompletableFuture<PlayerMovementResponse> clientAMove1 = new CompletableFuture<>();
    client.on(MessageType.PLAYER_MOVEMENT_RESPONSE, (ctx, packet) -> clientAMove1.complete((PlayerMovementResponse) packet));
    client.send(new PlayerMovementRequest(
      sandoria.posX, sandoria.posY, sandoria.posZ,
      0, 0, 0,
      sandoria.rotYaw, sandoria.rotPitch,
      MovementFlags.IDLE, 1L
    ));
    PlayerMovementResponse respA1 = clientAMove1.get(5, TimeUnit.SECONDS);
    assertThat(respA1.characterId()).isEqualTo(1001L);
    assertThat(respA1.reconciled()).isFalse();

    // 2. Client B (Account 2: player2, Character 1002: Tarutaru BLM at posX + 2.0m in same AoI cell)
    QuicClient clientB = createIsolatedQuicClient();
    clientB.connect().sync();

    try {
      clientB.send(new LoginRequest(TEST_USERNAME_2, TEST_PASSWORD_2));
      await().atMost(LOGIN_TIMEOUT_SECONDS, TimeUnit.SECONDS).until(() -> clientB.getState().getConnectionState() == ClientConnectionState.AUTHENTICATED);
      clientB.send(new SelectCharacterRequest(clientB.getState().getAuthToken(), 1002L));
      await().atMost(5, TimeUnit.SECONDS).until(() -> clientB.getState().getConnectionState() == ClientConnectionState.IN_WORLD);
      clientB.send(new JoinWorldRequest(clientB.getState().getAuthToken()));
      await().atMost(5, TimeUnit.SECONDS).until(() -> clientB.getState().getConnectionState() == ClientConnectionState.IN_ZONE);

      CompletableFuture<PlayerMovementResponse> clientBMove1 = new CompletableFuture<>();
      clientB.on(MessageType.PLAYER_MOVEMENT_RESPONSE, (ctx, packet) -> clientBMove1.complete((PlayerMovementResponse) packet));
      clientB.send(new PlayerMovementRequest(
        sandoria.posX + 2.0f, sandoria.posY, sandoria.posZ,
        0, 0, 0,
        0, 0,
        MovementFlags.IDLE, 1L
      ));
      PlayerMovementResponse respB1 = clientBMove1.get(5, TimeUnit.SECONDS);
      assertThat(respB1.characterId()).isEqualTo(1002L);
      assertThat(respB1.reconciled()).isFalse();

      // 3. Client A moves slightly within Client B's AoI
      float moveX = sandoria.posX + 0.8f;
      float expectedRemoteX = moveX + 2.0f * 0.05f;
      client.send(new PlayerMovementRequest(
        moveX, sandoria.posY, sandoria.posZ,
        2.0f, 0.0f, 0.0f,
        sandoria.rotYaw, sandoria.rotPitch,
        MovementFlags.FORWARD, 2L
      ));

      // 4. Verify Client B receives AoI delta with Client A's updated coordinates & state
      await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
        assertThat(clientB.getState().getRemoteEntities()).containsKey(1001L);
        ClientState.RemoteEntityState warriorRemote = clientB.getState().getRemoteEntities().get(1001L);
        assertThat(warriorRemote.mainJobId()).isEqualTo((short) 1);
        assertThat(warriorRemote.name()).isEqualTo("ElvaanKnight");
        assertThat(warriorRemote.x()).isCloseTo(expectedRemoteX, org.assertj.core.data.Offset.offset(0.02f));
        assertThat(warriorRemote.y()).isEqualTo(sandoria.posY);
        assertThat(warriorRemote.z()).isEqualTo(sandoria.posZ);
      });
    } finally {
      clientB.close();
    }
  }

  @Test
  @DisplayName("Identity Isolation: Concurrent sessions independently resolve authoritative character context without spoofing")
  void testConcurrentMultiPlayerSessionCharacterIsolation() throws Exception {
    NationStartingLocation sandoria = NationStartingLocation.SANDORIA;

    // 1. Setup Session A (Account 1 -> Character 1001)
    client.send(new LoginRequest(TEST_USERNAME, TEST_PASSWORD));
    await().atMost(LOGIN_TIMEOUT_SECONDS, TimeUnit.SECONDS).until(() -> client.getState().getConnectionState() == ClientConnectionState.AUTHENTICATED);
    client.send(new SelectCharacterRequest(client.getState().getAuthToken(), 1001L));
    await().atMost(5, TimeUnit.SECONDS).until(() -> client.getState().getConnectionState() == ClientConnectionState.IN_WORLD);
    client.send(new JoinWorldRequest(client.getState().getAuthToken()));
    await().atMost(5, TimeUnit.SECONDS).until(() -> client.getState().getConnectionState() == ClientConnectionState.IN_ZONE);

    // 2. Setup Session B (Account 2 -> Character 1002)
    QuicClient clientB = createIsolatedQuicClient();
    clientB.connect().sync();

    try {
      clientB.send(new LoginRequest(TEST_USERNAME_2, TEST_PASSWORD_2));
      await().atMost(LOGIN_TIMEOUT_SECONDS, TimeUnit.SECONDS).until(() -> clientB.getState().getConnectionState() == ClientConnectionState.AUTHENTICATED);
      clientB.send(new SelectCharacterRequest(clientB.getState().getAuthToken(), 1002L));
      await().atMost(5, TimeUnit.SECONDS).until(() -> clientB.getState().getConnectionState() == ClientConnectionState.IN_WORLD);
      clientB.send(new JoinWorldRequest(clientB.getState().getAuthToken()));
      await().atMost(5, TimeUnit.SECONDS).until(() -> clientB.getState().getConnectionState() == ClientConnectionState.IN_ZONE);

      CompletableFuture<PlayerMovementResponse> clientARespFuture = new CompletableFuture<>();
      client.on(MessageType.PLAYER_MOVEMENT_RESPONSE, (ctx, packet) -> clientARespFuture.complete((PlayerMovementResponse) packet));

      CompletableFuture<PlayerMovementResponse> clientBRespFuture = new CompletableFuture<>();
      clientB.on(MessageType.PLAYER_MOVEMENT_RESPONSE, (ctx, packet) -> clientBRespFuture.complete((PlayerMovementResponse) packet));

      // 3. Dispatch movements without any client-asserted character IDs in the payload
      client.send(new PlayerMovementRequest(
        sandoria.posX, sandoria.posY, sandoria.posZ,
        0, 0, 0,
        sandoria.rotYaw, sandoria.rotPitch,
        MovementFlags.IDLE, 1L
      ));
      clientB.send(new PlayerMovementRequest(
        sandoria.posX + 2.0f, sandoria.posY, sandoria.posZ,
        0, 0, 0,
        0, 0,
        MovementFlags.IDLE, 1L
      ));

      PlayerMovementResponse respA = clientARespFuture.get(5, TimeUnit.SECONDS);
      PlayerMovementResponse respB = clientBRespFuture.get(5, TimeUnit.SECONDS);

      // 4. Assert responses strictly reflect each session's authoritative context
      assertThat(respA.characterId()).isEqualTo(1001L);
      assertThat(respB.characterId()).isEqualTo(1002L);

      // Verify session states remain strictly isolated
      assertThat(client.getState().getSelectedCharacterId()).isEqualTo(1001L);
      assertThat(clientB.getState().getSelectedCharacterId()).isEqualTo(1002L);
    } finally {
      clientB.close();
    }
  }

  @Test
  @DisplayName("World-Authoritative Warp: unavailable zone rejects cleanly without corrupting DB, online zone transfers live across pods")
  void testWorldWarpUnavailableZoneRejectionAndOnlineTransfer() throws Exception {
    client.send(new LoginRequest(TEST_USERNAME, TEST_PASSWORD));
    await().atMost(LOGIN_TIMEOUT_SECONDS, TimeUnit.SECONDS).until(() ->
      client.getState().getConnectionState() == ClientConnectionState.AUTHENTICATED
    );
    client.send(new SelectCharacterRequest(client.getState().getAuthToken(), 1001L));
    await().atMost(5, TimeUnit.SECONDS).until(() ->
      client.getState().getConnectionState() == ClientConnectionState.IN_WORLD
    );
    client.send(new JoinWorldRequest(client.getState().getAuthToken()));
    await().atMost(5, TimeUnit.SECONDS).until(() ->
      client.getState().getConnectionState() == ClientConnectionState.IN_ZONE
    );
    assertThat(client.getState().getCurrentZoneId()).isEqualTo(230);

    // 1. Warp to unavailable Zone 232 (no pod running) -> receives ZoneTransferRejectedNotification without disconnecting or touching DB
    CompletableFuture<ZoneTransferRejectedNotification> rejectedFuture = new CompletableFuture<>();
    client.on(MessageType.ZONE_TRANSFER_REJECTED, (ctx, packet) ->
      rejectedFuture.complete((ZoneTransferRejectedNotification) packet)
    );
    client.send(new WorldWarpRequest(232));

    ZoneTransferRejectedNotification rejected = rejectedFuture.get(5, TimeUnit.SECONDS);
    assertThat(rejected.targetZoneId()).isEqualTo(232);
    assertThat(rejected.reasonCode()).isEqualTo(ZoneTransferRejectedNotification.ZONE_UNAVAILABLE);
    assertThat(client.getState().getConnectionState()).isEqualTo(ClientConnectionState.IN_ZONE);
    assertThat(client.getState().getCurrentZoneId()).isEqualTo(230);
    assertThat(characterRepository.findById(1001L).orElseThrow().zoneId()).isEqualTo(230);

    // 2. Warp to online Zone 231 (Northern San d'Oria) -> receives ZoneTransferNotification and persists zone_id = 231
    CompletableFuture<ZoneTransferNotification> transferFuture = new CompletableFuture<>();
    client.on(MessageType.ZONE_TRANSFER_NOTIFICATION, (ctx, packet) ->
      transferFuture.complete((ZoneTransferNotification) packet)
    );
    client.send(new WorldWarpRequest(231));

    ZoneTransferNotification transfer = transferFuture.get(5, TimeUnit.SECONDS);
    assertThat(transfer.targetZoneId()).isEqualTo(231);
    assertThat(transfer.zonePort()).isGreaterThan(0);

    await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
      CharacterRecord rec = characterRepository.findById(1001L).orElseThrow();
      assertThat(rec.zoneId()).isEqualTo(231);
    });
  }
}