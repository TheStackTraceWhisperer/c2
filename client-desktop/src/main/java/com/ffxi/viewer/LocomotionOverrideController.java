package com.ffxi.viewer;

import com.example.common.protocol.MovementFlags;
import com.ffxi.model.SkeletonResource;
import com.ffxi.viewer.AuthenticLocomotionController.AnimationClipEntry;
import com.ffxi.viewer.AuthenticLocomotionController.OverrideMode;
import com.ffxi.viewer.AuthenticLocomotionController.State;
import org.joml.Matrix4f;

/**
 * Package-private manager for non-destructive debug animation overrides
 * ({@link OverrideMode}) in {@link AuthenticLocomotionController}.
 */
final class LocomotionOverrideController {

    private static final int MOVEMENT_DIRECTION_MASK =
            MovementFlags.FORWARD
                    | MovementFlags.BACKWARD
                    | MovementFlags.STRAFE_LEFT
                    | MovementFlags.STRAFE_RIGHT;

    private OverrideMode mode = OverrideMode.AUTO;
    private State overrideState = State.IDLE;
    private AnimationClipEntry overrideClip;
    private CharacterAnimator overrideClipAnimator;
    private boolean paused;
    private boolean looping = true;
    private float playbackSpeed = 1.0f;
    private double overrideTime;
    private boolean cancelOnMove = true;

    OverrideMode mode() {
        return mode;
    }

    State overrideState() {
        return overrideState;
    }

    AnimationClipEntry overrideClip() {
        return overrideClip;
    }

    boolean isPaused() {
        return paused;
    }

    void setPaused(boolean paused) {
        this.paused = paused;
    }

    boolean isLooping() {
        return looping;
    }

    void setLooping(boolean looping) {
        this.looping = looping;
    }

    float playbackSpeed() {
        return playbackSpeed;
    }

    void setPlaybackSpeed(float speed) {
        if (Float.isFinite(speed)) {
            this.playbackSpeed = Math.max(
                    AuthenticLocomotionController.MIN_OVERRIDE_SPEED,
                    Math.min(AuthenticLocomotionController.MAX_OVERRIDE_SPEED, speed)
            );
        }
    }

    boolean isCancelOnMove() {
        return cancelOnMove;
    }

    void setCancelOnMove(boolean cancelOnMove) {
        this.cancelOnMove = cancelOnMove;
    }

    void clear(LocomotionTransitionQueue transitionQueue) {
        transitionQueue.clear();
        this.mode = OverrideMode.AUTO;
        this.paused = false;
    }

    void setState(
            State state,
            State autoTargetState,
            LocomotionTransitionQueue transitionQueue,
            LocomotionStateRegistry registry
    ) {
        State next = state != null ? state : State.IDLE;
        State prev = switch (mode) {
            case STATE -> this.overrideState;
            case AUTO -> autoTargetState;
            case T_POSE, CLIP -> State.IDLE;
        };
        if (mode != OverrideMode.STATE || prev != next) {
            transitionQueue.enqueue(prev, next, registry.exitTransitions(), registry.enterTransitions());
        }
        this.overrideState = next;
        this.mode = OverrideMode.STATE;
        this.overrideTime = 0.0;
    }

    void setStateImmediate(State state, LocomotionTransitionQueue transitionQueue) {
        transitionQueue.clear();
        this.overrideState = state != null ? state : State.IDLE;
        this.mode = OverrideMode.STATE;
        this.overrideTime = 0.0;
    }

    void setTPose(LocomotionTransitionQueue transitionQueue) {
        transitionQueue.clear();
        this.mode = OverrideMode.T_POSE;
    }

    void setClip(AnimationClipEntry clip, SkeletonResource skeleton, LocomotionTransitionQueue transitionQueue) {
        transitionQueue.clear();
        if (clip == null) {
            clear(transitionQueue);
            return;
        }
        this.overrideClip = clip;
        this.overrideClipAnimator = skeleton != null
                ? new CharacterAnimator(skeleton, clip.lower(), clip.upper())
                : null;
        this.mode = OverrideMode.CLIP;
        this.overrideTime = 0.0;
    }

    void resetTime() {
        this.overrideTime = 0.0;
    }

    double time(LocomotionTransitionQueue transitionQueue) {
        if (mode == OverrideMode.STATE && transitionQueue.isPlaying()) {
            return transitionQueue.time();
        }
        return overrideTime;
    }

    void setTime(double timeSeconds, LocomotionTransitionQueue transitionQueue, LocomotionStateRegistry registry) {
        if (!Double.isFinite(timeSeconds)) {
            return;
        }
        double clamped = Math.max(0.0, timeSeconds);
        if (mode == OverrideMode.STATE && transitionQueue.isPlaying()) {
            transitionQueue.setTime(clamped);
            return;
        }
        double holdTime = activeHoldTime(registry);
        if (!looping && holdTime > 0.0) {
            clamped = Math.min(clamped, holdTime);
        }
        this.overrideTime = clamped;
    }

    float activeDurationSeconds(LocomotionTransitionQueue transitionQueue, LocomotionStateRegistry registry) {
        return switch (mode) {
            case CLIP -> overrideClip != null ? overrideClip.durationSeconds() : 0.0f;
            case STATE -> transitionQueue.isPlaying()
                    ? transitionQueue.activeDurationSeconds()
                    : registry.stateDuration(overrideState);
            case AUTO, T_POSE -> 0.0f;
        };
    }

    boolean updatePlayback(
            float dt,
            int movementFlags,
            float horizontalSpeed,
            LocomotionTransitionQueue transitionQueue,
            LocomotionStateRegistry registry
    ) {
        if (mode == OverrideMode.AUTO) {
            return false;
        }
        boolean moving = horizontalSpeed >= 1e-4f || (movementFlags & MOVEMENT_DIRECTION_MASK) != 0;
        if (cancelOnMove && moving) {
            clear(transitionQueue);
            return false;
        }
        if (mode == OverrideMode.T_POSE || paused || dt <= 0.0f) {
            return true;
        }
        if (mode == OverrideMode.STATE && transitionQueue.isPlaying()) {
            if (transitionQueue.advance(dt * playbackSpeed)) {
                overrideTime = 0.0;
            }
            return true;
        }
        overrideTime += dt * playbackSpeed;
        if (!looping) {
            double holdTime = activeHoldTime(registry);
            if (holdTime > 0.0) {
                overrideTime = Math.min(overrideTime, holdTime);
            }
        }
        return true;
    }

    Matrix4f[] computePoseMatrices(
            LocomotionTransitionQueue transitionQueue,
            LocomotionStateRegistry registry,
            Matrix4f[] tPose
    ) {
        return switch (mode) {
            case T_POSE -> tPose;
            case STATE -> {
                Matrix4f[] transPose = transitionQueue.computeActivePoseMatrices();
                if (transPose != null) {
                    yield transPose;
                }
                CharacterAnimator forced = registry.animator(overrideState);
                yield forced != null ? forced.computePoseMatrices(overrideTime, looping) : tPose;
            }
            case CLIP -> overrideClipAnimator != null
                    ? overrideClipAnimator.computePoseMatrices(overrideTime, looping)
                    : tPose;
            case AUTO -> tPose;
        };
    }

    private double activeHoldTime(LocomotionStateRegistry registry) {
        return switch (mode) {
            case CLIP -> overrideClip != null
                    ? LocomotionStateRegistry.computeOneShotHoldTime(overrideClip.lower(), overrideClip.upper())
                    : 0.0;
            case STATE -> registry.stateOneShotHoldTime(overrideState);
            case AUTO, T_POSE -> 0.0;
        };
    }
}
