package catalyst.server.directory;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;

/**
 * Public HTTP directory controller returning healthy QUIC gateway endpoints sorted by load.
 */
@Controller("/api")
@Requires(env = "directory")
public class GatewayDirectoryController {

  private final GatewayDirectoryService directoryService;

  public GatewayDirectoryController(GatewayDirectoryService directoryService) {
    this.directoryService = directoryService;
  }

  /**
   * Lists healthy gateway endpoints sorted by {@code activeSessions} ascending.
   */
  @Get("/gateways")
  @Produces(MediaType.APPLICATION_JSON)
  public HttpResponse<String> listGateways() {
    String json = GatewayDirectoryJsonCodec.encodeEntries(directoryService.getGateways());
    return HttpResponse.ok(json).contentType(MediaType.APPLICATION_JSON);
  }
}
