package catalyst.client.sdk;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.annotation.Introspected;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Micronaut configuration properties for gateway connection endpoints used by {@code client-sdk}.
 */
@Getter
@Setter
@Introspected
@ConfigurationProperties("client")
public class ClientConfiguration {

    private GatewayProperties gateway = new GatewayProperties();

    @Getter
    @Setter
    @Introspected
    public static class GatewayProperties {
        private int port = 8888;
        private String hostname = "localhost";
        private List<String> endpoints = new ArrayList<>();
        private String directoryUrl = "";
        private String trustCertPath = "";
    }
}
