package com.example.operator;

import io.fabric8.kubernetes.api.model.Pod;
import io.micronaut.core.annotation.Nullable;

/**
 * Classifies the reconciliation health state of a Kubernetes Pod backing an MMO service entity.
 */
public enum PodHealthState {
  MISSING,
  TERMINATING,
  READY,
  NOT_READY,
  FAILED,
  UNKNOWN;

  /**
   * Classifies a Kubernetes {@link Pod} into its reconciliation {@link PodHealthState}.
   */
  public static PodHealthState classifyPod(@Nullable Pod pod) {
    if (pod == null) {
      return MISSING;
    }
    if (pod.getMetadata() != null && pod.getMetadata().getDeletionTimestamp() != null) {
      return TERMINATING;
    }
    String phase = (pod.getStatus() != null && pod.getStatus().getPhase() != null)
        ? pod.getStatus().getPhase()
        : "Unknown";
    String podIp = pod.getStatus() != null ? pod.getStatus().getPodIP() : null;
    return switch (phase) {
      case "Running" -> (isPodReady(pod) && podIp != null && !podIp.isBlank()) ? READY : NOT_READY;
      case "Pending" -> NOT_READY;
      case "Failed" -> FAILED;
      default -> UNKNOWN;
    };
  }

  private static boolean isPodReady(Pod pod) {
    if (pod == null || pod.getStatus() == null || pod.getStatus().getConditions() == null) {
      return false;
    }
    for (var condition : pod.getStatus().getConditions()) {
      if (condition != null
          && "Ready".equals(condition.getType())
          && "True".equalsIgnoreCase(condition.getStatus())) {
        return true;
      }
    }
    return false;
  }
}
