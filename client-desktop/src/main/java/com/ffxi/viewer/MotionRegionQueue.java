package com.ffxi.viewer;

import com.ffxi.model.SkeletonAnimationResource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Seven-region FFXI motion queue matching {@code vana-client/src/motionq.rs} ({@code FFXiMain}).
 * <ul>
 *   <li>Regions {@code 0..4} pose the body (higher active region owns each bone).</li>
 *   <li>Regions {@code 5..6} are overlay layers blended on top (hit flinches, weapon draw/sheathe, talk).</li>
 *   <li>Up to 3 active entries per region; a 4th pushes the oldest into a 1-tick fast fade.</li>
 *   <li>Supports linear blend-in/fade-out over {@code blendTicks} (default 16 ticks at 60 Hz)
 *       and cycle phase continuity ({@code carry}) across cyclic locomotion transitions.</li>
 * </ul>
 */
public final class MotionRegionQueue {

    public static final int REGIONS = 7;
    public static final int MAX_ENTRIES_PER_REGION = 3;
    public static final float DEFAULT_BLEND_TICKS = 16.0f;
    public static final float TICKS_PER_SECOND = 60.0f;

    public static final int REGION_LOWER = 0;
    public static final int REGION_UPPER = 1;
    public static final int REGION_SKIRT = 2;
    public static final int REGION_EYES = 3;
    public static final int REGION_MOUTH = 4;
    public static final int REGION_OVERLAY = 5;
    public static final int REGION_OVERLAY_TALK = 6;

    public enum EntryState {
        PLAYING,
        FADE_IN,
        FADE_OUT,
        FADE_BOTH
    }

    public record EnqueueOptions(
            float share,
            float rate,
            int count,
            float blendTicks,
            float outLenTicks,
            float startFrame,
            float endFrame,
            boolean carryPhase
    ) {
        public static EnqueueOptions status(float rate, float blendTicks, boolean carryPhase) {
            return new EnqueueOptions(1.0f, rate, 0, blendTicks, 1.0f, 0.0f, 0.0f, carryPhase);
        }

        public static EnqueueOptions oneShot(float rate, float blendTicks, float outLenTicks) {
            return new EnqueueOptions(1.0f, rate, 1, blendTicks, outLenTicks, 0.0f, 0.0f, false);
        }
    }

    public record Layer(
            SkeletonAnimationResource animation,
            float frame,
            float weight,
            boolean regionStart,
            int overlayIndex,
            int region
    ) {
    }

    public record PoseSnapshot(List<Layer> layers, float overlayWeight5, float overlayWeight6) {
        public float overlayWeight(int region) {
            if (region == REGION_OVERLAY) {
                return overlayWeight5;
            }
            if (region == REGION_OVERLAY_TALK) {
                return overlayWeight6;
            }
            return 0.0f;
        }
    }

    static final class Entry {
        final SkeletonAnimationResource animation;
        final float frames;
        final float speed;
        EntryState state;
        float outTicks;
        float weight;
        float blendTicks;
        float slope;
        final float share;
        final float outLen;
        float frame;
        float rate;
        int count;
        final float end;

        Entry(SkeletonAnimationResource animation, float frames, float speed, EnqueueOptions opt, float blend) {
            this.animation = animation;
            this.frames = frames;
            this.speed = speed;
            this.state = EntryState.FADE_IN;
            this.outTicks = 0.0f;
            this.weight = 0.0f;
            this.blendTicks = blend;
            this.slope = 1.0f / blend;
            this.share = opt.share();
            this.outLen = opt.outLenTicks() < 0.0f ? 1.0f : opt.outLenTicks();
            this.frame = opt.startFrame();
            this.rate = opt.rate();
            this.count = opt.count();
            this.end = opt.endFrame();
        }

        void fade(float ticks) {
            if (state == EntryState.PLAYING) {
                state = EntryState.FADE_OUT;
                outTicks = ticks;
            } else if (state == EntryState.FADE_IN) {
                state = EntryState.FADE_BOTH;
                blendTicks = ticks;
                outTicks = ticks;
            } else if (ticks <= 1.0f) {
                outTicks = 0.0f;
                state = EntryState.FADE_OUT;
            }
        }

        void endFade() {
            if (state == EntryState.PLAYING || state == EntryState.FADE_IN) {
                blendTicks = outLen;
                outTicks = outLen;
                slope = outLen <= 0.0f ? 0.0f : -(weight / outLen);
                state = EntryState.FADE_BOTH;
            }
        }

