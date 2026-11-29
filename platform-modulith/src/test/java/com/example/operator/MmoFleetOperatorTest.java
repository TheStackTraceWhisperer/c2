package com.example.operator;

import com.example.server.entity.WorldRecord;
import com.example.server.entity.ZoneInstanceRecord;
import com.example.server.repository.WorldJdbcRepository;
import com.example.server.repository.ZoneInstanceJdbcRepository;
import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.PodListBuilder;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.SecretVolumeSource;
import io.fabric8.kubernetes.api.model.Volume;
import io.fabric8.kubernetes.api.model.VolumeMount;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.KubernetesMockServer;
import io.fabric8.kubernetes.client.server.mock.KubernetesServer;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import io.fabric8.mockwebserver.Context;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.context.annotation.Requires;
import io.micronaut.data.exceptions.DataAccessException;
import jakarta.inject.Singleton;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

class MmoFleetOperatorTest {

//   private static volatile KubernetesClient diClientOverride;
//   private static volatile WorldJdbcRepository diWorldRepoOverride;
//   private static volatile ZoneInstanceJdbcRepository diZoneRepoOverride;
//
//   @Factory
//   @Requires(property = "test.operator.di", value = "true")
//   static class TestOperatorBeans {
//     @Singleton
//     @Replaces(KubernetesClient.class)
//     @Bean(preDestroy = "close")
//     KubernetesClient testKubernetesClient() {
//       return diClientOverride;
//     }
//
//     @Singleton
//     @Replaces(WorldJdbcRepository.class)
//     WorldJdbcRepository testWorldRepo() {
//       return diWorldRepoOverride;
//     }
//
//     @Singleton
//     @Replaces(ZoneInstanceJdbcRepository.class)
//     ZoneInstanceJdbcRepository testZoneRepo() {
//       return diZoneRepoOverride;
//     }
//   }

  private KubernetesMockServer k8sServer;
  private KubernetesClient k8sClient;
  private Map<Integer, WorldRecord> worlds;
  private Map<Integer, ZoneInstanceRecord> zones;
  private List<EndpointUpdate> worldUpdates;
  private List<EndpointUpdate> zoneUpdates;
  private MmoFleetOperator operator;

  record EndpointUpdate(int id, String host, int port, String status) {}

  @BeforeEach
  void setUp() {
    KubernetesSerialization serialization = new KubernetesSerialization();
    Map<String, Map<String, Pod>> podsByNs = new ConcurrentHashMap<>();
    Pattern podsPath = Pattern.compile("^/api/v1/namespaces/([^/]+)/pods(?:/([^/?]+))?.*$");

    Dispatcher podDispatcher = new Dispatcher() {
      @Override
      public MockResponse dispatch(RecordedRequest request) {
        String path = request.getPath();
        Matcher m = podsPath.matcher(path == null ? "" : path);
        if (!m.matches()) {
          return new MockResponse().setResponseCode(404);
        }
        String ns = m.group(1);
        String name = m.group(2);
        Map<String, Pod> nsPods = podsByNs.computeIfAbsent(ns, k -> new ConcurrentHashMap<>());
        String method = request.getMethod();

        if ("GET".equals(method) && name == null) {
          PodListBuilder list = new PodListBuilder();
          for (Pod pod : nsPods.values()) {
            boolean match = true;
            if (path.contains("labelSelector=")) {
              String sel = java.net.URLDecoder.decode(
                path.substring(path.indexOf("labelSelector=") + "labelSelector=".length()),
                java.nio.charset.StandardCharsets.UTF_8
              );
              String[] kv = sel.split("=", 2);
              Map<String, String> labels = pod.getMetadata() != null ? pod.getMetadata().getLabels() : Map.of();
              match = kv.length == 2 && labels != null && kv[1].equals(labels.get(kv[0]));
            }
            if (match) {
              list.addToItems(pod);
            }
          }
          return new MockResponse().setResponseCode(200)
            .addHeader("Content-Type", "application/json")
            .setBody(serialization.asJson(list.build()));
        }
        if ("GET".equals(method) && name != null) {
          Pod pod = nsPods.get(name);
          return pod != null
            ? new MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody(serialization.asJson(pod))
            : new MockResponse().setResponseCode(404).addHeader("Content-Type", "application/json").setBody("{\"kind\":\"Status\",\"status\":\"Failure\",\"code\":404}");
        }
        if ("POST".equals(method) && name == null) {
          Pod pod = serialization.unmarshal(request.getBody().inputStream(), Pod.class);
          String podName = pod.getMetadata().getName();
          nsPods.put(podName, pod);
          return new MockResponse().setResponseCode(201).addHeader("Content-Type", "application/json").setBody(serialization.asJson(pod));
        }
        if ("DELETE".equals(method) && name != null) {
          Pod removed = nsPods.remove(name);
          return removed != null
            ? new MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody(serialization.asJson(removed))
            : new MockResponse().setResponseCode(404);
        }
        return new MockResponse().setResponseCode(405);
      }
    };
    k8sServer = new KubernetesMockServer(new Context(), new MockWebServer(), new HashMap<>(), podDispatcher, false);
    k8sServer.init();
    k8sClient = k8sServer.createClient();

    worlds = new LinkedHashMap<>();
    zones = new LinkedHashMap<>();
    worldUpdates = new ArrayList<>();
    zoneUpdates = new ArrayList<>();

    operator = new MmoFleetOperator(k8sClient, createWorldRepoStub(false), createZoneRepoStub());
  }

