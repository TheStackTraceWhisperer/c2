package catalyst.client.engine.animation;

import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonResource;
import catalyst.client.engine.animation.AnimationTransitionQueue.TransitionClip;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Package-private registry of state animators, enter/exit transition clips,
 * and multi-region ({@code 0..6}) clip lookup tables for {@link AnimationController}.
 */
final class AnimationStateRegistry {

    private final SkeletonResource skeleton;
    private final List<SkeletonAnimationResource> baseSlot0;
    private final List<SkeletonAnimationResource> baseSlot1;
    private final Map<AnimationState, CharacterAnimator> animators = new EnumMap<>(AnimationState.class);
    private final Map<AnimationState, String> stateClipIds = new EnumMap<>(AnimationState.class);
    private final Map<AnimationState, Float> stateDurations = new EnumMap<>(AnimationState.class);
    private final Map<AnimationState, Double> stateOneShotHoldTimes = new EnumMap<>(AnimationState.class);
    private final Map<AnimationState, TransitionClip> enterTransitions = new EnumMap<>(AnimationState.class);
    private final Map<AnimationState, TransitionClip> exitTransitions = new EnumMap<>(AnimationState.class);

    private Map<String, Map<Integer, SkeletonAnimationResource>> clipRegionsByBase = Map.of();

    AnimationStateRegistry(
            SkeletonResource skeleton,
            List<SkeletonAnimationResource> baseSlot0,
            List<SkeletonAnimationResource> baseSlot1
    ) {
        this.skeleton = skeleton;
        this.baseSlot0 = baseSlot0;
        this.baseSlot1 = baseSlot1;
        this.clipRegionsByBase = AnimationClipCatalog.indexByBase(baseSlot0, baseSlot1, List.of());
        if (skeleton != null) {
            registerStateAnimator(AnimationState.IDLE, "idl", "idle");
            registerStateAnimator(AnimationState.WALK, "wlk", "walk");
            registerStateAnimator(AnimationState.RUN, "run");
            registerStateAnimator(AnimationState.REST, "rx1", "si1", "rx0", "si0", "rest", "sit");
            registerStateAnimator(AnimationState.SIT, "si1", "si0", "rx1", "sit", "rest");
            registerStateAnimator(AnimationState.DEAD, "cor", "ded", "die", "death");
            registerStateAnimator(AnimationState.COMBAT, "btl", "atk", "com");
            registerStateAnimator(AnimationState.JUMP, "jmp", "jump");
            registerTransition(enterTransitions, AnimationState.REST, "Rest / Heal Start", "rx0");
            registerTransition(exitTransitions, AnimationState.REST, "Stand Up (Rest)", "rx2");
            registerTransition(enterTransitions, AnimationState.SIT, "Sit Down", "si0");
            registerTransition(exitTransitions, AnimationState.SIT, "Stand Up (Sit)", "si2");
            registerTransition(enterTransitions, AnimationState.DEAD, "KO / Fall", "ded");
            registerTransition(exitTransitions, AnimationState.DEAD, "Raise / Stand Up", "std");
            registerTransition(enterTransitions, AnimationState.COMBAT, "Draw Weapon", "ina", "ind", "inb", "in0");
            registerTransition(exitTransitions, AnimationState.COMBAT, "Sheathe Weapon", "ota", "otd", "otb", "ot0");
        }
        applyMissingStateFallbacks();
    }

    private void applyMissingStateFallbacks() {
        if (!animators.containsKey(AnimationState.IDLE) && skeleton != null && !baseSlot0.isEmpty()) {
            SkeletonAnimationResource s0 = baseSlot0.getFirst();
            SkeletonAnimationResource s1 = !baseSlot1.isEmpty() ? baseSlot1.getFirst() : null;
            animators.put(AnimationState.IDLE, new CharacterAnimator(skeleton, s0, s1));
            stateDurations.put(AnimationState.IDLE, Math.max(
                    AnimationClipCatalog.computeSingleDuration(s0),
                    AnimationClipCatalog.computeSingleDuration(s1)
            ));
            stateOneShotHoldTimes.put(AnimationState.IDLE, computeOneShotHoldTime(s0, s1));
        }
        fallbackState(AnimationState.WALK, AnimationState.RUN);
        fallbackState(AnimationState.RUN, AnimationState.WALK);
        fallbackState(AnimationState.REST, AnimationState.IDLE);
        fallbackState(AnimationState.SIT, AnimationState.REST);
        fallbackState(AnimationState.DEAD, AnimationState.IDLE);
        fallbackState(AnimationState.COMBAT, AnimationState.IDLE);
        fallbackState(AnimationState.JUMP, AnimationState.IDLE);
    }

