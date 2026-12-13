package com.example.client.desktop.input;

import com.example.asset.collision.VerticalBodyState;
import com.example.client.desktop.camera.Camera;
import com.example.client.desktop.state.MovementInput;
import com.example.common.protocol.MovementFlags;
import com.ffxi.viewer.StrafeDirection;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import io.micronaut.context.annotation.Prototype;
import lombok.Getter;
import org.lwjgl.glfw.GLFW;

@Prototype
public class MovementInputHandler {

    public static final float MOVE_SPEED = 6.0f;
    public static final long PACKET_DISPATCH_INTERVAL_MS = 50L;
    public static final float GRAVITY = 29.4f;
    public static final float TERMINAL_VELOCITY = 30.0f;
    public static final float JUMP_IMPULSE = -9.5f;
    public static final float ERROR_DECAY_RATE = 15.0f;
    public static final float HARD_SNAP_DISTANCE = 10.0f;
    public static final float DRIFT_TOLERANCE = 0.15f;
    public static final float MAX_STEP_DT = 0.1f;
    public static final float REPLAY_SKIP_DISTANCE = 2.0f;

    public record MovementResult(
            float x, float y, float z,
            float simX, float simY, float simZ,
            float vx, float vy, float vz,
            float yaw, float pitch,
            int moveFlags,
            boolean isMoving,
            boolean shouldSendPacket,
            StrafeDirection strafeDirection,
            boolean jumpTriggered
    ) {
        public MovementResult(
                float x, float y, float z,
                float simX, float simY, float simZ,
                float vx, float vy, float vz,
                float yaw, float pitch,
                int moveFlags,
                boolean isMoving,
                boolean shouldSendPacket
        ) {
            this(x, y, z, simX, simY, simZ, vx, vy, vz, yaw, pitch,
                    moveFlags, isMoving, shouldSendPacket, StrafeDirection.NONE, false);
        }
    }

    private final MovementPhysicsStepper stepper = new MovementPhysicsStepper();
    @Getter private final MovementModeController modeController = new MovementModeController();
    @Getter private final ClientPredictionBuffer predictionBuffer = new ClientPredictionBuffer();

    @Getter private float simYaw = 0.0f;
    @Getter private float simPitch = 0.0f;
    private float errorOffsetX = 0.0f;
    private float errorOffsetY = 0.0f;
    private float errorOffsetZ = 0.0f;

    @Getter private boolean initialized = false;
    @Getter private long lastPacketTimeMs = -1000L;
    @Getter private boolean wasMoving = false;
    @Getter private long clientTickCounter = 0L;

    public float getSimX() { return stepper.getSimX(); }
    public float getSimY() { return stepper.getSimY(); }
    public float getSimZ() { return stepper.getSimZ(); }
    public float getSimVy() { return stepper.getSimVy(); }
    public boolean isGrounded() { return stepper.isGrounded(); }
    public VerticalBodyState getBodyState() { return stepper.getBodyState(); }
    public boolean isWading() { return stepper.isWading(); }

    public void setPosition(float x, float y, float z) {
        stepper.resetAt(x, y, z);
        this.errorOffsetX = 0.0f;
        this.errorOffsetY = 0.0f;
        this.errorOffsetZ = 0.0f;
        this.initialized = true;
    }

    public void resetForZoneTransition(float x, float y, float z, float yaw, float pitch) {
        setPosition(x, y, z);
        this.simYaw = normalizeYaw(yaw);
        this.simPitch = pitch;
        this.wasMoving = false;
        this.lastPacketTimeMs = -1000L;
        this.modeController.resetForZoneTransition();
        this.predictionBuffer.clear();
    }

    public void reset() {
        setPosition(0.0f, 0.0f, 0.0f);
        this.simYaw = 0.0f;
        this.simPitch = 0.0f;
        this.initialized = false;
        this.wasMoving = false;
        this.clientTickCounter = 0L;
        this.lastPacketTimeMs = -1000L;
        this.stepper.clearCollision();
        this.modeController.resetForZoneTransition();
        this.predictionBuffer.clear();
    }

    public void reconcile(float serverX, float serverY, float serverZ, boolean serverReconciled) {
        reconcile(serverX, serverY, serverZ, serverReconciled, -1L, stepper.getLastCollisionSystem());
    }

