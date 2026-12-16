package catalyst.server.zone.spatial;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TriggerVolumeTest {

    @Test
    void cuboidCylinderAndSphereContainmentWork() {
        TriggerVolume cuboid = TriggerVolume.cuboid("box", 1, 0f, 0f, 0f, 2f, 2f, 4f, 90f);
        assertThat(cuboid.contains(3f, 0f, 0f)).isTrue();
        assertThat(cuboid.contains(0f, 0f, 3f)).isFalse();

        TriggerVolume cylinder = TriggerVolume.cylinder("cyl", 2, 10f, 10f, 3f);
        assertThat(cylinder.contains(12f, -50f, 10f)).isTrue();
        assertThat(cylinder.contains(14f, 0f, 10f)).isFalse();

        TriggerVolume sphere = TriggerVolume.sphere("sph", 3, -10f, -5f, -10f, 2f);
        assertThat(sphere.contains(-11f, -5f, -10f)).isTrue();
        assertThat(sphere.contains(-10f, -8f, -10f)).isFalse();
    }

    @Test
    void triggerTrackerEmitsEnterAndLeaveTransitions() {
        ZoneTriggerTracker tracker = new ZoneTriggerTracker();
        tracker.registerVolume(TriggerVolume.sphere("s1", 7, 0f, 0f, 0f, 2f));

        List<ZoneTriggerTracker.TriggerEvent> enter = tracker.updateEntity(100L, 1f, 0f, 0f);
        assertThat(enter).hasSize(1);
        assertThat(enter.getFirst().type()).isEqualTo(ZoneTriggerTracker.TransitionType.ENTER);
        assertThat(tracker.activeVolumeIds(100L)).containsExactly("s1");

        List<ZoneTriggerTracker.TriggerEvent> stay = tracker.updateEntity(100L, 0.5f, 0f, 0f);
        assertThat(stay).isEmpty();

        List<ZoneTriggerTracker.TriggerEvent> leave = tracker.updateEntity(100L, 5f, 0f, 0f);
        assertThat(leave).hasSize(1);
        assertThat(leave.getFirst().type()).isEqualTo(ZoneTriggerTracker.TransitionType.LEAVE);
        assertThat(tracker.activeVolumeIds(100L)).isEmpty();
    }
}
