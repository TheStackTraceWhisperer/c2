package catalyst.client.engine.animation;


import catalyst.sim.movement.StrafeDirection;
import catalyst.domain.character.MovementFlags;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonResource;
import catalyst.client.engine.animation.AnimationTransitionQueue.TransitionClip;
import catalyst.client.engine.animation.MotionRegionQueue.EnqueueOptions;
import org.joml.Matrix4f;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Authentic retail FFXI character locomotion and posture controller.
 * Drives skeletal pose evaluation using authentic retail motion DAT animations
 * via a 7-region {@link MotionRegionQueue} and {@link MotionLayerBlender},
 * supporting directional strafing, jump/overlay triggers, cycle phase continuity,
 * and non-destructive debug animation/emote overrides.
 */
public final class AnimationController {

    /** Authentic FFXI motion transition blend duration: 16 client ticks at 60 Hz (~267ms). */
    public static final float BLEND_TICKS = MotionRegionQueue.DEFAULT_BLEND_TICKS;
    public static final float DEFAULT_TRANSITION_DURATION = BLEND_TICKS / MotionRegionQueue.TICKS_PER_SECOND;

    /** Authentic baseline player speed in Vana'diel units per second (SpeedBase 50 * 0.1). */
    public static final float SPEED_BASE = 5.0f;

    public static final float MIN_OVERRIDE_SPEED = AnimationOverrideController.MIN_OVERRIDE_SPEED;
    public static final float MAX_OVERRIDE_SPEED = AnimationOverrideController.MAX_OVERRIDE_SPEED;

    private final SkeletonResource skeleton;
    private final List<SkeletonAnimationResource> baseSlot0Animations;
    private final List<SkeletonAnimationResource> baseSlot1Animations;
    private final AnimationStateRegistry registry;
    private final AnimationTransitionQueue transitionQueue = new AnimationTransitionQueue();
    private final AnimationOverrideController overrides = new AnimationOverrideController();
    private final MotionRegionQueue regionQueue = new MotionRegionQueue();
    private final MotionLayerBlender layerBlender = new MotionLayerBlender();
    private final CharacterAnimator poseAnimator;
    private final Matrix4f[] tPose;

    private List<SkeletonAnimationResource> extraAnimations = List.of();
    private List<AnimationClipEntry> availableClips = List.of();

    private AnimationState currentState = AnimationState.IDLE;
    private AnimationState targetState = AnimationState.IDLE;
    private String activeClipId;
    private StrafeDirection strafeDirection = StrafeDirection.NONE;
    private float transitionDuration = DEFAULT_TRANSITION_DURATION;
    private float moveRatio;
    private Matrix4f[] cachedPose;
    private boolean poseDirty = true;

    public AnimationController(
            SkeletonResource skeleton,
            List<SkeletonAnimationResource> slot0Animations,
            List<SkeletonAnimationResource> slot1Animations
    ) {
        this.skeleton = skeleton;
        this.baseSlot0Animations = slot0Animations != null ? List.copyOf(slot0Animations) : List.of();
        this.baseSlot1Animations = slot1Animations != null ? List.copyOf(slot1Animations) : List.of();
        this.registry = new AnimationStateRegistry(skeleton, this.baseSlot0Animations, this.baseSlot1Animations);
        this.poseAnimator = skeleton != null ? new CharacterAnimator(skeleton, null, null) : null;
        this.tPose = this.poseAnimator != null ? this.poseAnimator.computeTPoseMatrices() : new Matrix4f[0];
        this.availableClips = AnimationClipCatalog.buildAvailableClips(
                this.baseSlot0Animations, this.baseSlot1Animations, this.extraAnimations);

        String idleClip = registry.stateClipId(AnimationState.IDLE);
        this.activeClipId = idleClip;
        enqueueLocomotionClip(idleClip, 1.0f, 1.0f, false);
    }

    public void setTransitionDuration(float duration) {
        this.transitionDuration = Math.max(0.01f, duration);
    }

