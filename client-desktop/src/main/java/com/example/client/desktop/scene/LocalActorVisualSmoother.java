package com.example.client.desktop.scene;

import com.example.asset.geometry.Vector3f;
import lombok.Getter;

/**
 * Decouples rendered local-player transform {@code (drawX, drawY, drawZ, drawYaw)}
 * from simulated physics state {@code (simX, simY, simZ, simYaw)} with exponential
 * smoothing and ground-normal body tilt.
 */
@Getter
public final class LocalActorVisualSmoother {

    public static final float POS_EASE_BASE = 0.875f;
    public static final float MAX_TILT_DEGREES = 30.0f;
    public static final float TELEPORT_SNAP_DISTANCE_SQ = 100.0f;
    public static final float TILT_EASE_RATE = 10.0f;

    private float drawX = 0.0f;
    private float drawY = 0.0f;
    private float drawZ = 0.0f;
    private float drawYaw = 0.0f;
    private float tiltPitch = 0.0f;
    private float tiltRoll = 0.0f;
    private boolean initialized = false;

    public void snap(float simX, float simY, float simZ, float simYaw) {
        this.drawX = simX;
        this.drawY = simY;
        this.drawZ = simZ;
        this.drawYaw = normalizeYaw(simYaw);
        this.tiltPitch = 0.0f;
        this.tiltRoll = 0.0f;
        this.initialized = true;
    }

    public void reset() {
        this.initialized = false;
        this.tiltPitch = 0.0f;
        this.tiltRoll = 0.0f;
    }

    public void update(
            float dt,
            float simX,
            float simY,
            float simZ,
            float simYaw,
            Vector3f groundNormal,
            boolean grounded
    ) {
        if (!initialized) {
            snap(simX, simY, simZ, simYaw);
            return;
        }
        float dx = simX - drawX;
        float dy = simY - drawY;
        float dz = simZ - drawZ;
        drawX = simX;
        drawY = simY;
        drawZ = simZ;
        if (dx * dx + dy * dy + dz * dz > TELEPORT_SNAP_DISTANCE_SQ) {
            snap(simX, simY, simZ, simYaw);
            return;
        }

        float safeDt = (Float.isFinite(dt) && dt > 0.0f) ? dt : 0.0f;
        if (safeDt > 0.0f) {
            float alpha = 1.0f - (float) Math.pow(POS_EASE_BASE, safeDt * 60.0f);
            float yawDiff = wrapAngle180(normalizeYaw(simYaw) - drawYaw);
            drawYaw = normalizeYaw(drawYaw + yawDiff * alpha);
            updateGroundTilt(safeDt, groundNormal, grounded);
        }
    }

    private void updateGroundTilt(float dt, Vector3f groundNormal, boolean grounded) {
        float targetPitch = 0.0f;
        float targetRoll = 0.0f;
        if (grounded && groundNormal != null) {
            double rad = Math.toRadians(drawYaw);
            float fwdX = (float) Math.sin(rad);
            float fwdZ = (float) Math.cos(rad);
            float rightX = (float) Math.cos(rad);
            float rightZ = (float) -Math.sin(rad);
            float normalUp = Math.max(0.01f, -groundNormal.y());
            float normalFwd = groundNormal.x() * fwdX + groundNormal.z() * fwdZ;
            float normalRight = groundNormal.x() * rightX + groundNormal.z() * rightZ;
            targetPitch = Math.clamp((float) Math.toDegrees(Math.atan2(normalFwd, normalUp)),
                    -MAX_TILT_DEGREES, MAX_TILT_DEGREES);
            targetRoll = Math.clamp((float) Math.toDegrees(Math.atan2(normalRight, normalUp)),
                    -MAX_TILT_DEGREES, MAX_TILT_DEGREES);
        }
        float tiltAlpha = 1.0f - (float) Math.exp(-TILT_EASE_RATE * dt);
        tiltPitch += (targetPitch - tiltPitch) * tiltAlpha;
        tiltRoll += (targetRoll - tiltRoll) * tiltAlpha;
    }

    private static float wrapAngle180(float deg) {
        float wrapped = deg % 360.0f;
        if (wrapped > 180.0f) {
            wrapped -= 360.0f;
        } else if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    private static float normalizeYaw(float degrees) {
        if (!Float.isFinite(degrees)) {
            return 0.0f;
        }
        float norm = degrees % 360.0f;
        return norm < 0.0f ? norm + 360.0f : norm;
    }
}
