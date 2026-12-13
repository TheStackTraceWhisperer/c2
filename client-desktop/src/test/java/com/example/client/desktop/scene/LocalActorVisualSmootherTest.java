package com.example.client.desktop.scene;

import com.example.asset.geometry.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalActorVisualSmootherTest {

    @Test
    void tracksSimulatedPositionDirectlyWhileEasingYawAndSnappingOnLargeTeleport() {
        LocalActorVisualSmoother smoother = new LocalActorVisualSmoother();
        smoother.update(0.016f, 0.0f, 0.0f, 0.0f, 0.0f, Vector3f.UP, true);
        assertTrue(smoother.isInitialized());

        // Position tracks simulated coordinates directly (0 lag); yaw eases at 1 - 0.875 = 0.125 per 60Hz tick
        smoother.update(1.0f / 60.0f, 2.0f, 0.0f, 0.0f, 90.0f, Vector3f.UP, true);
        assertEquals(2.0f, smoother.getDrawX(), 1e-4f);
        assertEquals(0.0f, smoother.getDrawY(), 1e-4f);
        assertEquals(0.0f, smoother.getDrawZ(), 1e-4f);
        assertEquals(11.25f, smoother.getDrawYaw(), 0.5f);

        // Teleport > 10m snaps both position and yaw immediately
        smoother.update(1.0f / 60.0f, 25.0f, 0.0f, 0.0f, 180.0f, Vector3f.UP, true);
        assertEquals(25.0f, smoother.getDrawX(), 1e-4f);
        assertEquals(180.0f, smoother.getDrawYaw(), 1e-4f);
    }

    @Test
    void stopsHardInPlaceWithoutForwardSlide() {
        LocalActorVisualSmoother smoother = new LocalActorVisualSmoother();
        smoother.snap(0.0f, 0.0f, 0.0f, 0.0f);

        for (int i = 1; i <= 10; i++) {
            smoother.update(1.0f / 60.0f, 0.1f * i, 0.0f, 0.05f * i, 45.0f, Vector3f.UP, true);
        }
        assertEquals(1.0f, smoother.getDrawX(), 1e-4f);
        assertEquals(0.5f, smoother.getDrawZ(), 1e-4f);

        // Stick released: simulated position stays fixed and visual position must stop immediately
        smoother.update(1.0f / 60.0f, 1.0f, 0.0f, 0.5f, 45.0f, Vector3f.UP, true);
        assertEquals(1.0f, smoother.getDrawX(), 1e-6f);
        assertEquals(0.5f, smoother.getDrawZ(), 1e-6f);

        smoother.update(1.0f / 60.0f, 1.0f, 0.0f, 0.5f, 45.0f, Vector3f.UP, true);
        assertEquals(1.0f, smoother.getDrawX(), 1e-6f);
        assertEquals(0.5f, smoother.getDrawZ(), 1e-6f);
    }

    @Test
    void groundNormalTiltsUpTo30DegreesWhenGroundedAndZeroesWhenAirborne() {
        LocalActorVisualSmoother smoother = new LocalActorVisualSmoother();
        smoother.snap(0.0f, 0.0f, 0.0f, 0.0f);

        // Steep forward slope normal (45 deg), clamped to 30 deg
        Vector3f slopeNormal = new Vector3f(0.0f, -0.7071f, 0.7071f);
        for (int i = 0; i < 60; i++) {
            smoother.update(1.0f / 60.0f, 0.0f, 0.0f, 0.0f, 0.0f, slopeNormal, true);
        }
        assertEquals(30.0f, smoother.getTiltPitch(), 0.5f);

        // Airborne returns tilt back towards 0
        for (int i = 0; i < 60; i++) {
            smoother.update(1.0f / 60.0f, 0.0f, 0.0f, 0.0f, 0.0f, slopeNormal, false);
        }
        assertEquals(0.0f, smoother.getTiltPitch(), 0.5f);
    }
}
