package com.example.client.desktop.net;

import com.example.client.DefaultClientConfiguration;
import com.example.client.QuicClient;
import com.example.client.desktop.concurrent.TaskSchedulerService;
import com.example.client.desktop.engine.services.state.ApplicationStateService;
import com.example.client.state.ClientConnectionState;
import com.example.client.state.ClientState;
import com.example.common.dto.GatewayErrorResponse;
import com.example.common.dto.PongMessage;
import com.example.common.handler.PacketHandler;
import com.example.common.protocol.MessageType;
import com.example.common.protocol.PacketMessage;
import com.example.lobby.dto.CharacterSummary;
import com.example.login.dto.LoginResponse;
import com.example.login.dto.ReconnectResponse;
import com.example.world.dto.WorldWarpRequest;
import com.example.world.dto.ZoneTransferNotification;
import com.example.world.dto.ZoneTransferRejectedNotification;
import com.example.zone.dto.ActorAppearance;
import com.example.zone.dto.EntitySpawnRecord;
import com.example.zone.dto.PlayerMovementRequest;
import com.example.zone.dto.PlayerMovementResponse;
import com.example.zone.dto.ZoneStateDeltaMessage;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.GlobalEventExecutor;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class DesktopNetworkAdapterTest {

    private QuicClient quicClient;
    private TaskSchedulerService taskScheduler;
    private ClientState clientState;
    private DefaultClientConfiguration clientConfiguration;
    private ApplicationStateService stateService;
    private DesktopNetworkAdapter adapter;

    @BeforeEach
    void setUp() {
        quicClient = mock(QuicClient.class);
        taskScheduler = new TaskSchedulerService();
        clientState = new ClientState();
        clientConfiguration = new DefaultClientConfiguration();
        stateService = mock(ApplicationStateService.class);

        adapter = new DesktopNetworkAdapter(
                quicClient,
                taskScheduler,
                clientState,
                clientConfiguration,
                stateService
        );
    }

    @AfterEach
    void tearDown() {
        adapter.shutdown();
    }

    @Test
    @DisplayName("Outbound movement packets are sent in strict FIFO order on single-threaded executor")
    void testOutboundPacketStrictFifoOrdering() throws Exception {
        when(quicClient.isConnected()).thenReturn(true);

        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        List<Long> sentTicks = Collections.synchronizedList(new ArrayList<>());

        when(quicClient.send(any(PacketMessage.class))).thenAnswer(inv -> {
            PacketMessage msg = inv.getArgument(0);
            if (msg instanceof PlayerMovementRequest req) {
                if (req.clientTick() == 1L) {
                    firstStarted.countDown();
                    assertTrue(releaseFirst.await(2, TimeUnit.SECONDS));
                }
                sentTicks.add(req.clientTick());
            }
            return null;
        });

        adapter.sendMovement(0, 0, 0, 1, 0, 0, 0, 0, 1, 1L);
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS));

        for (long tick = 2L; tick <= 25L; tick++) {
            adapter.sendMovement(tick, 0, 0, 1, 0, 0, 0, 0, 1, tick);
        }
        releaseFirst.countDown();

        Awaitility.await().atMost(Duration.ofSeconds(3))
                .until(() -> sentTicks.size() == 25);

        List<Long> expected = new ArrayList<>();
        for (long tick = 1L; tick <= 25L; tick++) {
            expected.add(tick);
        }
        assertEquals(expected, sentTicks);
    }

    @Test
    @DisplayName("connect, send, and logout are serialized with zero concurrent races")
    void testConnectSendLogoutSerialized() throws Exception {
        AtomicBoolean connected = new AtomicBoolean(false);
        AtomicInteger activeOps = new AtomicInteger(0);
        AtomicInteger maxConcurrentOps = new AtomicInteger(0);
        CountDownLatch connectStarted = new CountDownLatch(1);
        CountDownLatch allowConnectFinish = new CountDownLatch(1);

        when(quicClient.isConnected()).thenAnswer(inv -> connected.get());
        when(quicClient.connect()).thenAnswer(inv -> {
            int c = activeOps.incrementAndGet();
            maxConcurrentOps.accumulateAndGet(c, Math::max);
            connectStarted.countDown();
            assertTrue(allowConnectFinish.await(2, TimeUnit.SECONDS));
            DefaultPromise<Void> promise = new DefaultPromise<>(GlobalEventExecutor.INSTANCE);
            promise.setSuccess(null);
            connected.set(true);
            activeOps.decrementAndGet();
            return promise;
        });
        when(quicClient.send(any())).thenAnswer(inv -> {
            int c = activeOps.incrementAndGet();
            maxConcurrentOps.accumulateAndGet(c, Math::max);
            assertTrue(connected.get(), "send must run after connect while connected");
            activeOps.decrementAndGet();
            return null;
        });
        doAnswer(inv -> {
            int c = activeOps.incrementAndGet();
            maxConcurrentOps.accumulateAndGet(c, Math::max);
            connected.set(false);
            activeOps.decrementAndGet();
            return null;
        }).when(quicClient).close();

        adapter.sendLogin("alice", "secret");
        assertTrue(connectStarted.await(2, TimeUnit.SECONDS));

        // Logout issued while connect() is still in flight must serialize close() cleanly after connect+send
        adapter.sendLogout();
        assertEquals(ClientConnectionState.DISCONNECTED, clientState.getConnectionState());

        allowConnectFinish.countDown();
        Awaitility.await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verify(quicClient, times(1)).close());
        assertEquals(1, maxConcurrentOps.get());
    }

    @Test
    @DisplayName("LoginResponse updates auth state without sending duplicate CharacterListRequest")
    void testNoDuplicateCharacterListRequestOnLogin() {
        adapter.onPacketReceived(new LoginResponse(true, 42L, "jwt-token", null));
        taskScheduler.processForegroundTasks();

        assertEquals(42L, clientState.getAccountId());
        assertEquals("jwt-token", clientState.getAuthToken());
        assertEquals(ClientConnectionState.AUTHENTICATED, clientState.getConnectionState());
        assertEquals("", clientState.getLastErrorMessage());
        verify(quicClient, never()).send(any());
    }

    @Test
    @DisplayName("RECONNECT_RESPONSE is registered and dispatched onto main thread")
    @SuppressWarnings("unchecked")
    void testReconnectResponseRegisteredAndRoutedOnMainThread() throws Exception {
        adapter.init();

        ArgumentCaptor<PacketHandler<ReconnectResponse>> handlerCaptor = ArgumentCaptor.forClass(PacketHandler.class);
        verify(quicClient).on(eq(MessageType.RECONNECT_RESPONSE), handlerCaptor.capture());

        ReconnectResponse resp = new ReconnectResponse(true, 77L, 555L, null);
        handlerCaptor.getValue().handle(null, resp);

        assertEquals(0L, clientState.getAccountId(), "Should not mutate ClientState before main-thread drain");

        taskScheduler.processForegroundTasks();

        assertEquals(77L, clientState.getAccountId());
        assertEquals(555L, clientState.getSelectedCharacterId());
        assertEquals(ClientConnectionState.IN_WORLD, clientState.getConnectionState());
        verify(stateService, times(1)).handlePacket(resp);
    }

    @Test
    @DisplayName("Rejected RECONNECT_RESPONSE sets error message and DISCONNECTED state")
    void testReconnectResponseFailure() {
        adapter.onPacketReceived(new ReconnectResponse(false, 0L, 0L, "Expired session"));
        taskScheduler.processForegroundTasks();

        assertEquals(ClientConnectionState.DISCONNECTED, clientState.getConnectionState());
        assertEquals("Expired session", clientState.getLastErrorMessage());
    }

    @Test
    @DisplayName("PongMessage routes once through stateService without double pongListener invocation")
    void testPongRoutedOnceViaStateService() {
        PongMessage pong = new PongMessage(System.currentTimeMillis() - 15, "ping-1");

        adapter.onPacketReceived(pong);
        taskScheduler.processForegroundTasks();

        verify(stateService, times(1)).handlePacket(pong);
        assertTrue(clientState.getCurrentLatencyMs() >= 0L);
    }

    @Test
    @DisplayName("sendCharacterDelete does not fake-delete local characters and sets unsupported error message")
    void testSendCharacterDeleteDoesNotMutateCharacters() {
        CharacterSummary summary = new CharacterSummary(
                101L, "Hero", 1, (short) 1, (short) 0, 230, 10, (short) 0, (short) 1, (short) 0,
                (short) 0, (short) 0, (short) 1
        );
        clientState.updateCharacters(List.of(summary));
        clientState.setSelectedCharacterId(101L);

        adapter.sendCharacterDelete(101L);

        assertEquals(1, clientState.getCharacters().size());
        assertEquals(101L, clientState.getSelectedCharacterId());
        assertEquals("Character deletion is not yet supported by server", clientState.getLastErrorMessage());
        verify(quicClient, never()).send(any());
    }

    @Test
    @DisplayName("ZoneTransferNotification defers ClientState mutation until commitZoneTransfer and drops stale old-zone packets during transition")
    void testDeferredZoneTransferAndStalePacketDropGuard() {
        clientState.setCurrentZoneId(230);
        clientState.setConnectionState(ClientConnectionState.IN_ZONE);
        clientState.updatePosition(10.0f, -2.0f, 20.0f, 90.0f, 0.0f, 5L);
        clientState.addOrUpdateRemoteEntity(new EntitySpawnRecord(
                2001L, "OldZoneNpc", (short) 99, (short) 0, 1,
                12f, -2f, 22f, 0f, 0f, 0f, 0f, 0f, ActorAppearance.NONE
        ));

        ZoneTransferNotification transfer = new ZoneTransferNotification(
                231, "10.0.0.231", 9231, 0.13f, 0.0f, -28.64f, 1.8f, 0.0f, 1000
        );
        adapter.onPacketReceived(transfer);
        taskScheduler.processForegroundTasks();

        // Must NOT mutate ClientState or clear remote entities before black-screen swap callback!
        assertTrue(adapter.isTransitionInProgress());
        assertEquals(231, adapter.getExpectedZoneId());
        assertEquals(230, clientState.getCurrentZoneId());
        assertEquals(10.0f, clientState.getX(), 1e-4f);
        assertTrue(clientState.getRemoteEntities().containsKey(2001L));
        verify(stateService, times(1)).handlePacket(transfer);

        // Stale old-zone movement & AoI delta arriving mid-fade MUST be dropped
        PlayerMovementResponse staleMove = new PlayerMovementResponse(
                1001L, 11f, -2f, 20f, 0f, 0f, 0f, 0f, 0f, 0, 99L, 50L, false
        );
        ZoneStateDeltaMessage staleDelta = new ZoneStateDeltaMessage(
                100L,
                List.of(new EntitySpawnRecord(
                        2002L, "StaleOldNpc", (short) 99, (short) 0, 1,
                        15f, -2f, 25f, 0f, 0f, 0f, 0f, 0f, ActorAppearance.NONE
                )),
                List.of(),
                List.of()
        );
        adapter.onPacketReceived(staleMove);
        adapter.onPacketReceived(staleDelta);
        taskScheduler.processForegroundTasks();

        assertEquals(5L, clientState.getLastServerTick(), "Stale movement tick must be ignored during transition");
        assertFalse(clientState.getRemoteEntities().containsKey(2002L), "Stale AoI delta must be ignored during transition");
        verify(stateService, never()).handlePacket(staleMove);
        verify(stateService, never()).handlePacket(staleDelta);

        // Black-screen swap commits transfer and lifts stale-packet guard
        adapter.commitZoneTransfer(transfer);
        assertFalse(adapter.isTransitionInProgress());
        assertEquals(231, clientState.getCurrentZoneId());
        assertEquals(0.13f, clientState.getX(), 1e-4f);
        assertEquals(0.0f, clientState.getY(), 1e-4f);
        assertEquals(-28.64f, clientState.getZ(), 1e-4f);
        assertEquals(1.8f, clientState.getYaw(), 1e-4f);
        assertTrue(clientState.getRemoteEntities().isEmpty());

        // New-zone packets are now accepted normally
        PlayerMovementResponse newZoneMove = new PlayerMovementResponse(
                1001L, 0.13f, 0.0f, -28.64f, 0f, 0f, 0f, 1.8f, 0f, 0, 1L, 1L, false
        );
        adapter.onPacketReceived(newZoneMove);
        taskScheduler.processForegroundTasks();
        assertEquals(1L, clientState.getLastServerTick());
        verify(stateService, times(1)).handlePacket(newZoneMove);
    }

    @Test
    @DisplayName("sendWorldWarpRequest sends WorldWarpRequest and ZoneTransferRejectedNotification triggers alert without disconnecting")
    void testWorldWarpRequestAndTransferRejectedAlert() {
        when(quicClient.isConnected()).thenReturn(true);
        clientState.setCurrentZoneId(230);
        clientState.setConnectionState(ClientConnectionState.IN_ZONE);

        List<String> alerts = new ArrayList<>();
        List<Boolean> alertErrors = new ArrayList<>();
        adapter.setAlertListener((msg, isError) -> {
            alerts.add(msg);
            alertErrors.add(isError);
        });

        adapter.sendWorldWarpRequest(232);
        Awaitility.await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verify(quicClient).send(eq(new WorldWarpRequest(232))));

        ZoneTransferRejectedNotification rejected = new ZoneTransferRejectedNotification(
                232, ZoneTransferRejectedNotification.ZONE_UNAVAILABLE, "Zone #232 is currently unavailable"
        );
        adapter.onPacketReceived(rejected);
        taskScheduler.processForegroundTasks();

        assertEquals(ClientConnectionState.IN_ZONE, clientState.getConnectionState());
        assertEquals(230, clientState.getCurrentZoneId());
        assertEquals("Zone #232 is currently unavailable", clientState.getLastErrorMessage());
        assertEquals(List.of("Zone #232 is currently unavailable"), alerts);
        assertEquals(List.of(true), alertErrors);

        // Non-fatal GatewayErrorResponse.ERROR_SERVICE_UNAVAILABLE also fires alert without disconnecting
        adapter.onPacketReceived(new GatewayErrorResponse(
                GatewayErrorResponse.ERROR_SERVICE_UNAVAILABLE, (short) 4, (short) 400, "Zone pod restarting"
        ));
        taskScheduler.processForegroundTasks();

        assertEquals(ClientConnectionState.IN_ZONE, clientState.getConnectionState());
        assertEquals(2, alerts.size());
        assertEquals("Zone pod restarting", alerts.get(1));
    }
}