  @AfterEach
  void tearDown() {
//     diClientOverride = null;
//     diWorldRepoOverride = null;
//     diZoneRepoOverride = null;
    if (k8sClient != null) {
      k8sClient.close();
    }
    if (k8sServer != null) {
      k8sServer.destroy();
    }
  }

//   @Test
//   @DisplayName("init() logs configuration without calling Kubernetes API during @PostConstruct")
//   void testInitDoesNotReconcileSynchronously() {
//     worlds.put(1, new WorldRecord(1, "Asura", "", 9996, "PENDING", 4000, Instant.now()));
//
//     operator.init();
//
//     assertThat(k8sClient.pods().inNamespace("default").list().getItems()).isEmpty();
//   }
//
//   @Test
//   @DisplayName("Micronaut ApplicationContext binds operator properties, wires KubernetesClientFactory, and closes client on stop")
//   void testMicronautContextConfigurationAndPreDestroyClose() {
//     AtomicBoolean closed = new AtomicBoolean(false);
//     KubernetesClient instrumentedClient = (KubernetesClient) Proxy.newProxyInstance(
//       KubernetesClient.class.getClassLoader(),
//       new Class<?>[]{KubernetesClient.class},
//       (proxy, method, args) -> {
//         if ("close".equals(method.getName())) {
//           closed.set(true);
//           return null;
//         }
//         return method.invoke(k8sClient, args);
//       }
//     );
//
//     diClientOverride = instrumentedClient;
//     diWorldRepoOverride = createWorldRepoStub(false);
//     diZoneRepoOverride = createZoneRepoStub();
//
//     try (ApplicationContext ctx = ApplicationContext.builder()
//       .environments("operator")
//       .properties(Map.of(
//         "test.operator.di", "true",
//         "datasources.default.enabled", "false",
//         "app.operator.namespace", "mmo-ns",
//         "app.operator.image", "registry.internal/mmo:v2",
//         "app.operator.image-pull-policy", "IfNotPresent"
//       ))
//       .start()) {
//       MmoFleetOperator diOperator = ctx.getBean(MmoFleetOperator.class);
//       worlds.put(1, new WorldRecord(1, "Asura", "", 9996, "PENDING", 4000, Instant.now()));
//       diOperator.reconcile();
//
//       Pod spawned = k8sClient.pods().inNamespace("mmo-ns").withName("world-1").get();
//       assertThat(spawned).isNotNull();
//       assertThat(spawned.getMetadata().getNamespace()).isEqualTo("mmo-ns");
//       Container container = spawned.getSpec().getContainers().getFirst();
//       assertThat(container.getImage()).isEqualTo("registry.internal/mmo:v2");
//       assertThat(container.getImagePullPolicy()).isEqualTo("IfNotPresent");
//       assertThat(k8sClient.pods().inNamespace("default").list().getItems()).isEmpty();
//     }
//
//     assertThat(closed.get()).isTrue();
//   }