        boolean fadeStep(float dtTicks) {
            boolean alive = switch (state) {
                case FADE_IN -> stepFadeIn(dtTicks);
                case FADE_OUT -> stepFadeOut(dtTicks);
                case FADE_BOTH -> stepFadeBoth(dtTicks);
                case PLAYING -> true;
            };
            weight = Math.clamp(weight, 0.0f, 1.0f);
            return alive;
        }

        private boolean stepFadeIn(float dtTicks) {
            weight += dtTicks * slope;
            blendTicks -= dtTicks;
            if (blendTicks <= 0.0f) {
                state = EntryState.PLAYING;
            }
            return true;
        }

        private boolean stepFadeOut(float dtTicks) {
            outTicks -= dtTicks;
            return outTicks > 0.0f;
        }

        private boolean stepFadeBoth(float dtTicks) {
            weight += dtTicks * slope;
            blendTicks -= dtTicks;
            outTicks -= dtTicks;
            if (outTicks <= 0.0f) {
                state = EntryState.FADE_OUT;
                weight = Math.min(weight, 1.0f);
                return false;
            }
            if (blendTicks <= 0.0f) {
                state = EntryState.FADE_OUT;
            }
            return true;
        }

        boolean advance(float dtTicks) {
            if (count < 0) {
                return false;
            }
            float before = frame;
            float limit = end > 0.0f ? end : frames;
            float step = speed * 0.5f;
            frame += dtTicks * step * rate;
            if (frame >= 0.0f && frame < limit) {
                return false;
            }
            if (count > 0) {
                count--;
                if (count == 0) {
                    count = -1;
                    rate = 0.0f;
                    frame = before;
                    return true;
                }
            }
            wrapFrame(limit);
            return false;
        }

        private void wrapFrame(float limit) {
            if (limit <= 0.0f) {
                frame = frame >= 0.0f ? 0.0f : 1.0f;
                return;
            }
            while (frame >= limit) {
                frame -= limit;
            }
            while (frame < 0.0f) {
                frame += limit;
            }
        }
    }

    private final List<List<Entry>> regions;
    private boolean done;

    public MotionRegionQueue() {
        this.regions = new ArrayList<>(REGIONS);
        for (int i = 0; i < REGIONS; i++) {
            this.regions.add(new ArrayList<>(MAX_ENTRIES_PER_REGION + 1));
        }
    }

    public void enqueue(int region, SkeletonAnimationResource animation, EnqueueOptions options) {
        if (region < 0 || region >= REGIONS || animation == null) {
            return;
        }
        List<Entry> list = regions.get(region);
        float blend = options.blendTicks() == 0.0f ? 1.0f : options.blendTicks();
        int frameCount = LocomotionClipCatalog.resolveFrameCount(animation);
        float newFrames = frameCount > 1 ? (float) (frameCount - 1) : 1.0f;
        float newSpeed = animation.keyFrameDuration() > 0.0f ? animation.keyFrameDuration() : 1.0f;
        Entry entry = new Entry(animation, newFrames, newSpeed, options, blend);

        if (!list.isEmpty()) {
            Entry last = list.getLast();
            if (options.carryPhase()) {
                entry.frame = carryPhase(last.frame, last.frames, last.speed, newFrames, newSpeed, options.rate(), blend);
            } else {
                entry.frame = options.startFrame();
            }
            last.fade(blend);
        }

        list.add(entry);
        trimRegionEntries(list);
        if (region == REGION_LOWER) {
            done = false;
        }
    }

    private static void trimRegionEntries(List<Entry> list) {
        int extra = Math.max(0, list.size() - MAX_ENTRIES_PER_REGION);
        for (int i = 0; i < extra; i++) {
            list.get(i).fade(1.0f);
        }
        list.get(extra).weight = 1.0f;
    }

    public int enqueueMotion(
            Map<Integer, SkeletonAnimationResource> chunks,
            int targetRegion,
            EnqueueOptions options
    ) {
        if (chunks == null || chunks.isEmpty()) {
            return 0;
        }
        boolean[] wasFinished = {finished(0), finished(1), finished(2)};
        int mask = 0;
        for (Map.Entry<Integer, SkeletonAnimationResource> chunk : chunks.entrySet()) {
            int r = targetRegion >= REGION_OVERLAY ? targetRegion : chunk.getKey();
            if (r < 0 || r >= REGIONS || (mask & (1 << r)) != 0 || chunk.getValue() == null) {
                continue;
            }
            enqueue(r, chunk.getValue(), options);
            mask |= (1 << r);
        }
        if ((mask & 1) != 0) {
            clearFinishedBodyRegions(wasFinished, mask);
        }
        return mask;
    }

    private void clearFinishedBodyRegions(boolean[] wasFinished, int mask) {
        for (int r = 0; r < 3; r++) {
            if (wasFinished[r] && (mask & (1 << r)) == 0) {
                regions.get(r).clear();
            }
        }
    }

