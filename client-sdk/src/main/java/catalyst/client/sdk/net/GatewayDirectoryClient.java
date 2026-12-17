package catalyst.client.sdk.net;

import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight pure-JDK HTTP client for discovering ranked QUIC gateway endpoints from
 * {@code GET /api/gateways}.
 */
@Slf4j
public final class GatewayDirectoryClient {

  public record DirectoryEntry(String host, int port, int nodeId, int activeSessions) {
  }

  private static final Duration DEFAULT_TIMEOUT = Duration.ofMillis(1500L);
  private static final HttpClient DEFAULT_HTTP_CLIENT = HttpClient.newBuilder()
    .connectTimeout(DEFAULT_TIMEOUT)
    .build();

  private static final Pattern OBJECT_PATTERN = Pattern.compile("\\{[^{}]*}");
  private static final Pattern HOST_PATTERN = Pattern.compile("\"host\"\\s*:\\s*\"([^\"]*)\"");
  private static final Pattern PORT_PATTERN = Pattern.compile("\"port\"\\s*:\\s*(\\d+)");
  private static final Pattern NODE_ID_PATTERN = Pattern.compile("\"nodeId\"\\s*:\\s*(-?\\d+)");
  private static final Pattern SESSIONS_PATTERN = Pattern.compile("\"activeSessions\"\\s*:\\s*(-?\\d+)");

  private final HttpClient httpClient;
  private final Duration requestTimeout;

  public GatewayDirectoryClient() {
    this(DEFAULT_HTTP_CLIENT, DEFAULT_TIMEOUT);
  }

  GatewayDirectoryClient(HttpClient httpClient, Duration requestTimeout) {
    this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
    this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout must not be null");
  }

  /**
   * Fetches ordered gateway directory entries from {@code directoryUrl}, or returns an empty list
   * if unconfigured or unreachable.
   */
  public List<DirectoryEntry> fetchEntries(String directoryUrl) {
    if (directoryUrl == null || directoryUrl.isBlank()) {
      return List.of();
    }
    try {
      HttpRequest request = HttpRequest.newBuilder(URI.create(directoryUrl.trim()))
        .timeout(requestTimeout)
        .header("Accept", "application/json")
        .GET()
        .build();
      HttpResponse<String> response = httpClient.send(
        request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (response.statusCode() != 200) {
        log.warn("GatewayDirectoryClient -> Directory {} returned HTTP {}", directoryUrl, response.statusCode());
        return List.of();
      }
      return parseEntriesJson(response.body());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return List.of();
    } catch (Exception e) {
      log.warn("GatewayDirectoryClient -> Failed to query directory {}: {}", directoryUrl, e.getMessage());
      return List.of();
    }
  }

  /**
   * Fetches ordered {@code host:port} strings from {@code directoryUrl}.
   */
  public List<String> fetchEndpoints(String directoryUrl) {
    List<DirectoryEntry> entries = fetchEntries(directoryUrl);
    if (entries.isEmpty()) {
      return List.of();
    }
    List<String> endpoints = new ArrayList<>(entries.size());
    for (DirectoryEntry entry : entries) {
      endpoints.add(entry.host() + ":" + entry.port());
    }
    return List.copyOf(endpoints);
  }

  /**
   * Parses a JSON array produced by {@code GET /api/gateways} into valid {@link DirectoryEntry} records.
   */
  public static List<DirectoryEntry> parseEntriesJson(String json) {
    if (json == null || json.isBlank()) {
      return List.of();
    }
    List<DirectoryEntry> entries = new ArrayList<>();
    Matcher objMatcher = OBJECT_PATTERN.matcher(json);
    while (objMatcher.find()) {
      DirectoryEntry parsed = parseSingleObject(objMatcher.group());
      if (parsed != null) {
        entries.add(parsed);
      }
    }
    return List.copyOf(entries);
  }

  private static DirectoryEntry parseSingleObject(String block) {
    Matcher hostMatcher = HOST_PATTERN.matcher(block);
    Matcher portMatcher = PORT_PATTERN.matcher(block);
    if (!hostMatcher.find() || !portMatcher.find()) {
      return null;
    }
    String host = unescapeJson(hostMatcher.group(1)).trim();
    if (host.isBlank()) {
      return null;
    }
    int port = parsePositivePort(portMatcher.group(1));
    if (port <= 0) {
      return null;
    }
    int nodeId = parseIntField(NODE_ID_PATTERN, block, 0);
    int activeSessions = Math.max(0, parseIntField(SESSIONS_PATTERN, block, 0));
    return new DirectoryEntry(host, port, nodeId, activeSessions);
  }

  private static int parsePositivePort(String raw) {
    try {
      int port = Integer.parseInt(raw);
      return (port > 0 && port <= 65535) ? port : -1;
    } catch (NumberFormatException ignored) {
      return -1;
    }
  }

  private static int parseIntField(Pattern pattern, String input, int fallback) {
    Matcher matcher = pattern.matcher(input);
    if (!matcher.find()) {
      return fallback;
    }
    try {
      return Integer.parseInt(matcher.group(1));
    } catch (NumberFormatException ignored) {
      return fallback;
    }
  }

  private static String unescapeJson(String value) {
    return value.replace("\\\"", "\"").replace("\\\\", "\\");
  }
}
