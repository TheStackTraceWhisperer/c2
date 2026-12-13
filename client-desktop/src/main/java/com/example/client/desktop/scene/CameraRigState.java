package com.example.client.desktop.scene;

import lombok.Getter;
import lombok.Setter;

/**
 * Mutable rig state for {@link SceneCamera}, holding damped focus coordinates, spring-arm
 * distances, chase-cam idle/travel accumulators, uphill height memory, lock-on target state,
 * and first-person local player alpha fade.
 */
@Getter
@Setter
public final class CameraRigState {

    public static final int DEFAULT_CHASE_HOLD_TICKS = 4;
    public static final int DEFAULT_MANUAL_HOLD_TICKS = 10;
    public static final float FIRST_PERSON_UNLOCK_TICKS = 8.0f;

    private boolean focusInitialized;
    private float focusX;
    private float focusY = -1.0f;
    private float focusZ;

    private float desiredDistance = SceneCamera.DEFAULT_DISTANCE;
    private float actualDistance = SceneCamera.DEFAULT_DISTANCE;

    private boolean autoChaseEnabled;
    private int chaseHoldTicks;
    private boolean chaseOriginInitialized;
    private float chaseOriginX;
    private float chaseOriginZ;
    private float chaseTravelAccum;

    private int manualHoldTicks;
    private float unlockHoldTicks;
    private float lastDy = Float.NaN;

    private float lockTargetX;
    private float lockTargetY;
    private float lockTargetZ;
    private boolean lockTargetActive;

    private float localPlayerAlpha = 1.0f;
    private CameraMode modeBeforeFirstPerson = CameraMode.THIRD_PERSON;

    /**
     * Snap-initializes the damped focus point and clears uphill height memory.
     */
    public void snapFocus(float x, float y, float z) {
        this.focusX = x;
        this.focusY = y;
        this.focusZ = z;
        this.focusInitialized = true;
        this.lastDy = Float.NaN;
    }

    /**
     * Marks manual camera input so auto-chase waits for the idle delay and player travel threshold.
     */
    public void notifyManualInput(float playerX, float playerZ) {
        this.manualHoldTicks = DEFAULT_MANUAL_HOLD_TICKS;
        this.chaseHoldTicks = DEFAULT_CHASE_HOLD_TICKS;
        this.chaseOriginX = playerX;
        this.chaseOriginZ = playerZ;
        this.chaseOriginInitialized = true;
        this.chaseTravelAccum = 0.0f;
    }

    /**
     * Updates cumulative player XZ travel since the last manual camera input.
     */
    public float updateChaseTravel(float playerX, float playerZ) {
        if (!chaseOriginInitialized) {
            chaseOriginX = playerX;
            chaseOriginZ = playerZ;
            chaseOriginInitialized = true;
            chaseTravelAccum = 0.0f;
            return 0.0f;
        }
        float dx = playerX - chaseOriginX;
        float dz = playerZ - chaseOriginZ;
        float dist = (float) Math.hypot(dx, dz);
        chaseTravelAccum = Math.max(chaseTravelAccum, dist);
        return chaseTravelAccum;
    }

    /**
     * Sets or clears the lock-on target coordinates.
     */
    public void setLockTarget(float x, float y, float z, boolean active) {
        this.lockTargetX = x;
        this.lockTargetY = y;
        this.lockTargetZ = z;
        this.lockTargetActive = active;
    }

    /**
     * Resets transient rig state back to defaults.
     */
    public void reset(float distance) {
        this.desiredDistance = distance;
        this.actualDistance = distance;
        this.manualHoldTicks = 0;
        this.unlockHoldTicks = 0.0f;
        this.chaseHoldTicks = 0;
        this.chaseOriginInitialized = false;
        this.chaseTravelAccum = 0.0f;
        this.lastDy = Float.NaN;
    }
}
