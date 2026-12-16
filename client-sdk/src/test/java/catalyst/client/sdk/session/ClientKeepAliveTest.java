package catalyst.client.sdk.session;

import catalyst.protocol.system.PongMessage;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ClientKeepAliveTest {

    private ClientSession networkAdapter;
    private ClientKeepAlive keepAlive;

    @BeforeEach
    void setUp() {
        networkAdapter = mock(ClientSession.class);
        keepAlive = new ClientKeepAlive(networkAdapter);
    }

    @AfterEach
    void tearDown() {
        keepAlive.shutdown();
    }

    @Test
    @DisplayName("start schedules periodic pings and stop resets status to idle")
    void testStartAndStopCancelsPendingPings() {
        AtomicInteger pingCount = new AtomicInteger(0);
        doAnswer(inv -> {
            pingCount.incrementAndGet();
            return null;
        }).when(networkAdapter).sendPing(anyLong(), anyString());

        keepAlive.start("char-1", 250L);
        assertEquals("connected", keepAlive.getStatus());

        Awaitility.await().atMost(Duration.ofSeconds(2))
                .until(() -> pingCount.get() >= 1);

        keepAlive.stop();
        assertEquals("idle", keepAlive.getStatus());
    }

    @Test
    @DisplayName("Duplicate start while already active is ignored")
    void testDuplicateStartGuarded() {
        keepAlive.start("char-1", 5000L);
        keepAlive.start("char-2", 5000L);

        Awaitility.await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verify(networkAdapter, times(1)).sendPing(anyLong(), eq("ping-char-1")));
        verify(networkAdapter, never()).sendPing(anyLong(), eq("ping-char-2"));
    }

    @Test
    @DisplayName("sendPing failure marks status failed without crashing loop")
    void testSendPingFailureSetsFailedStatus() {
        doThrow(new RuntimeException("socket closed"))
                .when(networkAdapter).sendPing(anyLong(), anyString());

        keepAlive.start("char-1", 5000L);

        Awaitility.await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertEquals("failed", keepAlive.getStatus()));
    }

    @Test
    @DisplayName("handlePong updates status and lastRttMs")
    void testHandlePongUpdatesTelemetry() {
        long now = System.currentTimeMillis();
        keepAlive.handlePong(new PongMessage(now - 25L, "ping-1"));

        assertEquals("ok", keepAlive.getStatus());
        assertTrue(keepAlive.getLastRttMs() >= 0L);
    }

    @Test
    @DisplayName("startStepped + step fires deterministic pings without background scheduler")
    void testSteppedKeepAliveDeterministicCadence() {
        keepAlive.startStepped("char-step", 1000L, 1000L);
        assertEquals("connected", keepAlive.getStatus());

        keepAlive.step(1000L);
        keepAlive.step(1500L);
        keepAlive.step(2000L);

        verify(networkAdapter, times(1)).sendPing(1000L, "ping-char-step");
        verify(networkAdapter, times(1)).sendPing(2000L, "ping-char-step");

        keepAlive.handlePong(new PongMessage(2000L, "ping-char-step"), 2018L);
        assertEquals("ok", keepAlive.getStatus());
        assertEquals(18L, keepAlive.getLastRttMs());
    }
}
