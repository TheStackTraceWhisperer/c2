package com.example.operator;

import com.example.server.entity.WorldRecord;
import com.example.server.entity.ZoneInstanceRecord;
import com.example.server.repository.WorldJdbcRepository;
import com.example.server.repository.ZoneInstanceJdbcRepository;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Singleton
@Context
@Requires(env = "operator")
public class MmoFleetOperator {

  private static final String DEFAULT_NAMESPACE = "default";
  private static final String DEFAULT_IMAGE = "platform-modulith:latest";
  private static final String DEFAULT_IMAGE_PULL_POLICY = "Never";

  private final KubernetesClient k8s;
  private final WorldJdbcRepository worldRepository;
  private final ZoneInstanceJdbcRepository zoneInstanceRepository;
  private final String namespace;
  private final String image;
  private final String imagePullPolicy;
  private final MmoPodSpecFactory podSpecFactory;

  @Inject
  public MmoFleetOperator(
      KubernetesClient k8s,
      WorldJdbcRepository worldRepository,
      ZoneInstanceJdbcRepository zoneInstanceRepository,
      @Value("${app.operator.namespace:default}") String namespace,
      @Nullable @Value("${app.operator.image}") String configuredImage,
      @Value("${app.operator.image-pull-policy:Never}") String imagePullPolicy) {
    this.k8s = k8s;
    this.worldRepository = worldRepository;
    this.zoneInstanceRepository = zoneInstanceRepository;
    this.namespace = (namespace != null && !namespace.isBlank()) ? namespace : DEFAULT_NAMESPACE;
    this.image = (configuredImage != null && !configuredImage.isBlank()) ? configuredImage : DEFAULT_IMAGE;
    this.imagePullPolicy = (imagePullPolicy != null && !imagePullPolicy.isBlank())
        ? imagePullPolicy
        : DEFAULT_IMAGE_PULL_POLICY;
    this.podSpecFactory = new MmoPodSpecFactory(this.namespace, this.image, this.imagePullPolicy);
  }

  @PostConstruct
  public void init() {
    log.info("[OPERATOR] MMO Fleet Operator initialized in namespace '{}' using image '{}' (pullPolicy={})",
        namespace, image, imagePullPolicy);
  }

  @Scheduled(fixedDelay = "2s", initialDelay = "1s")
  public void reconcile() {
    try {
      reconcileWorlds();
      reconcileZones();
    } catch (DataAccessException dae) {
      log.warn("[OPERATOR] Database schema not ready yet: {}", dae.getMessage());
    } catch (Exception e) {
      log.error("[OPERATOR] Reconciliation loop error: {}", e.getMessage(), e);
    }
  }

  private void reconcileWorlds() {
    Iterable<WorldRecord> desiredWorlds = worldRepository.findAll();
    Map<Integer, Pod> worldPods = indexPodsByIntLabel("world", "app.mmo/world-id");

    for (WorldRecord world : desiredWorlds) {
      Pod pod = worldPods.get(world.id());
      String labelDesc = "World #" + world.id() + " (" + world.name() + ")";
      reconcileEntityPod(
          world.id(),
          labelDesc,
          world.host(),
          world.status(),
          world.port(),
          pod,
          () -> spawnWorldPod(world),
          worldRepository::updateEndpoint
      );
    }
  }

  private void reconcileZones() {
    Iterable<ZoneInstanceRecord> desiredZones = zoneInstanceRepository.findAll();
    Map<Integer, Pod> zonePods = indexPodsByIntLabel("zone", "app.mmo/instance-id");

    for (ZoneInstanceRecord instance : desiredZones) {
      Pod pod = zonePods.get(instance.id());
      String labelDesc = "Zone Instance #" + instance.id()
          + " (World #" + instance.worldId()
          + ", Zone #" + instance.zoneId()
          + ", Tag '" + instance.instanceTag() + "')";
      reconcileEntityPod(
          instance.id(),
          labelDesc,
          instance.host(),
          instance.status(),
          instance.port(),
          pod,
          () -> spawnZonePod(instance),
          zoneInstanceRepository::updateEndpoint
      );
    }
  }

