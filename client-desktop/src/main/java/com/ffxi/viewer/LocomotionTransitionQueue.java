package com.ffxi.viewer;

import com.ffxi.viewer.AuthenticLocomotionController.State;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.Map;

/**
 * Package-private transition clip sequencer for {@link AuthenticLocomotionController}
 * (e.g. {@code idle -> rx0 -> rx1 -> rx2 -> idle}).
 */
final class LocomotionTransitionQueue {

    record TransitionClip(String clipId, String displayName, CharacterAnimator animator, float durationSeconds) {
    }

    private final ArrayDeque<TransitionClip> queue = new ArrayDeque<>();
    private TransitionClip active = null;
    private double time = 0.0;

    void clear() {
        queue.clear();
        active = null;
        time = 0.0;
    }

    void setSingle(TransitionClip transition) {
        clear();
        active = transition;
    }

    void enqueue(
            State fromState,
            State toState,
            Map<State, TransitionClip> exitTransitions,
            Map<State, TransitionClip> enterTransitions
    ) {
        clear();
        if (fromState != null && fromState != toState) {
            TransitionClip exit = exitTransitions.get(fromState);
            if (exit != null) {
                queue.addLast(exit);
            }
            if (toState != null) {
                TransitionClip enter = enterTransitions.get(toState);
                if (enter != null) {
                    queue.addLast(enter);
                }
            }
        }
        active = queue.pollFirst();
        time = 0.0;
    }

    boolean advance(double deltaSeconds) {
        if (active == null) {
            return true;
        }
        time += deltaSeconds;
        while (active != null) {
            float dur = active.durationSeconds();
            if (dur <= 0.0f || time >= dur) {
                double overflow = dur > 0.0f ? Math.max(0.0, time - dur) : 0.0;
                active = queue.pollFirst();
                if (active != null) {
                    time = overflow;
                } else {
                    time = 0.0;
                    return true;
                }
            } else {
                break;
            }
        }
        return false;
    }

    boolean isPlaying() {
        return active != null;
    }

    double time() {
        return time;
    }

    void setTime(double timeSeconds) {
        if (active == null) {
            return;
        }
        float dur = active.durationSeconds();
        this.time = dur > 0.0f ? Math.min(Math.max(0.0, timeSeconds), dur) : 0.0;
    }

    String activeClipId() {
        return active != null ? active.clipId() : null;
    }

    String activeDisplayName() {
        return active != null ? active.displayName() : null;
    }

    float activeDurationSeconds() {
        return active != null ? active.durationSeconds() : 0.0f;
    }

    Matrix4f[] computeActivePoseMatrices() {
        return active != null ? active.animator().computePoseMatrices(time, false) : null;
    }
}
