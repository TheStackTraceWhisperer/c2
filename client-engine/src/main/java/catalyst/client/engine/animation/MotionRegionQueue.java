package catalyst.client.engine.animation;

import catalyst.dat.model.SkeletonAnimationResource;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Seven-region FFXI motion scheduler matching retail {@code vana-client/src/motionq.rs} ({@code FFXiMain}).
 *
 * <ul>
 *   <li>Up to {@value #MAX_ENTRIES_PER_REGION} active entries stay in each {@link MotionRegion} for linear
 *       crossfading over {@code blendInTicks} (default {@value #DEFAULT_BLEND_TICKS} ticks at {@value #TICKS_PER_SECOND} Hz);
 *       excess older entries fast-fade in 1 tick.</li>
 *   <li>Cyclic transitions can carry stride phase across clips ({@code preserveCyclePhase}).</li>
 *   <li>Face ({@link MotionRegion#EYES}, {@link MotionRegion#MOUTH}) and overlay ({@link MotionRegion#OVERLAY},
 *       {@link MotionRegion#OVERLAY_TALK}) regions automatically ramp back out on completion; core body regions
 *       ({@link MotionRegion#CORE_BODY}) hold their last frame and mark the queue done.</li>
 * </ul>
 */
public final class MotionRegionQueue {

    public static final int MAX_ENTRIES_PER_REGION = 3;
    public static final float DEFAULT_BLEND_TICKS = 16.0f;
    public static final float TICKS_PER_SECOND = 60.0f;

    /**
     * Configuration controlling how a clip is queued and blended into a {@link MotionRegion}.
     *
     * @param overlayInfluence   fraction in {@code [0..1]} this clip contributes to its region's overlay weight
     *                           ({@code 1.0} = full influence)
     * @param playbackRate       playback speed multiplier ({@code 1.0} = normal, {@code < 0} = reverse, {@code 0} = paused)
     * @param loopCount          number of full cycles before stopping ({@code 0} = loop indefinitely, {@code 1} = one-shot)
     * @param blendInTicks       crossfade-in duration in 60 Hz queue ticks ({@code 0} snaps to 1 tick)
     * @param fadeOutTicks       auto-fade-out duration in 60 Hz queue ticks once a finite face/overlay clip completes
     * @param startFrame         initial animation keyframe cursor when {@code preserveCyclePhase} is {@code false}
     * @param endFrameLimit      optional custom frame loop/stop limit ({@code <= 0} uses the clip's full frame range)
     * @param preserveCyclePhase when {@code true}, aligns the new clip's normalized cycle phase (plus half-blend lead)
     *                           to the previous clip in the same region (used for walk/run/strafe transitions)
     */
    public record EnqueueOptions(
            float overlayInfluence,
            float playbackRate,
            int loopCount,
            float blendInTicks,
            float fadeOutTicks,
            float startFrame,
            float endFrameLimit,
            boolean preserveCyclePhase
    ) {
        /** Creates an indefinitely looping status/locomotion preset at full overlay influence. */
        public static EnqueueOptions looping(float playbackRate, float blendInTicks, boolean preserveCyclePhase) {
            return new EnqueueOptions(1.0f, playbackRate, 0, blendInTicks, 1.0f, 0.0f, 0.0f, preserveCyclePhase);
        }

        /** Creates a single-play ({@code loopCount = 1}) preset for one-shot actions and overlays. */
        public static EnqueueOptions oneShot(float playbackRate, float blendInTicks, float fadeOutTicks) {
            return new EnqueueOptions(1.0f, playbackRate, 1, blendInTicks, fadeOutTicks, 0.0f, 0.0f, false);
        }
    }

    /**
     * Immutable sampled pose input representing one active entry in {@link PoseSnapshot}.
     *
     * @param animation clip asset to sample
     * @param frame     current keyframe cursor
     * @param weight    crossfade weight in {@code [0..1]} within its {@code region}
     * @param region    target skeletal region
     */
    public record Layer(
            SkeletonAnimationResource animation,
            float frame,
            float weight,
            MotionRegion region
    ) {
    }

    /**
     * Point-in-time pose evaluation bundle ordered body regions highest-first followed by overlays.
     *
     * @param layers               visible layers in compositing order
     * @param primaryOverlayWeight combined fade weight of {@link MotionRegion#OVERLAY} in {@code [0..1]}
     * @param talkOverlayWeight    combined fade weight of {@link MotionRegion#OVERLAY_TALK} in {@code [0..1]}
     */
    public record PoseSnapshot(
            List<Layer> layers,
            float primaryOverlayWeight,
            float talkOverlayWeight
    ) {
        /** Returns the combined fade weight for {@code region}, or {@code 0} for non-overlay regions. */
        public float overlayWeight(MotionRegion region) {
            if (region == MotionRegion.OVERLAY) {
                return primaryOverlayWeight;
            }
            if (region == MotionRegion.OVERLAY_TALK) {
                return talkOverlayWeight;
            }
            return 0.0f;
        }

        static PoseSnapshot capture(Map<MotionRegion, List<MotionRegionEntry>> entriesByRegion) {
            List<Layer> out = new ArrayList<>();
            for (MotionRegion region : MotionRegion.BODY_HIGHEST_FIRST) {
                collectRegionLayers(region, entriesByRegion.get(region), out);
            }
            float overlay5 = collectRegionLayers(
                    MotionRegion.OVERLAY, entriesByRegion.get(MotionRegion.OVERLAY), out);
            float overlay6 = collectRegionLayers(
                    MotionRegion.OVERLAY_TALK, entriesByRegion.get(MotionRegion.OVERLAY_TALK), out);
            return new PoseSnapshot(Collections.unmodifiableList(out), overlay5, overlay6);
        }

        private static float collectRegionLayers(
                MotionRegion region,
                List<MotionRegionEntry> entries,
                List<Layer> out
        ) {
            float overlayAcc = 0.0f;
            for (int i = 0; i < entries.size(); i++) {
                MotionRegionEntry entry = entries.get(i);
                overlayAcc = entry.overlayInfluence * entry.weight + (1.0f - entry.weight) * overlayAcc;
                // Skip entries fully occluded behind a newer entry already at full weight.
                if (i + 1 < entries.size() && entries.get(i + 1).weight >= 1.0f) {
                    continue;
                }
                // The base entry of an overlay renders full strength; region opacity lives in PoseSnapshot.
                float layerWeight = (i == 0 && region.isOverlay()) ? 1.0f : entry.weight;
                if (layerWeight < 1e-4f) {
                    continue;
                }
                out.add(new Layer(entry.animation, entry.frame, layerWeight, region));
            }
            return region.isOverlay() ? overlayAcc : 0.0f;
        }
    }

    private final EnumMap<MotionRegion, List<MotionRegionEntry>> entriesByRegion = new EnumMap<>(MotionRegion.class);
    private boolean done;

    public MotionRegionQueue() {
        for (MotionRegion region : MotionRegion.values()) {
            entriesByRegion.put(region, new ArrayList<>(MAX_ENTRIES_PER_REGION + 1));
        }
    }

    /** Enqueues {@code animation} onto a single {@link MotionRegion} using {@code options}. */
    public void enqueue(MotionRegion region, SkeletonAnimationResource animation, EnqueueOptions options) {
        if (region == null || animation == null || options == null) {
            return;
        }
        List<MotionRegionEntry> list = entriesByRegion.get(region);
        float blendTicks = options.blendInTicks() == 0.0f ? 1.0f : options.blendInTicks();
        int frameCount = animation.effectiveFrameCount();
        float loopFrames = frameCount > 1 ? (float) (frameCount - 1) : 1.0f;
        float keyframeSpeed = animation.keyFrameDuration() > 0.0f ? animation.keyFrameDuration() : 1.0f;
        MotionRegionEntry entry = new MotionRegionEntry(
                animation,
                loopFrames,
                keyframeSpeed,
                options.overlayInfluence(),
                options.fadeOutTicks(),
                options.endFrameLimit(),
                blendTicks,
                options.startFrame(),
                options.playbackRate(),
                options.loopCount()
        );

        if (!list.isEmpty()) {
            MotionRegionEntry previous = list.getLast();
            entry.frame = options.preserveCyclePhase()
                    ? MotionRegionEntry.computeCarriedStartFrame(
                            previous.frame, previous.loopFrameCount, previous.keyframeSpeed,
                            loopFrames, keyframeSpeed, options.playbackRate(), blendTicks)
                    : options.startFrame();
            previous.beginSupersededFadeOut(blendTicks);
        }

        list.add(entry);
        MotionRegionEntry.trimExcessEntries(list, MAX_ENTRIES_PER_REGION);
        if (region == MotionRegion.LOWER) {
            done = false;
        }
    }

    /**
     * Enqueues a multi-region motion clip keyed by retail region index ({@code 0..4} body or {@code 0..6}).
     * When {@link MotionRegion#LOWER} is updated, any previously completed core body region omitted by the
     * new clip is cleared so stale upper/skirt holds do not linger.
     */
    public Set<MotionRegion> enqueueBodyMotion(
            Map<Integer, SkeletonAnimationResource> regionChunks,
            EnqueueOptions options
    ) {
        EnumSet<MotionRegion> updated = EnumSet.noneOf(MotionRegion.class);
        if (regionChunks == null || regionChunks.isEmpty() || options == null) {
            return updated;
        }
        EnumSet<MotionRegion> previouslyCompleted = EnumSet.noneOf(MotionRegion.class);
        MotionRegion.CORE_BODY.stream().filter(this::isRegionCompleted).forEach(previouslyCompleted::add);

        for (Map.Entry<Integer, SkeletonAnimationResource> chunk : regionChunks.entrySet()) {
            MotionRegion region = MotionRegion.fromIndex(chunk.getKey());
            if (region != null && chunk.getValue() != null && updated.add(region)) {
                enqueue(region, chunk.getValue(), options);
            }
        }
        if (updated.contains(MotionRegion.LOWER)) {
            previouslyCompleted.stream()
                    .filter(region -> !updated.contains(region))
                    .forEach(region -> entriesByRegion.get(region).clear());
        }
        return updated;
    }

    /** Enqueues the first available chunk of an overlay clip onto {@link MotionRegion#OVERLAY} or {@link MotionRegion#OVERLAY_TALK}. */
    public boolean enqueueOverlay(
            MotionRegion overlayRegion,
            Collection<SkeletonAnimationResource> chunks,
            EnqueueOptions options
    ) {
        if (overlayRegion == null || !overlayRegion.isOverlay() || chunks == null || options == null) {
            return false;
        }
        for (SkeletonAnimationResource chunk : chunks) {
            if (chunk != null) {
                enqueue(overlayRegion, chunk, options);
                return true;
            }
        }
        return false;
    }

    /** Advances all regions by {@code dtSeconds} (converted to 60 Hz queue ticks). */
    public void tickSeconds(float dtSeconds) {
        if (dtSeconds > 0.0f) {
            tickTicks(dtSeconds * TICKS_PER_SECOND);
        }
    }

    /** Advances blend timers and animation cursors across all regions by {@code dtTicks} (at 60 Hz). */
    public void tickTicks(float dtTicks) {
        if (dtTicks <= 0.0f) {
            return;
        }
        for (MotionRegion region : MotionRegion.ALL_HIGHEST_FIRST) {
            stepRegionFades(region, dtTicks);
            advanceRegionFrames(region, dtTicks);
        }
    }

    private void stepRegionFades(MotionRegion region, float dtTicks) {
        List<MotionRegionEntry> list = entriesByRegion.get(region);
        int i = 0;
        while (i < list.size()) {
            if (list.get(i).stepFade(dtTicks)) {
                i++;
            } else if (i + 1 == list.size() && region.isCoreBodyRegion()) {
                done = true;
                break;
            } else {
                list.remove(i);
            }
        }
    }

    private void advanceRegionFrames(MotionRegion region, float dtTicks) {
        List<MotionRegionEntry> list = entriesByRegion.get(region);
        int size = list.size();
        for (int i = 0; i < size; i++) {
            MotionRegionEntry entry = list.get(i);
            if (entry.advanceFrame(dtTicks)) {
                if (region.autoFadesOnFinish()) {
                    entry.beginCompletionFadeOut();
                } else if (i + 1 == size) {
                    done = true;
                }
            }
        }
    }

    /** Updates playback speed multiplier on the newest entry in each active region. */
    public void setPlaybackRate(float playbackRate) {
        for (List<MotionRegionEntry> list : entriesByRegion.values()) {
            if (!list.isEmpty()) {
                list.getLast().playbackRate = playbackRate;
            }
        }
    }

    /** Forces all active entries in {@code region} into a replacement fade over {@code fadeOutTicks}. */
    public void fadeRegion(MotionRegion region, float fadeOutTicks) {
        if (region == null) {
            return;
        }
        for (MotionRegionEntry entry : entriesByRegion.get(region)) {
            entry.beginSupersededFadeOut(fadeOutTicks);
        }
    }

    /** Empties every region and clears {@link #isDone()}. */
    public void clear() {
        for (List<MotionRegionEntry> list : entriesByRegion.values()) {
            list.clear();
        }
        done = false;
    }

    /** Returns {@code true} if any entry in {@code region} has finished its finite loop count. */
    public boolean isRegionCompleted(MotionRegion region) {
        if (region == null) {
            return false;
        }
        for (MotionRegionEntry entry : entriesByRegion.get(region)) {
            if (entry.completed) {
                return true;
            }
        }
        return false;
    }

    /** Returns {@code true} once the active core-body clip completes its finite loop count or fade. */
    public boolean isDone() {
        return done;
    }

    public int regionEntryCount(MotionRegion region) {
        return region != null ? entriesByRegion.get(region).size() : 0;
    }

    public float latestWeight(MotionRegion region) {
        if (region == null) {
            return 0.0f;
        }
        List<MotionRegionEntry> list = entriesByRegion.get(region);
        return list.isEmpty() ? 0.0f : list.getLast().weight;
    }

    public float latestFrame(MotionRegion region) {
        if (region == null) {
            return 0.0f;
        }
        List<MotionRegionEntry> list = entriesByRegion.get(region);
        return list.isEmpty() ? 0.0f : list.getLast().frame;
    }

    /** Captures a compositing snapshot ordered body highest-first followed by overlays. */
    public PoseSnapshot snapshot() {
        return PoseSnapshot.capture(entriesByRegion);
    }

    @Override
    public String toString() {
        StringJoiner regionsJoiner = new StringJoiner(" ");
        for (MotionRegion region : MotionRegion.values()) {
            List<MotionRegionEntry> list = entriesByRegion.get(region);
            if (list.isEmpty()) {
                continue;
            }
            StringJoiner entriesJoiner = new StringJoiner(", ");
            for (MotionRegionEntry entry : list) {
                entriesJoiner.add(entry.describe());
            }
            regionsJoiner.add(region.name() + "[" + entriesJoiner + "]");
        }
        return "MotionRegionQueue{" + (regionsJoiner.length() == 0 ? "empty" : regionsJoiner.toString())
                + (done ? " DONE}" : "}");
    }
}
