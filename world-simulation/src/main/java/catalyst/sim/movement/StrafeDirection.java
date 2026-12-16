package catalyst.sim.movement;

/**
 * Directional movement quarter relative to actor facing, matching FFXI's
 * strafe/backpedal motion overrides ({@code mvr}, {@code mvb}, {@code mvl}).
 */
public enum StrafeDirection {
    NONE(null),
    FORWARD(null),
    RIGHT("mvr"),
    BACK("mvb"),
    LEFT("mvl");

    private final String clipPrefix;

    StrafeDirection(String clipPrefix) {
        this.clipPrefix = clipPrefix;
    }

    /**
     * Returns the 3-letter retail motion prefix ({@code "mvr"}, {@code "mvb"}, {@code "mvl"})
     * for strafe/backpedal directions, or {@code null} for {@link #NONE} and {@link #FORWARD}.
     */
    public String clipPrefix() {
        return clipPrefix;
    }

    /**
     * Resolves the effective locomotion clip prefix given a base forward prefix
     * (such as {@code "wlk"} or {@code "run"}).
     */
    public String resolveClipPrefix(String basePrefix) {
        return clipPrefix != null ? clipPrefix : basePrefix;
    }
}
