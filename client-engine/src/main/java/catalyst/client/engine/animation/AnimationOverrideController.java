package catalyst.client.engine.animation;

import catalyst.domain.character.MovementFlags;
import catalyst.dat.model.SkeletonResource;
import org.joml.Matrix4f;

/**
 * Package-private manager for non-destructive debug animation overrides
 * ({@link AnimationOverrideMode}) without depending back on {@link AnimationController}.
 */
final class AnimationOverrideController {

    static final float MIN_OVERRIDE_SPEED = 0.1f;
    static final float MAX_OVERRIDE_SPEED = 2.0f;

    private static final int MOVEMENT_DIRECTION_MASK =
            MovementFlags.FORWARD
                    | MovementFlags.BACKWARD
                    | MovementFlags.STRAFE_LEFT
                    | MovementFlags.STRAFE_RIGHT;

    private AnimationOverrideMode mode = AnimationOverrideMode.AUTO;
    private AnimationState overrideState = AnimationState.IDLE;
    private AnimationClipEntry overrideClip;
    private CharacterAnimator overrideClipAnimator;
    private boolean paused;
    private boolean looping = true;
    private float playbackSpeed = 1.0f;
    private double overrideTime;
    private boolean cancelOnMove = true;

    AnimationOverrideMode mode() {
        return mode;
    }

    AnimationState overrideState() {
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
            this.playbackSpeed = Math.max(MIN_OVERRIDE_SPEED, Math.min(MAX_OVERRIDE_SPEED, speed));
        }
    }

    boolean isCancelOnMove() {
        return cancelOnMove;
    }

    void setCancelOnMove(boolean cancelOnMove) {
        this.cancelOnMove = cancelOnMove;
    }

    void clear(AnimationTransitionQueue transitionQueue) {
        transitionQueue.clear();
        this.mode = AnimationOverrideMode.AUTO;
        this.paused = false;
    }

    void setState(
            AnimationState state,
            AnimationState autoTargetState,
            AnimationTransitionQueue transitionQueue,
            AnimationStateRegistry registry
    ) {
        AnimationState next = state != null ? state : AnimationState.IDLE;
        AnimationState prev = switch (mode) {
            case STATE -> this.overrideState;
            case AUTO -> autoTargetState;
            case T_POSE, CLIP -> AnimationState.IDLE;
        };
        if (mode != AnimationOverrideMode.STATE || prev != next) {
            transitionQueue.enqueue(prev, next, registry.exitTransitions(), registry.enterTransitions());
        }
        this.overrideState = next;
        this.mode = AnimationOverrideMode.STATE;
        this.overrideTime = 0.0;
    }

    void setStateImmediate(AnimationState state, AnimationTransitionQueue transitionQueue) {
        transitionQueue.clear();
        this.overrideState = state != null ? state : AnimationState.IDLE;
        this.mode = AnimationOverrideMode.STATE;
        this.overrideTime = 0.0;
    }

    void setTPose(AnimationTransitionQueue transitionQueue) {
        transitionQueue.clear();
        this.mode = AnimationOverrideMode.T_POSE;
    }

    void setClip(AnimationClipEntry clip, SkeletonResource skeleton, AnimationTransitionQueue transitionQueue) {
        transitionQueue.clear();
        if (clip == null) {
            clear(transitionQueue);
            return;
        }
        this.overrideClip = clip;
        this.overrideClipAnimator = skeleton != null
                ? new CharacterAnimator(skeleton, clip.lower(), clip.upper())
                : null;
        this.mode = AnimationOverrideMode.CLIP;
        this.overrideTime = 0.0;
    }

    void resetTime() {
        this.overrideTime = 0.0;
    }

    double time(AnimationTransitionQueue transitionQueue) {
        if (mode == AnimationOverrideMode.STATE && transitionQueue.isPlaying()) {
            return transitionQueue.time();
        }
        return overrideTime;
    }

    void setTime(double timeSeconds, AnimationTransitionQueue transitionQueue, AnimationStateRegistry registry) {
        if (!Double.isFinite(timeSeconds)) {
            return;
        }
        double clamped = Math.max(0.0, timeSeconds);
        if (mode == AnimationOverrideMode.STATE && transitionQueue.isPlaying()) {
            transitionQueue.setTime(clamped);
            return;
        }
        double holdTime = activeHoldTime(registry);
        if (!looping && holdTime > 0.0) {
            clamped = Math.min(clamped, holdTime);
        }
        this.overrideTime = clamped;
    }

    float activeDurationSeconds(AnimationTransitionQueue transitionQueue, AnimationStateRegistry registry) {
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
            AnimationTransitionQueue transitionQueue,
            AnimationStateRegistry registry
    ) {
        if (mode == AnimationOverrideMode.AUTO) {
            return false;
        }
        boolean moving = horizontalSpeed >= 1e-4f || (movementFlags & MOVEMENT_DIRECTION_MASK) != 0;
        if (cancelOnMove && moving) {
            clear(transitionQueue);
            return false;
        }
        if (mode == AnimationOverrideMode.T_POSE || paused || dt <= 0.0f) {
            return true;
        }
        if (mode == AnimationOverrideMode.STATE && transitionQueue.isPlaying()) {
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
            AnimationTransitionQueue transitionQueue,
            AnimationStateRegistry registry,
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

    private double activeHoldTime(AnimationStateRegistry registry) {
        return switch (mode) {
            case CLIP -> overrideClip != null
                    ? AnimationStateRegistry.computeOneShotHoldTime(overrideClip.lower(), overrideClip.upper())
                    : 0.0;
            case STATE -> registry.stateOneShotHoldTime(overrideState);
            case AUTO, T_POSE -> 0.0;
        };
    }
}
