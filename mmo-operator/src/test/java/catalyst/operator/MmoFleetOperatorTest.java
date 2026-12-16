package catalyst.operator;

import catalyst.data.world.WorldJdbcRepository;
import catalyst.data.world.WorldRecord;
import catalyst.data.zoneinstance.ZoneInstanceJdbcRepository;
import catalyst.data.zoneinstance.ZoneInstanceRecord;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.PodList;
import io.fabric8.kubernetes.api.model.PodListBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.FilterWatchListDeletable;
import io.fabric8.kubernetes.client.dsl.MixedOperation;
import io.fabric8.kubernetes.client.dsl.NonNamespaceOperation;
import io.fabric8.kubernetes.client.dsl.PodResource;
import io.micronaut.data.exceptions.DataAccessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MmoFleetOperatorTest {

  @Test
  @DisplayName("Reconciliation tolerates transient DataAccessException when database schema is not yet ready")
  void handlesDatabaseNotReadyGracefully() {
    KubernetesClient k8s = mock(KubernetesClient.class);
    WorldJdbcRepository worldRepo = mock(WorldJdbcRepository.class);
    ZoneInstanceJdbcRepository zoneRepo = mock(ZoneInstanceJdbcRepository.class);
    when(worldRepo.findAll()).thenThrow(new DataAccessException("schema missing"));

    MmoFleetOperator operator = new MmoFleetOperator(k8s, worldRepo, zoneRepo, "default", "", "Never");

    assertThatCode(operator::reconcile).doesNotThrowAnyException();
  }

  @Test
  @DisplayName("Reconciliation marks READY world and zone pods ONLINE with pod IPs in shared repositories")
  @SuppressWarnings("unchecked")
  void syncsReadyPodEndpointsToRepositories() {
    KubernetesClient k8s = mock(KubernetesClient.class);
    MixedOperation<Pod, PodList, PodResource> podsOp = mock(MixedOperation.class);
    NonNamespaceOperation<Pod, PodList, PodResource> nsPods = mock(NonNamespaceOperation.class);
    FilterWatchListDeletable<Pod, PodList, PodResource> worldQuery = mock(FilterWatchListDeletable.class);
    FilterWatchListDeletable<Pod, PodList, PodResource> zoneQuery = mock(FilterWatchListDeletable.class);

    when(k8s.pods()).thenReturn(podsOp);
    when(podsOp.inNamespace("mmo-ns")).thenReturn(nsPods);
    when(nsPods.withLabel("app.mmo/component", "world")).thenReturn(worldQuery);
    when(nsPods.withLabel("app.mmo/component", "zone")).thenReturn(zoneQuery);

    Pod readyWorldPod = new PodBuilder()
        .withNewMetadata().withName("world-1").addToLabels("app.mmo/world-id", "1").endMetadata()
        .withNewStatus().withPhase("Running").withPodIP("10.42.0.10")
        .addNewCondition().withType("Ready").withStatus("True").endCondition()
        .endStatus().build();
    Pod readyZonePod = new PodBuilder()
        .withNewMetadata().withName("w1-inst-5-z230").addToLabels("app.mmo/instance-id", "5").endMetadata()
        .withNewStatus().withPhase("Running").withPodIP("10.42.0.11")
        .addNewCondition().withType("Ready").withStatus("True").endCondition()
        .endStatus().build();

    when(worldQuery.list()).thenReturn(new PodListBuilder().withItems(readyWorldPod).build());
    when(zoneQuery.list()).thenReturn(new PodListBuilder().withItems(readyZonePod).build());

    WorldJdbcRepository worldRepo = mock(WorldJdbcRepository.class);
    ZoneInstanceJdbcRepository zoneRepo = mock(ZoneInstanceJdbcRepository.class);
    when(worldRepo.findAll()).thenReturn(List.of(
        new WorldRecord(1, "Asura", "", 9996, "PENDING", 4000, Instant.EPOCH)));
    when(zoneRepo.findAll()).thenReturn(List.of(
        new ZoneInstanceRecord(5, 1, 230, "DEFAULT", "", 9997, "PENDING", true, Instant.EPOCH)));

    MmoFleetOperator operator = new MmoFleetOperator(
        k8s, worldRepo, zoneRepo, "mmo-ns", "server-modulith:latest", "IfNotPresent");
    operator.reconcile();

    verify(worldRepo).updateEndpoint(1, "10.42.0.10", 9996, "ONLINE");
    verify(zoneRepo).updateEndpoint(5, "10.42.0.11", 9997, "ONLINE");
  }
}
