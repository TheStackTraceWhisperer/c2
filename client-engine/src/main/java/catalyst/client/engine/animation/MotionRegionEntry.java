package catalyst.client.engine.animation;

import catalyst.dat.model.SkeletonAnimationResource;

import java.util.List;

/**
 * Playback and linear crossfade state for one queued clip inside a single {@link MotionRegion}.
 */
final class MotionRegionEntry {

    /**
     * Retail FFXI skeletal keyframes are authored against a 30 Hz base timeline while
     * the motion queue ticks at 60 Hz, so 1 queue tick advances 0.5 keyframe-duration units.
     */
    static final float KEYFRAME_TO_QUEUE_TICK_RATIO = 0.5f;

    enum FadeState {
        /** Newly enqueued clip ramping its weight linearly from 0 toward 1 over {@code blendInTicks}. */
        FADING_IN,
        /** Steady-state playback at full weight (1.0). */
        PLAYING,
        /** Superseded by a newer clip; stays alive at constant weight until the replacement covers it, then evicts. */
        HOLDING_FOR_REPLACEMENT,
        /** Actively ramping weight along {@code weightSlope} while counting down {@code holdOutTicks} (interrupt or auto-fade). */
        FADING_OUT
    }

    final SkeletonAnimationResource animation;
    final float loopFrameCount;
    final float keyframeSpeed;
    final float overlayInfluence;
    final float fadeOutTicks;
    final float endFrameLimit;

    FadeState fadeState;
    float weight;
    float weightSlope;
    float blendTicksRemaining;
    float holdOutTicksRemaining;

    float frame;
    float playbackRate;
    int remainingLoops;
    boolean completed;

    MotionRegionEntry(
            SkeletonAnimationResource animation,
            float loopFrameCount,
            float keyframeSpeed,
            float overlayInfluence,
            float fadeOutTicks,
            float endFrameLimit,
            float blendInTicks,
            float startFrame,
            float playbackRate,
            int remainingLoops
    ) {
        this.animation = animation;
        this.loopFrameCount = loopFrameCount;
        this.keyframeSpeed = keyframeSpeed;
        this.overlayInfluence = overlayInfluence;
        this.fadeOutTicks = fadeOutTicks < 0.0f ? 1.0f : fadeOutTicks;
        this.endFrameLimit = endFrameLimit;

        this.fadeState = FadeState.FADING_IN;
        this.weight = 0.0f;
        this.blendTicksRemaining = blendInTicks;
        this.weightSlope = 1.0f / blendInTicks;
        this.holdOutTicksRemaining = 0.0f;

        this.frame = startFrame;
        this.playbackRate = playbackRate;
        this.remainingLoops = remainingLoops;
        this.completed = false;
    }

    /**
     * Transitions this entry into a replacement fade when a newer clip is enqueued behind it.
     * An entry already in {@link FadeState#PLAYING} freezes at full weight while the new clip blends in on top;
     * an entry still {@link FadeState#FADING_IN} finishes ramping along its slope before eviction.
     */
    void beginSupersededFadeOut(float holdTicks) {
        if (fadeState == FadeState.PLAYING) {
            fadeState = FadeState.HOLDING_FOR_REPLACEMENT;
            holdOutTicksRemaining = holdTicks;
        } else if (fadeState == FadeState.FADING_IN) {
            fadeState = FadeState.FADING_OUT;
            blendTicksRemaining = holdTicks;
            holdOutTicksRemaining = holdTicks;
        } else if (holdTicks <= 1.0f) {
            // Fast-evict older superseded entries when a region exceeds MAX_ENTRIES_PER_REGION.
            holdOutTicksRemaining = 0.0f;
            fadeState = FadeState.HOLDING_FOR_REPLACEMENT;
        }
    }

    /**
     * Begins ramping a completed face or overlay clip back down to weight 0 over {@link #fadeOutTicks}.
     */
    void beginCompletionFadeOut() {
        if (fadeState == FadeState.PLAYING || fadeState == FadeState.FADING_IN) {
            blendTicksRemaining = fadeOutTicks;
            holdOutTicksRemaining = fadeOutTicks;
            weightSlope = fadeOutTicks <= 0.0f ? 0.0f : -(weight / fadeOutTicks);
            fadeState = FadeState.FADING_OUT;
        }
    }

    /**
     * Advances blend/eviction timers by {@code dtTicks} (at 60 Hz) and returns {@code false} once expired.
     */
    boolean stepFade(float dtTicks) {
        boolean alive = switch (fadeState) {
            case FADING_IN -> stepFadeIn(dtTicks);
            case HOLDING_FOR_REPLACEMENT -> stepHoldingForReplacement(dtTicks);
            case FADING_OUT -> stepFadingOut(dtTicks);
            case PLAYING -> true;
        };
        weight = Math.clamp(weight, 0.0f, 1.0f);
        return alive;
    }

