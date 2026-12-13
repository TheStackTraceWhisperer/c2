package com.ffxi.viewer;

import com.example.common.protocol.MovementFlags;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.model.SkeletonResource;
import com.ffxi.viewer.LocomotionTransitionQueue.TransitionClip;
import com.ffxi.viewer.MotionRegionQueue.EnqueueOptions;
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
public final class AuthenticLocomotionController {

    public enum State {
        IDLE,
        WALK,
        RUN,
        REST,
        SIT,
        DEAD,
        COMBAT,
        JUMP
    }

    public enum OverrideMode {
        AUTO,
        STATE,
        T_POSE,
        CLIP
    }

    public enum ClipCategory {
        LOCOMOTION,
        SIT_REST,
        EMOTE,
        OTHER
    }

    public record AnimationClipEntry(
            String clipId,
            String displayName,
            ClipCategory category,
            SkeletonAnimationResource lower,
            SkeletonAnimationResource upper,
            float durationSeconds,
            Map<Integer, SkeletonAnimationResource> regions
    ) {
        public AnimationClipEntry {
            regions = (regions == null || regions.isEmpty())
                    ? Map.of()
                    : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(regions));
        }

        public AnimationClipEntry(
                String clipId,
                String displayName,
                ClipCategory category,
                SkeletonAnimationResource lower,
                SkeletonAnimationResource upper,
                float durationSeconds
        ) {
            this(clipId, displayName, category, lower, upper, durationSeconds, defaultRegions(lower, upper));
        }

        public SkeletonAnimationResource region(int regionIndex) {
            return regions.get(regionIndex);
        }

