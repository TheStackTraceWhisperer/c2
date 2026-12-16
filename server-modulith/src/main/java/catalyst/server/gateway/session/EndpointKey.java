package catalyst.server.gateway.session;

/**
 * Identifies a backend QUIC service endpoint by service ID, host, and port.
 */
public record EndpointKey(short serviceId, String host, int port) {
}