    private boolean stepFadeIn(float dtTicks) {
        weight += dtTicks * weightSlope;
        blendTicksRemaining -= dtTicks;
        if (blendTicksRemaining <= 0.0f) {
            fadeState = FadeState.PLAYING;
        }
        return true;
    }

    private boolean stepHoldingForReplacement(float dtTicks) {
        holdOutTicksRemaining -= dtTicks;
        return holdOutTicksRemaining > 0.0f;
    }

    private boolean stepFadingOut(float dtTicks) {
        weight += dtTicks * weightSlope;
        blendTicksRemaining -= dtTicks;
        holdOutTicksRemaining -= dtTicks;
        if (holdOutTicksRemaining <= 0.0f) {
            fadeState = FadeState.HOLDING_FOR_REPLACEMENT;
            weight = Math.min(weight, 1.0f);
            return false;
        }
        if (blendTicksRemaining <= 0.0f) {
            fadeState = FadeState.HOLDING_FOR_REPLACEMENT;
        }
        return true;
    }

    /**
     * Advances the keyframe cursor by {@code dtTicks} (at 60 Hz) and returns {@code true}
     * on the exact tick a finite-loop clip finishes its last loop.
     */
    boolean advanceFrame(float dtTicks) {
        if (completed) {
            return false;
        }
        float previousFrame = frame;
        float limit = endFrameLimit > 0.0f ? endFrameLimit : loopFrameCount;
        frame += dtTicks * (keyframeSpeed * KEYFRAME_TO_QUEUE_TICK_RATIO) * playbackRate;
        if (frame >= 0.0f && frame < limit) {
            return false;
        }
        if (remainingLoops > 0) {
            remainingLoops--;
            if (remainingLoops == 0) {
                completed = true;
                playbackRate = 0.0f;
                frame = previousFrame;
                return true;
            }
        }
        frame = limit <= 0.0f ? (frame >= 0.0f ? 0.0f : 1.0f) : wrapIntoCycle(frame, limit);
        return false;
    }

    /**
     * Maps the stride cycle fraction of an outgoing cyclic clip onto a newly enqueued clip,
     * pre-advancing by the expected progress across {@code blendInTicks} so footfalls align when the blend finishes.
     */
    static float computeCarriedStartFrame(
            float previousFrame,
            float previousLoopFrames,
            float previousKeyframeSpeed,
            float nextLoopFrames,
            float nextKeyframeSpeed,
            float playbackRate,
            float blendInTicks
    ) {
        float previousDuration = previousKeyframeSpeed > 0.0f ? previousLoopFrames / previousKeyframeSpeed : 0.0f;
        float nextDuration = nextKeyframeSpeed > 0.0f ? nextLoopFrames / nextKeyframeSpeed : 0.0f;
        if (nextDuration <= 0.0f) {
            return 0.0f;
        }
        float normalizedPhase = 0.0f;
        float blendLeadDuration = 0.0f;
        if (previousDuration > 0.001f) {
            float invPrevDuration = 1.0f / previousDuration;
            normalizedPhase = previousFrame * invPrevDuration;
            blendLeadDuration = nextKeyframeSpeed * KEYFRAME_TO_QUEUE_TICK_RATIO
                    * invPrevDuration * nextDuration * playbackRate * blendInTicks;
        }
        float targetDuration = wrapIntoCycle(normalizedPhase * nextDuration + blendLeadDuration, nextDuration);
        return nextKeyframeSpeed * targetDuration;
    }

    static float wrapIntoCycle(float value, float cycleLength) {
        float result = value;
        while (result >= cycleLength) {
            result -= cycleLength;
        }
        while (result < 0.0f) {
            result += cycleLength;
        }
        return result;
    }

    String describe() {
        return String.format("%s[%s w=%.2f f=%.1f]",
                animation.sectionId(), fadeState.name(), weight, frame);
    }

    /**
     * When a region exceeds {@code maxEntries}, pushes older superseded entries
     * into a 1-tick fast fade and pins the surviving base entry to full weight.
     */
    static void trimExcessEntries(List<MotionRegionEntry> entries, int maxEntries) {
        int excessCount = Math.max(0, entries.size() - maxEntries);
        for (int i = 0; i < excessCount; i++) {
            entries.get(i).beginSupersededFadeOut(1.0f);
        }
        entries.get(excessCount).weight = 1.0f;
    }
}
