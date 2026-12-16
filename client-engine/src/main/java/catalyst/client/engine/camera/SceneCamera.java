package catalyst.client.engine.camera;

import catalyst.client.engine.input.GamepadSnapshot;
import catalyst.sim.ZoneCollisionSystem;
import jakarta.inject.Singleton;
import lombok.Getter;
import lombok.Setter;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Unified Scene SceneCamera abstraction supporting retail third-person gameplay, first-person,
 * lock-on framing, directed in-game cutscenes, and free development inspection.
 * Uses the unified client-side right-handed coordinate convention:
 * -Y = Up, North = +Z, East = +X, yaw = 0 deg faces North (+Z), 90 deg faces East (+X).
 */
@Getter
@Singleton
public class SceneCamera {

    public static final float DEFAULT_FOV = 50.0f; // Authentic FFXI 50-degree vertical FOV
    public static final float DEFAULT_YAW = 0.0f;  // 0 deg = North (+Z)
    public static final float DEFAULT_PITCH = 25.0f; // 25 deg elevation
    public static final float DEFAULT_DISTANCE = 8.0f;
    public static final float MIN_DISTANCE = 1.0f;
    public static final float MAX_DISTANCE = 100.0f;
    public static final float MIN_PITCH = -85.0f;
    public static final float MAX_PITCH = 85.0f;

    public static final float KEYBOARD_TURN_SPEED = SceneCameraInputHelper.KEYBOARD_TURN_SPEED;
    public static final float KEYBOARD_PITCH_SPEED = SceneCameraInputHelper.KEYBOARD_PITCH_SPEED;
    public static final float GAMEPAD_TURN_SPEED = 150.0f;  // degrees / sec
    public static final float GAMEPAD_PITCH_SPEED = 100.0f; // degrees / sec
    public static final float ZOOM_SPEED = SceneCameraInputHelper.ZOOM_SPEED;
    public static final float GAMEPAD_ZOOM_SPEED = ZOOM_SPEED;
    public static final float MOUSE_SENSITIVITY = SceneCameraInputHelper.MOUSE_SENSITIVITY;
    public static final float MIN_COLLISION_DISTANCE = 0.75f;
    public static final float CAMERA_COLLISION_MARGIN = 0.25f;
    private static final float TARGET_OFFSET_Y = 1.0f;

    private final CameraRigState rigState = new CameraRigState();
    private final CameraSpringArm springArm = new CameraSpringArm();
    private final FirstPersonCameraController firstPersonController = new FirstPersonCameraController();
    private final LockOnCameraController lockOnController = new LockOnCameraController();
    private final SceneCameraInputHelper inputHelper = new SceneCameraInputHelper();
    private final CameraInputDelta inputDelta = new CameraInputDelta();

    private CameraMode mode = CameraMode.THIRD_PERSON;
    @Setter private float fov = DEFAULT_FOV;
    @Setter private float nearPlane = 0.1f;
    @Setter private float farPlane = 100000.0f;

    // Polar orbit coordinates (Third Person)
    private float targetX = 0.0f;
    private float targetY = 0.0f;
    private float targetZ = 0.0f;

    private float yaw = DEFAULT_YAW;
    private float pitch = DEFAULT_PITCH;
    private float distance = DEFAULT_DISTANCE;
    @Setter private boolean cameraCollisionEnabled = true;

    // Derived spatial vectors & look target
    private float lookX = 0.0f;
    private float lookY = -TARGET_OFFSET_Y;
    private float lookZ = 0.0f;
    private float eyeX;
    private float eyeY;
    private float eyeZ;
    private float forwardX;
    private float forwardZ;
    private float rightX;
    private float rightZ;

    public SceneCamera() {
        updateVectors();
    }

    public void setMode(CameraMode nextMode) {
        if (nextMode == null || nextMode == this.mode) {
            return;
        }
        if (this.mode == CameraMode.FIRST_PERSON) {
            firstPersonController.exitToThirdPerson(rigState);
        } else if (nextMode == CameraMode.FIRST_PERSON) {
            rigState.setModeBeforeFirstPerson(this.mode);
            this.pitch = FirstPersonCameraController.clampPitch(this.pitch);
        }
        this.mode = nextMode;
        updateVectors();
    }

    public void toggleFirstPerson() {
        if (this.mode == CameraMode.FIRST_PERSON) {
            this.mode = firstPersonController.exitToThirdPerson(rigState);
        } else {
            rigState.setModeBeforeFirstPerson(this.mode);
            this.mode = CameraMode.FIRST_PERSON;
            this.pitch = FirstPersonCameraController.clampPitch(this.pitch);
        }
        updateVectors();
    }

