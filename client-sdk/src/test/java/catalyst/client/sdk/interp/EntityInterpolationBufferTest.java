package catalyst.client.sdk.interp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EntityInterpolationBufferTest {

    @Test
    @DisplayName("Interpolates smoothly between two 20 Hz snapshots at 50% time alpha")
    void testLinearInterpolation() {
        EntityInterpolationBuffer buffer = new EntityInterpolationBuffer();

        buffer.pushSnapshot(new InterpolationSnapshot(
                1000L, 0.0f, 0.0f, 0.0f, 10.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1
        ));
        buffer.pushSnapshot(new InterpolationSnapshot(
                1050L, 10.0f, 2.0f, 0.0f, 10.0f, 0.0f, 0.0f, 90.0f, 10.0f, 1
        ));

        // Sample at 50% time between t=1000 and t=1050 (targetTime = 1025 with 100ms delay)
        InterpolatedEntityState state = buffer.sample(1125L);

        assertNotNull(state);
        assertEquals(5.0f, state.x(), 0.001f);
        assertEquals(1.0f, state.y(), 0.001f);
        assertEquals(0.0f, state.z(), 0.001f);
        assertEquals(45.0f, state.yaw(), 0.001f);
        assertEquals(5.0f, state.pitch(), 0.001f);
        assertFalse(state.extrapolating());
    }

    @Test
    @DisplayName("Shortest-arc angular interpolation wraps correctly around 360-degree boundary")
    void testAngularInterpolationWrapping() {
        // From 350 deg to 10 deg: shortest arc is +20 deg, midpoint is 0 deg (or 360)
        EntityInterpolationBuffer forward = new EntityInterpolationBuffer();
        forward.pushSnapshot(new InterpolationSnapshot(1000L, 0f, 0f, 0f, 0f, 0f, 0f, 350.0f, 0f, 0));
        forward.pushSnapshot(new InterpolationSnapshot(1050L, 0f, 0f, 0f, 0f, 0f, 0f, 10.0f, 0f, 0));
        assertEquals(0.0f, forward.sample(1125L).yaw(), 0.001f);

        // From 10 deg to 350 deg: shortest arc is -20 deg, midpoint is 0 deg
        EntityInterpolationBuffer backward = new EntityInterpolationBuffer();
        backward.pushSnapshot(new InterpolationSnapshot(1000L, 0f, 0f, 0f, 0f, 0f, 0f, 10.0f, 0f, 0));
        backward.pushSnapshot(new InterpolationSnapshot(1050L, 0f, 0f, 0f, 0f, 0f, 0f, 350.0f, 0f, 0));
        assertEquals(0.0f, backward.sample(1125L).yaw(), 0.001f);
    }

    @Test
    @DisplayName("Teleport threshold snaps position immediately without intermediate rubber-banding")
    void testTeleportSnap() {
        EntityInterpolationBuffer buffer = new EntityInterpolationBuffer();

        buffer.pushSnapshot(new InterpolationSnapshot(
                1000L, 0.0f, 0.0f, 0.0f, 0f, 0f, 0f, 0f, 0f, 0
        ));
        // Teleport 50 meters away (> 10m threshold)
        buffer.pushSnapshot(new InterpolationSnapshot(
                1050L, 50.0f, 0.0f, 0.0f, 0f, 0f, 0f, 180f, 0f, 0
        ));

        InterpolatedEntityState state = buffer.sample(1125L); // midpoint 1025
        assertEquals(50.0f, state.x(), 0.001f, "Teleport must snap directly to destination");
        assertEquals(180.0f, state.yaw(), 0.001f);
    }

    @Test
    @DisplayName("Extrapolates along velocity when network packets are delayed, decaying gracefully")
    void testExtrapolationOnPacketDelay() {
        EntityInterpolationBuffer buffer = new EntityInterpolationBuffer();

        buffer.pushSnapshot(new InterpolationSnapshot(
                1000L, 0.0f, 0.0f, 0.0f, 10.0f, 0.0f, 0.0f, 90.0f, 0.0f, 1
        ));
        buffer.pushSnapshot(new InterpolationSnapshot(
                1050L, 10.0f, 0.0f, 0.0f, 10.0f, 0.0f, 0.0f, 90.0f, 0.0f, 1
        ));

        // Target time is 1100 (50ms ahead of newest snapshot 1050)
        InterpolatedEntityState state = buffer.sample(1200L); // 1200 - 100 = 1100

        assertTrue(state.extrapolating());
        assertTrue(state.x() > 10.0f, "Should extrapolate forward along positive X velocity");
    }

    @Test
    @DisplayName("Extrapolation integrates decayed velocity monotonically without reversing backward")
    void testMonotonicExtrapolation() {
        EntityInterpolationBuffer buffer = new EntityInterpolationBuffer();
        buffer.pushSnapshot(new InterpolationSnapshot(1000L, 0.0f, 0.0f, 0.0f, 10.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1));
        buffer.pushSnapshot(new InterpolationSnapshot(1050L, 0.5f, 0.0f, 0.0f, 10.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1));

        float prevX = 0.5f;
        for (long dt = 25L; dt <= 300L; dt += 25L) {
            InterpolatedEntityState s = buffer.sample(1050L + 100L + dt);
            assertTrue(s.extrapolating());
            assertTrue(s.x() >= prevX, "Extrapolated x reversed backward at dt=" + dt + ": " + s.x() + " < " + prevX);
            prevX = s.x();
        }
        // At full MAX_EXTRAPOLATION_MS (250ms): 0.5 + 10 * 0.25 * 0.5 = 1.75
        assertEquals(1.75f, buffer.sample(1050L + 100L + 250L).x(), 0.001f);
        assertEquals(0.0f, buffer.sample(1050L + 100L + 250L).vx(), 0.001f);
    }

    @Test
    @DisplayName("Pitch interpolates linearly and clamps to [-90, 90] without 360-degree wrapping")
    void testPitchInterpolationAndClamping() {
        EntityInterpolationBuffer buffer = new EntityInterpolationBuffer();
        buffer.pushSnapshot(new InterpolationSnapshot(1000L, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -20.0f, 0));
        buffer.pushSnapshot(new InterpolationSnapshot(1050L, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -10.0f, 0));

        InterpolatedEntityState mid = buffer.sample(1125L);
        assertEquals(-15.0f, mid.pitch(), 0.001f);

        EntityInterpolationBuffer lowClamped = new EntityInterpolationBuffer();
        lowClamped.pushSnapshot(new InterpolationSnapshot(1000L, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -120.0f, 0));
        lowClamped.pushSnapshot(new InterpolationSnapshot(1050L, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -100.0f, 0));
        assertEquals(-90.0f, lowClamped.sample(1125L).pitch(), 0.001f);

        EntityInterpolationBuffer highClamped = new EntityInterpolationBuffer();
        highClamped.pushSnapshot(new InterpolationSnapshot(1000L, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 100.0f, 0));
        highClamped.pushSnapshot(new InterpolationSnapshot(1050L, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 120.0f, 0));
        assertEquals(90.0f, highClamped.sample(1125L).pitch(), 0.001f);
    }
}