    public void tickSeconds(float dtSeconds) {
        if (dtSeconds > 0.0f) {
            tickTicks(dtSeconds * TICKS_PER_SECOND);
        }
    }

    public void tickTicks(float dtTicks) {
        if (dtTicks <= 0.0f) {
            return;
        }
        for (int r = REGIONS - 1; r >= 0; r--) {
            stepRegionFades(r, dtTicks);
            advanceRegionFrames(r, dtTicks);
        }
    }

    private void stepRegionFades(int r, float dtTicks) {
        List<Entry> list = regions.get(r);
        int i = 0;
        while (i < list.size()) {
            if (list.get(i).fadeStep(dtTicks)) {
                i++;
            } else if (i + 1 == list.size() && r < 3) {
                done = true;
                break;
            } else {
                list.remove(i);
            }
        }
    }

    private void advanceRegionFrames(int r, float dtTicks) {
        List<Entry> list = regions.get(r);
        int n = list.size();
        for (int i = 0; i < n; i++) {
            Entry e = list.get(i);
            if (e.advance(dtTicks)) {
                if (r >= 3) {
                    e.endFade();
                } else if (i + 1 == n) {
                    done = true;
                }
            }
        }
    }

    public void setRate(float rate) {
        for (List<Entry> list : regions) {
            if (!list.isEmpty()) {
                list.getLast().rate = rate;
            }
        }
    }

    public void fadeRegion(int region, float ticks) {
        if (region < 0 || region >= REGIONS) {
            return;
        }
        for (Entry e : regions.get(region)) {
            e.fade(ticks);
        }
    }

    public void clear() {
        for (List<Entry> list : regions) {
            list.clear();
        }
        done = false;
    }

    public boolean finished(int region) {
        if (region < 0 || region >= REGIONS) {
            return false;
        }
        for (Entry e : regions.get(region)) {
            if (e.count < 0) {
                return true;
            }
        }
        return false;
    }

    public boolean isDone() {
        return done;
    }

    public int regionEntryCount(int region) {
        return (region >= 0 && region < REGIONS) ? regions.get(region).size() : 0;
    }

    public float latestWeight(int region) {
        if (region < 0 || region >= REGIONS || regions.get(region).isEmpty()) {
            return 0.0f;
        }
        return regions.get(region).getLast().weight;
    }

    public float latestFrame(int region) {
        if (region < 0 || region >= REGIONS || regions.get(region).isEmpty()) {
            return 0.0f;
        }
        return regions.get(region).getLast().frame;
    }

    public PoseSnapshot snapshot() {
        List<Layer> out = new ArrayList<>();
        float[] over = new float[2];
        for (int r = 4; r >= 0; r--) {
            collectRegionLayers(r, out, over);
        }
        for (int r = 5; r < REGIONS; r++) {
            collectRegionLayers(r, out, over);
        }
        return new PoseSnapshot(Collections.unmodifiableList(out), over[0], over[1]);
    }

    private void collectRegionLayers(int r, List<Layer> out, float[] over) {
        List<Entry> list = regions.get(r);
        boolean start = true;
        float acc = 0.0f;
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            acc = e.share * e.weight + (1.0f - e.weight) * acc;
            if (i + 1 < list.size() && list.get(i + 1).weight >= 1.0f) {
                continue;
            }
            float weight = (i == 0 && r > 4) ? 1.0f : e.weight;
            if (weight < 1e-4f) {
                continue;
            }
            int overlayIdx = Math.max(0, r - 4);
            out.add(new Layer(e.animation, e.frame, weight, start, overlayIdx, r));
            start = false;
        }
        if (r > 4) {
            over[r - 5] = acc;
        }
    }

    static float carryPhase(
            float atFrame,
            float oldFrames,
            float oldSpeed,
            float newFrames,
            float newSpeed,
            float rate,
            float blendTicks
    ) {
        float oldLen = oldSpeed > 0.0f ? oldFrames / oldSpeed : 0.0f;
        float newLen = newSpeed > 0.0f ? newFrames / newSpeed : 0.0f;
        float pos = 0.0f;
        float extra = 0.0f;
        if (oldLen > 0.001f) {
            float k = 1.0f / oldLen;
            pos = atFrame * k;
            extra = newSpeed * 0.5f * k * newLen * rate * blendTicks;
        }
        float combined = pos * newLen + extra;
        if (newLen <= 0.0f) {
            return 0.0f;
        }
        while (combined >= newLen) {
            combined -= newLen;
        }
        while (combined < 0.0f) {
            combined += newLen;
        }
        return newSpeed * combined;
    }
}
