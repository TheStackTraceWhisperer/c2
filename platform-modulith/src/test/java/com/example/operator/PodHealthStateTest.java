package com.example.operator;

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PodHealthStateTest {

  @Test
  @DisplayName("Classifies null, terminating, ready, not-ready, pending, failed, and unknown pods accurately")
  void testClassifyPodStates() {
    assertThat(PodHealthState.classifyPod(null)).isEqualTo(PodHealthState.MISSING);

    Pod terminating = new PodBuilder()
        .withNewMetadata()
        .withName("zone-1")
        .withDeletionTimestamp("2026-01-01T00:00:00Z")
        .endMetadata()
        .withNewStatus()
        .withPhase("Running")
        .withPodIP("10.0.0.5")
        .addNewCondition().withType("Ready").withStatus("True").endCondition()
        .endStatus()
        .build();
    assertThat(PodHealthState.classifyPod(terminating)).isEqualTo(PodHealthState.TERMINATING);

    Pod ready = new PodBuilder()
        .withNewMetadata().withName("zone-2").endMetadata()
        .withNewStatus()
        .withPhase("Running")
        .withPodIP("10.0.0.6")
        .addNewCondition().withType("Ready").withStatus("True").endCondition()
        .endStatus()
        .build();
    assertThat(PodHealthState.classifyPod(ready)).isEqualTo(PodHealthState.READY);

    Pod runningNoIp = new PodBuilder()
        .withNewStatus()
        .withPhase("Running")
        .withPodIP(" ")
        .addNewCondition().withType("Ready").withStatus("True").endCondition()
        .endStatus()
        .build();
    assertThat(PodHealthState.classifyPod(runningNoIp)).isEqualTo(PodHealthState.NOT_READY);

    Pod runningFalseCondition = new PodBuilder()
        .withNewStatus()
        .withPhase("Running")
        .withPodIP("10.0.0.7")
        .addNewCondition().withType("Ready").withStatus("False").endCondition()
        .endStatus()
        .build();
    assertThat(PodHealthState.classifyPod(runningFalseCondition)).isEqualTo(PodHealthState.NOT_READY);

    Pod pending = new PodBuilder()
        .withNewStatus().withPhase("Pending").endStatus()
        .build();
    assertThat(PodHealthState.classifyPod(pending)).isEqualTo(PodHealthState.NOT_READY);

    Pod failed = new PodBuilder()
        .withNewStatus().withPhase("Failed").endStatus()
        .build();
    assertThat(PodHealthState.classifyPod(failed)).isEqualTo(PodHealthState.FAILED);

    Pod unknownPhase = new PodBuilder()
        .withNewStatus().withPhase("Unknown").endStatus()
        .build();
    assertThat(PodHealthState.classifyPod(unknownPhase)).isEqualTo(PodHealthState.UNKNOWN);

    Pod noStatus = new PodBuilder().withNewMetadata().withName("bare").endMetadata().build();
    assertThat(PodHealthState.classifyPod(noStatus)).isEqualTo(PodHealthState.UNKNOWN);
  }
}