    public boolean isFirstPerson() {
        return this.mode == CameraMode.FIRST_PERSON;
    }

    public void setLockTarget(float x, float y, float z, boolean active) {
        rigState.setLockTarget(x, y, z, active);
        if (active && this.mode == CameraMode.THIRD_PERSON) {
            this.mode = CameraMode.LOCK_ON;
        } else if (!active && this.mode == CameraMode.LOCK_ON) {
            this.mode = CameraMode.THIRD_PERSON;
            rigState.setUnlockHoldTicks(CameraRigState.FIRST_PERSON_UNLOCK_TICKS);
        }
    }

    public boolean isLockedOn() {
        return this.mode == CameraMode.LOCK_ON && rigState.isLockTargetActive();
    }

    public float getLocalPlayerAlpha() {
        return rigState.getLocalPlayerAlpha();
    }

    public void notifyManualCameraInput() {
        rigState.notifyManualInput(targetX, targetZ);
    }

    public void setAutoChaseEnabled(boolean enabled) {
        rigState.setAutoChaseEnabled(enabled);
    }

    public boolean isAutoChaseEnabled() {
        return rigState.isAutoChaseEnabled();
    }

    public void setTarget(float x, float y, float z) {
        this.targetX = x;
        this.targetY = y;
        this.targetZ = z;
        rigState.snapFocus(x, y - TARGET_OFFSET_Y, z);
        updateVectors();
    }

    public void setYaw(float yaw) {
        float norm = yaw % 360.0f;
        this.yaw = norm < 0.0f ? norm + 360.0f : norm;
        updateVectors();
    }

    public void setPitch(float pitch) {
        float minP = (mode == CameraMode.FIRST_PERSON) ? FirstPersonCameraController.MIN_PITCH : MIN_PITCH;
        float maxP = (mode == CameraMode.FIRST_PERSON) ? FirstPersonCameraController.MAX_PITCH : MAX_PITCH;
        this.pitch = Math.max(minP, Math.min(maxP, pitch));
        updateVectors();
    }