    public AnimationState getCurrentState() {
        return currentState;
    }

    public AnimationState getTargetState() {
        return targetState;
    }

    public boolean isTransitioning() {
        return getBlendWeight() < 1.0f && currentState != targetState;
    }

    public float getBlendWeight() {
        return regionQueue.regionEntryCount(MotionRegion.LOWER) > 0
                ? regionQueue.latestWeight(MotionRegion.LOWER)
                : 1.0f;
    }

    public StrafeDirection getStrafeDirection() {
        return strafeDirection;
    }

    public void setStrafeDirection(StrafeDirection direction) {
        this.strafeDirection = direction != null ? direction : StrafeDirection.NONE;
    }

    MotionRegionQueue getRegionQueue() {
        return regionQueue;
    }

    // -------------------------------------------------------------------------
    // Debug Animation / State / Emote Override API
    // -------------------------------------------------------------------------

    public void setExtraAnimations(List<SkeletonAnimationResource> extraAnimations) {
        this.extraAnimations = extraAnimations != null ? List.copyOf(extraAnimations) : List.of();
        this.registry.rebuildExtraAnimations(this.extraAnimations);
        this.availableClips = AnimationClipCatalog.buildAvailableClips(
                baseSlot0Animations, baseSlot1Animations, this.extraAnimations);
        this.poseDirty = true;
    }

    public List<AnimationClipEntry> getAvailableClips() {
        return availableClips;
    }

    public AnimationOverrideMode getOverrideMode() {
        return overrides.mode();
    }

    public void clearOverride() {
        overrides.clear(transitionQueue);
    }

    public void transitionToAuto() {
        if (overrides.mode() == AnimationOverrideMode.STATE) {
            AnimationState prev = overrides.overrideState();
            overrides.clear(transitionQueue);
            this.currentState = prev;
            this.targetState = AnimationState.IDLE;
            transitionQueue.enqueue(prev, AnimationState.IDLE, registry.exitTransitions(), registry.enterTransitions());
            String idleClip = registry.stateClipId(AnimationState.IDLE);
            this.activeClipId = idleClip;
            enqueueLocomotionClip(idleClip, 1.0f, 1.0f, false);
        } else {
            clearOverride();
        }
        this.poseDirty = true;
    }

    public void setOverrideState(AnimationState state) {
        overrides.setState(state, targetState, transitionQueue, registry);
    }

    public void setOverrideStateImmediate(AnimationState state) {
        overrides.setStateImmediate(state, transitionQueue);
    }

    public AnimationState getOverrideState() {
        return overrides.overrideState();
    }

    public boolean isPlayingTransition() {
        return transitionQueue.isPlaying();
    }

    public String getActiveTransitionClipId() {
        return transitionQueue.activeClipId();
    }

    public String getActiveTransitionDisplayName() {
        return transitionQueue.activeDisplayName();
    }

    public void setOverrideTPose() {
        overrides.setTPose(transitionQueue);
    }

    public boolean setOverrideClip(String clipId) {
        if (clipId == null || clipId.isBlank()) {
            return false;
        }
        String target = clipId.trim().toLowerCase(Locale.ROOT);
        for (AnimationClipEntry entry : availableClips) {
            if (entry.clipId().equalsIgnoreCase(target)) {
                setOverrideClip(entry);
                return true;
            }
        }
        return false;
    }

    public void setOverrideClip(AnimationClipEntry clip) {
        overrides.setClip(clip, skeleton, transitionQueue);
    }

    public AnimationClipEntry getOverrideClip() {
        return overrides.overrideClip();
    }

    public boolean isOverridePaused() {
        return overrides.isPaused();
    }

    public void setOverridePaused(boolean paused) {
        overrides.setPaused(paused);
    }

    public boolean isOverrideLooping() {
        return overrides.isLooping();
    }

    public void setOverrideLooping(boolean looping) {
        overrides.setLooping(looping);
    }

