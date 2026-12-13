package com.example.client.desktop.scene;

import com.example.asset.geometry.Vector3f;
import com.example.common.protocol.MovementFlags;
import com.ffxi.viewer.AuthenticCharacterInstance;
import com.ffxi.viewer.StrafeDirection;
import com.ffxi.viewer.renderer.CharacterShader;
import com.ffxi.viewer.renderer.RetailActorShadowRenderer;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.joml.Matrix4f;

/**
 * Interactive or ambient actor node in the 3D WorldScene graph.
 * Represents player avatars, NPCs, and monsters with authentic dual-bone skeletal animation.
 */
@Getter
@Setter
public class SceneActor implements RetailActorShadowRenderer.ActorShadowSource, AutoCloseable {

    public enum ActorType {
        PLAYER,
        NPC,
        MONSTER
    }

    private final long id;
    private String name;
    private ActorType type = ActorType.PLAYER;
    private boolean isLocalPlayer = false;
    private boolean visible = true;

    // Spatial transform
    private float x = 0.0f;
    private float y = 0.0f;
    private float z = 0.0f;
    private float yaw = 0.0f;
    private float pitch = 0.0f;
    private float roll = 0.0f;

    // Target transform for smooth remote entity interpolation & dead-reckoning
    private float targetX = 0.0f;
    private float targetY = 0.0f;
    private float targetZ = 0.0f;
    @Getter(AccessLevel.NONE)
    private float targetYaw = 0.0f;
    private float vx = 0.0f;
    private float vy = 0.0f;
    private float vz = 0.0f;
    private boolean lerpEnabled = false;

    // Movement & animation
    private int movementFlags = MovementFlags.IDLE;
    private float movementSpeed = 0.0f;
    private StrafeDirection strafeDirection = StrafeDirection.NONE;
    private Vector3f groundNormal = Vector3f.UP;
    private boolean grounded = true;
    private final LocalActorVisualSmoother localVisualSmoother = new LocalActorVisualSmoother();
    @Setter(AccessLevel.NONE)
    private AuthenticCharacterInstance visualModel;

    public SceneActor(long id, String name, ActorType type) {
        this.id = id;
        this.name = name;
        this.type = type;
    }

    public void setPosition(float x, float y, float z) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.targetX = x;
        this.targetY = y;
        this.targetZ = z;
        if (isLocalPlayer) {
            localVisualSmoother.snap(x, y, z, yaw);
        }
    }

    /**
     * Updates simulated local-player transform without snapping {@link LocalActorVisualSmoother}.
     */
    public void setSimTransform(float simX, float simY, float simZ, float simYaw) {
        this.x = simX;
        this.y = simY;
        this.z = simZ;
        this.targetX = simX;
        this.targetY = simY;
        this.targetZ = simZ;
        float norm = normalizeYaw(simYaw);
        this.yaw = norm;
        this.targetYaw = norm;
    }

    public void setGroundState(Vector3f normal, boolean grounded) {
        this.groundNormal = normal != null ? normal : Vector3f.UP;
        this.grounded = grounded;
    }

    public void triggerJumpAnimation() {
        if (visualModel != null) {
            visualModel.getLocomotion().playJump();
        }
    }

    public void setYaw(float yaw) {
        this.yaw = normalizeYaw(yaw);
    }

    public void setRotation(float yaw) {
        float norm = normalizeYaw(yaw);
        this.yaw = norm;
        this.targetYaw = norm;
    }

    /**
     * Sets target transform from authoritative network state delta.
     * Position and yaw will smoothly interpolate and dead-reckon over time without popping.
     */
    public void setTargetTransform(float tx, float ty, float tz, float tYaw, float velX, float velY, float velZ) {
        this.targetX = tx;
        this.targetY = ty;
        this.targetZ = tz;
        this.targetYaw = normalizeYaw(tYaw);
        this.vx = velX;
        this.vy = velY;
        this.vz = velZ;
        this.lerpEnabled = true;
    }

    /**
     * Updates locomotion animation tracks and skeleton based on elapsed time.
     * Evaluates dead-reckoning extrapolation and authentic angular turn-rate easing.
     */
    public void update(float dt) {
        if (lerpEnabled && !isLocalPlayer) {
            float dx = targetX - x;
            float dy = targetY - y;
            float dz = targetZ - z;
            float distSq = dx * dx + dy * dy + dz * dz;

            if (distSq > 400.0f) {
                x = targetX;
                y = targetY;
                z = targetZ;
            } else {
                float blend = 1.0f - (float) Math.exp(-15.0f * dt);
                x += dx * blend + vx * dt * (1.0f - blend);
                y += dy * blend + vy * dt * (1.0f - blend);
                z += dz * blend + vz * dt * (1.0f - blend);
            }

            float diff = (targetYaw - yaw) % 360.0f;
            if (diff > 180.0f) diff -= 360.0f;
            else if (diff < -180.0f) diff += 360.0f;
            float turnFactor = 1.0f - (float) Math.pow(1.0f - 0.15f, dt * 60.0f);
            yaw = normalizeYaw(yaw + diff * turnFactor);
        }

        if (isLocalPlayer) {
            localVisualSmoother.update(dt, x, y, z, yaw, groundNormal, grounded);
            pitch = localVisualSmoother.getTiltPitch();
            roll = localVisualSmoother.getTiltRoll();
        }

        float speed = isLocalPlayer ? movementSpeed : (float) Math.hypot(vx, vz);
        if (visualModel != null) {
            visualModel.getLocomotion().update(dt, movementFlags, speed, strafeDirection);
        }
    }

    /**
     * Renders the actor using authentic GPU linear blend skinning and CharacterShader.
     */
    public void render(CharacterShader shader, Matrix4f proj, Matrix4f view) {
        if (!visible || visualModel == null) {
            return;
        }
        if (isLocalPlayer && localVisualSmoother.isInitialized()) {
            visualModel.render(
                    shader, proj, view,
                    localVisualSmoother.getDrawX(),
                    localVisualSmoother.getDrawY(),
                    localVisualSmoother.getDrawZ(),
                    localVisualSmoother.getDrawYaw()
            );
            return;
        }
        visualModel.render(shader, proj, view, x, y, z, yaw);
    }

    /**
     * Replaces the actor's active visual model, closing any previous {@link AuthenticCharacterInstance}
     * cleanly so shared GPU references in {@code CharacterAssetCache} are never leaked.
     */
    public void replaceVisualModel(AuthenticCharacterInstance next) {
        if (this.visualModel == next) {
            return;
        }
        AuthenticCharacterInstance previous = this.visualModel;
        this.visualModel = next;
        if (previous != null) {
            try {
                previous.close();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Backwards-compatible setter that delegates to {@link #replaceVisualModel(AuthenticCharacterInstance)}
     * to prevent leaking shared GPU references.
     */
    public void setVisualModel(AuthenticCharacterInstance visualModel) {
        replaceVisualModel(visualModel);
    }

    /**
     * Unloads and closes the actor's active visual model without removing the actor from the scene.
     */
    public void unloadVisualModel() {
        replaceVisualModel(null);
    }

    @Override
    public void close() {
        unloadVisualModel();
    }

    private static float normalizeYaw(float degrees) {
        float norm = degrees % 360.0f;
        if (norm < 0.0f) {
            norm += 360.0f;
        }
        return norm == 360.0f ? 0.0f : norm;
    }
}
