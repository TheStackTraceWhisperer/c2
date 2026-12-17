package catalyst.server.directory;

import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Nullable;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Periodically resolves {@code gateway-headless} pod IPs, queries {@code /internal/gateway/status},
 * and maintains a least-loaded sorted list of ready public gateway endpoints.
 */
@Slf4j
@Context
@Requires(env = "directory")
public class GatewayDirectoryService {

  @FunctionalInterface
  interface DnsResolver {
    List<String> resolveHostAddresses(String hostname) throws Exception;
  }

  @FunctionalInterface
  interface StatusFetcher {
    Optional<GatewayStatusSnapshot> fetch(String hostAddress, int port);
  }

  private final GatewayDirectoryProperties properties;
  private final DnsResolver dnsResolver;
  private final StatusFetcher statusFetcher;
  @Nullable private final HttpClient ownedHttpClient;
  @Nullable private ScheduledExecutorService scheduler;
  private volatile List<GatewayDirectoryEntry> cachedEntries = List.of();

  @Inject
  public GatewayDirectoryService(GatewayDirectoryProperties properties) {
    this.properties = properties;
    long timeoutMs = Math.max(250L, properties.getRequestTimeoutMs());
    HttpClient client = HttpClient.newBuilder()
      .connectTimeout(Duration.ofMillis(timeoutMs))
      .build();
    this.ownedHttpClient = client;
    this.dnsResolver = GatewayDirectoryService::defaultResolveHostAddresses;
    this.statusFetcher = (host, port) -> fetchHttpStatus(client, host, port, timeoutMs);
  }

  GatewayDirectoryService(
      GatewayDirectoryProperties properties,
      DnsResolver dnsResolver,
      StatusFetcher statusFetcher) {
    this.properties = properties;
    this.ownedHttpClient = null;
    this.dnsResolver = dnsResolver;
    this.statusFetcher = statusFetcher;
  }

  @PostConstruct
  void start() {
    long intervalMs = Math.max(500L, properties.getPollIntervalMs());
    ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "gateway-directory-poller");
      t.setDaemon(true);
      return t;
    });
    this.scheduler = executor;
    executor.scheduleWithFixedDelay(this::safeRefresh, 500L, intervalMs, TimeUnit.MILLISECONDS);
  }

  @PreDestroy
  void stop() {
    ScheduledExecutorService executor = this.scheduler;
    if (executor != null) {
      executor.shutdownNow();
    }
    if (ownedHttpClient != null) {
      ownedHttpClient.close();
    }
  }

  public List<GatewayDirectoryEntry> getGateways() {
    List<GatewayDirectoryEntry> current = cachedEntries;
    if (current.isEmpty()) {
      safeRefresh();
      current = cachedEntries;
    }
    return current;
  }

  public void refresh() {
    List<String> addresses;
    try {
      addresses = dnsResolver.resolveHostAddresses(properties.getHeadlessHost());
    } catch (Exception e) {
      log.warn("[DIRECTORY] Failed to resolve headless host '{}': {}", properties.getHeadlessHost(), e.getMessage());
      return;
    }

    Map<Integer, GatewayDirectoryEntry> byNode = collectHealthyEntries(addresses);
    List<GatewayDirectoryEntry> sorted = new ArrayList<>(byNode.values());
    sorted.sort(Comparator.comparingInt(GatewayDirectoryEntry::activeSessions)
      .thenComparingInt(GatewayDirectoryEntry::nodeId));
    this.cachedEntries = List.copyOf(sorted);
  }

  private void safeRefresh() {
    try {
      refresh();
    } catch (Exception e) {
      log.warn("[DIRECTORY] Unexpected error refreshing gateway directory: {}", e.getMessage());
    }
  }

  private Map<Integer, GatewayDirectoryEntry> collectHealthyEntries(List<String> addresses) {
    Map<Integer, GatewayDirectoryEntry> byNode = new LinkedHashMap<>();
    if (addresses == null) {
      return byNode;
    }
    for (String ip : addresses) {
      if (ip == null || ip.isBlank()) {
        continue;
      }
      Optional<GatewayStatusSnapshot> snapshotOpt = statusFetcher.fetch(ip, properties.getStatusPort());
      if (snapshotOpt.isEmpty()) {
        continue;
      }
      GatewayStatusSnapshot snapshot = snapshotOpt.get();
      if (!snapshot.ready() || snapshot.nodeId() < 0) {
        continue;
      }
      int publicPort = properties.getBasePort() + snapshot.nodeId();
      GatewayDirectoryEntry entry = new GatewayDirectoryEntry(
        properties.getPublicHost(), publicPort, snapshot.nodeId(), snapshot.activeSessions());
      byNode.putIfAbsent(snapshot.nodeId(), entry);
    }
    return byNode;
  }

  private static List<String> defaultResolveHostAddresses(String hostname) throws Exception {
    InetAddress[] addresses = InetAddress.getAllByName(hostname);
    List<String> ips = new ArrayList<>(addresses.length);
    for (InetAddress address : addresses) {
      ips.add(address.getHostAddress());
    }
    return ips;
  }

  private static Optional<GatewayStatusSnapshot> fetchHttpStatus(
      HttpClient client, String hostAddress, int port, long timeoutMs) {
    String formattedHost = hostAddress.contains(":") ? "[" + hostAddress + "]" : hostAddress;
    URI uri = URI.create("http://" + formattedHost + ":" + port + "/internal/gateway/status");
    HttpRequest request = HttpRequest.newBuilder(uri)
      .timeout(Duration.ofMillis(timeoutMs))
      .header("Accept", "application/json")
      .GET()
      .build();
    try {
      HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (response.statusCode() != 200) {
        log.debug("[DIRECTORY] Non-200 status {} from {}", response.statusCode(), uri);
        return Optional.empty();
      }
      return GatewayDirectoryJsonCodec.parseStatus(response.body());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    } catch (Exception e) {
      log.debug("[DIRECTORY] Failed polling {}: {}", uri, e.getMessage());
      return Optional.empty();
    }
  }
}
