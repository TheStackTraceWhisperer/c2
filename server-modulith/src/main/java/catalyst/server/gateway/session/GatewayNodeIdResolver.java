package catalyst.server.gateway.session;

import catalyst.server.core.SessionIdCodec;
import io.micronaut.core.annotation.Nullable;
import lombok.extern.slf4j.Slf4j;

/**
 * Resolves the gateway Snowflake node ID, deriving it from a Kubernetes StatefulSet pod ordinal
 * (e.g. {@code gateway-0 -> 0}, {@code gateway-1 -> 1}) when available.
 */
@Slf4j
public final class GatewayNodeIdResolver {

  private GatewayNodeIdResolver() {}

  /**
   * Resolves the effective gateway node ID from {@code podName} if it ends with a valid ordinal,
   * otherwise falling back to {@code configuredNodeId}.
   */
  public static int resolve(int configuredNodeId, @Nullable String podName) {
    if (podName == null || podName.isBlank()) {
      return configuredNodeId;
    }
    int dashIndex = podName.lastIndexOf('-');
    if (dashIndex < 0 || dashIndex == podName.length() - 1) {
      return configuredNodeId;
    }
    String suffix = podName.substring(dashIndex + 1).trim();
    try {
      int ordinal = Integer.parseInt(suffix);
      if (ordinal >= 0 && ordinal <= SessionIdCodec.MAX_NODE_ID) {
        return ordinal;
      }
      log.warn("[GATEWAY] StatefulSet ordinal {} from pod '{}' out of range [0..{}]; using configured nodeId={}",
          ordinal, podName, SessionIdCodec.MAX_NODE_ID, configuredNodeId);
    } catch (NumberFormatException e) {
      log.debug("[GATEWAY] Pod name '{}' has non-numeric suffix '{}'; using configured nodeId={}",
          podName, suffix, configuredNodeId);
    }
    return configuredNodeId;
  }
}