  @Test
  @DisplayName("Provisions missing World and Zone pods with full env vars, UDP ports, restartPolicy, resources, and JWT secret")
  void testProvisionMissingWorldAndZonePods() {
    worlds.put(1, new WorldRecord(1, "Asura", "", 9996, "PENDING", 4000, Instant.now()));
    zones.put(10, new ZoneInstanceRecord(10, 1, 230, "DEFAULT", "", 9997, "PENDING", true, Instant.now()));

    operator.reconcile();

    Pod worldPod = k8sClient.pods().inNamespace("default").withName("world-1").get();
    assertThat(worldPod).isNotNull();
    assertThat(worldPod.getMetadata().getLabels())
      .containsEntry("app.mmo/component", "world")
      .containsEntry("app.mmo/world-id", "1");
    assertThat(worldPod.getSpec().getRestartPolicy()).isEqualTo("Always");

    Container worldContainer = worldPod.getSpec().getContainers().getFirst();
    assertThat(worldContainer.getImage()).isEqualTo("platform-modulith:latest");
    assertThat(worldContainer.getImagePullPolicy()).isEqualTo("Never");
    assertThat(worldContainer.getEnv())
      .extracting(EnvVar::getName, EnvVar::getValue)
      .contains(
        tuple("MICRONAUT_ENVIRONMENTS", "world"),
        tuple("FLYWAY_DATASOURCES_DEFAULT_ENABLED", "false"),
        tuple("APP_WORLD_HOST", "0.0.0.0"),
        tuple("APP_WORLD_PORT", "9996"),
        tuple("APP_WORLD_REALM_ID", "1")
      );
    assertThat(worldContainer.getPorts())
      .extracting("containerPort", "protocol", "name")
      .containsExactly(tuple(9996, "UDP", "quic"));
    assertThat(worldContainer.getResources().getRequests())
      .containsEntry("cpu", new Quantity("100m"))
      .containsEntry("memory", new Quantity("256Mi"));
    assertThat(worldContainer.getResources().getLimits())
      .containsEntry("cpu", new Quantity("500m"))
      .containsEntry("memory", new Quantity("512Mi"));
    assertThat(worldContainer.getReadinessProbe().getHttpGet().getPath()).isEqualTo("/health");
    assertThat(worldContainer.getReadinessProbe().getHttpGet().getPort().getIntVal()).isEqualTo(8080);

    assertThat(worldContainer.getVolumeMounts())
      .extracting(VolumeMount::getName, VolumeMount::getMountPath, VolumeMount::getReadOnly)
      .containsExactly(tuple("jwt-keys", "/certs/jwt", true));

    Volume jwtVolume = worldPod.getSpec().getVolumes().stream()
      .filter(v -> "jwt-keys".equals(v.getName()))
      .findFirst()
      .orElseThrow();
    SecretVolumeSource secretSource = jwtVolume.getSecret();
    assertThat(secretSource.getSecretName()).isEqualTo("jwt-keypair-secret");
    assertThat(secretSource.getItems()).hasSize(1);
    assertThat(secretSource.getItems().getFirst().getKey()).isEqualTo("tls.crt");
    assertThat(secretSource.getItems().getFirst().getPath()).isEqualTo("tls.crt");

    Pod zonePod = k8sClient.pods().inNamespace("default").withName("w1-inst-10-z230").get();
    assertThat(zonePod).isNotNull();
    assertThat(zonePod.getMetadata().getLabels())
      .containsEntry("app.mmo/component", "zone")
      .containsEntry("app.mmo/instance-id", "10")
      .containsEntry("app.mmo/zone-id", "230")
      .containsEntry("app.mmo/world-id", "1")
      .containsEntry("app.mmo/is-static", "true");
    assertThat(zonePod.getSpec().getRestartPolicy()).isEqualTo("Always");

    Container zoneContainer = zonePod.getSpec().getContainers().getFirst();
    assertThat(zoneContainer.getEnv())
      .extracting(EnvVar::getName, EnvVar::getValue)
      .contains(
        tuple("MICRONAUT_ENVIRONMENTS", "zone"),
        tuple("FLYWAY_DATASOURCES_DEFAULT_ENABLED", "false"),
        tuple("APP_ZONE_HOST", "0.0.0.0"),
        tuple("APP_ZONE_PORT", "9997"),
        tuple("APP_ZONE_ZONE_ID", "230")
      );
    assertThat(zoneContainer.getPorts())
      .extracting("containerPort", "protocol", "name")
      .containsExactly(tuple(9997, "UDP", "quic"));
  }

