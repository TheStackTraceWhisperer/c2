package catalyst.server.directory;

import io.micronaut.context.annotation.ConfigurationProperties;
import lombok.Getter;
import lombok.Setter;

/**
 * Configuration properties for the lightweight HTTP gateway discovery service.
 */
@Getter
@Setter
@ConfigurationProperties("app.directory")
public class GatewayDirectoryProperties {

  private String headlessHost = "gateway-headless";
  private int statusPort = 8080;
  private String publicHost = "127.0.0.1";
  private int basePort = 8888;
  private long pollIntervalMs = 3000L;
  private long requestTimeoutMs = 1500L;
}
