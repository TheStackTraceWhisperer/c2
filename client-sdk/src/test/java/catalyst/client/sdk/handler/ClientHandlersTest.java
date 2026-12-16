package catalyst.client.sdk.handler;

import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.lobby.CreateCharacterResponse;
import catalyst.protocol.login.LoginResponse;
import catalyst.protocol.world.JoinWorldResponse;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import catalyst.domain.character.ActorAppearance;
import catalyst.protocol.zone.EntitySpawnRecord;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ClientHandlersTest {

  @Test
  @DisplayName("ZoneTransferNotificationHandler clears remote entities and interpolation state without double notify")
  void testZoneTransferNotificationHandler() {
    ClientState state = new ClientState();
    state.setConnectionState(ClientConnectionState.IN_ZONE);
    state.addOrUpdateRemoteEntity(new EntitySpawnRecord(
      2001L, "NPC", (short) 99, (short) 0, 1, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 0f,
      ActorAppearance.NONE
    ));
    assertNotNull(state.sampleInterpolatedEntity(2001L, System.currentTimeMillis()));

    AtomicInteger notifications = new AtomicInteger();
    state.onStateChange(s -> notifications.incrementAndGet());

    ZoneTransferNotificationHandler handler = new ZoneTransferNotificationHandler(state);
    handler.handle(null, new ZoneTransferNotification(231, "127.0.0.1", 9002, 10f, 1f, -20f, 180f, 5f, 800));

    assertEquals(1, notifications.get());
    assertEquals(231, state.getCurrentZoneId());
    assertEquals(10f, state.getX());
    assertEquals(1f, state.getY());
    assertEquals(-20f, state.getZ());
    assertEquals(180f, state.getYaw());
    assertEquals(5f, state.getPitch());
    assertTrue(state.getRemoteEntities().isEmpty());
    assertNull(state.sampleInterpolatedEntity(2001L, System.currentTimeMillis()));
    assertEquals(ClientConnectionState.IN_ZONE, state.getConnectionState());
  }

  @Test
  @DisplayName("ZoneTransferRejectedNotificationHandler preserves IN_ZONE state and remote entities while reporting error")
  void testZoneTransferRejectedNotificationHandler() {
    ClientState state = new ClientState();
    state.setCurrentZoneId(230);
    state.setConnectionState(ClientConnectionState.IN_ZONE);
    state.addOrUpdateRemoteEntity(new EntitySpawnRecord(
      2001L, "NPC", (short) 99, (short) 0, 1, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 0f,
      ActorAppearance.NONE
    ));
    AtomicInteger notifications = new AtomicInteger();
    state.onStateChange(s -> notifications.incrementAndGet());

    ZoneTransferRejectedNotificationHandler handler = new ZoneTransferRejectedNotificationHandler(state);
    handler.handle(null, new ZoneTransferRejectedNotification(
      232, ZoneTransferRejectedNotification.ZONE_UNAVAILABLE, "Port San d'Oria is offline"
    ));

    assertEquals(1, notifications.get());
    assertEquals(230, state.getCurrentZoneId());
    assertEquals(ClientConnectionState.IN_ZONE, state.getConnectionState());
    assertEquals("Port San d'Oria is offline", state.getLastErrorMessage());
    assertTrue(state.getRemoteEntities().containsKey(2001L));
  }

  @Test
  @DisplayName("LoginResponseHandler stores lastErrorMessage on failure and notifies once per response")
  void testLoginResponseHandler() {
    ClientState state = new ClientState();
    AtomicInteger notifications = new AtomicInteger();
    state.onStateChange(s -> notifications.incrementAndGet());

    LoginResponseHandler handler = new LoginResponseHandler(state);
    handler.handle(null, new LoginResponse(false, 0L, "", "Invalid credentials"));

    assertEquals(1, notifications.get());
    assertEquals("Invalid credentials", state.getLastErrorMessage());
    assertEquals(ClientConnectionState.CONNECTED, state.getConnectionState());

    notifications.set(0);
    handler.handle(null, new LoginResponse(true, 42L, "jwt-123", ""));

    assertEquals(1, notifications.get());
    assertEquals(42L, state.getAccountId());
    assertEquals("jwt-123", state.getAuthToken());
    assertEquals("", state.getLastErrorMessage());
    assertEquals(ClientConnectionState.AUTHENTICATED, state.getConnectionState());
  }

  @Test
  @DisplayName("JoinWorldResponseHandler stores lastErrorMessage on failure and notifies once on success")
  void testJoinWorldResponseHandler() {
    ClientState state = new ClientState();
    state.addOrUpdateRemoteEntity(new EntitySpawnRecord(
      3001L, "Old", (short) 1, (short) 0, 1, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f,
      ActorAppearance.NONE
    ));
    assertNotNull(state.sampleInterpolatedEntity(3001L, System.currentTimeMillis()));
    AtomicInteger notifications = new AtomicInteger();
    state.onStateChange(s -> notifications.incrementAndGet());

    JoinWorldResponseHandler handler = new JoinWorldResponseHandler(state);
    handler.handle(null, new JoinWorldResponse(false, 0, "", 0, "Zone offline"));

    assertEquals(1, notifications.get());
    assertEquals("Zone offline", state.getLastErrorMessage());

    notifications.set(0);
    handler.handle(null, new JoinWorldResponse(true, 230, "127.0.0.1", 9001, ""));

    assertEquals(1, notifications.get());
    assertEquals(230, state.getCurrentZoneId());
    assertEquals(ClientConnectionState.IN_ZONE, state.getConnectionState());
    assertEquals("", state.getLastErrorMessage());
    assertTrue(state.getRemoteEntities().isEmpty());
    assertNull(state.sampleInterpolatedEntity(3001L, System.currentTimeMillis()));
  }

  @Test
  @DisplayName("CreateCharacterResponseHandler updates lastErrorMessage and notifies on response")
  void testCreateCharacterResponseHandler() {
    ClientState state = new ClientState();
    AtomicInteger notifications = new AtomicInteger();
    state.onStateChange(s -> notifications.incrementAndGet());

    CreateCharacterResponseHandler handler = new CreateCharacterResponseHandler(state);
    handler.handle(null, new CreateCharacterResponse(false, 0L, "Invalid raceId"));
    assertEquals(1, notifications.get());
    assertEquals("Invalid raceId", state.getLastErrorMessage());

    handler.handle(null, new CreateCharacterResponse(true, 1005L, ""));
    assertEquals(2, notifications.get());
    assertEquals("", state.getLastErrorMessage());
  }

  @Test
  @DisplayName("PongPacketHandler updates client latency and notifies listeners")
  void testPongPacketHandler() {
    ClientState state = new ClientState();
    AtomicInteger notifications = new AtomicInteger();
    state.onStateChange(s -> notifications.incrementAndGet());

    PongPacketHandler handler = new PongPacketHandler(state);
    long sentAt = System.currentTimeMillis() - 25L;
    handler.handle(null, new PongMessage(sentAt, "pong"));

    assertEquals(1, notifications.get());
    assertTrue(state.getCurrentLatencyMs() >= 25L);
  }

  @Test
  @DisplayName("ZoneStateDeltaHandler applies full delta with single notification")
  void testZoneStateDeltaHandler() {
    ClientState state = new ClientState();
    AtomicInteger notifications = new AtomicInteger();
    state.onStateChange(s -> notifications.incrementAndGet());

    ZoneStateDeltaHandler handler = new ZoneStateDeltaHandler(state);
    handler.handle(null, new ZoneStateDeltaMessage(
      1L,
      List.of(
        new EntitySpawnRecord(1L, "A", (short) 1, (short) 0, 1, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, ActorAppearance.NONE),
        new EntitySpawnRecord(2L, "B", (short) 2, (short) 0, 2, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, ActorAppearance.NONE)
      ),
      List.of(),
      List.of()
    ));

    assertEquals(1, notifications.get());
    assertEquals(2, state.getRemoteEntities().size());
  }

}