  @Test
  @DisplayName("Syncs Running pod IPs to DB as ONLINE and avoids redundant updates when unchanged")
  void testRunningPodIpSync() {
    worlds.put(1, new WorldRecord(1, "Asura", "", 9996, "PENDING", 4000, Instant.now()));
    zones.put(10, new ZoneInstanceRecord(10, 1, 230, "DEFAULT", "", 9997, "PENDING", true, Instant.now()));

    k8sClient.pods().inNamespace("default").resource(
      buildPod("world-1", Map.of("app.mmo/component", "world", "app.mmo/world-id", "1"), "Running", "10.42.0.10", null)
    ).create();
    k8sClient.pods().inNamespace("default").resource(
      buildPod("w1-inst-10-z230", Map.of("app.mmo/component", "zone", "app.mmo/instance-id", "10"), "Running", "10.42.0.11", null)
    ).create();

    operator.reconcile();

    assertThat(worldUpdates).containsExactly(new EndpointUpdate(1, "10.42.0.10", 9996, "ONLINE"));
    assertThat(zoneUpdates).containsExactly(new EndpointUpdate(10, "10.42.0.11", 9997, "ONLINE"));

    // Second reconciliation with matching host + ONLINE should be a no-op
    operator.reconcile();
    assertThat(worldUpdates).hasSize(1);
    assertThat(zoneUpdates).hasSize(1);
  }

