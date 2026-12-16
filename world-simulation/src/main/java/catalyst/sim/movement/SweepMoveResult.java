package catalyst.sim.movement;

import catalyst.sim.geometry.Vector3f;

/**
 * Output of a single {@link SweptSphereMover} step: resolved feet position, updated vertical state,
 * and collision outcome flags.
 */
public record SweepMoveResult(
        Vector3f position,
        VerticalBodyState bodyState,
        boolean hitWall,
        boolean hitFloor,
        boolean voidUndone,
        boolean rolledBack,
        byte liftSurfaceType
) {
}
