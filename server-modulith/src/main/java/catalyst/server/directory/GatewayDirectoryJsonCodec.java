package catalyst.server.directory;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure JSON codec helpers for the gateway directory service (zero annotation-processor dependencies).
 */
final class GatewayDirectoryJsonCodec {

  private static final Pattern NODE_ID_PATTERN = Pattern.compile("\"nodeId\"\\s*:\\s*(-?\\d+)");
  private static final Pattern READY_PATTERN = Pattern.compile("\"ready\"\\s*:\\s*(true|false)");
  private static final Pattern SESSIONS_PATTERN = Pattern.compile("\"activeSessions\"\\s*:\\s*(-?\\d+)");

  private GatewayDirectoryJsonCodec() {
  }

  static Optional<GatewayStatusSnapshot> parseStatus(String json) {
    if (json == null || json.isBlank()) {
      return Optional.empty();
    }
    Matcher nodeMatcher = NODE_ID_PATTERN.matcher(json);
    Matcher readyMatcher = READY_PATTERN.matcher(json);
    Matcher sessionsMatcher = SESSIONS_PATTERN.matcher(json);
    if (!nodeMatcher.find() || !readyMatcher.find() || !sessionsMatcher.find()) {
      return Optional.empty();
    }
    try {
      int nodeId = Integer.parseInt(nodeMatcher.group(1));
      boolean ready = Boolean.parseBoolean(readyMatcher.group(1));
      int activeSessions = Math.max(0, Integer.parseInt(sessionsMatcher.group(1)));
      return Optional.of(new GatewayStatusSnapshot(nodeId, ready, activeSessions));
    } catch (NumberFormatException ignored) {
      return Optional.empty();
    }
  }

  static String encodeEntries(List<GatewayDirectoryEntry> entries) {
    if (entries == null || entries.isEmpty()) {
      return "[]";
    }
    StringBuilder sb = new StringBuilder("[");
    for (int i = 0; i < entries.size(); i++) {
      if (i > 0) {
        sb.append(',');
      }
      appendEntry(sb, entries.get(i));
    }
    sb.append(']');
    return sb.toString();
  }

  private static void appendEntry(StringBuilder sb, GatewayDirectoryEntry entry) {
    sb.append("{\"host\":\"").append(escapeJson(entry.host()))
      .append("\",\"port\":").append(entry.port())
      .append(",\"nodeId\":").append(entry.nodeId())
      .append(",\"activeSessions\":").append(entry.activeSessions())
      .append('}');
  }

  private static String escapeJson(String value) {
    if (value == null) {
      return "";
    }
    return value.replace("\\", "\\\\").replace("\"", "\\\"");
  }
}
