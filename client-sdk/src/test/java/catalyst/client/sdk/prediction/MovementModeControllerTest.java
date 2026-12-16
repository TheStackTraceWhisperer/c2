package catalyst.client.sdk.prediction;

import catalyst.sim.movement.StrafeDirection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MovementModeControllerTest {

    @Test
    void walkToggleAndAnalogSpeedTiers() {
        MovementModeController controller = new MovementModeController();
        assertFalse(controller.isWalkMode());

        // Analog stick <= 0.9f -> 1/3 speed; > 0.9f -> 1.0 speed
        assertEquals(MovementModeController.WALK_SPEED_SCALE,
                controller.resolveSpeedScale(0.85f, StrafeDirection.NONE, false), 1e-5f);
        assertEquals(1.0f,
                controller.resolveSpeedScale(0.95f, StrafeDirection.NONE, false), 1e-5f);

        // Edge-triggered walk toggle caps full stick at 1/3 speed
        controller.pollToggles(true, false);
        assertTrue(controller.isWalkMode());
        controller.pollToggles(true, false);
        assertTrue(controller.isWalkMode());
        assertEquals(MovementModeController.WALK_SPEED_SCALE,
                controller.resolveSpeedScale(1.0f, StrafeDirection.NONE, false), 1e-5f);

        // Release and re-press toggles back to run
        controller.pollToggles(false, false);
        controller.pollToggles(true, false);
        assertFalse(controller.isWalkMode());
    }

    @Test
    void autorunSteerableAndCancelledByOpposingOrZoneTransition() {
        MovementModeController controller = new MovementModeController();
        controller.pollToggles(false, true);
        assertTrue(controller.isAutorun());

        var move = controller.resolveMove(0.0f, 0.0f, false, false, false, 0, 0, 0, 0, 90.0f, 0.0f, 0.016f);
        assertTrue(move.moving());
        assertEquals(1.0f, move.speedScale(), 1e-5f);
        assertEquals(90.0f, move.targetYaw(), 1e-3f);

        // Opposing backward input cancels autorun
        controller.resolveMove(-0.5f, 0.0f, false, false, false, 0, 0, 0, 0, 90.0f, 90.0f, 0.016f);
        assertFalse(controller.isAutorun());

        // Zone transition cancels autorun
        controller.setAutorun(true);
        controller.resetForZoneTransition();
        assertFalse(controller.isAutorun());
    }

    @Test
    void strafeLockDiagonalHysteresisAndReducedBackpedalStrafeSpeeds() {
        MovementModeController controller = new MovementModeController();

        assertEquals(StrafeDirection.FORWARD, controller.classifyStrafeDirection(0.8f, 0.5f, true));
        // Within 0.025f hysteresis: stays FORWARD even though |strafe| slightly exceeds |forward|
        assertEquals(StrafeDirection.FORWARD, controller.classifyStrafeDirection(0.7f, 0.715f, true));
        // Exceeding hysteresis switches to RIGHT
        assertEquals(StrafeDirection.RIGHT, controller.classifyStrafeDirection(0.7f, 0.75f, true));

        assertEquals(MovementModeController.BACKPEDAL_SPEED_SCALE,
                controller.resolveSpeedScale(1.0f, StrafeDirection.BACK, true), 1e-5f);
        assertEquals(MovementModeController.STRAFE_SPEED_SCALE,
                controller.resolveSpeedScale(1.0f, StrafeDirection.LEFT, true), 1e-5f);
    }

    @Test
    void firstPersonTankAndLockOnCircleStrafe() {
        MovementModeController controller = new MovementModeController();

        // 1P tank: strafe turns yaw, forward moves along turned yaw
        var tank = controller.tankMove(1.0f, 1.0f, 0.0f, 0.5f);
        assertEquals(60.0f, tank.targetYaw(), 1e-3f);
        assertTrue(tank.moving());
        assertEquals(StrafeDirection.FORWARD, tank.strafeDirection());

        // Lock-on circle strafe: player at (0, 0), target at (10, 0) -> faces East (90 deg)
        var lock = controller.circleStrafeAroundTarget(0.0f, 1.0f, 0.0f, 0.0f, 10.0f, 0.0f);
        assertEquals(90.0f, lock.targetYaw(), 1e-3f);
        assertEquals(StrafeDirection.RIGHT, lock.strafeDirection());
        assertTrue(lock.dirZ() < -0.9f);
    }
}
