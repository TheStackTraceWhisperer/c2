package catalyst.client.sdk.session;

import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.sdk.net.GatewayEndpointPool;
import catalyst.client.sdk.net.QuicClient;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.ReconnectResponse;
import catalyst.protocol.login.TokenRefreshResponse;
import catalyst.protocol.system.PingMessage;
import catalyst.protocol.world.JoinWorldRequest;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.GlobalEventExecutor;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ClientReconnectAndRefreshTest {

    @Test
    @DisplayName("GatewayEndpointPool rotates across configured endpoints and falls back to hostname:port")
    void testGatewayEndpointPoolRotation() {
        ClientConfiguration config = new ClientConfiguration();
        config.getGateway().setHostname("gw-default");
        config.getGateway().setPort(8888);

        GatewayEndpointPool pool = new GatewayEndpointPool(config);
        assertEquals(new InetSocketAddress("gw-default", 8888), pool.currentEndpoint());
        assertEquals(new InetSocketAddress("gw-default", 8888), pool.rotateNext());

        config.getGateway().setEndpoints(List.of("gw-0:8888", "gw-1:9001"));
        assertEquals(new InetSocketAddress("gw-0", 8888), pool.currentEndpoint());
        assertEquals(new InetSocketAddress("gw-1", 9001), pool.rotateNext());
        assertEquals(new InetSocketAddress("gw-0", 8888), pool.rotateNext());
    }

    @Test
    @DisplayName("ClientOutboundSender never auto-connects unauthenticated non-login packets while disconnected")
    void testOutboundSenderBlocksUnauthenticatedAutoConnect() throws Exception {
        QuicClient quicClient = mock(QuicClient.class);
        when(quicClient.isConnected()).thenReturn(false);
        DefaultPromise<Void> connectPromise = new DefaultPromise<>(GlobalEventExecutor.INSTANCE);
        connectPromise.setSuccess(null);
        when(quicClient.connect()).thenReturn(connectPromise);

        ClientState state = new ClientState();
        ClientConfiguration config = new ClientConfiguration();
        ClientOutboundSender sender = new ClientOutboundSender(quicClient, state, config, () -> Runnable::run);
        try {
            sender.sendPacket(new PingMessage(1L, "drop-me"));
            Thread.sleep(150L);
            verify(quicClient, never()).connect();

            sender.sendPacket(new LoginRequest("alice", "pw"));
            Awaitility.await().atMost(Duration.ofSeconds(2))
                    .untilAsserted(() -> verify(quicClient, times(1)).connect());
        } finally {
            sender.shutdown();
        }
    }

    @Test
    @DisplayName("ClientReconnectManager transitions IN_ZONE -> RECONNECTING, rotates endpoint, and auto-rejoins zone")
    void testReconnectManagerFailoverAndZoneRejoin() {
        ClientState state = new ClientState();
        state.setAuthToken("valid-jwt");
        state.setConnectionState(ClientConnectionState.IN_ZONE);

        ClientConfiguration config = new ClientConfiguration();
        config.getGateway().setEndpoints(List.of("gw-0:8888", "gw-1:8888"));

        List<PacketMessage> sentPackets = new CopyOnWriteArrayList<>();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        ClientReconnectManager manager = new ClientReconnectManager(
                state, config, new GatewayEndpointPool(config), sentPackets::add, scheduler);
        manager.setAutoReconnectEnabled(true);

        try {
            manager.onUnexpectedDisconnect();
            assertEquals(ClientConnectionState.RECONNECTING, state.getConnectionState());
            assertTrue(manager.isPendingZoneRejoin());
            assertEquals("gw-1", config.getGateway().getHostname());

            Awaitility.await().atMost(Duration.ofSeconds(3))
                    .until(() -> sentPackets.stream().anyMatch(ReconnectRequest.class::isInstance));

            manager.onReconnectResponse(new ReconnectResponse(true, 42L, 1001L, ""));
            assertFalse(manager.isReconnecting());
            assertTrue(sentPackets.stream().anyMatch(JoinWorldRequest.class::isInstance));
        } finally {
            manager.shutdown();
        }
    }

    @Test
    @DisplayName("ClientTokenRefresher emits TokenRefreshRequest after interval and updates ClientState token")
    void testTokenRefresherLifecycle() {
        ClientState state = new ClientState();
        state.setAuthToken("jwt-v1");
        state.setConnectionState(ClientConnectionState.IN_ZONE);

        List<String> sentTokens = new ArrayList<>();
        ClientTokenRefresher refresher = new ClientTokenRefresher(
                state, () -> true, sentTokens::add, 1_000L);

        refresher.recordTokenIssued(10_000L);
        refresher.maybeRefresh(10_500L);
        assertTrue(sentTokens.isEmpty());

        refresher.maybeRefresh(11_000L);
        assertEquals(List.of("jwt-v1"), sentTokens);

        // Second tick while in-flight is debounced
        refresher.maybeRefresh(12_000L);
        assertEquals(1, sentTokens.size());

        refresher.onTokenRefreshResponse(new TokenRefreshResponse(true, "jwt-v2", 99_999L, ""), 12_500L);
        assertEquals("jwt-v2", state.getAuthToken());

        refresher.maybeRefresh(13_500L);
        assertEquals(List.of("jwt-v1", "jwt-v2"), sentTokens);
    }
}
