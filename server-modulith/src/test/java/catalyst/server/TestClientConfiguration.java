package catalyst.server;

import catalyst.client.sdk.ClientConfiguration;
import io.micronaut.context.annotation.Replaces;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

@Singleton
@Replaces(ClientConfiguration.class)
@RequiredArgsConstructor
public class TestClientConfiguration extends ClientConfiguration {

  private final catalyst.server.config.GatewayProperties gatewayProperties;

  @Override
  public ClientConfiguration.GatewayProperties getGateway() {
    ClientConfiguration.GatewayProperties gw = new ClientConfiguration.GatewayProperties();
    gw.setHostname(gatewayProperties.getHost());
    gw.setPort(gatewayProperties.getPort());
    gw.setDirectoryUrl(System.getProperty("client.gateway.directory-url", ""));
    gw.setTrustCertPath(System.getProperty("client.gateway.trust-cert-path", ""));
    return gw;
  }
}
