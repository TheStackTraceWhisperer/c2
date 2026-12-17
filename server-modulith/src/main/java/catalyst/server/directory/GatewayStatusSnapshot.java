package catalyst.server.directory;

/**
 * Snapshot returned by a gateway pod's internal {@code /internal/gateway/status} endpoint.
 */
public record GatewayStatusSnapshot(int nodeId, boolean ready, int activeSessions) {
}
