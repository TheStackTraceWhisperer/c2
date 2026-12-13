package com.example.client.desktop.scene;

/**
 * First-person camera controller positioning the eye at head attach height (~1.6m above feet),
 * clamping look pitch, fading {@code localPlayerAlpha} smoothly at 0.0625/tick, and preparing
 * a smooth spring-arm exit back to third-person.
 */
public final class FirstPersonCameraController {

    public static final float EYE_HEIGHT_ABOVE_FEET = 1.6f;
    public static final float MIN_PITCH = -80.0f;
    public static final float MAX_PITCH = 80.0f;
    public static final float ALPHA_FADE_PER_TICK = 0.0625f;

    /**
     * Computed first-person eye and look-at target coordinates.
     */
    public record Output(
            float eyeX,
            float eyeY,
            float eyeZ,
            float lookX,
            float lookY,
            float lookZ,
            float clampedPitch
    ) {
    }

    /**
     * Clamps pitch within the first-person look envelope {@code [-80, +80]} degrees.
     */
    public static float clampPitch(float pitchDeg) {
        return Math.max(MIN_PITCH, Math.min(MAX_PITCH, pitchDeg));
    }

    /**
     * Steps {@code localPlayerAlpha} smoothly down toward {@code 0.0} in first-person or back up
     * toward {@code 1.0} in third-person/lock-on at {@value #ALPHA_FADE_PER_TICK} per 60Hz tick.
     */
    public float stepAlphaFade(CameraRigState state, boolean firstPerson, float dt) {
        float ticks = Math.max(0.0f, dt) * 60.0f;
        float delta = (firstPerson ? -ALPHA_FADE_PER_TICK : ALPHA_FADE_PER_TICK) * ticks;
        float next = Math.max(0.0f, Math.min(1.0f, state.getLocalPlayerAlpha() + delta));
        state.setLocalPlayerAlpha(next);
        return next;
    }

    /**
     * Computes head-height eye and forward look target in FFXI coordinates (-Y = Up).
     */
    public Output computeView(
            CameraRigState state,
            float playerX,
            float playerY,
            float playerZ,
            float yawDeg,
            float pitchDeg
    ) {
        float clampedPitch = clampPitch(pitchDeg);
        float eyeY = playerY - EYE_HEIGHT_ABOVE_FEET;

        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(clampedPitch);
        double cosPitch = Math.cos(pitchRad);

        float lookDirX = (float) (cosPitch * Math.sin(yawRad));
        float lookDirY = (float) Math.sin(pitchRad);
        float lookDirZ = (float) (cosPitch * Math.cos(yawRad));

        state.setFocusX(playerX);
        state.setFocusY(eyeY);
        state.setFocusZ(playerZ);
        state.setFocusInitialized(true);

        return new Output(
                playerX,
                eyeY,
                playerZ,
                playerX + lookDirX,
                eyeY + lookDirY,
                playerZ + lookDirZ,
                clampedPitch
        );
    }

    /**
     * Transitions smoothly from first-person back to third-person (or previous non-1P mode),
     * starting the boom near the head so {@link CameraSpringArm} eases the camera back out.
     */
    public CameraMode exitToThirdPerson(CameraRigState state) {
        CameraMode targetMode = state.getModeBeforeFirstPerson();
        if (targetMode == null || targetMode == CameraMode.FIRST_PERSON) {
            targetMode = CameraMode.THIRD_PERSON;
        }
        state.setUnlockHoldTicks(CameraRigState.FIRST_PERSON_UNLOCK_TICKS);
        state.setActualDistance(Math.min(state.getDesiredDistance(), SceneCamera.MIN_COLLISION_DISTANCE));
        return targetMode;
    }
}
