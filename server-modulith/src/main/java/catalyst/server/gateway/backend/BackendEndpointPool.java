package catalyst.server.gateway.backend;

import lombok.extern.slf4j.Slf4j;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Resolves logical Kubernetes headless service names into sorted pod IPs with a short TTL cache
 * and distributes new sessions across endpoints via lock-free round-robin selection.
 */
@Slf4j
public class BackendEndpointPool {

  public static final long DEFAULT_REFRESH_INTERVAL_MS = 5_000L;

  private record CachedEndpoints(List<String> hosts, long expiresAtMs) {}

  private final Function<String, List<String>> dnsResolver;
  private final LongSupplier clockMs;
  private final long refreshIntervalMs;
  private final Map<String, CachedEndpoints> cache = new ConcurrentHashMap<>();
  private final Map<String, AtomicInteger> counters = new ConcurrentHashMap<>();

  public BackendEndpointPool() {
    this(BackendEndpointPool::defaultDnsResolve, System::currentTimeMillis, DEFAULT_REFRESH_INTERVAL_MS);
  }

  BackendEndpointPool(
      Function<String, List<String>> dnsResolver,
      LongSupplier clockMs,
      long refreshIntervalMs) {
    this.dnsResolver = Objects.requireNonNull(dnsResolver, "dnsResolver must not be null");
    this.clockMs = Objects.requireNonNull(clockMs, "clockMs must not be null");
    this.refreshIntervalMs = Math.max(0L, refreshIntervalMs);
  }

  /**
   * Selects a backend IP/host for a new session targeting {@code logicalHost}.
   */
  public String selectHost(String logicalHost) {
    if (logicalHost == null || logicalHost.isBlank()) {
      return logicalHost;
    }
    List<String> hosts = getOrRefreshHosts(logicalHost);
    if (hosts.size() == 1) {
      return hosts.get(0);
    }
    AtomicInteger counter = counters.computeIfAbsent(logicalHost, k -> new AtomicInteger(0));
    int index = Math.floorMod(counter.getAndIncrement(), hosts.size());
    return hosts.get(index);
  }

  /**
   * Returns the currently cached set of resolved hosts for {@code logicalHost}, refreshing if expired.
   */
  public Set<String> currentHosts(String logicalHost) {
    if (logicalHost == null || logicalHost.isBlank()) {
      return Set.of();
    }
    return Set.copyOf(getOrRefreshHosts(logicalHost));
  }

  private List<String> getOrRefreshHosts(String logicalHost) {
    long now = clockMs.getAsLong();
    CachedEndpoints cached = cache.get(logicalHost);
    if (cached != null && now < cached.expiresAtMs()) {
      return cached.hosts();
    }
    List<String> resolved = resolveSafe(logicalHost);
    cache.put(logicalHost, new CachedEndpoints(resolved, now + refreshIntervalMs));
    return resolved;
  }

  private List<String> resolveSafe(String logicalHost) {
    try {
      List<String> resolved = dnsResolver.apply(logicalHost);
      if (resolved == null || resolved.isEmpty()) {
        return List.of(logicalHost);
      }
      List<String> normalized = resolved.stream()
          .filter(h -> h != null && !h.isBlank())
          .distinct()
          .sorted()
          .toList();
      return normalized.isEmpty() ? List.of(logicalHost) : normalized;
    } catch (RuntimeException e) {
      log.debug("[BACKEND-POOL] DNS resolution failed for '{}', falling back to logical host: {}",
          logicalHost, e.getMessage());
      return List.of(logicalHost);
    }
  }

  static List<String> defaultDnsResolve(String host) {
    try {
      InetAddress[] addresses = InetAddress.getAllByName(host);
      if (addresses == null || addresses.length == 0) {
        return List.of(host);
      }
      return Arrays.stream(addresses)
          .map(InetAddress::getHostAddress)
          .distinct()
          .sorted()
          .toList();
    } catch (UnknownHostException e) {
      log.debug("[BACKEND-POOL] UnknownHostException for '{}', using literal host: {}", host, e.getMessage());
      return List.of(host);
    }
  }
}