        private static Map<Integer, SkeletonAnimationResource> defaultRegions(
                SkeletonAnimationResource lower,
                SkeletonAnimationResource upper
        ) {
            Map<Integer, SkeletonAnimationResource> map = new java.util.LinkedHashMap<>();
            if (lower != null) {
                map.put(0, lower);
            }
            if (upper != null) {
                map.put(1, upper);
            }
            return map;
        }
    }

    /** Authentic FFXI motion transition blend duration: 16 client ticks at 60 Hz (~267ms). */
    public static final float BLEND_TICKS = MotionRegionQueue.DEFAULT_BLEND_TICKS;
    public static final float DEFAULT_TRANSITION_DURATION = BLEND_TICKS / MotionRegionQueue.TICKS_PER_SECOND;

    /** Authentic baseline player speed in Vana'diel units per second (SpeedBase 50 * 0.1). */
    public static final float SPEED_BASE = 5.0f;

    public static final float MIN_OVERRIDE_SPEED = 0.1f;
    public static final float MAX_OVERRIDE_SPEED = 2.0f;

    private final SkeletonResource skeleton;
    private final List<SkeletonAnimationResource> baseSlot0Animations;
    private final List<SkeletonAnimationResource> baseSlot1Animations;
    private final LocomotionStateRegistry registry;
    private final LocomotionTransitionQueue transitionQueue = new LocomotionTransitionQueue();
    private final LocomotionOverrideController overrides = new LocomotionOverrideController();
    private final MotionRegionQueue regionQueue = new MotionRegionQueue();
    private final MotionLayerBlender layerBlender = new MotionLayerBlender();
    private final CharacterAnimator poseAnimator;
    private final Matrix4f[] tPose;

    private List<SkeletonAnimationResource> extraAnimations = List.of();
    private List<AnimationClipEntry> availableClips = List.of();

    private State currentState = State.IDLE;
    private State targetState = State.IDLE;
    private String activeClipId;
    private StrafeDirection strafeDirection = StrafeDirection.NONE;
    private float transitionDuration = DEFAULT_TRANSITION_DURATION;
    private float moveRatio;
    private Matrix4f[] cachedPose;
    private boolean poseDirty = true;

    public AuthenticLocomotionController(
            SkeletonResource skeleton,
            List<SkeletonAnimationResource> slot0Animations,
            List<SkeletonAnimationResource> slot1Animations
    ) {
        this.skeleton = skeleton;
        this.baseSlot0Animations = slot0Animations != null ? List.copyOf(slot0Animations) : List.of();
        this.baseSlot1Animations = slot1Animations != null ? List.copyOf(slot1Animations) : List.of();
        this.registry = new LocomotionStateRegistry(skeleton, this.baseSlot0Animations, this.baseSlot1Animations);
        this.poseAnimator = skeleton != null ? new CharacterAnimator(skeleton, null, null) : null;
        this.tPose = this.poseAnimator != null ? this.poseAnimator.computeTPoseMatrices() : new Matrix4f[0];
        this.availableClips = LocomotionClipCatalog.buildAvailableClips(
                this.baseSlot0Animations, this.baseSlot1Animations, this.extraAnimations);

        String idleClip = registry.stateClipId(State.IDLE);
        this.activeClipId = idleClip;
        enqueueLocomotionClip(idleClip, 1.0f, 1.0f, false);
    }

    public void setTransitionDuration(float duration) {
        this.transitionDuration = Math.max(0.01f, duration);
    }

    public State getCurrentState() {
        return currentState;
    }

    public State getTargetState() {
        return targetState;
    }

    public boolean isTransitioning() {
        return getBlendWeight() < 1.0f && currentState != targetState;
    }

    public float getBlendWeight() {
        return regionQueue.regionEntryCount(MotionRegionQueue.REGION_LOWER) > 0
                ? regionQueue.latestWeight(MotionRegionQueue.REGION_LOWER)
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
        this.availableClips = LocomotionClipCatalog.buildAvailableClips(
                baseSlot0Animations, baseSlot1Animations, this.extraAnimations);
        this.poseDirty = true;
    }

    public List<AnimationClipEntry> getAvailableClips() {
        return availableClips;
    }

    public OverrideMode getOverrideMode() {
        return overrides.mode();
    }

    public void clearOverride() {
        overrides.clear(transitionQueue);
    }

    public void transitionToAuto() {
        if (overrides.mode() == OverrideMode.STATE) {
            State prev = overrides.overrideState();
            overrides.clear(transitionQueue);
            this.currentState = prev;
            this.targetState = State.IDLE;
            transitionQueue.enqueue(prev, State.IDLE, registry.exitTransitions(), registry.enterTransitions());
            String idleClip = registry.stateClipId(State.IDLE);
            this.activeClipId = idleClip;
            enqueueLocomotionClip(idleClip, 1.0f, 1.0f, false);
        } else {
            clearOverride();
        }
        this.poseDirty = true;
    }

    public void setOverrideState(State state) {
        overrides.setState(state, targetState, transitionQueue, registry);
    }

    public void setOverrideStateImmediate(State state) {
        overrides.setStateImmediate(state, transitionQueue);
    }

    public State getOverrideState() {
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
        State desired = resolveDesiredState(movementFlags, moveRatio);
        String desiredClipId = resolveEffectiveClipId(desired, this.strafeDirection);
        applyDesiredStateChange(desired, desiredClipId);
        advancePlayback(dt, desired);
    }

    public boolean playOverlay(String clipId) {
        return playOverlay(clipId, MotionRegionQueue.REGION_OVERLAY, BLEND_TICKS);
    }

    public boolean playOverlay(String clipId, int region, float blendTicks) {
        Map<Integer, SkeletonAnimationResource> chunks = registry.regionsForClip(clipId);
        if (chunks.isEmpty()) {
            return false;
        }
        int clampedRegion = Math.clamp(region, MotionRegionQueue.REGION_OVERLAY, MotionRegionQueue.REGION_OVERLAY_TALK);
        float blend = blendTicks > 0.0f ? blendTicks : BLEND_TICKS;
        regionQueue.enqueueMotion(chunks, clampedRegion, EnqueueOptions.oneShot(1.0f, blend, blend));
        this.poseDirty = true;
        return true;
    }

    public boolean playJump() {
        Map<Integer, SkeletonAnimationResource> chunks = registry.regionsForClip("jmp");
        if (chunks.isEmpty()) {
            return false;
        }
        regionQueue.enqueueMotion(chunks, MotionRegionQueue.REGION_LOWER, EnqueueOptions.oneShot(1.0f, 4.0f, 8.0f));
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

    private String resolveEffectiveClipId(State desired, StrafeDirection direction) {
        String baseClip = registry.stateClipId(desired);
        if ((desired == State.WALK || desired == State.RUN) && direction != null && direction.clipPrefix() != null) {
            String strafeClip = direction.clipPrefix();
            if (!registry.regionsForClip(strafeClip).isEmpty()) {
                return strafeClip;
            }
        }
        return baseClip;
    }

    private void applyDesiredStateChange(State desired, String desiredClipId) {
        if (desired == targetState && Objects.equals(desiredClipId, activeClipId)) {
            return;
        }
        State prev = targetState;
        if (desired == State.WALK || desired == State.RUN) {
            transitionQueue.clear();
            if (prev == State.REST || prev == State.SIT || prev == State.DEAD) {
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

    private void advancePlayback(float dt, State desired) {
        if (transitionQueue.isPlaying()) {
            if (dt > 0.0f && transitionQueue.advance(dt)) {
                currentState = targetState;
            }
            return;
        }
        regionQueue.setRate(computePlaybackRate(desired));
        if (dt > 0.0f) {
            regionQueue.tickSeconds(dt);
            if (!isTransitioning()) {
                currentState = targetState;
            }
        }
    }

    private float computePlaybackRate(State state) {
        if (state == State.RUN) {
            return Math.max(0.5f, Math.min(2.0f, moveRatio));
        }
        if (state == State.WALK) {
            return Math.max(0.5f, Math.min(2.0f, moveRatio * 3.0f));
        }
        return 1.0f;
    }

    private void enqueueLocomotionClip(String clipId, float rate, float blendTicks, boolean carry) {
        Map<Integer, SkeletonAnimationResource> chunks = registry.regionsForClip(clipId);
        if (!chunks.isEmpty()) {
            regionQueue.enqueueMotion(
                    chunks,
                    MotionRegionQueue.REGION_LOWER,
                    EnqueueOptions.status(rate, blendTicks, carry)
            );
        }
    }

    private static boolean isCyclicLocomotion(State state, String clipId) {
        if (state == State.WALK || state == State.RUN) {
            return true;
        }
        return "mvb".equals(clipId) || "mvl".equals(clipId) || "mvr".equals(clipId);
    }

    public State resolveDesiredState(int movementFlags, float ratio) {
        if ((movementFlags & MovementFlags.RESTING) != 0) {
            return State.REST;
        }
        if (ratio > (1.0f / 3.0f)) {
            return (ratio * 3.0f <= 1.5f) ? State.WALK : State.RUN;
        }
        if (ratio > 1e-4f) {
            return State.WALK;
        }
        if ((movementFlags & MovementFlags.ENGAGED) != 0) {
            return State.COMBAT;
        }
        return State.IDLE;
    }

    public Matrix4f[] computePoseMatrices() {
        if (overrides.mode() != OverrideMode.AUTO) {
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
