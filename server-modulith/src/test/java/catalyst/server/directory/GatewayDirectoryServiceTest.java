package catalyst.server.directory;

import io.micronaut.http.HttpResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayDirectoryServiceTest {

  @Test
  @DisplayName("GatewayDirectoryService filters unready pods, computes ordinal ports, and sorts by load")
  void filtersAndSortsHealthyGatewaysByLoad() {
    GatewayDirectoryProperties props = new GatewayDirectoryProperties();
    props.setHeadlessHost("gateway-headless");
    props.setStatusPort(8080);
    props.setPublicHost("127.0.0.1");
    props.setBasePort(8888);

    Map<String, Optional<GatewayStatusSnapshot>> snapshots = Map.of(
      "10.0.0.10", Optional.of(new GatewayStatusSnapshot(0, true, 12)),
      "10.0.0.11", Optional.of(new GatewayStatusSnapshot(1, true, 3)),
      "10.0.0.12", Optional.of(new GatewayStatusSnapshot(2, false, 0)),
      "10.0.0.13", Optional.empty()
    );

    GatewayDirectoryService service = new GatewayDirectoryService(
      props,
      host -> List.of("10.0.0.10", "10.0.0.11", "10.0.0.12", "10.0.0.13"),
      (ip, port) -> snapshots.getOrDefault(ip, Optional.empty())
    );

    List<GatewayDirectoryEntry> gateways = service.getGateways();
    assertThat(gateways).containsExactly(
      new GatewayDirectoryEntry("127.0.0.1", 8889, 1, 3),
      new GatewayDirectoryEntry("127.0.0.1", 8888, 0, 12)
    );

    String encoded = GatewayDirectoryJsonCodec.encodeEntries(gateways);
    assertThat(encoded).isEqualTo(
      "[{\"host\":\"127.0.0.1\",\"port\":8889,\"nodeId\":1,\"activeSessions\":3},"
        + "{\"host\":\"127.0.0.1\",\"port\":8888,\"nodeId\":0,\"activeSessions\":12}]"
    );
    HttpResponse<String> response = new GatewayDirectoryController(service).listGateways();
    assertThat(response.body()).isEqualTo(encoded);
  }

  @Test
  @DisplayName("GatewayDirectoryService deduplicates nodeId and survives DNS failures cleanly")
  void deduplicatesAndSurvivesDnsFailure() {
    GatewayDirectoryProperties props = new GatewayDirectoryProperties();
    GatewayDirectoryService service = new GatewayDirectoryService(
      props,
      host -> {
        if ("fail".equals(host)) {
          throw new UnknownHostException(host);
        }
        return List.of("10.0.0.10", "10.0.0.10");
      },
      (ip, port) -> Optional.of(new GatewayStatusSnapshot(0, true, 5))
    );

    service.refresh();
    assertThat(service.getGateways()).hasSize(1);

    props.setHeadlessHost("fail");
    service.refresh();
    assertThat(service.getGateways()).hasSize(1);
  }

  @Test
  @DisplayName("GatewayDirectoryJsonCodec parses valid gateway status JSON and rejects invalid payloads")
  void jsonCodecParsesStatusAndRejectsMalformed() {
    Optional<GatewayStatusSnapshot> valid = GatewayDirectoryJsonCodec.parseStatus(
      "{\"nodeId\":1,\"ready\":true,\"activeSessions\":7}");
    assertThat(valid).contains(new GatewayStatusSnapshot(1, true, 7));

    assertThat(GatewayDirectoryJsonCodec.parseStatus("")).isEmpty();
    assertThat(GatewayDirectoryJsonCodec.parseStatus("{\"nodeId\":1}")).isEmpty();
    assertThat(GatewayDirectoryJsonCodec.encodeEntries(List.of())).isEqualTo("[]");
  }
}
