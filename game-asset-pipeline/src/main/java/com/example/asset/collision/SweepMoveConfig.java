package com.example.asset.collision;

/**
 * Configuration parameters for {@link SweptSphereMover} matching retail FFXI physics.
 */
public record SweepMoveConfig(
        float radius,
        float marchStep,
        float subSegmentLength,
        float floorNormalYMin,
        float gravity,
        float fallMax,
        float voidCheckDepth,
        boolean voidUndoEnabled
) {

    public static final SweepMoveConfig RETAIL_DEFAULT = new SweepMoveConfig(
            0.5f,
            0.15f,
            4.0f,
            0.708f,
            29.4f,
            30.0f,
            40.0f,
            true
    );
}
