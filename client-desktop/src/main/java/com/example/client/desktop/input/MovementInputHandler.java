package com.example.client.desktop.input;

import com.example.client.desktop.camera.Camera;
import com.example.common.protocol.MovementFlags;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import io.micronaut.context.annotation.Prototype;
import lombok.Getter;
import org.lwjgl.glfw.GLFW;

@Prototype
public class MovementInputHandler {

    public static final float MOVE_SPEED = 6.0f; // meters per second
    public static final long PACKET_DISPATCH_INTERVAL_MS = 50L; // 20 Hz target

    // Client-side floor & wall collision prediction constants (matching ZoneCollisionService)
    public static final float MAX_STEP_HEIGHT = 1.2f;
    public static final float TORSO_HEIGHT_OFFSET = 0.8f;
    public static final float WALL_PULLBACK_MARGIN = 0.1f;

    // Vertical physics constants in native FFXI coordinates (-Y = Up, +Y = Down)
    public static final float GRAVITY = 20.0f; // m/s^2 downward (+Y)
    public static final float TERMINAL_VELOCITY = 50.0f; // m/s max downward velocity (+Y)
    public static final float JUMP_IMPULSE = -7.5f; // m/s initial upward velocity (-Y)
    public static final float FLOOR_SNAP_EPSILON = 0.02f;
    private static final float AIRBORNE_FLOOR_CAST_MARGIN = 0.15f;
    private static final float MAX_DOWNHILL_SLOPE_SNAP = 0.35f;

    // Client-side prediction and error-smoothing constants
    public static final float ERROR_DECAY_RATE = 15.0f; // Exponential decay rate (s^-1), decays ~95% in 200ms
    public static final float HARD_SNAP_DISTANCE = 10.0f; // Distance above which we hard snap instead of interpolating
    public static final float DRIFT_TOLERANCE = 0.15f; // Threshold under which server diff is considered jitter and ignored

    public record MovementResult(
            float x, float y, float z, // Rendered smoothed position
            float simX, float simY, float simZ, // Authoritative physics simulated position
            float vx, float vy, float vz,
            float yaw, float pitch,
            int moveFlags,
            boolean isMoving,
            boolean shouldSendPacket
    ) {}

    // Simulated authoritative position & vertical physics state (client prediction)
    @Getter private float simX = 0.0f;
    @Getter private float simY = 0.0f;
    @Getter private float simZ = 0.0f;
    @Getter private float simVy = 0.0f;
    @Getter private float simYaw = 0.0f;
    @Getter private float simPitch = 0.0f;
    @Getter private boolean grounded = false;

    // Visual error offset (smoothly decays towards zero to eliminate rubberbanding)
    private float errorOffsetX = 0.0f;
    private float errorOffsetY = 0.0f;
    private float errorOffsetZ = 0.0f;

    @Getter private boolean initialized = false;
    @Getter private long lastPacketTimeMs = -1000L;
    @Getter private boolean wasMoving = false;
    @Getter private long clientTickCounter = 0L;
    private boolean jumpWasPressed = false;
    private boolean needsInitialGroundProbe = true;

    public void setPosition(float x, float y, float z) {
        this.simX = x;
        this.simY = y;
        this.simZ = z;
        this.simVy = 0.0f;
        this.errorOffsetX = 0.0f;
        this.errorOffsetY = 0.0f;
        this.errorOffsetZ = 0.0f;
        this.initialized = true;
        this.grounded = false;
        this.jumpWasPressed = false;
        this.needsInitialGroundProbe = true;
    }

    /**
     * Resets local simulation and packet-throttling state cleanly on a zone transition arrival.
     */
    public void resetForZoneTransition(float x, float y, float z, float yaw, float pitch) {
        this.simX = x;
        this.simY = y;
        this.simZ = z;
        this.simVy = 0.0f;
        this.simYaw = normalizeYaw(yaw);
        this.simPitch = pitch;
        this.errorOffsetX = 0.0f;
        this.errorOffsetY = 0.0f;
        this.errorOffsetZ = 0.0f;
        this.initialized = true;
        this.grounded = false;
        this.wasMoving = false;
        this.jumpWasPressed = false;
        this.needsInitialGroundProbe = true;
        this.lastPacketTimeMs = -1000L;
    }