    public float getOverridePlaybackSpeed() {
        return overrides.playbackSpeed();
    }

    public void setOverridePlaybackSpeed(float speed) {
        overrides.setPlaybackSpeed(speed);
    }

    public double getOverrideTime() {
        return overrides.time(transitionQueue);
    }

    public void setOverrideTime(double timeSeconds) {
        overrides.setTime(timeSeconds, transitionQueue, registry);
    }

    public float getActiveOverrideDurationSeconds() {
        return overrides.activeDurationSeconds(transitionQueue, registry);
    }

    public boolean isCancelOverrideOnMove() {
        return overrides.isCancelOnMove();
    }

    public void setCancelOverrideOnMove(boolean cancelOnMove) {
        overrides.setCancelOnMove(cancelOnMove);
    }

    // -------------------------------------------------------------------------
    // Update, Overlays & Pose Evaluation
    // -------------------------------------------------------------------------

    public void update(float dt, int movementFlags, float horizontalSpeed) {
        update(dt, movementFlags, horizontalSpeed, this.strafeDirection);
    }

    public void update(float dt, int movementFlags, float horizontalSpeed, StrafeDirection direction) {
        this.poseDirty = true;
        this.strafeDirection = direction != null ? direction : StrafeDirection.NONE;
        if (overrides.updatePlayback(dt, movementFlags, horizontalSpeed, transitionQueue, registry)) {
            return;
        }

        updateMoveRatio(horizontalSpeed);
        AnimationState desired = resolveDesiredState(movementFlags, moveRatio);
        String desiredClipId = resolveEffectiveClipId(desired, this.strafeDirection);
        applyDesiredStateChange(desired, desiredClipId);
        advancePlayback(dt, desired);
    }

    public boolean playOverlay(String clipId) {
        return playOverlay(clipId, MotionRegion.OVERLAY, BLEND_TICKS);
    }

    public boolean playOverlay(String clipId, MotionRegion region, float blendTicks) {
        Map<Integer, SkeletonAnimationResource> chunks = registry.regionsForClip(clipId);
        if (chunks.isEmpty()) {
            return false;
        }
        MotionRegion targetRegion = (region != null && region.isOverlay()) ? region : MotionRegion.OVERLAY;
        float blend = blendTicks > 0.0f ? blendTicks : BLEND_TICKS;
        boolean queued = regionQueue.enqueueOverlay(
                targetRegion, chunks.values(), EnqueueOptions.oneShot(1.0f, blend, blend));
        this.poseDirty |= queued;
        return queued;
    }

    public boolean playJump() {
        Map<Integer, SkeletonAnimationResource> chunks = registry.regionsForClip("jmp");
        if (chunks.isEmpty()) {
            return false;
        }
        regionQueue.enqueueBodyMotion(chunks, EnqueueOptions.oneShot(1.0f, 4.0f, 8.0f));
        this.poseDirty = true;
        return true;
    }

    private void updateMoveRatio(float horizontalSpeed) {
        if (horizontalSpeed < 1e-4f) {
            moveRatio = 0.0f;
        } else {
            float r = horizontalSpeed / SPEED_BASE;
            moveRatio = Math.min(3.0f, r * 0.25f + moveRatio * 0.75f);
        }
    }

    private String resolveEffectiveClipId(AnimationState desired, StrafeDirection direction) {
        String baseClip = registry.stateClipId(desired);
        if ((desired == AnimationState.WALK || desired == AnimationState.RUN) && direction != null && direction.clipPrefix() != null) {
            String strafeClip = direction.clipPrefix();
            if (!registry.regionsForClip(strafeClip).isEmpty()) {
                return strafeClip;
            }
        }
        return baseClip;
    }