    public void setDistance(float distance) {
        float clamped = Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, distance));
        this.distance = clamped;
        rigState.setDesiredDistance(clamped);
        rigState.setActualDistance(clamped);
        updateVectors();
    }

    public void rotate(float deltaYaw, float deltaPitch) {
        if (deltaYaw != 0.0f || deltaPitch != 0.0f) {
            notifyManualCameraInput();
        }
        setYaw(this.yaw + deltaYaw);
        setPitch(this.pitch + deltaPitch);
    }

    public void zoom(float deltaDistance) {
        setDistance(this.distance + deltaDistance);
    }

    public void reset() {
        this.yaw = DEFAULT_YAW;
        this.pitch = DEFAULT_PITCH;
        this.distance = DEFAULT_DISTANCE;
        this.fov = DEFAULT_FOV;
        rigState.reset(DEFAULT_DISTANCE);
        updateVectors();
    }

    public void update(long windowHandle, float dt) {
        inputHelper.poll(inputDelta, windowHandle, dt);
        if (inputDelta.zoomDelta != 0.0f) {
            zoom(inputDelta.zoomDelta);
        }
        if (inputDelta.deltaYaw != 0.0f || inputDelta.deltaPitch != 0.0f) {
            rotate(inputDelta.deltaYaw, inputDelta.deltaPitch);
        }
        if (inputDelta.resetRequested) {
            reset();
        }
    }

    /**
     * Applies analog right-stick orbit, D-pad zoom, and R3 camera reset from a normalized
     * {@link GamepadSnapshot}.
     */
    public void applyGamepadInput(GamepadSnapshot snapshot, float dt) {
        if (snapshot == null || !snapshot.connected()) {
            return;
        }
        if (snapshot.cameraResetJustPressed()) {
            reset();
            return;
        }
        if (dt <= 0.0f) {
            return;
        }

        float dYaw = snapshot.lookX() * GAMEPAD_TURN_SPEED * dt;
        float dPitch = snapshot.lookY() * GAMEPAD_PITCH_SPEED * dt;
        if (dYaw != 0.0f || dPitch != 0.0f) {
            rotate(dYaw, dPitch);
        }

        if (snapshot.zoomIn() && !snapshot.zoomOut()) {
            zoom(-GAMEPAD_ZOOM_SPEED * dt);
        } else if (snapshot.zoomOut() && !snapshot.zoomIn()) {
            zoom(GAMEPAD_ZOOM_SPEED * dt);
        }
    }

    /**
     * Advances the active camera rig mode (third-person spring arm, first-person head view,
     * or lock-on framing) and resolves zone occlusion.
     */
    public void updateRig(
            float playerX,
            float playerY,
            float playerZ,
            float playerFacingYaw,
            float dt,
            ZoneCollisionSystem collisionSystem
    ) {
        this.targetX = playerX;
        this.targetY = playerY;
        this.targetZ = playerZ;
        firstPersonController.stepAlphaFade(rigState, mode == CameraMode.FIRST_PERSON, dt);

        if (mode == CameraMode.FIRST_PERSON) {
            var out = firstPersonController.computeView(rigState, playerX, playerY, playerZ, yaw, pitch);
            this.pitch = out.clampedPitch();
            this.eyeX = out.eyeX();
            this.eyeY = out.eyeY();
            this.eyeZ = out.eyeZ();
            this.lookX = out.lookX();
            this.lookY = out.lookY();
            this.lookZ = out.lookZ();
            updateHorizontalBasis();
            return;
        }

        if (mode == CameraMode.LOCK_ON && rigState.isLockTargetActive()) {
            var out = lockOnController.step(
                    rigState, playerX, playerY, playerZ,
                    eyeX, eyeY, eyeZ, fov, dt, cameraCollisionEnabled, collisionSystem
            );
            this.lookX = out.lookX();
            this.lookY = out.lookY();
            this.lookZ = out.lookZ();
            this.eyeX = out.eyeX();
            this.eyeY = out.eyeY();
            this.eyeZ = out.eyeZ();
            this.yaw = out.yawDeg();
            this.pitch = Math.max(MIN_PITCH, Math.min(MAX_PITCH, out.pitchDeg()));
            updateHorizontalBasis();
            return;
        }

        var out = springArm.step(
                rigState, playerX, playerY, playerZ, playerFacingYaw,
                yaw, pitch, distance, dt, cameraCollisionEnabled, collisionSystem
        );
        this.yaw = out.yaw();
        this.lookX = out.focusX();
        this.lookY = out.focusY();
        this.lookZ = out.focusZ();
        this.eyeX = out.eyeX();
        this.eyeY = out.eyeY();
        this.eyeZ = out.eyeZ();
        updateHorizontalBasis();
    }

    /**
     * Pulls the camera eye inward along its orbit ray when zone geometry lies between the target focus
     * and the desired orbit eye, and prevents the camera eye from dropping below the local floor surface.
     */
    public void applyCollisionClamp(ZoneCollisionSystem collisionSystem) {
        if (collisionSystem == null || !cameraCollisionEnabled || mode == CameraMode.FIRST_PERSON) {
            return;
        }
        updateVectors();
        Vector3f clamped = springArm.resolveOcclusion(
                rigState, collisionSystem,
                lookX, lookY, lookZ,
                eyeX, eyeY, eyeZ,
                CAMERA_COLLISION_MARGIN
        );
        this.eyeX = clamped.x;
        this.eyeY = clamped.y;
        this.eyeZ = clamped.z;
    }

    public Matrix4f getProjectionMatrix(float aspect) {
        return new Matrix4f().perspective((float) Math.toRadians(fov), aspect, nearPlane, farPlane);
    }

    public Matrix4f getViewMatrix() {
        return new Matrix4f().lookAt(
                new Vector3f(eyeX, eyeY, eyeZ),
                new Vector3f(lookX, lookY, lookZ),
                new Vector3f(0f, -1f, 0f)
        );
    }

    private void updateVectors() {
        updateHorizontalBasis();
        if (mode == CameraMode.FIRST_PERSON) {
            var out = firstPersonController.computeView(rigState, targetX, targetY, targetZ, yaw, pitch);
            this.eyeX = out.eyeX();
            this.eyeY = out.eyeY();
            this.eyeZ = out.eyeZ();
            this.lookX = out.lookX();
            this.lookY = out.lookY();
            this.lookZ = out.lookZ();
            return;
        }
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double cosPitch = Math.cos(pitchRad);

        float focusY = targetY - TARGET_OFFSET_Y;
        this.lookX = targetX;
        this.lookY = focusY;
        this.lookZ = targetZ;
        this.eyeX = (float) (targetX - distance * cosPitch * Math.sin(yawRad));
        this.eyeY = (float) (focusY - distance * Math.sin(pitchRad));
        this.eyeZ = (float) (targetZ - distance * cosPitch * Math.cos(yawRad));
    }

    private void updateHorizontalBasis() {
        double yawRad = Math.toRadians(yaw);
        double sinYaw = Math.sin(yawRad);
        double cosYaw = Math.cos(yawRad);
        this.forwardX = (float) sinYaw;
        this.forwardZ = (float) cosYaw;
        this.rightX = (float) cosYaw;
        this.rightZ = (float) -sinYaw;
    }
}
