package catalyst.client.sdk.net;

import catalyst.client.sdk.ClientConfiguration;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GatewayDirectoryClientTest {

  @Test
  @DisplayName("GatewayDirectoryClient fetches ordered entries and updates GatewayEndpointPool for initial & failover routing")
  void testFetchAndEndpointPoolFailover() throws Exception {
    String payload = "[{\"host\":\"127.0.0.1\",\"port\":8889,\"nodeId\":1,\"activeSessions\":1},"
      + "{\"host\":\"127.0.0.1\",\"port\":8888,\"nodeId\":0,\"activeSessions\":4}]";
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/api/gateways", exchange -> {
      byte[] body = payload.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(body);
      }
    });
    server.createContext("/fail", exchange -> {
      exchange.sendResponseHeaders(503, -1);
      exchange.close();
    });
    server.start();

    try {
      String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
      GatewayDirectoryClient client = new GatewayDirectoryClient();

      List<GatewayDirectoryClient.DirectoryEntry> entries = client.fetchEntries(baseUrl + "/api/gateways");
      assertEquals(List.of(
        new GatewayDirectoryClient.DirectoryEntry("127.0.0.1", 8889, 1, 1),
        new GatewayDirectoryClient.DirectoryEntry("127.0.0.1", 8888, 0, 4)
      ), entries);

      assertTrue(client.fetchEntries("").isEmpty());
      assertTrue(client.fetchEntries(baseUrl + "/fail").isEmpty());
      assertTrue(client.fetchEndpoints("http://127.0.0.1:1/unreachable").isEmpty());

      ClientConfiguration config = new ClientConfiguration();
      config.getGateway().setDirectoryUrl(baseUrl + "/api/gateways");
      GatewayEndpointPool pool = new GatewayEndpointPool(config, client);

      InetSocketAddress initial = pool.selectInitialEndpoint();
      assertEquals(new InetSocketAddress("127.0.0.1", 8889), initial);

      InetSocketAddress failover = pool.rotateNext(initial);
      assertEquals(new InetSocketAddress("127.0.0.1", 8888), failover);
    } finally {
      server.stop(0);
    }
  }

  @Test
  @DisplayName("GatewayDirectoryClient.parseEntriesJson skips malformed or out-of-range port objects")
  void testParseEntriesValidation() {
    String json = "[{\"host\":\"\",\"port\":8888},{\"host\":\"gw-ok\",\"port\":70000},"
      + "{\"host\":\"127.0.0.1\",\"port\":8890,\"nodeId\":2,\"activeSessions\":0}]";
    List<GatewayDirectoryClient.DirectoryEntry> parsed = GatewayDirectoryClient.parseEntriesJson(json);
    assertEquals(1, parsed.size());
    assertEquals(new GatewayDirectoryClient.DirectoryEntry("127.0.0.1", 8890, 2, 0), parsed.get(0));
    assertTrue(GatewayDirectoryClient.parseEntriesJson(null).isEmpty());
  }
}
