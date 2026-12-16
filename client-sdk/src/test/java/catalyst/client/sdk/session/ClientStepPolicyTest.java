package catalyst.client.sdk.session;

import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.sdk.ClientStepPolicy;
import catalyst.client.sdk.net.QuicClient;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.login.LoginResponse;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClientStepPolicyTest {

    private QuicClient quicClient;
    private ClientState clientState;
    private ClientSession session;
    private ClientKeepAlive keepAlive;

    @BeforeEach
    void setUp() {
        quicClient = mock(QuicClient.class);
        when(quicClient.isConnected()).thenReturn(true);
        clientState = new ClientState();
        session = new ClientSession(quicClient, clientState, new ClientConfiguration());
        session.setBufferedInbound(true);
        keepAlive = new ClientKeepAlive(session);
        session.setStepTickHook(keepAlive::step);
    }

    @AfterEach
    void tearDown() {
        keepAlive.shutdown();
        session.shutdown();
    }

    @Test
    @DisplayName("fixedSteps drains buffered inbound packets and ticks stepped keepalive deterministically")
    void testFixedStepsDrainsInboundAndTicksKeepAlive() {
        keepAlive.startStepped("step-1", 1000L, 100L);
        session.onPacketReceived(new LoginResponse(true, 99L, "tok-99", ""));

        List<Object> observed = new ArrayList<>();
        session.setPacketListener(observed::add);

        AtomicInteger clock = new AtomicInteger(100);
        int ran = ClientStepRunner.run(
                session,
                ClientStepPolicy.fixedSteps(3, 0.05f),
                0.016f,
                () -> clock.getAndAdd(500),
                ctx -> {
                    if (ctx.stepIndex() == 1) {
                        session.onPacketReceived(new PongMessage(100L, "ping-step-1"));
                    }
                }
        );

        assertThat(ran).isEqualTo(3);
        assertThat(clientState.getConnectionState()).isEqualTo(ClientConnectionState.AUTHENTICATED);
        assertThat(clientState.getAccountId()).isEqualTo(99L);
        assertThat(observed).hasSize(2);
        Awaitility.await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verify(quicClient, times(2)).send(org.mockito.ArgumentMatchers.any()));
    }

    @Test
    @DisplayName("whileConnected stops immediately when connection transitions to DISCONNECTED")
    void testWhileConnectedStopsOnDisconnect() {
        clientState.setConnectionState(ClientConnectionState.CONNECTED);

        int ran = ClientStepRunner.run(
                session,
                ClientStepPolicy.whileConnected(() -> true, 0.02f),
                0.02f,
                () -> 1000L,
                ctx -> {
                    if (ctx.stepIndex() == 2) {
                        clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
                    }
                }
        );

        assertThat(ran).isEqualTo(3);
    }
}
