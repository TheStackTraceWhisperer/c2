package catalyst.operator;

import catalyst.data.world.WorldRecord;
import catalyst.data.zoneinstance.ZoneInstanceRecord;
import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.ContainerBuilder;
import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.api.model.EnvVarBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.Quantity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Factory for building Kubernetes {@link Pod} specifications for World and Zone server instances.
 */
public final class MmoPodSpecFactory {

  private static final String COMMON_CONFIG_MAP = "platform-common-config";
  private static final String JWT_VOLUME_NAME = "jwt-keys";
  private static final String JWT_SECRET_NAME = "jwt-keypair-secret";

  private final String namespace;
  private final String image;
  private final String imagePullPolicy;

  public MmoPodSpecFactory(String namespace, String image, String imagePullPolicy) {
    this.namespace = Objects.requireNonNull(namespace, "namespace must not be null");
    this.image = Objects.requireNonNull(image, "image must not be null");
    this.imagePullPolicy = Objects.requireNonNull(imagePullPolicy, "imagePullPolicy must not be null");
  }

  /**
   * Builds the Kubernetes {@link Pod} specification for a World coordinator instance.
   */
  public Pod buildWorldPod(WorldRecord world) {
    Map<String, String> env = new LinkedHashMap<>();
    env.put("MICRONAUT_ENVIRONMENTS", "world");
    env.put("FLYWAY_DATASOURCES_DEFAULT_ENABLED", "false");
    env.put("APP_SESSION_EVICT_ACTIVE_SESSION_ON_DISCONNECT", "false");
    env.put("APP_WORLD_HOST", "0.0.0.0");
    env.put("APP_WORLD_PORT", String.valueOf(world.port()));
    env.put("APP_WORLD_REALM_ID", String.valueOf(world.id()));

    Container container = baseContainerBuilder("world", world.port(), env)
        .addNewVolumeMount()
        .withName(JWT_VOLUME_NAME)
        .withMountPath("/certs/jwt")
        .withReadOnly(true)
        .endVolumeMount()
        .build();

    return new PodBuilder()
        .withNewMetadata()
        .withName("world-" + world.id())
        .withNamespace(namespace)
        .addToLabels("app.mmo/component", "world")
        .addToLabels("app.mmo/world-id", String.valueOf(world.id()))
        .endMetadata()
        .withNewSpec()
        .withContainers(container)
        .addNewVolume()
        .withName(JWT_VOLUME_NAME)
        .withNewSecret()
        .withSecretName(JWT_SECRET_NAME)
        .addNewItem()
        .withKey("tls.crt")
        .withPath("tls.crt")
        .endItem()
        .endSecret()
        .endVolume()
        .withRestartPolicy("Always")
        .endSpec()
        .build();
  }

  /**
   * Builds the Kubernetes {@link Pod} specification for a Zone simulation instance.
   */
  public Pod buildZonePod(ZoneInstanceRecord instance) {
    String podName = "w" + instance.worldId() + "-inst-" + instance.id() + "-z" + instance.zoneId();

    Map<String, String> env = new LinkedHashMap<>();
    env.put("MICRONAUT_ENVIRONMENTS", "zone");
    env.put("FLYWAY_DATASOURCES_DEFAULT_ENABLED", "false");
    env.put("APP_SESSION_EVICT_ACTIVE_SESSION_ON_DISCONNECT", "false");
    env.put("APP_ZONE_HOST", "0.0.0.0");
    env.put("APP_ZONE_PORT", String.valueOf(instance.port()));
    env.put("APP_ZONE_ZONE_ID", String.valueOf(instance.zoneId()));

    Container container = baseContainerBuilder("zone", instance.port(), env).build();

    return new PodBuilder()
        .withNewMetadata()
        .withName(podName)
        .withNamespace(namespace)
        .addToLabels("app.mmo/component", "zone")
        .addToLabels("app.mmo/instance-id", String.valueOf(instance.id()))
        .addToLabels("app.mmo/zone-id", String.valueOf(instance.zoneId()))
        .addToLabels("app.mmo/world-id", String.valueOf(instance.worldId()))
        .addToLabels("app.mmo/is-static", String.valueOf(instance.isStatic()))
        .endMetadata()
        .withNewSpec()
        .withContainers(container)
        .withRestartPolicy("Always")
        .endSpec()
        .build();
  }

  private ContainerBuilder baseContainerBuilder(
      String containerName,
      int quicPort,
      Map<String, String> environmentVariables) {
    List<EnvVar> envVars = environmentVariables.entrySet().stream()
        .map(e -> new EnvVarBuilder().withName(e.getKey()).withValue(e.getValue()).build())
        .toList();

    return new ContainerBuilder()
        .withName(containerName)
        .withImage(image)
        .withImagePullPolicy(imagePullPolicy)
        .withEnv(envVars)
        .addNewPort().withContainerPort(quicPort).withProtocol("UDP").withName("quic").endPort()
        .withNewReadinessProbe()
        .withNewHttpGet()
        .withPath("/health")
        .withNewPort(8080)
        .endHttpGet()
        .withInitialDelaySeconds(2)
        .withPeriodSeconds(2)
        .withTimeoutSeconds(5)
        .withFailureThreshold(30)
        .endReadinessProbe()
        .addNewEnvFrom()
        .withNewConfigMapRef()
        .withName(COMMON_CONFIG_MAP)
        .endConfigMapRef()
        .endEnvFrom()
        .withNewResources()
        .addToRequests("cpu", new Quantity("100m"))
        .addToRequests("memory", new Quantity("256Mi"))
        .addToLimits("cpu", new Quantity("500m"))
        .addToLimits("memory", new Quantity("512Mi"))
        .endResources();
  }
}