    public void reset() {
        this.simX = 0.0f;
        this.simY = 0.0f;
        this.simZ = 0.0f;
        this.simVy = 0.0f;
        this.simYaw = 0.0f;
        this.simPitch = 0.0f;
        this.errorOffsetX = 0.0f;
        this.errorOffsetY = 0.0f;
        this.errorOffsetZ = 0.0f;
        this.initialized = false;
        this.grounded = false;
        this.wasMoving = false;
        this.jumpWasPressed = false;
        this.needsInitialGroundProbe = true;
        this.clientTickCounter = 0L;
        this.lastPacketTimeMs = -1000L;
    }

    /**
     * Reconciles client position with authoritative server response.
     * Absorbs deviation into visual error offset so visible movement remains completely smooth.
     */
    public void reconcile(float serverX, float serverY, float serverZ, boolean serverReconciled) {
        if (!initialized) {
            setPosition(serverX, serverY, serverZ);
            return;
        }

        float dx = serverX - simX;
        float dy = serverY - simY;
        float dz = serverZ - simZ;
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);

        // If distance is massive (e.g. initial spawn sync or teleport), hard snap immediately
        if (dist > HARD_SNAP_DISTANCE) {
            setPosition(serverX, serverY, serverZ);
            return;
        }

        // If server explicitly flagged reconciliation or drift exceeds tolerance:
        // Update simulated physics state to server position, and absorb difference into error offset.
        // Rendered position (sim - error) remains identical at the moment of update: zero visual pop!
        if (serverReconciled || dist > DRIFT_TOLERANCE) {
            simX = serverX;
            simY = serverY;
            simZ = serverZ;

            errorOffsetX += dx;
            errorOffsetY += dy;
            errorOffsetZ += dz;

            if (serverReconciled && Math.abs(dy) > DRIFT_TOLERANCE) {
                if (dy < 0.0f && simVy > 0.0f) {
                    // Server pushed feet upward onto floor while falling
                    simVy = 0.0f;
                    grounded = true;
                } else if (dy > 0.0f && simVy < 0.0f) {
                    // Server clamped upward ascent
                    simVy = 0.0f;
                }
            }
        }
    }

    public MovementResult pollAndCompute(long windowHandle, Camera camera,
                                         float currentX, float currentY, float currentZ,
                                         float currentYaw, float currentPitch,
                                         float dt, long nowMs) {
        return pollAndCompute(windowHandle, camera, currentX, currentY, currentZ, currentYaw, currentPitch, dt, nowMs, null);
    }

    public MovementResult pollAndCompute(long windowHandle, Camera camera,
                                         float currentX, float currentY, float currentZ,
                                         float currentYaw, float currentPitch,
                                         float dt, long nowMs,
                                         ZoneCollisionSystem collisionSystem) {
        boolean forward = isKeyDown(windowHandle, GLFW.GLFW_KEY_W);
        boolean backward = isKeyDown(windowHandle, GLFW.GLFW_KEY_S);
        boolean moveLeft = isKeyDown(windowHandle, GLFW.GLFW_KEY_A);
        boolean moveRight = isKeyDown(windowHandle, GLFW.GLFW_KEY_D);
        boolean jumpPressed = isKeyDown(windowHandle, GLFW.GLFW_KEY_SPACE);
        boolean strafing = windowHandle != 0L && GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;

        if (!initialized || Math.hypot(currentX - simX, currentZ - simZ) > HARD_SNAP_DISTANCE) {
            setPosition(currentX, currentY, currentZ);
        }
        this.simYaw = currentYaw;
        this.simPitch = currentPitch;

        float inputForward = (forward ? 1.0f : 0.0f) - (backward ? 1.0f : 0.0f);
        float inputStrafe = (moveRight ? 1.0f : 0.0f) - (moveLeft ? 1.0f : 0.0f);
        float cameraYaw = (camera != null) ? camera.getYaw() : currentYaw;

        return compute(inputForward, inputStrafe, jumpPressed, strafing && camera != null, cameraYaw, dt, nowMs, collisionSystem);
    }

    public MovementResult compute(boolean forward, boolean backward,
                                  boolean moveLeft, boolean moveRight,
                                  boolean strafing, Camera camera,
                                  float currentX, float currentY, float currentZ,
                                  float currentYaw, float currentPitch,
                                  float dt, long nowMs,
                                  ZoneCollisionSystem collisionSystem) {
        if (!initialized || Math.hypot(currentX - simX, currentZ - simZ) > HARD_SNAP_DISTANCE) {
            setPosition(currentX, currentY, currentZ);
        }
        this.simYaw = currentYaw;
        this.simPitch = currentPitch;

        float inputForward = (forward ? 1.0f : 0.0f) - (backward ? 1.0f : 0.0f);
        float inputStrafe = (moveRight ? 1.0f : 0.0f) - (moveLeft ? 1.0f : 0.0f);
        float cameraYaw = (camera != null) ? camera.getYaw() : currentYaw;

        return compute(inputForward, inputStrafe, false, strafing && camera != null, cameraYaw, dt, nowMs, collisionSystem);
    }

    /**
     * Analog movement + vertical physics computation supporting combined keyboard/gamepad inputs.
     * Combined horizontal input magnitude is clamped to {@code <= 1.0f} and speed scales by {@code MOVE_SPEED * mag}.
     */
    public MovementResult compute(float forwardInput, float strafeInput,
                                  boolean jumpPressed, float cameraYaw,
                                  float dt, long nowMs,
                                  ZoneCollisionSystem collision) {
        return compute(forwardInput, strafeInput, jumpPressed, false, cameraYaw, dt, nowMs, collision);
    }

    /**
     * Analog movement + vertical physics computation with optional camera-locked strafing.
     */
    public MovementResult compute(float forwardInput, float strafeInput,
                                  boolean jumpPressed, boolean strafing,
                                  float cameraYaw,
                                  float dt, long nowMs,
                                  ZoneCollisionSystem collision) {
        if (!initialized) {
            this.initialized = true;
        }

        float safeFwd = Float.isFinite(forwardInput) ? forwardInput : 0.0f;
        float safeStrafe = Float.isFinite(strafeInput) ? strafeInput : 0.0f;
        float safeCamYaw = Float.isFinite(cameraYaw) ? cameraYaw : simYaw;
        float safeDt = (Float.isFinite(dt) && dt > 0.0f) ? dt : 0.0f;

        // 1. Clamp combined analog input vector magnitude to <= 1.0f
        float mag = (float) Math.hypot(safeFwd, safeStrafe);
        if (mag > 1.0f) {
            safeFwd /= mag;
            safeStrafe /= mag;
            mag = 1.0f;
        }

        // 2. Camera-relative horizontal orientation vectors (0 deg = North/+Z, 90 deg = East/+X)
        double yawRad = Math.toRadians(safeCamYaw);
        float camFwdX = (float) Math.sin(yawRad);
        float camFwdZ = (float) Math.cos(yawRad);
        float camRightX = (float) Math.cos(yawRad);
        float camRightZ = (float) -Math.sin(yawRad);

        // 3. World space horizontal direction & velocity
        float dirX = camFwdX * safeFwd + camRightX * safeStrafe;
        float dirZ = camFwdZ * safeFwd + camRightZ * safeStrafe;
        float dirLenSq = dirX * dirX + dirZ * dirZ;

        float vx = 0.0f;
        float resultVy = 0.0f;
        float vz = 0.0f;
        float newYaw = simYaw;
        int moveFlags = MovementFlags.IDLE;
        boolean isMoving = false;

        if (dirLenSq > 1e-6f) {
            isMoving = true;
            float dirLen = (float) Math.sqrt(dirLenSq);
            float normX = dirX / dirLen;
            float normZ = dirZ / dirLen;
            float clampedMag = Math.min(1.0f, mag);

            vx = normX * MOVE_SPEED * clampedMag;
            vz = normZ * MOVE_SPEED * clampedMag;

            if (strafing) {
                newYaw = normalizeYaw(safeCamYaw);
            } else {
                double targetRad = Math.atan2(normX, normZ);
                newYaw = normalizeYaw((float) Math.toDegrees(targetRad));
            }
            simYaw = newYaw;

            if (safeFwd > 1e-3f) moveFlags |= MovementFlags.FORWARD;
            else if (safeFwd < -1e-3f) moveFlags |= MovementFlags.BACKWARD;
            if (safeStrafe > 1e-3f) moveFlags |= MovementFlags.STRAFE_RIGHT;
            else if (safeStrafe < -1e-3f) moveFlags |= MovementFlags.STRAFE_LEFT;
        } else if (strafing) {
            newYaw = normalizeYaw(safeCamYaw);
            simYaw = newYaw;
        }

        // 4. Local prediction: horizontal wall check + vertical gravity/floor physics (runs even when idle!)
        float prevSimX = simX;
        float prevSimY = simY;
        float prevSimZ = simZ;
        float nextSimX = simX + vx * safeDt;
        float nextSimZ = simZ + vz * safeDt;
        boolean hasFloorBeneath = false;

        if (collision != null && safeDt > 0.0f) {
            // 4a. Wall raycast along candidate horizontal displacement
            if (isMoving) {
                float wallHit = collision.raycastWallDistance(
                        prevSimX, prevSimY - TORSO_HEIGHT_OFFSET, prevSimZ,
                        nextSimX, prevSimY - TORSO_HEIGHT_OFFSET, nextSimZ,
                        0.0f
                );
                if (Float.isFinite(wallHit)) {
                    float stepLen = (float) Math.hypot(nextSimX - prevSimX, nextSimZ - prevSimZ);
                    float allowedDist = Math.max(0.0f, wallHit - WALL_PULLBACK_MARGIN);
                    if (stepLen > 1.0e-5f && allowedDist < stepLen) {
                        float ratio = allowedDist / stepLen;
                        nextSimX = prevSimX + (nextSimX - prevSimX) * ratio;
                        nextSimZ = prevSimZ + (nextSimZ - prevSimZ) * ratio;
                        if (allowedDist <= 1.0e-4f) {
                            vx = 0.0f;
                            vz = 0.0f;
                        }
                    }
                }
            }

            // 4b. Unbounded downward floor trace (runs even when idle so high spawns settle immediately).
            // Only use MAX_STEP_HEIGHT when grounded or on the initial post-spawn probe — never at an airborne jump apex!
            float floorCastStartY = (grounded || needsInitialGroundProbe)
                    ? (prevSimY - MAX_STEP_HEIGHT)
                    : (prevSimY - AIRBORNE_FLOOR_CAST_MARGIN);
            needsInitialGroundProbe = false;
            float floorY = collision.findFloorY(nextSimX, nextSimZ, floorCastStartY);

            if (Float.isFinite(floorY)) {
                hasFloorBeneath = true;
                // Establish floor contact if stationary/falling and touching (or stepping up onto) the floor
                if (!grounded && simVy >= 0.0f && floorY <= prevSimY + FLOOR_SNAP_EPSILON) {
                    grounded = true;
                    simVy = 0.0f;
                }

                boolean jumpTriggered = jumpPressed && !jumpWasPressed && grounded;
                if (jumpTriggered) {
                    simVy = JUMP_IMPULSE;
                    grounded = false;
                }

                if (grounded) {
                    float stepDelta = floorY - prevSimY; // <= 0 stepping UP, > 0 dropping DOWN
                    float horizStep = (float) Math.hypot(nextSimX - prevSimX, nextSimZ - prevSimZ);
                    float maxDownhillSnap = isMoving
                            ? Math.max(FLOOR_SNAP_EPSILON, Math.min(MAX_DOWNHILL_SLOPE_SNAP, horizStep))
                            : FLOOR_SNAP_EPSILON;

                    if (stepDelta <= maxDownhillSnap) {
                        // Flat floor, upward step <= MAX_STEP_HEIGHT, or walkable downhill slope
                        simY = floorY;
                        simVy = 0.0f;
                        grounded = true;
                        resultVy = (safeDt > 1.0e-5f) ? (simY - prevSimY) / safeDt : 0.0f;
                    } else {
                        // Stepped off a ledge/drop -> enter free-fall under gravity
                        grounded = false;
                        resultVy = integrateAirborneVertical(prevSimY, floorY, safeDt);
                    }
                } else {
                    resultVy = integrateAirborneVertical(prevSimY, floorY, safeDt);
                }

                if (!grounded) {
                    if (jumpTriggered || simVy < 0.0f) {
                        moveFlags |= MovementFlags.JUMP;
                    } else {
                        moveFlags |= MovementFlags.FALLING;
                    }
                }
            } else {
                // No floor geometry beneath candidate XZ (e.g. wall-only fixture or out-of-bounds seam)
                simVy = 0.0f;
                resultVy = 0.0f;
            }
        }

        jumpWasPressed = jumpPressed;
        simX = nextSimX;
        simZ = nextSimZ;

        // 5. Exponentially decay visual error offset towards zero
        if (safeDt > 0.0f) {
            float decay = (float) Math.exp(-ERROR_DECAY_RATE * safeDt);
            errorOffsetX *= decay;
            errorOffsetY *= decay;
            errorOffsetZ *= decay;

            if (Math.abs(errorOffsetX) < 0.0005f) errorOffsetX = 0.0f;
            if (Math.abs(errorOffsetY) < 0.0005f) errorOffsetY = 0.0f;
            if (Math.abs(errorOffsetZ) < 0.0005f) errorOffsetZ = 0.0f;
        }

        // 6. Visual smoothed position (simulation minus decaying error offset)
        float visibleX = simX - errorOffsetX;
        float visibleY = simY - errorOffsetY;
        float visibleZ = simZ - errorOffsetZ;

        // 7. Rate-limited 20 Hz dispatch logic (includes idle vertical falling/landing, without spamming on NaN floor)
        boolean verticalActive = (collision != null) && ((hasFloorBeneath && !grounded) || Math.abs(simY - prevSimY) > 1.0e-4f);
        boolean activeMotion = isMoving || verticalActive;
        boolean shouldSend = false;
        if (wasMoving && !activeMotion) {
            // Immediate packet when stopping movement or finishing a landing
            shouldSend = true;
            lastPacketTimeMs = nowMs;
        } else if (activeMotion && (nowMs - lastPacketTimeMs >= PACKET_DISPATCH_INTERVAL_MS)) {
            shouldSend = true;
            lastPacketTimeMs = nowMs;
        }

        wasMoving = activeMotion;
        if (shouldSend) {
            clientTickCounter++;
        }

        return new MovementResult(
                visibleX, visibleY, visibleZ,
                simX, simY, simZ,
                vx, resultVy, vz,
                newYaw, simPitch,
                moveFlags, isMoving, shouldSend
        );
    }

    private float integrateAirborneVertical(float prevSimY, float floorY, float dt) {
        float prevVy = simVy;
        simVy = Math.min(TERMINAL_VELOCITY, prevVy + GRAVITY * dt);
        float nextSimY = prevSimY + 0.5f * (prevVy + simVy) * dt;

        if (simVy >= 0.0f && nextSimY >= floorY) {
            // Landed cleanly on floor
            simY = floorY;
            simVy = 0.0f;
            grounded = true;
            return 0.0f;
        } else if (simVy < 0.0f && nextSimY > floorY) {
            simY = floorY;
            simVy = 0.0f;
            grounded = true;
            return 0.0f;
        } else {
            simY = nextSimY;
            grounded = false;
            return simVy;
        }
    }

    private static float normalizeYaw(float degrees) {
        if (!Float.isFinite(degrees)) {
            return 0.0f;
        }
        float norm = degrees % 360.0f;
        if (norm < 0.0f) {
            norm += 360.0f;
        }
        if (norm >= 360.0f) {
            norm -= 360.0f;
        }
        return norm;
    }

    private static boolean isKeyDown(long windowHandle, int... keys) {
        if (windowHandle == 0L) return false;
        for (int key : keys) {
            if (GLFW.glfwGetKey(windowHandle, key) == GLFW.GLFW_PRESS) {
                return true;
            }
        }
        return false;
    }
}