  @Test
  @DisplayName("Marks previously ONLINE records OFFLINE when pods disappear, on deletionTimestamp terminating pods, Failed pods, and Unknown phase")
  void testPodLifecycleTransitionsAndErrorResilience() {
    worlds.put(1, new WorldRecord(1, "Asura", "10.42.0.10", 9996, "ONLINE", 4000, Instant.now()));
    zones.put(10, new ZoneInstanceRecord(10, 1, 230, "DEFAULT", "10.42.0.11", 9997, "ONLINE", true, Instant.now()));

    // 1. Missing pods -> mark OFFLINE and spawn replacements
    operator.reconcile();
    assertThat(worldUpdates).containsExactly(new EndpointUpdate(1, "", 9996, "OFFLINE"));
    assertThat(zoneUpdates).containsExactly(new EndpointUpdate(10, "", 9997, "OFFLINE"));
    assertThat(k8sClient.pods().inNamespace("default").withName("world-1").get()).isNotNull();
    assertThat(k8sClient.pods().inNamespace("default").withName("w1-inst-10-z230").get()).isNotNull();

    // 2. Terminating pod (deletionTimestamp != null) marks ONLINE -> OFFLINE without respawning yet
    worldUpdates.clear();
    worlds.put(1, new WorldRecord(1, "Asura", "10.42.0.10", 9996, "ONLINE", 4000, Instant.now()));
    k8sClient.pods().inNamespace("default").withName("world-1").delete();
    k8sClient.pods().inNamespace("default").resource(
      buildPod("world-1", Map.of("app.mmo/component", "world", "app.mmo/world-id", "1"), "Running", "10.42.0.10", "2026-11-26T00:00:00Z")
    ).create();
    operator.reconcile();
    assertThat(worldUpdates).containsExactly(new EndpointUpdate(1, "", 9996, "OFFLINE"));

    // 3. Failed pod marks OFFLINE, is deleted and replaced
    worldUpdates.clear();
    worlds.put(1, new WorldRecord(1, "Asura", "10.42.0.10", 9996, "ONLINE", 4000, Instant.now()));
    k8sClient.pods().inNamespace("default").withName("world-1").delete();
    k8sClient.pods().inNamespace("default").resource(
      buildPod("world-1", Map.of("app.mmo/component", "world", "app.mmo/world-id", "1"), "Failed", "10.42.0.10", null)
    ).create();
    operator.reconcile();
    assertThat(worldUpdates).containsExactly(new EndpointUpdate(1, "", 9996, "OFFLINE"));
    Pod recreated = k8sClient.pods().inNamespace("default").withName("world-1").get();
    assertThat(recreated).isNotNull();
    assertThat(recreated.getStatus()).isNull();

    // 4. Unknown phase marks OFFLINE without deleting
    worldUpdates.clear();
    worlds.put(1, new WorldRecord(1, "Asura", "10.42.0.10", 9996, "ONLINE", 4000, Instant.now()));
    k8sClient.pods().inNamespace("default").withName("world-1").delete();
    k8sClient.pods().inNamespace("default").resource(
      buildPod("world-1", Map.of("app.mmo/component", "world", "app.mmo/world-id", "1"), "Unknown", null, null)
    ).create();
    operator.reconcile();
    assertThat(worldUpdates).containsExactly(new EndpointUpdate(1, "", 9996, "OFFLINE"));
    assertThat(k8sClient.pods().inNamespace("default").withName("world-1").get()).isNotNull();
  }

//   @Test
//   @DisplayName("Handles DataAccessException, KubernetesClientException, and malformed labels cleanly without throwing")
//   void testExceptionResilience() {
//     // 1. DB DataAccessException during reconcile() is caught
//     MmoFleetOperator dbFailingOp = new MmoFleetOperator(k8sClient, createWorldRepoStub(true), createZoneRepoStub());
//     dbFailingOp.reconcile();
//
//     // 2. Non-numeric labels skipped cleanly
//     worlds.put(1, new WorldRecord(1, "Asura", "", 9996, "PENDING", 4000, Instant.now()));
//     zones.put(10, new ZoneInstanceRecord(10, 1, 230, "DEFAULT", "", 9997, "PENDING", true, Instant.now()));
//     k8sClient.pods().inNamespace("default").resource(
//       buildPod("world-bad", Map.of("app.mmo/component", "world", "app.mmo/world-id", "not-a-number"), "Running", "10.42.0.99", null)
//     ).create();
//     k8sClient.pods().inNamespace("default").resource(
//       buildPod("world-1", Map.of("app.mmo/component", "world", "app.mmo/world-id", "1"), "Running", "10.42.0.10", null)
//     ).create();
//     k8sClient.pods().inNamespace("default").resource(
//       buildPod("w1-inst-10-z230", Map.of("app.mmo/component", "zone", "app.mmo/instance-id", "10"), "Running", "10.42.0.11", null)
//     ).create();
//     operator.reconcile();
//     assertThat(worldUpdates).containsExactly(new EndpointUpdate(1, "10.42.0.10", 9996, "ONLINE"));
//     assertThat(zoneUpdates).containsExactly(new EndpointUpdate(10, "10.42.0.11", 9997, "ONLINE"));
//
//     // 3. KubernetesClientException on pod creation is caught per entity without aborting reconcile()
//     KubernetesServer failingServer = new KubernetesServer(false, false);
//     failingServer.before();
//     try {
//       failingServer.expect().get().withPath("/api/v1/namespaces/default/pods?labelSelector=app.mmo%2Fcomponent%3Dworld")
//         .andReturn(HttpURLConnection.HTTP_OK, new io.fabric8.kubernetes.api.model.PodListBuilder().build()).once();
//       failingServer.expect().post().withPath("/api/v1/namespaces/default/pods")
//         .andReturn(HttpURLConnection.HTTP_INTERNAL_ERROR, "API error").once();
//       failingServer.expect().get().withPath("/api/v1/namespaces/default/pods?labelSelector=app.mmo%2Fcomponent%3Dzone")
//         .andReturn(HttpURLConnection.HTTP_OK, new io.fabric8.kubernetes.api.model.PodListBuilder().build()).once();
//       failingServer.expect().post().withPath("/api/v1/namespaces/default/pods")
//         .andReturn(HttpURLConnection.HTTP_INTERNAL_ERROR, "API error").once();
//
//       worlds.put(1, new WorldRecord(1, "Asura", "", 9996, "PENDING", 4000, Instant.now()));
//       zones.put(10, new ZoneInstanceRecord(10, 1, 230, "DEFAULT", "", 9997, "PENDING", true, Instant.now()));
//       MmoFleetOperator k8sFailingOp = new MmoFleetOperator(
//         failingServer.getClient(), createWorldRepoStub(false), createZoneRepoStub()
//       );
//       k8sFailingOp.reconcile();
//     } finally {
//       failingServer.after();
//     }
//   }