    private void applyDesiredStateChange(AnimationState desired, String desiredClipId) {
        if (desired == targetState && Objects.equals(desiredClipId, activeClipId)) {
            return;
        }
        AnimationState prev = targetState;
        if (desired == AnimationState.WALK || desired == AnimationState.RUN) {
            transitionQueue.clear();
            if (prev == AnimationState.REST || prev == AnimationState.SIT || prev == AnimationState.DEAD) {
                TransitionClip exit = registry.exitTransitions().get(prev);
                if (exit != null) {
                    transitionQueue.setSingle(exit);
                }
            }
        } else if (desired != prev) {
            transitionQueue.enqueue(prev, desired, registry.exitTransitions(), registry.enterTransitions());
        }

        boolean carry = isCyclicLocomotion(prev, activeClipId) && isCyclicLocomotion(desired, desiredClipId);
        float blendTicks = transitionDuration * MotionRegionQueue.TICKS_PER_SECOND;
        float rate = computePlaybackRate(desired);
        enqueueLocomotionClip(desiredClipId, rate, blendTicks, carry);

        if (getBlendWeight() >= 1.0f) {
            currentState = prev;
        }
        targetState = desired;
        activeClipId = desiredClipId;
    }

    private void advancePlayback(float dt, AnimationState desired) {
        if (transitionQueue.isPlaying()) {
            if (dt > 0.0f && transitionQueue.advance(dt)) {
                currentState = targetState;
            }
            return;
        }
        regionQueue.setPlaybackRate(computePlaybackRate(desired));
        if (dt > 0.0f) {
            regionQueue.tickSeconds(dt);
            if (!isTransitioning()) {
                currentState = targetState;
            }
        }
    }

    private float computePlaybackRate(AnimationState state) {
        if (state == AnimationState.RUN) {
            return Math.max(0.5f, Math.min(2.0f, moveRatio));
        }
        if (state == AnimationState.WALK) {
            return Math.max(0.5f, Math.min(2.0f, moveRatio * 3.0f));
        }
        return 1.0f;
    }

    private void enqueueLocomotionClip(String clipId, float rate, float blendTicks, boolean carry) {
        Map<Integer, SkeletonAnimationResource> chunks = registry.regionsForClip(clipId);
        if (!chunks.isEmpty()) {
            regionQueue.enqueueBodyMotion(chunks, EnqueueOptions.looping(rate, blendTicks, carry));
        }
    }

    private static boolean isCyclicLocomotion(AnimationState state, String clipId) {
        if (state == AnimationState.WALK || state == AnimationState.RUN) {
            return true;
        }
        return "mvb".equals(clipId) || "mvl".equals(clipId) || "mvr".equals(clipId);
    }

    public AnimationState resolveDesiredState(int movementFlags, float ratio) {
        if ((movementFlags & MovementFlags.RESTING) != 0) {
            return AnimationState.REST;
        }
        if (ratio > (1.0f / 3.0f)) {
            return (ratio * 3.0f <= 1.5f) ? AnimationState.WALK : AnimationState.RUN;
        }
        if (ratio > 1e-4f) {
            return AnimationState.WALK;
        }
        if ((movementFlags & MovementFlags.ENGAGED) != 0) {
            return AnimationState.COMBAT;
        }
        return AnimationState.IDLE;
    }

    public Matrix4f[] computePoseMatrices() {
        if (overrides.mode() != AnimationOverrideMode.AUTO) {
            this.cachedPose = null;
            this.poseDirty = true;
            return overrides.computePoseMatrices(transitionQueue, registry, tPose);
        }
        if (!poseDirty && cachedPose != null) {
            return cachedPose;
        }
        Matrix4f[] transPose = transitionQueue.computeActivePoseMatrices();
        Matrix4f[] computed;
        if (transPose != null) {
            computed = transPose;
        } else if (poseAnimator == null) {
            computed = tPose;
        } else {
            computed = poseAnimator.computePoseMatrices(regionQueue.snapshot(), layerBlender);
        }
        this.cachedPose = computed;
        this.poseDirty = false;
        return computed;
    }
}