  private Map<Integer, Pod> indexPodsByIntLabel(String component, String labelKey) {
    Map<Integer, Pod> indexed = new HashMap<>();
    List<Pod> pods = k8s.pods().inNamespace(namespace)
        .withLabel("app.mmo/component", component)
        .list()
        .getItems();

    if (pods == null) {
      return indexed;
    }

    for (Pod pod : pods) {
      if (pod == null || pod.getMetadata() == null || pod.getMetadata().getLabels() == null) {
        continue;
      }
      String rawId = pod.getMetadata().getLabels().get(labelKey);
      if (rawId == null) {
        continue;
      }
      try {
        int id = Integer.parseInt(rawId);
        indexed.putIfAbsent(id, pod);
      } catch (NumberFormatException nfe) {
        log.warn("[OPERATOR] Ignoring {} pod '{}' with non-numeric label {}='{}'",
            component, pod.getMetadata().getName(), labelKey, rawId);
      }
    }
    return indexed;
  }

  @FunctionalInterface
  private interface EndpointUpdater {
    void update(int id, String host, int port, String status);
  }

  private void reconcileEntityPod(
      int entityId,
      String entityLabel,
      String currentHost,
      String currentStatus,
      int port,
      Pod pod,
      Runnable spawnAction,
      EndpointUpdater updater) {
    PodHealthState healthState = PodHealthState.classifyPod(pod);
    switch (healthState) {
      case MISSING -> {
        markOfflineIfOnline(entityId, entityLabel, currentStatus, port, "pod missing while DB status was ONLINE", updater);
        log.info("[OPERATOR] Provisioning missing Pod for {}", entityLabel);
        try {
          spawnAction.run();
        } catch (KubernetesClientException e) {
          log.warn("[OPERATOR] Failed to spawn pod for {}: {}", entityLabel, e.getMessage());
        }
      }
      case TERMINATING ->
          markOfflineIfOnline(entityId, entityLabel, currentStatus, port, "pod is terminating", updater);
      case READY -> {
        String podIp = pod.getStatus().getPodIP();
        if (!podIp.equals(currentHost) || !"ONLINE".equals(currentStatus)) {
          log.info("[OPERATOR] {} is RUNNING and READY. Syncing host={}:{} to DB", entityLabel, podIp, port);
          updater.update(entityId, podIp, port, "ONLINE");
        }
      }
      case NOT_READY ->
          markOfflineIfOnline(entityId, entityLabel, currentStatus, port, "pod is not Ready", updater);
      case FAILED -> {
        markOfflineIfOnline(entityId, entityLabel, currentStatus, port, "pod is Failed while DB status was ONLINE", updater);
        String podName = pod.getMetadata() != null ? pod.getMetadata().getName() : "<unnamed>";
        log.warn("[OPERATOR] Deleting Failed pod '{}' for {} and recreating", podName, entityLabel);
        try {
          k8s.pods().inNamespace(namespace).resource(pod).delete();
          spawnAction.run();
        } catch (KubernetesClientException e) {
          log.warn("[OPERATOR] Recreate for {} deferred to next reconciliation: {}", entityLabel, e.getMessage());
        }
      }
      case UNKNOWN ->
          markOfflineIfOnline(entityId, entityLabel, currentStatus, port, "pod is in Unknown phase", updater);
    }
  }

  private static void markOfflineIfOnline(
      int entityId,
      String entityLabel,
      String currentStatus,
      int port,
      String reason,
      EndpointUpdater updater) {
    if ("ONLINE".equals(currentStatus)) {
      log.warn("[OPERATOR] {} {}; marking OFFLINE", entityLabel, reason);
      updater.update(entityId, "", port, "OFFLINE");
    }
  }

  private void spawnWorldPod(WorldRecord world) {
    k8s.pods().inNamespace(namespace).resource(podSpecFactory.buildWorldPod(world)).create();
  }

  private void spawnZonePod(ZoneInstanceRecord instance) {
    k8s.pods().inNamespace(namespace).resource(podSpecFactory.buildZonePod(instance)).create();
  }
}
