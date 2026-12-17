package catalyst.server.gateway;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;

/**
 * Lightweight internal HTTP status endpoint polled by {@code gateway-directory}.
 */
@Controller("/internal/gateway")
@Requires(env = "gateway")
public class GatewayStatusController {

  private final QuicGateway gateway;

  public GatewayStatusController(QuicGateway gateway) {
    this.gateway = gateway;
  }

  /**
   * Returns current gateway node ID, readiness, and active QUIC session count as JSON.
   */
  @Get("/status")
  @Produces(MediaType.APPLICATION_JSON)
  public HttpResponse<String> status() {
    String json = "{\"nodeId\":" + gateway.getNodeId()
      + ",\"ready\":" + gateway.isReady()
      + ",\"activeSessions\":" + gateway.getActiveSessionCount() + "}";
    return HttpResponse.ok(json).contentType(MediaType.APPLICATION_JSON);
  }
}
