package catalyst.data;

import catalyst.data.world.WorldRecord;
import catalyst.data.zoneinstance.ZoneInstanceRecord;
import io.micronaut.data.annotation.MappedEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class MmoDataRecordsTest {

    @Test
    @DisplayName("Shared infra entities expose expected schema mappings and record accessors")
    void exposesSharedInfraMappings() {
        MappedEntity worldEntity = WorldRecord.class.getAnnotation(MappedEntity.class);
        assertThat(worldEntity).isNotNull();
        assertThat(worldEntity.schema()).isEqualTo("infra");
        assertThat(worldEntity.value()).isEqualTo("worlds");

        WorldRecord world = new WorldRecord(1, "Asura", "10.0.0.2", 9996, "ONLINE", 4000, Instant.EPOCH);
        assertThat(world.name()).isEqualTo("Asura");
        assertThat(world.maxCapacity()).isEqualTo(4000);

        MappedEntity zoneEntity = ZoneInstanceRecord.class.getAnnotation(MappedEntity.class);
        assertThat(zoneEntity).isNotNull();
        assertThat(zoneEntity.schema()).isEqualTo("infra");
        assertThat(zoneEntity.value()).isEqualTo("zone_instances");

        ZoneInstanceRecord zone = new ZoneInstanceRecord(
                10, 1, 230, "DEFAULT", "10.0.0.3", 9997, "ONLINE", true, Instant.EPOCH);
        assertThat(zone.zoneId()).isEqualTo(230);
        assertThat(zone.isStatic()).isTrue();
    }
}
