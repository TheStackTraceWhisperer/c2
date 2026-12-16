package catalyst.client.engine.animation;

import java.util.List;

/**
 * The seven skeletal animation regions in FFXI's layered motion system (matching retail {@code FFXiMain}).
 *
 * <p>Regions fall into three bands:
 * <ul>
 *   <li><b>Core body ({@link #LOWER}, {@link #UPPER}, {@link #SKIRT}):</b> Primary body posture and locomotion.
 *       Higher regions own their animated joints; completing a finite lower-body clip marks the queue done, and
 *       starting a new lower-body clip clears any previously completed core-body regions.</li>
 *   <li><b>Face ({@link #EYES}, {@link #MOUTH}):</b> Facial expression tracks that still participate in the body pass
 *       above core body regions, but automatically fade out once a finite clip finishes.</li>
 *   <li><b>Overlays ({@link #OVERLAY}, {@link #OVERLAY_TALK}):</b> Additive action layers (hit flinches,
 *       weapon draw/sheathe, talk gestures) composited on top of the active body pose, auto-fading out on completion.</li>
 * </ul>
 */
public enum MotionRegion {

    LOWER(0),
    UPPER(1),
    SKIRT(2),
    EYES(3),
    MOUTH(4),
    OVERLAY(5),
    OVERLAY_TALK(6);

    /** Body regions in compositing order: highest-priority face/skirt/upper tracks first, lower body last. */
    public static final List<MotionRegion> BODY_HIGHEST_FIRST = List.of(MOUTH, EYES, SKIRT, UPPER, LOWER);

    /** Core locomotion/posture regions whose completion drives {@link MotionRegionQueue#isDone()}. */
    public static final List<MotionRegion> CORE_BODY = List.of(LOWER, UPPER, SKIRT);

    /** Additive overlay regions applied on top of the resolved body pose. */
    public static final List<MotionRegion> OVERLAYS = List.of(OVERLAY, OVERLAY_TALK);

    /** All seven regions ordered from highest overlay/face layer down to {@link #LOWER}. */
    public static final List<MotionRegion> ALL_HIGHEST_FIRST =
            List.of(OVERLAY_TALK, OVERLAY, MOUTH, EYES, SKIRT, UPPER, LOWER);

    private static final MotionRegion[] BY_INDEX = values();

    private final int index;

    MotionRegion(int index) {
        this.index = index;
    }

    /** Zero-based retail motion slot index ({@code 0..6}). */
    public int index() {
        return index;
    }

    /** Returns {@code true} for core body bands ({@link #LOWER}, {@link #UPPER}, {@link #SKIRT}). */
    public boolean isCoreBodyRegion() {
        return index < EYES.index;
    }

    /** Returns {@code true} for additive overlay bands ({@link #OVERLAY}, {@link #OVERLAY_TALK}). */
    public boolean isOverlay() {
        return index >= OVERLAY.index;
    }

    /** Returns {@code true} for face and overlay bands that automatically ramp out after a finite clip completes. */
    public boolean autoFadesOnFinish() {
        return index >= EYES.index;
    }

    /** Looks up a region by retail slot index ({@code 0..6}), returning {@code null} if {@code null} or out of range. */
    public static MotionRegion fromIndex(Integer index) {
        return index != null ? fromIndex(index.intValue()) : null;
    }

    /** Looks up a region by retail slot index ({@code 0..6}), returning {@code null} if out of range. */
    public static MotionRegion fromIndex(int index) {
        if (index < 0 || index >= BY_INDEX.length) {
            return null;
        }
        return BY_INDEX[index];
    }
}
