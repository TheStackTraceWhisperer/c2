package catalyst.sim.collision;


import catalyst.sim.volume.ZoneInteraction;
import catalyst.sim.volume.ZoneVolumeCatalog;
import catalyst.sim.geometry.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class ZoneVolumeCatalogTest {

    @Test
    void categorizesDoorsLiftsSubAreasAndZoneLines() {
        ZoneInteraction zoneLine = new ZoneInteraction(
                new Vector3f(10f, 0f, 10f), Vector3f.ZERO, new Vector3f(4f, 4f, 4f),
                "z001", "z002", 1, 0);
        ZoneInteraction door = new ZoneInteraction(
                new Vector3f(20f, -1f, 0f), Vector3f.ZERO, new Vector3f(1f, 3f, 4f),
                "_001", null, 0, 0);
        ZoneInteraction lift = new ZoneInteraction(
                new Vector3f(30f, 0f, 0f), Vector3f.ZERO, new Vector3f(6f, 10f, 6f),
                "@001", null, 0, 0, 0x00000050, (short) 0, (short) -1024);
        ZoneInteraction subArea = new ZoneInteraction(
                new Vector3f(40f, 0f, 40f), Vector3f.ZERO, new Vector3f(10f, 6f, 10f),
                "m001", null, 42, 0);

        ZoneVolumeCatalog catalog = ZoneVolumeCatalog.fromInteractions(List.of(zoneLine, door, lift, subArea));

        assertThat(catalog.zoneLines()).containsExactly(zoneLine);
        assertThat(catalog.doors()).containsExactly(door);
        assertThat(catalog.lifts()).containsExactly(lift);
        assertThat(catalog.subAreaTriggers()).containsExactly(subArea);
        assertThat(catalog.declaresSubArea(42)).isTrue();
        assertThat(catalog.findSubAreaAt(42f, 0f, 42f)).contains(42);
        assertThat(catalog.findSubAreaAt(0f, 0f, 0f)).isEmpty();

        DynamicCollisionRegistry registry = new DynamicCollisionRegistry();
        registry.registerInteractions(catalog.allInteractions());
        registry.setLiftFloor("@001", 1);
        var ride = registry.queryLiftAt(new Vector3f(30f, 0f, 0f), new Vector3f(31f, 0f, 1f));
        assertThat(ride).isPresent();
        assertThat(ride.get().floorY()).isCloseTo(-4.0f, offset(1e-4f));
        assertThat(ride.get().surfaceType()).isEqualTo((byte) 5);
    }
}
