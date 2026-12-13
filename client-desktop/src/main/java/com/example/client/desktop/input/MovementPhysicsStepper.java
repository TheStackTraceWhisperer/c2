package com.example.client.desktop.input;

import com.example.asset.collision.SweepMoveResult;
import com.example.asset.collision.VerticalBodyState;
import com.example.asset.geometry.Vector3f;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import lombok.Getter;

/**
 * Package-private collaborator executing swept-sphere vertical/horizontal physics,
 * initial floor probing, wading detection, and prediction frame recording.
 */
@Getter
final class MovementPhysicsStepper {

    private float simX = 0.0f;
    private float simY = 0.0f;
    private float simZ = 0.0f;
    private float simVy = 0.0f;
    private boolean grounded = false;
    private VerticalBodyState bodyState = VerticalBodyState.INITIAL;
    private boolean wading = false;
    private boolean jumpWasPressed = false;
    private boolean needsInitialGroundProbe = true;
    private ZoneCollisionSystem lastCollisionSystem;

    record StepOutcome(float resultVy, boolean jumpTriggered, boolean verticalActive, boolean hasFloor) {
    }

    void resetAt(float x, float y, float z) {
        this.simX = x;
        this.simY = y;
        this.simZ = z;
        this.simVy = 0.0f;
        this.grounded = false;
        this.bodyState = VerticalBodyState.INITIAL;
        this.wading = false;
        this.jumpWasPressed = false;
        this.needsInitialGroundProbe = true;
    }

    void clearCollision() {
        this.lastCollisionSystem = null;
    }

    void applyReconciledState(float x, float y, float z, VerticalBodyState state) {
        this.simX = x;
        this.simY = y;
        this.simZ = z;
        this.bodyState = state != null ? state : VerticalBodyState.INITIAL;
        this.grounded = this.bodyState.grounded();
        this.simVy = this.bodyState.verticalVelocity();
    }

    void adjustVerticalOnReconcile(float dy) {
        if (dy < 0.0f && simVy > 0.0f) {
            simVy = 0.0f;
            grounded = true;
            bodyState = new VerticalBodyState(0.0f, true, bodyState.floorNormal(), false);
        } else if (dy > 0.0f && simVy < 0.0f) {
            simVy = 0.0f;
            bodyState = new VerticalBodyState(0.0f, false, bodyState.floorNormal(), bodyState.fell());
        }
    }

    StepOutcome step(
            float vx, float vz, boolean jumpPressed, float dt,
            ZoneCollisionSystem collision, long clientTick, ClientPredictionBuffer buffer
    ) {
        this.lastCollisionSystem = collision;
        float prevSimY = simY;
        probeInitialFloor(collision);

        boolean wasGrounded = grounded;
        boolean jumpTriggered = jumpPressed && !jumpWasPressed && grounded;
        boolean hasFloor = stepSwept(vx, vz, jumpTriggered, dt, collision);
        jumpWasPressed = jumpPressed;

        wading = collision != null && Float.isFinite(collision.queryWaterSurface(simX, simY, simZ));
        if (dt > 0.0f) {
            buffer.push(new ClientPredictionBuffer.PredictedFrame(
                    clientTick, vx, vz, jumpTriggered, dt, simX, simY, simZ, bodyState
            ));
        }

        float resultVy = computeResultVy(prevSimY, wasGrounded, dt);
        boolean verticalActive = hasFloor && (!grounded || Math.abs(simY - prevSimY) > 1.0e-4f);
        return new StepOutcome(resultVy, jumpTriggered, verticalActive, hasFloor);
    }

    private void probeInitialFloor(ZoneCollisionSystem collision) {
        if (!needsInitialGroundProbe || collision == null || grounded) {
            return;
        }
        needsInitialGroundProbe = false;
        float floorY = collision.findFloorY(simX, simZ, simY - 0.5f);
        if (Float.isFinite(floorY) && Math.abs(floorY - simY) <= 0.1f) {
            simY = floorY;
            grounded = true;
            bodyState = new VerticalBodyState(0.0f, true, Vector3f.UP, false);
        }
    }

    private boolean stepSwept(float vx, float vz, boolean jumpTriggered, float dt, ZoneCollisionSystem collision) {
        float nextX = simX + vx * dt;
        float nextZ = simZ + vz * dt;
        if (collision == null || dt <= 0.0f) {
            simX = nextX;
            simZ = nextZ;
            return false;
        }

        boolean hasFloorBefore = grounded || Float.isFinite(collision.findFloorY(nextX, nextZ, simY - 1.5f));
        if (!hasFloorBefore && vx == 0.0f && vz == 0.0f) {
            simVy = 0.0f;
            return false;
        }

        float prevY = simY;
        float impulse = jumpTriggered ? Math.abs(MovementInputHandler.JUMP_IMPULSE) : 0.0f;
        SweepMoveResult move = collision.sweepMove(
                new Vector3f(simX, simY, simZ),
                new Vector3f(nextX, simY, nextZ),
                dt,
                bodyState,
                impulse
        );
        simX = move.position().x();
        simZ = move.position().z();
        if (!hasFloorBefore) {
            simY = prevY;
            simVy = 0.0f;
            grounded = false;
            return false;
        }
        simY = move.position().y();
        bodyState = move.bodyState();
        grounded = bodyState.grounded();
        simVy = bodyState.verticalVelocity();
        return !move.voidUndone();
    }

    private float computeResultVy(float prevSimY, boolean wasGrounded, float dt) {
        if (!grounded) {
            return simVy;
        }
        if (dt <= 1.0e-5f) {
            return 0.0f;
        }
        if (!wasGrounded && simY >= prevSimY) {
            return 0.0f;
        }
        return (simY - prevSimY) / dt;
    }
}
