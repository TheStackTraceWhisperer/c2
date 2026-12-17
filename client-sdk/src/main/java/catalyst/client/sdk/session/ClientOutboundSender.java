package catalyst.client.sdk.session;

import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.sdk.net.GatewayEndpointPool;
import catalyst.client.sdk.net.QuicClient;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.login.ReconnectRequest;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Package-private single-threaded outbound network transport and session-epoch guard
 * extracted from {@link ClientSession}.
 */
@Slf4j
final class ClientOutboundSender {

    private final QuicClient quicClient;
    private final ClientState clientState;
    private final ClientConfiguration clientConfiguration;
    private final GatewayEndpointPool endpointPool;
    private final Supplier<Executor> callbackExecutorSupplier;
    private final AtomicLong sessionEpoch = new AtomicLong(0L);
    @Setter private volatile Consumer<String> reconnectFailureListener;
    private volatile Thread outboundThread;
    private final ExecutorService outboundExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "client-sdk-outbound");
        t.setDaemon(true);
        outboundThread = t;
        return t;
    });

    ClientOutboundSender(
            QuicClient quicClient,
            ClientState clientState,
            ClientConfiguration clientConfiguration,
            Supplier<Executor> callbackExecutorSupplier
    ) {
        this(quicClient, clientState, clientConfiguration,
                new GatewayEndpointPool(clientConfiguration), callbackExecutorSupplier);
    }

    ClientOutboundSender(
            QuicClient quicClient,
            ClientState clientState,
            ClientConfiguration clientConfiguration,
            GatewayEndpointPool endpointPool,
            Supplier<Executor> callbackExecutorSupplier
    ) {
        this.quicClient = quicClient;
        this.clientState = clientState;
        this.clientConfiguration = clientConfiguration;
        this.endpointPool = endpointPool;
        this.callbackExecutorSupplier = callbackExecutorSupplier;
    }

    void shutdown() {
        outboundExecutor.shutdown();
        try {
            if (!outboundExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
                outboundExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            outboundExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    void connect(String host, int port) throws Exception {
        if (Thread.currentThread() == outboundThread) {
            connectInternal(host, port);
            return;
        }
        try {
            outboundExecutor.submit(() -> {
                connectInternal(host, port);
                return null;
            }).get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception ex) {
                throw ex;
            }
            throw new RuntimeException(e.getCause());
        }
    }

    private void connectInternal(String host, int port) throws Exception {
        if (quicClient.isConnected()) {
            return;
        }
        clientConfiguration.getGateway().setHostname(host);
        clientConfiguration.getGateway().setPort(port);
        log.info("ClientSession -> Connecting to {}:{}...", host, port);
        quicClient.connect().sync();
        log.info("ClientSession -> Connected to gateway successfully.");
    }

    boolean isConnected() {
        return quicClient.isConnected();
    }

    void logoutClose() {
        sessionEpoch.incrementAndGet();
        clientState.reset();
        if (outboundExecutor.isShutdown()) {
            return;
        }
        try {
            outboundExecutor.execute(this::closeIfConnected);
        } catch (RejectedExecutionException e) {
            log.debug("ClientSession -> Logout close skipped during shutdown");
        }
    }

    private void closeIfConnected() {
        if (!quicClient.isConnected()) {
            return;
        }
        try {
            quicClient.close();
        } catch (Exception e) {
            log.warn("ClientSession -> Error closing quicClient on logout: {}", e.getMessage());
        }
    }

    void sendPacket(PacketMessage message) {
        if (outboundExecutor.isShutdown()) {
            log.warn("ClientSession -> Ignoring {} after shutdown", message.getClass().getSimpleName());
            return;
        }
        final long epoch = sessionEpoch.get();
        try {
            outboundExecutor.execute(() -> dispatchQueuedPacket(message, epoch));
        } catch (RejectedExecutionException e) {
            log.warn("ClientSession -> Outbound executor rejected {}: {}",
                    message.getClass().getSimpleName(), e.getMessage());
        }
    }

    private void dispatchQueuedPacket(PacketMessage message, long epoch) {
        if (sessionEpoch.get() != epoch) {
            log.debug("ClientSession -> Dropping stale packet {} after logout",
                    message.getClass().getSimpleName());
            return;
        }
        try {
            if (!quicClient.isConnected()) {
                if (!(message instanceof LoginRequest) && !(message instanceof ReconnectRequest)) {
                    log.debug("ClientSession -> Dropping {} while disconnected (unauthenticated auto-connect disabled)",
                            message.getClass().getSimpleName());
                    return;
                }
                connectForAuthMessage(message);
            }
            if (quicClient.send(message) == null) {
                log.trace("ClientSession -> No ChannelFuture returned for {}",
                        message.getClass().getSimpleName());
            }
        } catch (Exception e) {
            handleSendFailure(message, epoch, e);
        }
    }

    private void connectForAuthMessage(PacketMessage message) throws Exception {
        if (message instanceof LoginRequest) {
            InetSocketAddress initial = endpointPool.selectInitialEndpoint();
            connectInternal(initial.getHostString(), initial.getPort());
            return;
        }
        var gateway = clientConfiguration.getGateway();
        connectInternal(gateway.getHostname(), gateway.getPort());
    }

    private void handleSendFailure(PacketMessage message, long epoch, Exception e) {
        log.error("ClientSession -> Failed to send packet {}: {}",
                message.getClass().getSimpleName(), e.getMessage(), e);
        if (message instanceof ReconnectRequest) {
            Consumer<String> failureListener = reconnectFailureListener;
            if (failureListener != null && sessionEpoch.get() == epoch) {
                failureListener.accept("Network error: " + e.getMessage());
                return;
            }
        }
        Executor executor = callbackExecutorSupplier != null ? callbackExecutorSupplier.get() : null;
        Executor target = executor != null ? executor : Runnable::run;
        target.execute(() -> {
            if (sessionEpoch.get() == epoch) {
                clientState.setLastErrorMessage("Network error: " + e.getMessage());
                if (clientState.getConnectionState() == ClientConnectionState.CONNECTING) {
                    clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
                }
            }
        });
    }
}
