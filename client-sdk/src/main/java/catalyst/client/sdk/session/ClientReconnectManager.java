package catalyst.client.sdk.session;

import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.sdk.net.GatewayEndpointPool;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.ReconnectResponse;
import catalyst.protocol.world.JoinWorldRequest;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Coordinates automatic gateway failover and session/zone recovery with exponential backoff
 * when an authenticated client loses its QUIC transport unexpectedly.
 */
@Slf4j
final class ClientReconnectManager {

    static final int MAX_ATTEMPTS = 5;
    private static final long[] BACKOFF_MS = {500L, 1000L, 2000L, 4000L, 8000L};

    private final ClientState clientState;
    private final ClientConfiguration clientConfiguration;
    private final GatewayEndpointPool endpointPool;
    private final Consumer<PacketMessage> packetSender;
    private final ScheduledExecutorService scheduler;

    @Getter @Setter private volatile boolean autoReconnectEnabled = false;
    @Getter private volatile boolean reconnecting = false;
    @Getter private volatile boolean pendingZoneRejoin = false;
    private final AtomicInteger attemptCount = new AtomicInteger(0);
    private ScheduledFuture<?> pendingTask;

    ClientReconnectManager(
            ClientState clientState,
            ClientConfiguration clientConfiguration,
            Consumer<PacketMessage> packetSender) {
        this(
                clientState,
                clientConfiguration,
                new GatewayEndpointPool(clientConfiguration),
                packetSender,
                Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "client-sdk-reconnect");
                    t.setDaemon(true);
                    return t;
                })
        );
    }

    ClientReconnectManager(
            ClientState clientState,
            ClientConfiguration clientConfiguration,
            GatewayEndpointPool endpointPool,
            Consumer<PacketMessage> packetSender,
            ScheduledExecutorService scheduler) {
        this.clientState = Objects.requireNonNull(clientState, "clientState must not be null");
        this.clientConfiguration = Objects.requireNonNull(clientConfiguration, "clientConfiguration must not be null");
        this.endpointPool = Objects.requireNonNull(endpointPool, "endpointPool must not be null");
        this.packetSender = Objects.requireNonNull(packetSender, "packetSender must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
    }

    synchronized void onUnexpectedDisconnect() {
        ClientConnectionState current = clientState.getConnectionState();
        if (reconnecting) {
            scheduleNextAttempt();
            return;
        }
        if (!autoReconnectEnabled || !isAuthenticatedState(current)) {
            clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
            return;
        }
        String token = clientState.getAuthToken();
        if (token == null || token.isBlank()) {
            clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
            return;
        }

        pendingZoneRejoin = (current == ClientConnectionState.IN_ZONE);
        attemptCount.set(0);
        reconnecting = true;
        clientState.setLastErrorMessage("Connection lost. Reconnecting...");
        clientState.setConnectionState(ClientConnectionState.RECONNECTING);
        scheduleNextAttempt();
    }

    synchronized void onReconnectAttemptFailed(String errorMessage) {
        if (!reconnecting) {
            return;
        }
        clientState.setLastErrorMessage(errorMessage != null ? errorMessage : "Reconnect failed");
        scheduleNextAttempt();
    }

    synchronized void onReconnectResponse(ReconnectResponse resp) {
        if (!reconnecting && !pendingZoneRejoin) {
            return;
        }
        if (resp != null && resp.success()) {
            boolean shouldRejoinZone = pendingZoneRejoin && resp.characterId() > 0L;
            cancelPendingTask();
            reconnecting = false;
            attemptCount.set(0);
            pendingZoneRejoin = false;
            if (shouldRejoinZone) {
                String token = clientState.getAuthToken();
                if (token != null && !token.isBlank()) {
                    log.info("[CLIENT-RECONNECT] Session restored; re-joining world/zone...");
                    packetSender.accept(new JoinWorldRequest(token));
                }
            }
            return;
        }
        String msg = (resp != null && resp.errorMessage() != null && !resp.errorMessage().isBlank())
                ? resp.errorMessage()
                : "Reconnection rejected";
        abortReconnect(msg);
    }

    synchronized void cancel() {
        cancelPendingTask();
        reconnecting = false;
        attemptCount.set(0);
        pendingZoneRejoin = false;
    }

    int getAttemptCount() {
        return attemptCount.get();
    }

    void shutdown() {
        cancel();
        scheduler.shutdownNow();
    }

    private void scheduleNextAttempt() {
        if (!reconnecting || scheduler.isShutdown()) {
            return;
        }
        if (attemptCount.get() >= MAX_ATTEMPTS) {
            abortReconnect("Unable to reconnect after " + MAX_ATTEMPTS + " attempts");
            return;
        }
        int currentAttempt = attemptCount.get();
        long delayMs = BACKOFF_MS[Math.min(currentAttempt, BACKOFF_MS.length - 1)];
        int nextAttempt = attemptCount.incrementAndGet();
        var gateway = clientConfiguration.getGateway();
        InetSocketAddress currentTarget = new InetSocketAddress(gateway.getHostname(), gateway.getPort());
        InetSocketAddress nextTarget = endpointPool.rotateNext(currentTarget);
        gateway.setHostname(nextTarget.getHostString());
        gateway.setPort(nextTarget.getPort());
        log.info("[CLIENT-RECONNECT] Scheduling attempt {}/{} to {}:{} in {}ms",
                nextAttempt, MAX_ATTEMPTS, nextTarget.getHostString(), nextTarget.getPort(), delayMs);
        cancelPendingTask();
        pendingTask = scheduler.schedule(this::dispatchAttempt, delayMs, TimeUnit.MILLISECONDS);
    }

    private void dispatchAttempt() {
        String token;
        synchronized (this) {
            if (!reconnecting) {
                return;
            }
            token = clientState.getAuthToken();
            if (token == null || token.isBlank()) {
                abortReconnect("Session token missing");
                return;
            }
        }
        packetSender.accept(new ReconnectRequest(token));
    }

    private void abortReconnect(String reason) {
        cancelPendingTask();
        reconnecting = false;
        attemptCount.set(0);
        pendingZoneRejoin = false;
        clientState.setLastErrorMessage(reason);
        clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
    }

    private void cancelPendingTask() {
        if (pendingTask != null) {
            pendingTask.cancel(false);
            pendingTask = null;
        }
    }

    private static boolean isAuthenticatedState(ClientConnectionState state) {
        return state == ClientConnectionState.AUTHENTICATED
                || state == ClientConnectionState.IN_LOBBY
                || state == ClientConnectionState.IN_WORLD
                || state == ClientConnectionState.IN_ZONE;
    }
}