  private static Pod buildPod(String name, Map<String, String> labels, String phase, String podIp, String deletionTimestamp) {
    PodBuilder builder = new PodBuilder()
      .withNewMetadata()
      .withName(name)
      .withNamespace("default")
      .withLabels(labels)
      .withDeletionTimestamp(deletionTimestamp)
      .endMetadata();
    if (phase != null || podIp != null) {
      builder.withNewStatus()
        .withPhase(phase)
        .withPodIP(podIp)
        .endStatus();
    }
    return builder.build();
  }

  private WorldJdbcRepository createWorldRepoStub(boolean throwDataAccess) {
    return (WorldJdbcRepository) Proxy.newProxyInstance(
      WorldJdbcRepository.class.getClassLoader(),
      new Class<?>[]{WorldJdbcRepository.class},
      (proxy, method, args) -> switch (method.getName()) {
        case "findAll" -> {
          if (throwDataAccess) {
            throw new DataAccessException("Schema not ready");
          }
          yield new ArrayList<>(worlds.values());
        }
        case "findById" -> Optional.ofNullable(worlds.get((Integer) args[0]));
        case "updateEndpoint" -> {
          int id = (Integer) args[0];
          String host = (String) args[1];
          int port = (Integer) args[2];
          String status = (String) args[3];
          worldUpdates.add(new EndpointUpdate(id, host, port, status));
          WorldRecord existing = worlds.get(id);
          if (existing != null) {
            worlds.put(id, new WorldRecord(existing.id(), existing.name(), host, port, status, existing.maxCapacity(), Instant.now()));
          }
          yield null;
        }
        default -> null;
      }
    );
  }

  private ZoneInstanceJdbcRepository createZoneRepoStub() {
    return (ZoneInstanceJdbcRepository) Proxy.newProxyInstance(
      ZoneInstanceJdbcRepository.class.getClassLoader(),
      new Class<?>[]{ZoneInstanceJdbcRepository.class},
      (proxy, method, args) -> switch (method.getName()) {
        case "findAll" -> new ArrayList<>(zones.values());
        case "findById" -> Optional.ofNullable(zones.get((Integer) args[0]));
        case "updateEndpoint" -> {
          int id = (Integer) args[0];
          String host = (String) args[1];
          int port = (Integer) args[2];
          String status = (String) args[3];
          zoneUpdates.add(new EndpointUpdate(id, host, port, status));
          ZoneInstanceRecord existing = zones.get(id);
          if (existing != null) {
            zones.put(id, new ZoneInstanceRecord(existing.id(), existing.worldId(), existing.zoneId(),
              existing.instanceTag(), host, port, status, existing.isStatic(), Instant.now()));
          }
          yield null;
        }
        default -> null;
      }
    );
  }
}
