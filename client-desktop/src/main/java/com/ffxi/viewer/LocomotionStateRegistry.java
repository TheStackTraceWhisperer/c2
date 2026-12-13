package com.ffxi.viewer;

import com.ffxi.model.JointAnimation;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.model.SkeletonResource;
import com.ffxi.viewer.AuthenticLocomotionController.State;
import com.ffxi.viewer.LocomotionTransitionQueue.TransitionClip;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Package-private registry of state animators, enter/exit transition clips,
 * and multi-region ({@code 0..6}) clip lookup tables for {@link AuthenticLocomotionController}.
 */
final class LocomotionStateRegistry {

    private final SkeletonResource skeleton;
    private final List<SkeletonAnimationResource> baseSlot0;
    private final List<SkeletonAnimationResource> baseSlot1;
    private final Map<State, CharacterAnimator> animators = new EnumMap<>(State.class);
    private final Map<State, String> stateClipIds = new EnumMap<>(State.class);
    private final Map<State, Float> stateDurations = new EnumMap<>(State.class);
    private final Map<State, Double> stateOneShotHoldTimes = new EnumMap<>(State.class);
    private final Map<State, TransitionClip> enterTransitions = new EnumMap<>(State.class);
    private final Map<State, TransitionClip> exitTransitions = new EnumMap<>(State.class);

    private Map<String, Map<Integer, SkeletonAnimationResource>> clipRegionsByBase = Map.of();

    LocomotionStateRegistry(
            SkeletonResource skeleton,
            List<SkeletonAnimationResource> baseSlot0,
            List<SkeletonAnimationResource> baseSlot1
    ) {
        this.skeleton = skeleton;
        this.baseSlot0 = baseSlot0;
        this.baseSlot1 = baseSlot1;
        this.clipRegionsByBase = LocomotionClipCatalog.indexByBase(baseSlot0, baseSlot1, List.of());
        if (skeleton != null) {
            registerStateAnimator(State.IDLE, "idl", "idle");
            registerStateAnimator(State.WALK, "wlk", "walk");
            registerStateAnimator(State.RUN, "run");
            registerStateAnimator(State.REST, "rx1", "si1", "rx0", "si0", "rest", "sit");
            registerStateAnimator(State.SIT, "si1", "si0", "rx1", "sit", "rest");
            registerStateAnimator(State.DEAD, "cor", "ded", "die", "death");
            registerStateAnimator(State.COMBAT, "btl", "atk", "com");
            registerStateAnimator(State.JUMP, "jmp", "jump");
            registerTransition(enterTransitions, State.REST, "Rest / Heal Start", "rx0");
            registerTransition(exitTransitions, State.REST, "Stand Up (Rest)", "rx2");
            registerTransition(enterTransitions, State.SIT, "Sit Down", "si0");
            registerTransition(exitTransitions, State.SIT, "Stand Up (Sit)", "si2");
            registerTransition(enterTransitions, State.DEAD, "KO / Fall", "ded");
            registerTransition(exitTransitions, State.DEAD, "Raise / Stand Up", "std");
            registerTransition(enterTransitions, State.COMBAT, "Draw Weapon", "ina", "ind", "inb", "in0");
            registerTransition(exitTransitions, State.COMBAT, "Sheathe Weapon", "ota", "otd", "otb", "ot0");
        }
        applyMissingStateFallbacks();
    }

    private void applyMissingStateFallbacks() {
        if (!animators.containsKey(State.IDLE) && skeleton != null && !baseSlot0.isEmpty()) {
            SkeletonAnimationResource s0 = baseSlot0.getFirst();
            SkeletonAnimationResource s1 = !baseSlot1.isEmpty() ? baseSlot1.getFirst() : null;
            animators.put(State.IDLE, new CharacterAnimator(skeleton, s0, s1));
            stateDurations.put(State.IDLE, Math.max(
                    LocomotionClipCatalog.computeSingleDuration(s0),
                    LocomotionClipCatalog.computeSingleDuration(s1)
            ));
            stateOneShotHoldTimes.put(State.IDLE, computeOneShotHoldTime(s0, s1));
        }
        fallbackState(State.WALK, State.RUN);
        fallbackState(State.RUN, State.WALK);
        fallbackState(State.REST, State.IDLE);
        fallbackState(State.SIT, State.REST);
        fallbackState(State.DEAD, State.IDLE);
        fallbackState(State.COMBAT, State.IDLE);
        fallbackState(State.JUMP, State.IDLE);
    }

