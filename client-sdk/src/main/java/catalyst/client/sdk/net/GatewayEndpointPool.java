package catalyst.client.sdk.net;

import catalyst.client.sdk.ClientConfiguration;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Resolves configured gateway endpoint(s) and rotates across healthy candidates during failover.
 */
public final class GatewayEndpointPool {

    private final ClientConfiguration configuration;
    private final GatewayDirectoryClient directoryClient;
    private final AtomicInteger index = new AtomicInteger(0);

    public GatewayEndpointPool(ClientConfiguration configuration) {
        this(configuration, new GatewayDirectoryClient());
    }

    public GatewayEndpointPool(ClientConfiguration configuration, GatewayDirectoryClient directoryClient) {
        this.configuration = Objects.requireNonNull(configuration, "configuration must not be null");
        this.directoryClient = Objects.requireNonNull(directoryClient, "directoryClient must not be null");
    }

    /**
     * Queries the configured {@code directoryUrl} (if any) and updates configured gateway endpoints.
     */
    public boolean refreshFromDirectory() {
        String url = configuration.getGateway().getDirectoryUrl();
        if (url == null || url.isBlank()) {
            return false;
        }
        List<String> discovered = directoryClient.fetchEndpoints(url);
        if (discovered.isEmpty()) {
            return false;
        }
        configuration.getGateway().setEndpoints(new ArrayList<>(discovered));
        return true;
    }

    /**
     * Selects the initial gateway endpoint (refreshing from the directory service if configured).
     */
    public InetSocketAddress selectInitialEndpoint() {
        if (refreshFromDirectory()) {
            index.set(0);
        }
        return currentEndpoint();
    }

    /**
     * Returns the current active gateway endpoint.
     */
    public InetSocketAddress currentEndpoint() {
        List<InetSocketAddress> endpoints = resolveEndpoints();
        int idx = Math.floorMod(index.get(), endpoints.size());
        return endpoints.get(idx);
    }

    /**
     * Advances to the next configured gateway endpoint (or returns the sole endpoint) for failover.
     */
    public InetSocketAddress rotateNext() {
        return rotateNext(null);
    }

    /**
     * Refreshes candidates from the directory (if configured) and rotates to a healthy endpoint,
     * skipping {@code avoidEndpoint} when multiple candidates are available.
     */
    public InetSocketAddress rotateNext(InetSocketAddress avoidEndpoint) {
        refreshFromDirectory();
        List<InetSocketAddress> endpoints = resolveEndpoints();
        if (endpoints.size() == 1) {
            return endpoints.get(0);
        }
        int idx = Math.floorMod(index.incrementAndGet(), endpoints.size());
        InetSocketAddress candidate = endpoints.get(idx);
        if (avoidEndpoint != null && candidate.equals(avoidEndpoint)) {
            idx = Math.floorMod(index.incrementAndGet(), endpoints.size());
            candidate = endpoints.get(idx);
        }
        return candidate;
    }

    public List<InetSocketAddress> resolveEndpoints() {
        ClientConfiguration.GatewayProperties gateway = configuration.getGateway();
        int defaultPort = gateway.getPort() > 0 ? gateway.getPort() : 8888;
        List<String> configured = gateway.getEndpoints();
        List<InetSocketAddress> resolved = new ArrayList<>();
        if (configured != null) {
            for (String raw : configured) {
                InetSocketAddress parsed = parseEndpoint(raw, defaultPort);
                if (parsed != null) {
                    resolved.add(parsed);
                }
            }
        }
        if (resolved.isEmpty()) {
            String host = (gateway.getHostname() != null && !gateway.getHostname().isBlank())
                    ? gateway.getHostname().trim()
                    : "localhost";
            resolved.add(new InetSocketAddress(host, defaultPort));
        }
        return List.copyOf(resolved);
    }

    private static InetSocketAddress parseEndpoint(String raw, int defaultPort) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        int colonIdx = trimmed.lastIndexOf(':');
        if (colonIdx > 0 && colonIdx < trimmed.length() - 1) {
            String host = trimmed.substring(0, colonIdx).trim();
            if (host.isBlank()) {
                return null;
            }
            try {
                int port = Integer.parseInt(trimmed.substring(colonIdx + 1).trim());
                return new InetSocketAddress(host, port > 0 ? port : defaultPort);
            } catch (NumberFormatException ignored) {
                return new InetSocketAddress(trimmed, defaultPort);
            }
        }
        return new InetSocketAddress(trimmed, defaultPort);
    }
}
