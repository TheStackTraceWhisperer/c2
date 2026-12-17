package catalyst.server.directory;

/**
 * Public gateway directory entry returned by {@code GET /api/gateways}.
 */
public record GatewayDirectoryEntry(String host, int port, int nodeId, int activeSessions) {
}
