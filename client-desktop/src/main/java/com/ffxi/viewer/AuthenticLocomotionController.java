package com.ffxi.viewer;

import com.example.common.protocol.MovementFlags;
import com.ffxi.model.JointAnimation;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.model.SkeletonResource;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Authentic retail FFXI character locomotion and posture controller.
 * Drives skeletal pose evaluation using authentic retail motion DAT animations,
 * supporting dual-slot upper/lower body layering, smooth dual-state cross-fading,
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
        COMBAT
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
            float durationSeconds
    ) {
    }

    /** Authentic FFXI motion transition blend duration: 16 client ticks at 60 Hz (~267ms) matching vana-client motion.rs */
    public static final float BLEND_TICKS = 16.0f;
    public static final float DEFAULT_TRANSITION_DURATION = BLEND_TICKS / 60.0f; // ~0.2667s

    /** Authentic baseline player speed in Vana'diel units per second (SpeedBase 50 * 0.1) */
    public static final float SPEED_BASE = 5.0f;

    public static final float MIN_OVERRIDE_SPEED = 0.1f;
    public static final float MAX_OVERRIDE_SPEED = 2.0f;

    private static final int MOVEMENT_DIRECTION_MASK =
            MovementFlags.FORWARD
                    | MovementFlags.BACKWARD
                    | MovementFlags.STRAFE_LEFT
                    | MovementFlags.STRAFE_RIGHT;

    private record ClipMeta(String displayName, ClipCategory category) {
    }

    private record ClipPair(String clipId, SkeletonAnimationResource lower, SkeletonAnimationResource upper) {
    }

    private record TransitionClip(String clipId, String displayName, CharacterAnimator animator, float durationSeconds) {
    }

    private static final Map<String, ClipMeta> KNOWN_CLIP_META = buildKnownClipMeta();

    private final SkeletonResource skeleton;
    private final List<SkeletonAnimationResource> baseSlot0Animations;
    private final List<SkeletonAnimationResource> baseSlot1Animations;
    private final Map<State, CharacterAnimator> animators = new EnumMap<>(State.class);
    private final Map<State, String> stateClipIds = new EnumMap<>(State.class);
    private final Map<State, Float> stateDurations = new EnumMap<>(State.class);
    private final Map<State, Double> stateOneShotHoldTimes = new EnumMap<>(State.class);
    private final Map<State, TransitionClip> enterTransitions = new EnumMap<>(State.class);
    private final Map<State, TransitionClip> exitTransitions = new EnumMap<>(State.class);
    private final Matrix4f[] tPose;

    private List<SkeletonAnimationResource> extraAnimations = List.of();
    private List<AnimationClipEntry> availableClips = List.of();

    private State currentState = State.IDLE;
    private State targetState = State.IDLE;

    private float blendWeight = 1.0f; // 1.0 = fully in targetState (or currentState when not transitioning)
    private float transitionDuration = DEFAULT_TRANSITION_DURATION;
    private float moveRatio = 0.0f;
    private double currentTime = 0.0;
    private double targetTime = 0.0;

    // Transition clip queue for enter/exit motion sequencing (e.g., idle -> rx0 -> rx1 -> rx2 -> idle)
    private final ArrayDeque<TransitionClip> transitionQueue = new ArrayDeque<>();
    private TransitionClip activeTransition = null;
    private double transitionTime = 0.0;

    // Non-destructive debug override state
    private OverrideMode overrideMode = OverrideMode.AUTO;
    private State overrideState = State.IDLE;
    private AnimationClipEntry overrideClip = null;
    private CharacterAnimator overrideClipAnimator = null;
    private boolean overridePaused = false;
    private boolean overrideLooping = true;
    private float overridePlaybackSpeed = 1.0f;
    private double overrideTime = 0.0;
    private boolean cancelOverrideOnMove = true;

    public AuthenticLocomotionController(
            SkeletonResource skeleton,
            List<SkeletonAnimationResource> slot0Animations,
            List<SkeletonAnimationResource> slot1Animations
    ) {
        this.skeleton = skeleton;
        this.baseSlot0Animations = slot0Animations != null ? List.copyOf(slot0Animations) : List.of();
        this.baseSlot1Animations = slot1Animations != null ? List.copyOf(slot1Animations) : List.of();

        if (skeleton != null) {
            CharacterAnimator baseAnimator = new CharacterAnimator(skeleton, null, null);
            this.tPose = baseAnimator.computeTPoseMatrices();
        } else {
            this.tPose = new Matrix4f[0];
        }

        if (skeleton != null) {
            registerStateAnimator(State.IDLE, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "idl", "idle");
            registerStateAnimator(State.WALK, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "wlk", "walk");
            registerStateAnimator(State.RUN, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "run");
            registerStateAnimator(State.REST, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "rx1", "si1", "rx0", "si0", "rest", "sit");
            registerStateAnimator(State.SIT, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "si1", "si0", "rx1", "sit", "rest");
            registerStateAnimator(State.DEAD, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "cor", "ded", "die", "death");
            registerStateAnimator(State.COMBAT, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "btl", "atk", "com");

            registerEnterTransition(State.REST, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "Rest / Heal Start", "rx0");
            registerExitTransition(State.REST, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "Stand Up (Rest)", "rx2");
            registerEnterTransition(State.SIT, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "Sit Down", "si0");
            registerExitTransition(State.SIT, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "Stand Up (Sit)", "si2");
            registerEnterTransition(State.DEAD, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "KO / Fall", "ded");
            registerExitTransition(State.DEAD, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "Raise / Stand Up", "std");
            registerEnterTransition(State.COMBAT, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "Draw Weapon", "ina", "ind", "inb", "in0");
            registerExitTransition(State.COMBAT, skeleton, this.baseSlot0Animations, this.baseSlot1Animations, "Sheathe Weapon", "ota", "otd", "otb", "ot0");
        }

        // Fallbacks if specific animations are missing in the DAT
        CharacterAnimator idleAnim = animators.get(State.IDLE);
        float idleDuration = stateDurations.getOrDefault(State.IDLE, 0.0f);
        double idleHold = stateOneShotHoldTimes.getOrDefault(State.IDLE, 0.0);
        if (idleAnim == null && skeleton != null && !this.baseSlot0Animations.isEmpty()) {
            SkeletonAnimationResource s0 = this.baseSlot0Animations.getFirst();
            SkeletonAnimationResource s1 = !this.baseSlot1Animations.isEmpty() ? this.baseSlot1Animations.getFirst() : null;
            idleAnim = new CharacterAnimator(skeleton, s0, s1);
            idleDuration = computeClipDuration(s0, s1);
            idleHold = computeOneShotHoldTime(s0, s1);
            animators.put(State.IDLE, idleAnim);
            stateDurations.put(State.IDLE, idleDuration);
            stateOneShotHoldTimes.put(State.IDLE, idleHold);
        }

        if (!animators.containsKey(State.WALK)) {
            animators.put(State.WALK, animators.getOrDefault(State.RUN, idleAnim));
            stateDurations.put(State.WALK, stateDurations.getOrDefault(State.RUN, idleDuration));
            stateOneShotHoldTimes.put(State.WALK, stateOneShotHoldTimes.getOrDefault(State.RUN, idleHold));
        }
        if (!animators.containsKey(State.RUN)) {
            animators.put(State.RUN, animators.getOrDefault(State.WALK, idleAnim));
            stateDurations.put(State.RUN, stateDurations.getOrDefault(State.WALK, idleDuration));
            stateOneShotHoldTimes.put(State.RUN, stateOneShotHoldTimes.getOrDefault(State.WALK, idleHold));
        }
        if (!animators.containsKey(State.REST)) {
            animators.put(State.REST, idleAnim);
            stateDurations.put(State.REST, idleDuration);
            stateOneShotHoldTimes.put(State.REST, idleHold);
        }
        if (!animators.containsKey(State.SIT)) {
            animators.put(State.SIT, animators.getOrDefault(State.REST, idleAnim));
            stateDurations.put(State.SIT, stateDurations.getOrDefault(State.REST, idleDuration));
            stateOneShotHoldTimes.put(State.SIT, stateOneShotHoldTimes.getOrDefault(State.REST, idleHold));
        }
        if (!animators.containsKey(State.DEAD)) {
            animators.put(State.DEAD, idleAnim);
            stateDurations.put(State.DEAD, idleDuration);
            stateOneShotHoldTimes.put(State.DEAD, idleHold);
        }
        if (!animators.containsKey(State.COMBAT)) {
            animators.put(State.COMBAT, idleAnim);
            stateDurations.put(State.COMBAT, idleDuration);
            stateOneShotHoldTimes.put(State.COMBAT, idleHold);
        }

        rebuildAvailableClips();
    }

    private void registerStateAnimator(
            State state,
            SkeletonResource skeleton,
            List<SkeletonAnimationResource> slot0,
            List<SkeletonAnimationResource> slot1,
            String... prefixes
    ) {
        ClipPair pair = findClipPair(slot0, slot1, prefixes);
        if (pair != null) {
            animators.put(state, new CharacterAnimator(skeleton, pair.lower(), pair.upper()));
            stateClipIds.put(state, pair.clipId());
            stateDurations.put(state, computeClipDuration(pair.lower(), pair.upper()));
            stateOneShotHoldTimes.put(state, computeOneShotHoldTime(pair.lower(), pair.upper()));
        }
    }

    private void registerEnterTransition(
            State state,
            SkeletonResource skeleton,
            List<SkeletonAnimationResource> slot0,
            List<SkeletonAnimationResource> slot1,
            String displayName,
            String... prefixes
    ) {
        ClipPair pair = findClipPair(slot0, slot1, prefixes);
        if (pair != null && !pair.clipId().equals(stateClipIds.get(state))) {
            float dur = computeClipDuration(pair.lower(), pair.upper());
            if (dur > 0.0f) {
                enterTransitions.put(state, new TransitionClip(
                        pair.clipId(),
                        displayName,
                        new CharacterAnimator(skeleton, pair.lower(), pair.upper()),
                        dur
                ));
            }
        }
    }

    private void registerExitTransition(
            State state,
            SkeletonResource skeleton,
            List<SkeletonAnimationResource> slot0,
            List<SkeletonAnimationResource> slot1,
            String displayName,
            String... prefixes
    ) {
        ClipPair pair = findClipPair(slot0, slot1, prefixes);
        if (pair != null && !pair.clipId().equals(stateClipIds.get(state))) {
            float dur = computeClipDuration(pair.lower(), pair.upper());
            if (dur > 0.0f) {
                exitTransitions.put(state, new TransitionClip(
                        pair.clipId(),
                        displayName,
                        new CharacterAnimator(skeleton, pair.lower(), pair.upper()),
                        dur
                ));
            }
        }
    }

    private static ClipPair findClipPair(
            List<SkeletonAnimationResource> slot0,
            List<SkeletonAnimationResource> slot1,
            String... prefixes
    ) {
        for (String prefix : prefixes) {
            String p = prefix.toLowerCase(Locale.ROOT);
            SkeletonAnimationResource lower = findExactAnim(slot0, p + "0");
            if (lower == null) {
                lower = findExactAnim(slot1, p + "0");
            }
            SkeletonAnimationResource upper = findExactAnim(slot1, p + "1");
            if (upper == null) {
                upper = findExactAnim(slot0, p + "1");
            }
            if (lower != null || upper != null) {
                return new ClipPair(p, lower, upper);
            }

            SkeletonAnimationResource fallbackLower = findAnim(slot0, p);
            SkeletonAnimationResource fallbackUpper = findAnim(slot1, p);
            if (fallbackUpper == null && fallbackLower != null && slot0 != null) {
                String s0Id = fallbackLower.sectionId().trim().toLowerCase(Locale.ROOT);
                String upperName = s0Id.endsWith("0") ? s0Id.substring(0, s0Id.length() - 1) + "1" : null;
                if (upperName != null) {
                    fallbackUpper = findExactAnim(slot0, upperName);
                }
            }
            if (fallbackLower != null) {
                String clipId = fallbackLower.sectionId() != null
                        ? fallbackLower.sectionId().trim().toLowerCase(Locale.ROOT)
                        : p;
                return new ClipPair(clipId, fallbackLower, fallbackUpper);
            }
        }
        return null;
    }

    private static SkeletonAnimationResource findExactAnim(List<SkeletonAnimationResource> anims, String exactId) {
        if (anims == null || exactId == null) {
            return null;
        }
        for (SkeletonAnimationResource a : anims) {
            if (a != null && a.sectionId() != null
                    && a.sectionId().trim().equalsIgnoreCase(exactId)) {
                return a;
            }
        }
        return null;
    }

    private static SkeletonAnimationResource findAnim(List<SkeletonAnimationResource> anims, String... prefixes) {
        if (anims == null) return null;
        for (String prefix : prefixes) {
            String p = prefix.toLowerCase(Locale.ROOT);
            for (SkeletonAnimationResource a : anims) {
                String id = a.sectionId().trim().toLowerCase(Locale.ROOT);
                if (id.startsWith(p)) {
                    return a;
                }
            }
        }
        return null;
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
        return blendWeight < 1.0f && currentState != targetState;
    }

    public float getBlendWeight() {
        return blendWeight;
    }

    // -------------------------------------------------------------------------
    // Debug Animation / State / Emote Override API
    // -------------------------------------------------------------------------

    /**
     * Attaches lazily loaded extra animations (such as retail race emote DATs) and rebuilds
     * the auto-paired clip catalog returned by {@link #getAvailableClips()}.
     */
    public void setExtraAnimations(List<SkeletonAnimationResource> extraAnimations) {
        this.extraAnimations = extraAnimations != null ? List.copyOf(extraAnimations) : List.of();
        rebuildAvailableClips();
    }

    /**
     * Returns all available animation clips from base locomotion DATs and any attached extra/emote DATs,
     * with {@code *0} (lower body) and {@code *1} (upper body) sections automatically paired.
     */
    public List<AnimationClipEntry> getAvailableClips() {
        return availableClips;
    }

    public OverrideMode getOverrideMode() {
        return overrideMode;
    }

    public void clearOverride() {
        clearTransitions();
        this.overrideMode = OverrideMode.AUTO;
        this.overridePaused = false;
    }

    /**
     * Switches from a forced debug {@link OverrideMode#STATE} back to {@link OverrideMode#AUTO}
     * while playing any exit transition (for example, standing up from Rest/Sit or sheathing weapon).
     */
    public void transitionToAuto() {
        if (overrideMode == OverrideMode.STATE) {
            State prev = this.overrideState;
            this.overrideMode = OverrideMode.AUTO;
            this.overridePaused = false;
            this.currentState = prev;
            this.targetState = State.IDLE;
            this.blendWeight = 1.0f;
            this.currentTime = 0.0;
            this.targetTime = 0.0;
            enqueueTransitions(prev, State.IDLE);
        } else {
            clearOverride();
        }
    }

    public void setOverrideState(State state) {
        State next = state != null ? state : State.IDLE;
        State prev = switch (overrideMode) {
            case STATE -> this.overrideState;
            case AUTO -> this.targetState;
            case T_POSE, CLIP -> State.IDLE;
        };
        if (overrideMode != OverrideMode.STATE || prev != next) {
            enqueueTransitions(prev, next);
        }
        this.overrideState = next;
        this.overrideMode = OverrideMode.STATE;
        this.overrideTime = 0.0;
    }

    /**
     * Immediately switches to {@code state} without playing enter/exit transition clips
     * (used when restoring an override across equipment hot-swaps).
     */
    public void setOverrideStateImmediate(State state) {
        clearTransitions();
        this.overrideState = state != null ? state : State.IDLE;
        this.overrideMode = OverrideMode.STATE;
        this.overrideTime = 0.0;
    }

    public State getOverrideState() {
        return overrideState;
    }

    public boolean isPlayingTransition() {
        return activeTransition != null;
    }

    public String getActiveTransitionClipId() {
        return activeTransition != null ? activeTransition.clipId() : null;
    }

    public String getActiveTransitionDisplayName() {
        return activeTransition != null ? activeTransition.displayName() : null;
    }

    public void setOverrideTPose() {
        clearTransitions();
        this.overrideMode = OverrideMode.T_POSE;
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
        clearTransitions();
        if (clip == null) {
            clearOverride();
            return;
        }
        this.overrideClip = clip;
        this.overrideClipAnimator = (skeleton != null)
                ? new CharacterAnimator(skeleton, clip.lower(), clip.upper())
                : null;
        this.overrideMode = OverrideMode.CLIP;
        this.overrideTime = 0.0;
    }

    public AnimationClipEntry getOverrideClip() {
        return overrideClip;
    }

    public boolean isOverridePaused() {
        return overridePaused;
    }

    public void setOverridePaused(boolean paused) {
        this.overridePaused = paused;
    }

    public boolean isOverrideLooping() {
        return overrideLooping;
    }

    public void setOverrideLooping(boolean looping) {
        this.overrideLooping = looping;
    }

    public float getOverridePlaybackSpeed() {
        return overridePlaybackSpeed;
    }

    public void setOverridePlaybackSpeed(float speed) {
        if (!Float.isFinite(speed)) {
            return;
        }
        this.overridePlaybackSpeed = Math.max(MIN_OVERRIDE_SPEED, Math.min(MAX_OVERRIDE_SPEED, speed));
    }

    public double getOverrideTime() {
        if (overrideMode == OverrideMode.STATE && activeTransition != null) {
            return transitionTime;
        }
        return overrideTime;
    }

    public void setOverrideTime(double timeSeconds) {
        if (!Double.isFinite(timeSeconds)) {
            return;
        }
        double clamped = Math.max(0.0, timeSeconds);
        if (overrideMode == OverrideMode.STATE && activeTransition != null) {
            float dur = activeTransition.durationSeconds();
            this.transitionTime = dur > 0.0f ? Math.min(clamped, dur) : 0.0;
            return;
        }
        double holdTime = getActiveOneShotHoldTimeSeconds();
        if (!overrideLooping && holdTime > 0.0) {
            clamped = Math.min(clamped, holdTime);
        }
        this.overrideTime = clamped;
    }

    public float getActiveOverrideDurationSeconds() {
        return switch (overrideMode) {
            case CLIP -> overrideClip != null ? overrideClip.durationSeconds() : 0.0f;
            case STATE -> activeTransition != null
                    ? activeTransition.durationSeconds()
                    : stateDurations.getOrDefault(overrideState, 0.0f);
            case AUTO, T_POSE -> 0.0f;
        };
    }

    private double getActiveOneShotHoldTimeSeconds() {
        return switch (overrideMode) {
            case CLIP -> overrideClip != null ? computeOneShotHoldTime(overrideClip.lower(), overrideClip.upper()) : 0.0;
            case STATE -> stateOneShotHoldTimes.getOrDefault(overrideState, 0.0);
            case AUTO, T_POSE -> 0.0;
        };
    }

    public boolean isCancelOverrideOnMove() {
        return cancelOverrideOnMove;
    }

    public void setCancelOverrideOnMove(boolean cancelOnMove) {
        this.cancelOverrideOnMove = cancelOnMove;
    }

    // -------------------------------------------------------------------------
    // Update & Pose Evaluation
    // -------------------------------------------------------------------------

    /**
     * Determines desired locomotion state based on movement flags and velocity,
     * advancing cross-fading blend progress and animation playback times.
     * Evaluates authentic move_ratio smoothing (0.25 new + 0.75 old) matching FFXiMain FUN_100c68f0.
     */
    public void update(float dt, int movementFlags, float horizontalSpeed) {
        if (overrideMode != OverrideMode.AUTO) {
            boolean moving = horizontalSpeed >= 1e-4f || (movementFlags & MOVEMENT_DIRECTION_MASK) != 0;
            if (cancelOverrideOnMove && moving) {
                clearOverride();
            } else {
                if (overrideMode == OverrideMode.T_POSE) {
                    return;
                }
                if (!overridePaused && dt > 0.0f) {
                    if (overrideMode == OverrideMode.STATE && activeTransition != null) {
                        advanceTransition(dt * overridePlaybackSpeed);
                        return;
                    }
                    overrideTime += dt * overridePlaybackSpeed;
                    if (!overrideLooping) {
                        double holdTime = getActiveOneShotHoldTimeSeconds();
                        if (holdTime > 0.0) {
                            overrideTime = Math.min(overrideTime, holdTime);
                        }
                    }
                }
                return;
            }
        }

        // Authentic movement ratio: stops below 1e-4 units, else smooths 0.25 new + 0.75 old, capped at 3.0
        if (horizontalSpeed < 1e-4f) {
            moveRatio = 0.0f;
        } else {
            float r = horizontalSpeed / SPEED_BASE;
            moveRatio = Math.min(3.0f, r * 0.25f + moveRatio * 0.75f);
        }

        State desired = resolveDesiredState(movementFlags, moveRatio);

        if (desired != targetState) {
            State prev = targetState;
            if (desired == State.WALK || desired == State.RUN) {
                clearTransitions();
                if (prev == State.REST || prev == State.SIT || prev == State.DEAD) {
                    TransitionClip exit = exitTransitions.get(prev);
                    if (exit != null) {
                        activeTransition = exit;
                    }
                }
            } else {
                enqueueTransitions(prev, desired);
            }
            if (blendWeight >= 1.0f) {
                currentState = prev;
                currentTime = targetTime;
            }
            targetState = desired;
            blendWeight = 0.0f;
            targetTime = 0.0;
        }

        if (activeTransition != null) {
            if (dt > 0.0f) {
                boolean finished = advanceTransition(dt);
                if (finished) {
                    currentState = targetState;
                    blendWeight = 1.0f;
                    currentTime = 0.0;
                    targetTime = 0.0;
                }
            }
            return;
        }

        if (blendWeight < 1.0f) {
            blendWeight = Math.min(1.0f, blendWeight + (dt / transitionDuration));
            if (blendWeight >= 1.0f) {
                currentState = targetState;
                currentTime = targetTime;
            }
        }

        // Playback speed scaling matching vana-client motion.rs choose() rate
        float speedMultiplier = 1.0f;
        if (targetState == State.RUN) {
            speedMultiplier = Math.max(0.5f, Math.min(2.0f, moveRatio));
        } else if (targetState == State.WALK) {
            speedMultiplier = Math.max(0.5f, Math.min(2.0f, moveRatio * 3.0f));
        }

        currentTime += dt * speedMultiplier;
        targetTime += dt * speedMultiplier;
    }

    private void clearTransitions() {
        transitionQueue.clear();
        activeTransition = null;
        transitionTime = 0.0;
    }

    private void enqueueTransitions(State fromState, State toState) {
        clearTransitions();
        if (fromState != null && fromState != toState) {
            TransitionClip exit = exitTransitions.get(fromState);
            if (exit != null) {
                transitionQueue.addLast(exit);
            }
            if (toState != null) {
                TransitionClip enter = enterTransitions.get(toState);
                if (enter != null) {
                    transitionQueue.addLast(enter);
                }
            }
        }
        activeTransition = transitionQueue.pollFirst();
        transitionTime = 0.0;
    }

    private boolean advanceTransition(double deltaSeconds) {
        if (activeTransition == null) {
            return true;
        }
        transitionTime += deltaSeconds;
        while (activeTransition != null) {
            float dur = activeTransition.durationSeconds();
            if (dur <= 0.0f || transitionTime >= dur) {
                double overflow = dur > 0.0f ? Math.max(0.0, transitionTime - dur) : 0.0;
                activeTransition = transitionQueue.pollFirst();
                if (activeTransition != null) {
                    transitionTime = overflow;
                } else {
                    transitionTime = 0.0;
                    overrideTime = 0.0;
                    return true;
                }
            } else {
                break;
            }
        }
        return false;
    }

    public State resolveDesiredState(int movementFlags, float ratio) {
        if ((movementFlags & MovementFlags.RESTING) != 0) {
            return State.REST;
        }

        // Authentic FFXI ratio thresholds from motion.rs:
        // if ratio > 1/3: if ratio * 3 <= 1.5 -> walk, else run.
        // else if ratio > 1e-4: walk. else: idle/combat stand.
        if (ratio > (1.0f / 3.0f)) {
            if (ratio * 3.0f <= 1.5f) {
                return State.WALK;
            } else {
                return State.RUN;
            }
        } else if (ratio > 1e-4f) {
            return State.WALK;
        }

        if ((movementFlags & MovementFlags.ENGAGED) != 0) {
            return State.COMBAT;
        }
        return State.IDLE;
    }

    /**
     * Computes the current world-space joint matrices for uploading to CharacterShader.
     * Evaluates active debug override or smooth cross-fading when transitioning between live states.
     */
    public Matrix4f[] computePoseMatrices() {
        return switch (overrideMode) {
            case T_POSE -> tPose;
            case STATE -> {
                if (activeTransition != null) {
                    yield activeTransition.animator().computePoseMatrices(transitionTime, false);
                }
                CharacterAnimator forced = animators.get(overrideState);
                yield forced != null ? forced.computePoseMatrices(overrideTime, overrideLooping) : tPose;
            }
            case CLIP -> overrideClipAnimator != null
                    ? overrideClipAnimator.computePoseMatrices(overrideTime, overrideLooping)
                    : tPose;
            case AUTO -> activeTransition != null
                    ? activeTransition.animator().computePoseMatrices(transitionTime, false)
                    : computeAutoPoseMatrices();
        };
    }

    private Matrix4f[] computeAutoPoseMatrices() {
        CharacterAnimator curr = animators.get(currentState);
        CharacterAnimator target = animators.get(targetState);

        if (target == null && curr == null) {
            return tPose;
        }
        if (target == null) {
            return curr.computePoseMatrices(currentTime);
        }
        if (curr == null || blendWeight >= 1.0f || curr == target) {
            return target.computePoseMatrices(targetTime);
        }

        return curr.computeBlendedPoseMatrices(target, currentTime, targetTime, blendWeight);
    }

    // -------------------------------------------------------------------------
    // Clip Pairing & Catalog
    // -------------------------------------------------------------------------

    private void rebuildAvailableClips() {
        Map<String, ClipAccumulator> byBase = new LinkedHashMap<>();
        ingestClips(baseSlot0Animations, byBase);
        ingestClips(baseSlot1Animations, byBase);
        ingestClips(extraAnimations, byBase);

        List<AnimationClipEntry> entries = new ArrayList<>(byBase.size());
        for (Map.Entry<String, ClipAccumulator> e : byBase.entrySet()) {
            String clipId = e.getKey();
            ClipAccumulator acc = e.getValue();
            ClipMeta meta = KNOWN_CLIP_META.get(clipId);
            String displayName = meta != null ? meta.displayName() : clipId.toUpperCase(Locale.ROOT);
            ClipCategory category = meta != null ? meta.category() : inferCategory(clipId);
            float duration = computeClipDuration(acc.lower, acc.upper);
            entries.add(new AnimationClipEntry(clipId, displayName, category, acc.lower, acc.upper, duration));
        }
        this.availableClips = Collections.unmodifiableList(entries);
    }

    private static void ingestClips(
            List<SkeletonAnimationResource> anims,
            Map<String, ClipAccumulator> byBase
    ) {
        if (anims == null) {
            return;
        }
        for (SkeletonAnimationResource anim : anims) {
            if (anim == null || anim.sectionId() == null) {
                continue;
            }
            String id = anim.sectionId().trim().toLowerCase(Locale.ROOT);
            if (id.isEmpty()) {
                continue;
            }
            if (id.length() >= 2 && (id.endsWith("0") || id.endsWith("1"))) {
                String base = id.substring(0, id.length() - 1);
                ClipAccumulator acc = byBase.computeIfAbsent(base, ignored -> new ClipAccumulator());
                if (id.endsWith("0")) {
                    if (acc.lower == null) {
                        acc.lower = anim;
                    }
                } else {
                    if (acc.upper == null) {
                        acc.upper = anim;
                    }
                }
            } else {
                ClipAccumulator acc = byBase.computeIfAbsent(id, ignored -> new ClipAccumulator());
                if (acc.lower == null) {
                    acc.lower = anim;
                }
            }
        }
    }

    private static float computeClipDuration(
            SkeletonAnimationResource lower,
            SkeletonAnimationResource upper
    ) {
        return Math.max(computeSingleDuration(lower), computeSingleDuration(upper));
    }

    private static float computeSingleDuration(SkeletonAnimationResource anim) {
        if (anim == null || anim.keyFrameDuration() <= 0.0f) {
            return 0.0f;
        }
        int maxFrames = resolveFrameCount(anim);
        if (maxFrames <= 1) {
            return 0.0f;
        }
        return (float) ((maxFrames - 1) / (30.0 * anim.keyFrameDuration()));
    }

    /**
     * Computes the playback timestamp corresponding to the last unique keyframe ({@code frameCount - 2})
     * so one-shot playback holds the final pose instead of interpolating back toward frame 0.
     */
    private static double computeOneShotHoldTime(
            SkeletonAnimationResource lower,
            SkeletonAnimationResource upper
    ) {
        return Math.max(computeSingleOneShotHoldTime(lower), computeSingleOneShotHoldTime(upper));
    }

    private static double computeSingleOneShotHoldTime(SkeletonAnimationResource anim) {
        if (anim == null || anim.keyFrameDuration() <= 0.0f) {
            return 0.0;
        }
        int maxFrames = resolveFrameCount(anim);
        if (maxFrames <= 2) {
            return 0.0;
        }
        return (maxFrames - 2) / (30.0 * anim.keyFrameDuration());
    }

    private static int resolveFrameCount(SkeletonAnimationResource anim) {
        int maxFrames = anim.frameCount();
        for (JointAnimation ja : anim.jointAnimations()) {
            if (ja != null && ja.frames().size() > maxFrames) {
                maxFrames = ja.frames().size();
            }
        }
        return maxFrames;
    }

    private static ClipCategory inferCategory(String clipId) {
        if (clipId.startsWith("si") || clipId.startsWith("rx") || clipId.startsWith("ce")) {
            return ClipCategory.SIT_REST;
        }
        if (clipId.startsWith("jb") || clipId.startsWith("xe") || clipId.startsWith("ye") || clipId.startsWith("dc")) {
            return ClipCategory.EMOTE;
        }
        return ClipCategory.OTHER;
    }

    private static Map<String, ClipMeta> buildKnownClipMeta() {
        Map<String, ClipMeta> m = new LinkedHashMap<>();
        // Locomotion
        m.put("idl", new ClipMeta("Idle", ClipCategory.LOCOMOTION));
        m.put("wlk", new ClipMeta("Walk", ClipCategory.LOCOMOTION));
        m.put("run", new ClipMeta("Run", ClipCategory.LOCOMOTION));
        m.put("mvb", new ClipMeta("Walk Backward", ClipCategory.LOCOMOTION));
        m.put("mvl", new ClipMeta("Strafe Left", ClipCategory.LOCOMOTION));
        m.put("mvr", new ClipMeta("Strafe Right", ClipCategory.LOCOMOTION));
        m.put("jmp", new ClipMeta("Jump", ClipCategory.LOCOMOTION));
        m.put("ded", new ClipMeta("KO / Dead", ClipCategory.LOCOMOTION));
        m.put("cor", new ClipMeta("Corpse", ClipCategory.LOCOMOTION));
        m.put("std", new ClipMeta("Raise / Stand Up", ClipCategory.LOCOMOTION));
        m.put("btl", new ClipMeta("Battle Stance", ClipCategory.LOCOMOTION));
        m.put("ina", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("inb", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("inc", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("ind", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("in0", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("ota", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("otb", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("otc", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("otd", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("ot0", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("at0", new ClipMeta("Attack 1", ClipCategory.LOCOMOTION));
        m.put("at1", new ClipMeta("Attack 2", ClipCategory.LOCOMOTION));
        m.put("at2", new ClipMeta("Attack 3", ClipCategory.LOCOMOTION));
        m.put("cm0", new ClipMeta("Job Ability 1", ClipCategory.EMOTE));
        m.put("cm1", new ClipMeta("Job Ability 2", ClipCategory.EMOTE));
        // Sit & Rest
        m.put("si0", new ClipMeta("Sit Down", ClipCategory.SIT_REST));
        m.put("si1", new ClipMeta("Sitting", ClipCategory.SIT_REST));
        m.put("si2", new ClipMeta("Stand Up (Sit)", ClipCategory.SIT_REST));
        m.put("rx0", new ClipMeta("Rest / Heal Start", ClipCategory.SIT_REST));
        m.put("rx1", new ClipMeta("Resting / Healing", ClipCategory.SIT_REST));
        m.put("rx2", new ClipMeta("Stand Up (Rest)", ClipCategory.SIT_REST));
        m.put("ce0", new ClipMeta("Sit Chair 1", ClipCategory.SIT_REST));
        m.put("ce1", new ClipMeta("Sit Chair 2", ClipCategory.SIT_REST));
        m.put("ce2", new ClipMeta("Sit Chair 3", ClipCategory.SIT_REST));
        m.put("ce3", new ClipMeta("Sit Chair 4", ClipCategory.SIT_REST));
        m.put("ce4", new ClipMeta("Sit Chair 5", ClipCategory.SIT_REST));
        m.put("ce5", new ClipMeta("Sit Chair 6", ClipCategory.SIT_REST));
        m.put("ce6", new ClipMeta("Sit Chair 7", ClipCategory.SIT_REST));
        // Retail Emotes
        m.put("bow", new ClipMeta("Bow", ClipCategory.EMOTE));
        m.put("wav", new ClipMeta("Wave", ClipCategory.EMOTE));
        m.put("che", new ClipMeta("Cheer", ClipCategory.EMOTE));
        m.put("clp", new ClipMeta("Clap", ClipCategory.EMOTE));
        m.put("dc0", new ClipMeta("Dance 1", ClipCategory.EMOTE));
        m.put("dc1", new ClipMeta("Dance 2", ClipCategory.EMOTE));
        m.put("dc2", new ClipMeta("Dance 3", ClipCategory.EMOTE));
        m.put("dc3", new ClipMeta("Dance 4", ClipCategory.EMOTE));
        m.put("lau", new ClipMeta("Laugh", ClipCategory.EMOTE));
        m.put("sl1", new ClipMeta("Salute (San d'Oria)", ClipCategory.EMOTE));
        m.put("sl2", new ClipMeta("Salute (Bastok)", ClipCategory.EMOTE));
        m.put("sl3", new ClipMeta("Salute (Windurst)", ClipCategory.EMOTE));
        m.put("kne", new ClipMeta("Kneel", ClipCategory.EMOTE));
        m.put("poi", new ClipMeta("Point", ClipCategory.EMOTE));
        m.put("wee", new ClipMeta("Cry / Weep", ClipCategory.EMOTE));
        m.put("nod", new ClipMeta("Nod / Yes", ClipCategory.EMOTE));
        m.put("den", new ClipMeta("Deny / No", ClipCategory.EMOTE));
        m.put("wel", new ClipMeta("Welcome", ClipCategory.EMOTE));
        m.put("gla", new ClipMeta("Glare / Smile", ClipCategory.EMOTE));
        m.put("pok", new ClipMeta("Poke", ClipCategory.EMOTE));
        m.put("sta", new ClipMeta("Stagger", ClipCategory.EMOTE));
        m.put("sur", new ClipMeta("Surprised", ClipCategory.EMOTE));
        m.put("cmf", new ClipMeta("Comfort", ClipCategory.EMOTE));
        m.put("sig", new ClipMeta("Sigh", ClipCategory.EMOTE));
        m.put("why", new ClipMeta("Huh / Why", ClipCategory.EMOTE));
        m.put("blu", new ClipMeta("Blush", ClipCategory.EMOTE));
        m.put("ang", new ClipMeta("Angry", ClipCategory.EMOTE));
        m.put("ups", new ClipMeta("Upset", ClipCategory.EMOTE));
        m.put("pan", new ClipMeta("Panic", ClipCategory.EMOTE));
        m.put("thk", new ClipMeta("Think", ClipCategory.EMOTE));
        m.put("gut", new ClipMeta("Hurray / Guts", ClipCategory.EMOTE));
        m.put("fum", new ClipMeta("Fume", ClipCategory.EMOTE));
        m.put("def", new ClipMeta("Doze / Defeat", ClipCategory.EMOTE));
        m.put("dig", new ClipMeta("Dig", ClipCategory.EMOTE));
        m.put("mow", new ClipMeta("Mow", ClipCategory.EMOTE));
        m.put("tos", new ClipMeta("Toss", ClipCategory.EMOTE));
        m.put("bel", new ClipMeta("Bell", ClipCategory.EMOTE));
        m.put("rs0", new ClipMeta("Rally / Raise", ClipCategory.EMOTE));
        m.put("rh0", new ClipMeta("Rally / Raise", ClipCategory.EMOTE));
        return Collections.unmodifiableMap(m);
    }

    private static final class ClipAccumulator {
        SkeletonAnimationResource lower;
        SkeletonAnimationResource upper;
    }
}