    private void fallbackState(State target, State primaryFallback) {
        if (animators.containsKey(target)) {
            return;
        }
        State source = animators.containsKey(primaryFallback) ? primaryFallback : State.IDLE;
        animators.put(target, animators.get(source));
        stateDurations.put(target, stateDurations.getOrDefault(source, 0.0f));
        stateOneShotHoldTimes.put(target, stateOneShotHoldTimes.getOrDefault(source, 0.0));
        if (stateClipIds.containsKey(source)) {
            stateClipIds.put(target, stateClipIds.get(source));
        }
    }

    private void registerStateAnimator(State state, String... prefixes) {
        String clipId = findMatchingClipId(prefixes);
        if (clipId == null) {
            return;
        }
        Map<Integer, SkeletonAnimationResource> regions = clipRegionsByBase.get(clipId);
        SkeletonAnimationResource lower = regions.get(0);
        SkeletonAnimationResource upper = regions.get(1);
        animators.put(state, new CharacterAnimator(skeleton, lower, upper));
        stateClipIds.put(state, clipId);
        stateDurations.put(state, LocomotionClipCatalog.computeMaxDuration(regions.values()));
        stateOneShotHoldTimes.put(state, computeOneShotHoldTime(lower, upper));
    }

    private void registerTransition(
            Map<State, TransitionClip> dest,
            State state,
            String displayName,
            String... prefixes
    ) {
        String clipId = findMatchingClipId(prefixes);
        if (clipId == null || clipId.equals(stateClipIds.get(state))) {
            return;
        }
        Map<Integer, SkeletonAnimationResource> regions = clipRegionsByBase.get(clipId);
        SkeletonAnimationResource lower = regions.get(0);
        SkeletonAnimationResource upper = regions.get(1);
        float dur = Math.max(
                LocomotionClipCatalog.computeSingleDuration(lower),
                LocomotionClipCatalog.computeSingleDuration(upper)
        );
        if (dur > 0.0f) {
            dest.put(state, new TransitionClip(
                    clipId,
                    displayName,
                    new CharacterAnimator(skeleton, lower, upper),
                    dur
            ));
        }
    }

    private String findMatchingClipId(String... prefixes) {
        for (String prefix : prefixes) {
            String p = prefix.toLowerCase(Locale.ROOT);
            if (clipRegionsByBase.containsKey(p)) {
                return p;
            }
            for (String candidate : clipRegionsByBase.keySet()) {
                if (candidate.startsWith(p)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    void rebuildExtraAnimations(List<SkeletonAnimationResource> extraAnimations) {
        this.clipRegionsByBase = LocomotionClipCatalog.indexByBase(baseSlot0, baseSlot1, extraAnimations);
    }

    Map<Integer, SkeletonAnimationResource> regionsForClip(String clipId) {
        if (clipId == null || clipId.isBlank()) {
            return Map.of();
        }
        return clipRegionsByBase.getOrDefault(clipId.trim().toLowerCase(Locale.ROOT), Map.of());
    }

    Map<Integer, SkeletonAnimationResource> regionsForState(State state) {
        String clipId = stateClipIds.get(state);
        return clipId != null ? regionsForClip(clipId) : Map.of();
    }

    String stateClipId(State state) {
        return stateClipIds.get(state);
    }

    CharacterAnimator animator(State state) {
        return animators.get(state);
    }

    float stateDuration(State state) {
        return stateDurations.getOrDefault(state, 0.0f);
    }

    double stateOneShotHoldTime(State state) {
        return stateOneShotHoldTimes.getOrDefault(state, 0.0);
    }

    Map<State, TransitionClip> enterTransitions() {
        return enterTransitions;
    }

    Map<State, TransitionClip> exitTransitions() {
        return exitTransitions;
    }

    static double computeOneShotHoldTime(SkeletonAnimationResource lower, SkeletonAnimationResource upper) {
        return Math.max(computeSingleOneShotHoldTime(lower), computeSingleOneShotHoldTime(upper));
    }

    private static double computeSingleOneShotHoldTime(SkeletonAnimationResource anim) {
        if (anim == null || anim.keyFrameDuration() <= 0.0f) {
            return 0.0;
        }
        int maxFrames = LocomotionClipCatalog.resolveFrameCount(anim);
        if (maxFrames <= 2) {
            return 0.0;
        }
        return (maxFrames - 2) / (30.0 * anim.keyFrameDuration());
    }
}
