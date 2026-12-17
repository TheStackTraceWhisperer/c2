package catalyst.operator;

import catalyst.data.world.WorldRecord;
import catalyst.data.zoneinstance.ZoneInstanceRecord;
import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.Quantity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class MmoPodSpecFactoryTest {

  private final MmoPodSpecFactory factory = new MmoPodSpecFactory("mmo-ns", "mmo-image:v2", "IfNotPresent");

  @Test
  @DisplayName("Builds World Pod spec with world labels, UDP QUIC port, health probe, and JWT secret mount")
  void testBuildWorldPod() {
    WorldRecord world = new WorldRecord(3, "Bahamut", "", 9001, "OFFLINE", 2000, Instant.EPOCH);

    Pod pod = factory.buildWorldPod(world);

    assertThat(pod.getMetadata().getName()).isEqualTo("world-3");
    assertThat(pod.getMetadata().getNamespace()).isEqualTo("mmo-ns");
    assertThat(pod.getMetadata().getLabels())
        .containsEntry("app.mmo/component", "world")
        .containsEntry("app.mmo/world-id", "3");
    assertThat(pod.getSpec().getRestartPolicy()).isEqualTo("Always");
    assertThat(pod.getSpec().getVolumes()).hasSize(1);
    assertThat(pod.getSpec().getVolumes().get(0).getName()).isEqualTo("jwt-keys");
    assertThat(pod.getSpec().getVolumes().get(0).getSecret().getSecretName()).isEqualTo("jwt-keypair-secret");

    Container container = pod.getSpec().getContainers().get(0);
    assertThat(container.getName()).isEqualTo("world");
    assertThat(container.getImage()).isEqualTo("mmo-image:v2");
    assertThat(container.getImagePullPolicy()).isEqualTo("IfNotPresent");
    assertThat(container.getPorts()).singleElement().satisfies(p -> {
      assertThat(p.getName()).isEqualTo("quic");
      assertThat(p.getProtocol()).isEqualTo("UDP");
      assertThat(p.getContainerPort()).isEqualTo(9001);
    });
    assertThat(container.getReadinessProbe().getHttpGet().getPath()).isEqualTo("/health");
    assertThat(container.getReadinessProbe().getHttpGet().getPort().getIntVal()).isEqualTo(8080);
    assertThat(container.getVolumeMounts()).singleElement().satisfies(vm -> {
      assertThat(vm.getName()).isEqualTo("jwt-keys");
      assertThat(vm.getMountPath()).isEqualTo("/certs/jwt");
      assertThat(vm.getReadOnly()).isTrue();
    });

    Map<String, String> env = container.getEnv().stream()
        .collect(Collectors.toMap(EnvVar::getName, EnvVar::getValue));
    assertThat(env)
        .containsEntry("MICRONAUT_ENVIRONMENTS", "world")
        .containsEntry("FLYWAY_DATASOURCES_DEFAULT_ENABLED", "false")
        .containsEntry("APP_SESSION_EVICT_ACTIVE_SESSION_ON_DISCONNECT", "false")
        .containsEntry("APP_WORLD_HOST", "0.0.0.0")
        .containsEntry("APP_WORLD_PORT", "9001")
        .containsEntry("APP_WORLD_REALM_ID", "3");
  }

  @Test
  @DisplayName("Builds Zone Pod spec with instance labels, UDP QUIC port, configMap envFrom, and resource limits")
  void testBuildZonePod() {
    ZoneInstanceRecord instance = new ZoneInstanceRecord(
        14, 2, 230, "static-230", "", 9230, "OFFLINE", true, Instant.EPOCH
    );

    Pod pod = factory.buildZonePod(instance);

    assertThat(pod.getMetadata().getName()).isEqualTo("w2-inst-14-z230");
    assertThat(pod.getMetadata().getNamespace()).isEqualTo("mmo-ns");
    assertThat(pod.getMetadata().getLabels())
        .containsEntry("app.mmo/component", "zone")
        .containsEntry("app.mmo/instance-id", "14")
        .containsEntry("app.mmo/zone-id", "230")
        .containsEntry("app.mmo/world-id", "2")
        .containsEntry("app.mmo/is-static", "true");
    assertThat(pod.getSpec().getRestartPolicy()).isEqualTo("Always");
    assertThat(pod.getSpec().getVolumes()).isEmpty();

    Container container = pod.getSpec().getContainers().get(0);
    assertThat(container.getName()).isEqualTo("zone");
    assertThat(container.getImage()).isEqualTo("mmo-image:v2");
    assertThat(container.getImagePullPolicy()).isEqualTo("IfNotPresent");
    assertThat(container.getPorts()).singleElement().satisfies(p -> {
      assertThat(p.getName()).isEqualTo("quic");
      assertThat(p.getProtocol()).isEqualTo("UDP");
      assertThat(p.getContainerPort()).isEqualTo(9230);
    });
    assertThat(container.getEnvFrom()).singleElement().satisfies(ef ->
        assertThat(ef.getConfigMapRef().getName()).isEqualTo("platform-common-config"));
    assertThat(container.getResources().getRequests().get("memory")).isEqualTo(new Quantity("256Mi"));
    assertThat(container.getResources().getLimits().get("cpu")).isEqualTo(new Quantity("500m"));

    Map<String, String> env = container.getEnv().stream()
        .collect(Collectors.toMap(EnvVar::getName, EnvVar::getValue));
    assertThat(env)
        .containsEntry("MICRONAUT_ENVIRONMENTS", "zone")
        .containsEntry("FLYWAY_DATASOURCES_DEFAULT_ENABLED", "false")
        .containsEntry("APP_SESSION_EVICT_ACTIVE_SESSION_ON_DISCONNECT", "false")
        .containsEntry("APP_ZONE_HOST", "0.0.0.0")
        .containsEntry("APP_ZONE_PORT", "9230")
        .containsEntry("APP_ZONE_ZONE_ID", "230");
  }
}