    private void fallbackState(AnimationState target, AnimationState primaryFallback) {
        if (animators.containsKey(target)) {
            return;
        }
        AnimationState source = animators.containsKey(primaryFallback) ? primaryFallback : AnimationState.IDLE;
        animators.put(target, animators.get(source));
        stateDurations.put(target, stateDurations.getOrDefault(source, 0.0f));
        stateOneShotHoldTimes.put(target, stateOneShotHoldTimes.getOrDefault(source, 0.0));
        if (stateClipIds.containsKey(source)) {
            stateClipIds.put(target, stateClipIds.get(source));
        }
    }

    private void registerStateAnimator(AnimationState state, String... prefixes) {
        String clipId = findMatchingClipId(prefixes);
        if (clipId == null) {
            return;
        }
        Map<Integer, SkeletonAnimationResource> regions = clipRegionsByBase.get(clipId);
        SkeletonAnimationResource lower = regions.get(0);
        SkeletonAnimationResource upper = regions.get(1);
        animators.put(state, new CharacterAnimator(skeleton, lower, upper));
        stateClipIds.put(state, clipId);
        stateDurations.put(state, AnimationClipCatalog.computeMaxDuration(regions.values()));
        stateOneShotHoldTimes.put(state, computeOneShotHoldTime(lower, upper));
    }

    private void registerTransition(
            Map<AnimationState, TransitionClip> dest,
            AnimationState state,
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
                AnimationClipCatalog.computeSingleDuration(lower),
                AnimationClipCatalog.computeSingleDuration(upper)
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
        this.clipRegionsByBase = AnimationClipCatalog.indexByBase(baseSlot0, baseSlot1, extraAnimations);
    }

    Map<Integer, SkeletonAnimationResource> regionsForClip(String clipId) {
        if (clipId == null || clipId.isBlank()) {
            return Map.of();
        }
        return clipRegionsByBase.getOrDefault(clipId.trim().toLowerCase(Locale.ROOT), Map.of());
    }

    Map<Integer, SkeletonAnimationResource> regionsForState(AnimationState state) {
        String clipId = stateClipIds.get(state);
        return clipId != null ? regionsForClip(clipId) : Map.of();
    }

    String stateClipId(AnimationState state) {
        return stateClipIds.get(state);
    }

    CharacterAnimator animator(AnimationState state) {
        return animators.get(state);
    }

    float stateDuration(AnimationState state) {
        return stateDurations.getOrDefault(state, 0.0f);
    }

    double stateOneShotHoldTime(AnimationState state) {
        return stateOneShotHoldTimes.getOrDefault(state, 0.0);
    }

    Map<AnimationState, TransitionClip> enterTransitions() {
        return enterTransitions;
    }

    Map<AnimationState, TransitionClip> exitTransitions() {
        return exitTransitions;
    }

    static double computeOneShotHoldTime(SkeletonAnimationResource lower, SkeletonAnimationResource upper) {
        return Math.max(computeSingleOneShotHoldTime(lower), computeSingleOneShotHoldTime(upper));
    }

    private static double computeSingleOneShotHoldTime(SkeletonAnimationResource anim) {
        if (anim == null || anim.keyFrameDuration() <= 0.0f) {
            return 0.0;
        }
        int maxFrames = anim.effectiveFrameCount();
        if (maxFrames <= 2) {
            return 0.0;
        }
        return (maxFrames - 2) / (30.0 * anim.keyFrameDuration());
    }
}