    public void reconcile(
            float serverX, float serverY, float serverZ,
            boolean serverReconciled, long serverAckTick, ZoneCollisionSystem collisionSystem
    ) {
        if (!initialized) {
            setPosition(serverX, serverY, serverZ);
            return;
        }
        var outcome = MovementReconciler.resolve(
                serverX, serverY, serverZ, serverReconciled, serverAckTick,
                collisionSystem, stepper, predictionBuffer
        );
        switch (outcome.action()) {
            case NONE -> {
            }
            case SET_POSITION -> setPosition(outcome.targetX(), outcome.targetY(), outcome.targetZ());
            case APPLY_DELTA -> applyReconcileDelta(
                    outcome.targetX(), outcome.targetY(), outcome.targetZ(),
                    outcome.targetBody(), serverReconciled, outcome.replayed()
            );
        }
    }

    public MovementResult pollAndCompute(
            long windowHandle, Camera camera,
            float currentX, float currentY, float currentZ,
            float currentYaw, float currentPitch,
            float dt, long nowMs
    ) {
        return pollAndCompute(windowHandle, camera, currentX, currentY, currentZ, currentYaw, currentPitch, dt, nowMs, null);
    }

    public MovementResult pollAndCompute(
            long windowHandle, Camera camera,
            float currentX, float currentY, float currentZ,
            float currentYaw, float currentPitch,
            float dt, long nowMs, ZoneCollisionSystem collisionSystem
    ) {
        boolean forward = windowHandle != 0L && GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_W) == GLFW.GLFW_PRESS;
        boolean backward = windowHandle != 0L && GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_S) == GLFW.GLFW_PRESS;
        boolean moveLeft = windowHandle != 0L && GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_A) == GLFW.GLFW_PRESS;
        boolean moveRight = windowHandle != 0L && GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_D) == GLFW.GLFW_PRESS;
        boolean jumpPressed = windowHandle != 0L && GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS;
        boolean strafing = windowHandle != 0L
                && GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;

        syncInitialPose(currentX, currentY, currentZ, currentYaw, currentPitch);
        float inputForward = (forward ? 1.0f : 0.0f) - (backward ? 1.0f : 0.0f);
        float inputStrafe = (moveRight ? 1.0f : 0.0f) - (moveLeft ? 1.0f : 0.0f);
        float cameraYaw = (camera != null) ? camera.getYaw() : currentYaw;
        return compute(inputForward, inputStrafe, jumpPressed, strafing && camera != null, cameraYaw, dt, nowMs, collisionSystem);
    }

    public MovementResult compute(
            boolean forward, boolean backward, boolean moveLeft, boolean moveRight,
            boolean strafing, Camera camera,
            float currentX, float currentY, float currentZ,
            float currentYaw, float currentPitch,
            float dt, long nowMs, ZoneCollisionSystem collisionSystem
    ) {
        syncInitialPose(currentX, currentY, currentZ, currentYaw, currentPitch);
        float inputForward = (forward ? 1.0f : 0.0f) - (backward ? 1.0f : 0.0f);
        float inputStrafe = (moveRight ? 1.0f : 0.0f) - (moveLeft ? 1.0f : 0.0f);
        float cameraYaw = (camera != null) ? camera.getYaw() : currentYaw;
        return compute(inputForward, inputStrafe, false, strafing && camera != null, cameraYaw, dt, nowMs, collisionSystem);
    }

    public MovementResult compute(
            float forwardInput, float strafeInput, boolean jumpPressed,
            float cameraYaw, float dt, long nowMs, ZoneCollisionSystem collision
    ) {
        return compute(forwardInput, strafeInput, jumpPressed, false, cameraYaw, dt, nowMs, collision);
    }

    public MovementResult compute(
            float forwardInput, float strafeInput, boolean jumpPressed, boolean strafing,
            float cameraYaw, float dt, long nowMs, ZoneCollisionSystem collision
    ) {
        this.initialized = true;
        float safeFwd = Float.isFinite(forwardInput) ? forwardInput : 0.0f;
        float safeStrafe = Float.isFinite(strafeInput) ? strafeInput : 0.0f;
        float safeCamYaw = Float.isFinite(cameraYaw) ? cameraYaw : simYaw;
        float rawDt = (Float.isFinite(dt) && dt > 0.0f) ? dt : 0.0f;
        float safeDt = Math.min(rawDt, MAX_STEP_DT);
        float mag = (float) Math.hypot(safeFwd, safeStrafe);
        if (mag > 1.0f) {
            safeFwd /= mag;
            safeStrafe /= mag;
            mag = 1.0f;
        }
        double yawRad = Math.toRadians(safeCamYaw);
        float dirX = (float) (Math.sin(yawRad) * safeFwd + Math.cos(yawRad) * safeStrafe);
        float dirZ = (float) (Math.cos(yawRad) * safeFwd - Math.sin(yawRad) * safeStrafe);
        float dirLen = (float) Math.hypot(dirX, dirZ);
        float vx = 0.0f;
        float vz = 0.0f;
        boolean isMoving = dirLen > 1e-3f;
        boolean walking = modeController.isWalkMode() && isMoving;
        StrafeDirection strafeDir = StrafeDirection.NONE;
        if (isMoving) {
            float scale = walking ? Math.min(mag, MovementModeController.WALK_SPEED_SCALE) : Math.min(1.0f, mag);
            vx = (dirX / dirLen) * MOVE_SPEED * scale;
            vz = (dirZ / dirLen) * MOVE_SPEED * scale;
            simYaw = strafing ? normalizeYaw(safeCamYaw)
                    : normalizeYaw((float) Math.toDegrees(Math.atan2(dirX / dirLen, dirZ / dirLen)));
            strafeDir = modeController.classifyStrafeDirection(safeFwd, safeStrafe, strafing);
        } else if (strafing) {
            simYaw = normalizeYaw(safeCamYaw);
        }
        return stepAndBuildResult(vx, vz, jumpPressed, safeDt, rawDt, nowMs, collision,
                buildDirectionalFlags(safeFwd, safeStrafe, walking), isMoving, strafeDir);
    }

    public MovementResult compute(
            MovementInput input, boolean firstPerson, boolean lockedOn,
            float targetX, float targetZ, float cameraYaw,
            float dt, long nowMs, ZoneCollisionSystem collision
    ) {
        this.initialized = true;
        MovementInput safeInput = input != null ? input : MovementInput.ZERO;
        modeController.pollToggles(safeInput.walkToggle(), safeInput.autorunToggle());
        float rawDt = (Float.isFinite(dt) && dt > 0.0f) ? dt : 0.0f;
        float safeDt = Math.min(rawDt, MAX_STEP_DT);
        float safeCamYaw = Float.isFinite(cameraYaw) ? cameraYaw : simYaw;
        var resolved = modeController.resolveMove(
                safeInput.forward(), safeInput.strafe(), safeInput.strafing(),
                firstPerson, lockedOn, stepper.getSimX(), stepper.getSimZ(), targetX, targetZ, safeCamYaw, simYaw, safeDt
        );
        simYaw = resolved.targetYaw();
        float vx = resolved.moving() ? resolved.dirX() * MOVE_SPEED * resolved.speedScale() : 0.0f;
        float vz = resolved.moving() ? resolved.dirZ() * MOVE_SPEED * resolved.speedScale() : 0.0f;
        return stepAndBuildResult(vx, vz, safeInput.jump(), safeDt, rawDt, nowMs, collision,
                buildModeFlags(resolved), resolved.moving(), resolved.strafeDirection());
    }

    private MovementResult stepAndBuildResult(
            float vx, float vz, boolean jumpPressed, float dt, float decayDt, long nowMs,
            ZoneCollisionSystem collision, int baseFlags, boolean isMoving, StrafeDirection strafeDir
    ) {
        var step = stepper.step(vx, vz, jumpPressed, dt, collision, clientTickCounter + 1L, predictionBuffer);
        int moveFlags = baseFlags;
        if (collision != null && step.hasFloor() && !stepper.isGrounded()) {
            moveFlags |= (step.jumpTriggered() || stepper.getSimVy() < 0.0f) ? MovementFlags.JUMP : MovementFlags.FALLING;
        }
        if (stepper.isWading()) {
            moveFlags |= MovementFlags.WADING;
        }
        if (decayDt > 0.0f) {
            float decay = (float) Math.exp(-ERROR_DECAY_RATE * decayDt);
            errorOffsetX = Math.abs(errorOffsetX * decay) < 0.0005f ? 0.0f : errorOffsetX * decay;
            errorOffsetY = Math.abs(errorOffsetY * decay) < 0.0005f ? 0.0f : errorOffsetY * decay;
            errorOffsetZ = Math.abs(errorOffsetZ * decay) < 0.0005f ? 0.0f : errorOffsetZ * decay;
        }
        boolean shouldSend = evaluateDispatch(isMoving || step.verticalActive(), nowMs);
        float sx = stepper.getSimX();
        float sy = stepper.getSimY();
        float sz = stepper.getSimZ();
        return new MovementResult(
                sx - errorOffsetX, sy - errorOffsetY, sz - errorOffsetZ,
                sx, sy, sz, vx, step.resultVy(), vz, simYaw, simPitch,
                moveFlags, isMoving, shouldSend, strafeDir, step.jumpTriggered()
        );
    }

    private void applyReconcileDelta(
            float targetX, float targetY, float targetZ,
            VerticalBodyState targetBody, boolean serverReconciled, boolean replayed
    ) {
        float dx = targetX - stepper.getSimX();
        float dy = targetY - stepper.getSimY();
        float dz = targetZ - stepper.getSimZ();
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist > HARD_SNAP_DISTANCE) {
            setPosition(targetX, targetY, targetZ);
            stepper.applyReconciledState(targetX, targetY, targetZ, targetBody);
            return;
        }
        if (serverReconciled || dist > DRIFT_TOLERANCE) {
            errorOffsetX += dx;
            errorOffsetY += dy;
            errorOffsetZ += dz;
            if (replayed) {
                stepper.applyReconciledState(targetX, targetY, targetZ, targetBody);
            } else {
                stepper.applyReconciledState(targetX, targetY, targetZ, stepper.getBodyState());
                if (serverReconciled && Math.abs(dy) > DRIFT_TOLERANCE) {
                    stepper.adjustVerticalOnReconcile(dy);
                }
            }
        }
    }

    private boolean evaluateDispatch(boolean activeMotion, long nowMs) {
        boolean shouldSend = (wasMoving && !activeMotion)
                || (activeMotion && (nowMs - lastPacketTimeMs >= PACKET_DISPATCH_INTERVAL_MS));
        if (shouldSend) {
            lastPacketTimeMs = nowMs;
            clientTickCounter++;
        }
        wasMoving = activeMotion;
        return shouldSend;
    }

    private void syncInitialPose(float x, float y, float z, float yaw, float pitch) {
        if (!initialized || Math.hypot(x - stepper.getSimX(), z - stepper.getSimZ()) > HARD_SNAP_DISTANCE) {
            setPosition(x, y, z);
        }
        this.simYaw = yaw;
        this.simPitch = pitch;
    }

    private static int buildDirectionalFlags(float fwd, float strafe, boolean walking) {
        int flags = MovementFlags.IDLE;
        if (fwd > 1e-3f) flags |= MovementFlags.FORWARD;
        else if (fwd < -1e-3f) flags |= MovementFlags.BACKWARD;
        if (strafe > 1e-3f) flags |= MovementFlags.STRAFE_RIGHT;
        else if (strafe < -1e-3f) flags |= MovementFlags.STRAFE_LEFT;
        if (walking) flags |= MovementFlags.WALKING;
        return flags;
    }

    private static int buildModeFlags(MovementModeController.ResolvedMove resolved) {
        if (!resolved.moving()) {
            return MovementFlags.IDLE;
        }
        int flags = switch (resolved.strafeDirection()) {
            case RIGHT -> MovementFlags.STRAFE_RIGHT;
            case LEFT -> MovementFlags.STRAFE_LEFT;
            case BACK -> MovementFlags.BACKWARD;
            case FORWARD, NONE -> MovementFlags.FORWARD;
        };
        return resolved.walking() ? (flags | MovementFlags.WALKING) : flags;
    }

    private static float normalizeYaw(float degrees) {
        if (!Float.isFinite(degrees)) {
            return 0.0f;
        }
        float norm = degrees % 360.0f;
        if (norm < 0.0f) norm += 360.0f;
        return norm >= 360.0f ? norm - 360.0f : norm;
    }
}
