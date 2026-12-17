package catalyst.server.gateway.backend;

import catalyst.protocol.ServiceType;
import catalyst.server.config.LobbyServerProperties;
import catalyst.server.config.LoginServerProperties;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.protocol.EndpointTarget;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class BackendEndpointPoolTest {

  @Test
  @DisplayName("Round-robins across resolved pod IPs, caches until TTL expires, and falls back on DNS failure")
  void testRoundRobinTtlAndFallback() {
    AtomicLong clock = new AtomicLong(1000L);
    AtomicInteger resolveCalls = new AtomicInteger(0);
    BackendEndpointPool pool = new BackendEndpointPool(
        host -> {
          int call = resolveCalls.incrementAndGet();
          if ("failing-svc".equals(host)) {
            throw new IllegalStateException("DNS down");
          }
          return call == 1
              ? List.of("10.42.0.12", "10.42.0.10", "10.42.0.11", "10.42.0.10")
              : List.of("10.42.0.20", "10.42.0.21");
        },
        clock::get,
        5_000L
    );

    List<String> firstCycle = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      firstCycle.add(pool.selectHost("login-service"));
    }
    assertThat(firstCycle).containsExactly("10.42.0.10", "10.42.0.11", "10.42.0.12", "10.42.0.10");
    assertThat(resolveCalls.get()).isEqualTo(1);

    clock.addAndGet(5_000L);
    assertThat(pool.currentHosts("login-service")).containsExactlyInAnyOrder("10.42.0.20", "10.42.0.21");
    assertThat(resolveCalls.get()).isEqualTo(2);

    assertThat(pool.selectHost("failing-svc")).isEqualTo("failing-svc");
  }

  @Test
  @DisplayName("BackendConnectionManager spreads new sessions across pooled endpoints while keeping active sessions sticky")
  void testResolveEndpointDistributesAndSticksPerSession() {
    LoginServerProperties loginProps = new LoginServerProperties();
    loginProps.setHost("login-service");
    loginProps.setPort(9998);
    LobbyServerProperties lobbyProps = new LobbyServerProperties();
    lobbyProps.setHost("lobby-service");
    lobbyProps.setPort(9999);

    BackendEndpointPool pool = new BackendEndpointPool(
        host -> List.of("10.0.0.1", "10.0.0.2"),
        System::currentTimeMillis,
        5_000L
    );
    BackendConnectionManager manager = new BackendConnectionManager(loginProps, lobbyProps, pool);

    GatewayClientSession s1 = new GatewayClientSession(1L, null, 50, 20);
    GatewayClientSession s2 = new GatewayClientSession(2L, null, 50, 20);

    EndpointTarget t1 = manager.resolveEndpoint(ServiceType.AUTH, s1);
    EndpointTarget t2 = manager.resolveEndpoint(ServiceType.AUTH, s2);
    assertThat(t1.host()).isEqualTo("10.0.0.1");
    assertThat(t2.host()).isEqualTo("10.0.0.2");

    EmbeddedChannel activeStream = new EmbeddedChannel();
    try {
      s1.getBackendStreams().put(new EndpointKey(ServiceType.AUTH, t1.host(), t1.port()), activeStream);
      EndpointTarget sticky1 = manager.resolveEndpoint(ServiceType.AUTH, s1);
      EndpointTarget sticky2 = manager.resolveEndpoint(ServiceType.AUTH, s1);
      assertThat(sticky1).isEqualTo(t1);
      assertThat(sticky2).isEqualTo(t1);
    } finally {
      activeStream.finishAndReleaseAll();
    }
  }
}
