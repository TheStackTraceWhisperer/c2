package catalyst.client.sdk.session;

import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.login.TokenRefreshResponse;
import lombok.extern.slf4j.Slf4j;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Periodically refreshes authenticated JWTs ahead of the 15-minute expiration window so
 * long-lived gameplay sessions can survive gateway failover seamlessly.
 */
@Slf4j
final class ClientTokenRefresher {

    static final long DEFAULT_REFRESH_INTERVAL_MS = 10L * 60L * 1000L;

    private final ClientState clientState;
    private final BooleanSupplier connectedSupplier;
    private final Consumer<String> refreshSender;
    private final long refreshIntervalMs;

    private volatile long lastTokenIssuedMs = 0L;
    private volatile boolean refreshInFlight = false;

    ClientTokenRefresher(
            ClientState clientState,
            BooleanSupplier connectedSupplier,
            Consumer<String> refreshSender) {
        this(clientState, connectedSupplier, refreshSender, DEFAULT_REFRESH_INTERVAL_MS);
    }

    ClientTokenRefresher(
            ClientState clientState,
            BooleanSupplier connectedSupplier,
            Consumer<String> refreshSender,
            long refreshIntervalMs) {
        this.clientState = Objects.requireNonNull(clientState, "clientState must not be null");
        this.connectedSupplier = Objects.requireNonNull(connectedSupplier, "connectedSupplier must not be null");
        this.refreshSender = Objects.requireNonNull(refreshSender, "refreshSender must not be null");
        this.refreshIntervalMs = Math.max(1L, refreshIntervalMs);
    }

    synchronized void recordTokenIssued(long nowMs) {
        this.lastTokenIssuedMs = nowMs;
        this.refreshInFlight = false;
    }

    synchronized void reset() {
        this.lastTokenIssuedMs = 0L;
        this.refreshInFlight = false;
    }

    synchronized void maybeRefresh(long nowMs) {
        if (refreshInFlight || lastTokenIssuedMs <= 0L || (nowMs - lastTokenIssuedMs) < refreshIntervalMs) {
            return;
        }
        if (!connectedSupplier.getAsBoolean() || !isAuthenticatedState(clientState.getConnectionState())) {
            return;
        }
        String token = clientState.getAuthToken();
        if (token == null || token.isBlank()) {
            return;
        }
        refreshInFlight = true;
        log.debug("[CLIENT-AUTH] Refreshing session JWT ahead of expiration...");
        refreshSender.accept(token);
    }

    synchronized void onTokenRefreshResponse(TokenRefreshResponse resp, long nowMs) {
        refreshInFlight = false;
        if (resp != null && resp.success() && resp.token() != null && !resp.token().isBlank()) {
            clientState.setAuthToken(resp.token());
            lastTokenIssuedMs = nowMs;
            log.debug("[CLIENT-AUTH] Refreshed session JWT successfully.");
        } else if (resp != null) {
            log.warn("[CLIENT-AUTH] Token refresh failed: {}", resp.errorMessage());
        }
    }

    private static boolean isAuthenticatedState(ClientConnectionState state) {
        return state == ClientConnectionState.AUTHENTICATED
                || state == ClientConnectionState.IN_LOBBY
                || state == ClientConnectionState.IN_WORLD
                || state == ClientConnectionState.IN_ZONE;
    }
}
