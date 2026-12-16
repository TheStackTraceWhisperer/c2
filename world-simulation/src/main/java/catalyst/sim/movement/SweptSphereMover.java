package catalyst.sim.movement;


import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.CollisionMapQueries;
import catalyst.sim.collision.DynamicCollisionRegistry;
import catalyst.sim.volume.LiftRide;
import catalyst.sim.geometry.Vector3f;

import java.util.Objects;
import java.util.Optional;

/**
 * Retail-aligned swept-sphere character movement solver with 45° slope projection,
 * wall sliding, step-over risers, retail gravity/jump physics, void-undo, and dynamic doors/lifts.
 */
public final class SweptSphereMover {

    public static final float RADIUS = 0.5f;
    public static final float MARCH_STEP = 0.15f;
    public static final float SUB_SEGMENT_LENGTH = 4.0f;
    public static final float FLOOR_NORMAL_Y_MIN = 0.708f;
    public static final float GRAVITY = 29.4f;
    public static final float FALL_MAX = 30.0f;
    public static final float VOID_CHECK_DEPTH = 40.0f;

    private static final float RETAIL_GRAVITY_PER_TICK = 0.040833335f;
    private static final float RETAIL_TICKS_PER_SECOND = 60.0f;
    private static final float FIRST_FALL_CAP = 0.4f;
    private static final float MAX_GROUND_SLOPE_PROBE = 0.25f;
    private static final float FLAT_NORMAL_Y_THRESHOLD = 0.999f;
    private static final float FLOOR_RAY_UP_OFFSET = 0.5f;

    private final CollisionMap collisionMap;
    private final DynamicCollisionRegistry dynamicRegistry;
    private final SweepMoveConfig config;

    public SweptSphereMover(CollisionMap collisionMap) {
        this(collisionMap, null, SweepMoveConfig.RETAIL_DEFAULT);
    }

    public SweptSphereMover(CollisionMap collisionMap, DynamicCollisionRegistry dynamicRegistry) {
        this(collisionMap, dynamicRegistry, SweepMoveConfig.RETAIL_DEFAULT);
    }

    public SweptSphereMover(
            CollisionMap collisionMap,
            DynamicCollisionRegistry dynamicRegistry,
            SweepMoveConfig config
    ) {
        this.collisionMap = collisionMap;
        this.dynamicRegistry = dynamicRegistry;
        this.config = Objects.requireNonNull(config, "config must not be null");
    }

    public SweepMoveResult sweepHorizontal(Vector3f from, Vector3f targetPos) {
        if (from == null || targetPos == null) {
            return new SweepMoveResult(Vector3f.ZERO, VerticalBodyState.INITIAL, false, false, false, false, (byte) 0);
        }
        SweptSphereMarch.SweepOutcome out = SweptSphereMarch.sweep(
                collisionMap, dynamicRegistry, config, from, targetPos);
        VerticalBodyState nextState = new VerticalBodyState(0.0f, out.hitFloor(), out.floorNormal(), false);
        return new SweepMoveResult(out.position(), nextState, out.hitWall(), out.hitFloor(), false, out.rolledBack(),
                (byte) 0);
    }

    public static Optional<Float> queryWaterSurface(CollisionMap map, Vector3f position) {
        if (map == null || position == null) {
            return Optional.empty();
        }
        return CollisionMapQueries.queryWaterSurface(map, position);
    }

    public SweepMoveResult move(Vector3f from, Vector3f targetPos, float dtSeconds, VerticalBodyState bodyState) {
        return move(from, targetPos, dtSeconds, bodyState, 0.0f);
    }

    public SweepMoveResult move(
            Vector3f from,
            Vector3f targetPos,
            float dtSeconds,
            VerticalBodyState bodyState,
            float jumpImpulse
    ) {
        if (from == null || targetPos == null) {
            return new SweepMoveResult(Vector3f.ZERO, VerticalBodyState.INITIAL, false, false, false, false, (byte) 0);
        }
        VerticalBodyState state = bodyState != null ? bodyState : VerticalBodyState.INITIAL;
        float dt = Math.max(0.0f, Float.isFinite(dtSeconds) ? dtSeconds : 0.0f);
        boolean wasGrounded = state.grounded();

        Vector3f horizMove = computeHorizontalMove(from, targetPos, state, jumpImpulse);
        SweptSphereMarch.SweepOutcome horizOut = SweptSphereMarch.sweep(
                collisionMap, dynamicRegistry, config, from, from.add(horizMove));
        Vector3f pos = horizOut.position();
        float horizMoved = (float) Math.hypot(pos.x() - from.x(), pos.z() - from.z());

        float vy = computeNextVerticalVelocity(state, dt, jumpImpulse);
        float verticalStep = computeVerticalStep(
                state, horizMove, horizMoved, wasGrounded, jumpImpulse, vy, dt);
        SweptSphereMarch.SweepOutcome vertOut = SweptSphereMarch.sweep(
                collisionMap, dynamicRegistry, config, pos, new Vector3f(pos.x(), pos.y() + verticalStep, pos.z()));
        pos = vertOut.position();

        boolean grounded = vertOut.hitFloor();
        if (grounded) {
            vy = 0.0f;
        }
        Vector3f floorNormal = vertOut.hitFloor() ? vertOut.floorNormal() : state.floorNormal();

        Optional<CollisionMapQueries.FloorHitResult> floorCheck = queryFloorBelow(pos);
        if (floorCheck.isPresent()) {
            Vector3f n = floorCheck.get().normal();
            if (Math.abs(n.y()) > 0.7f) {
                floorNormal = n;
            }
        }

        return finalizeWithLiftsAndVoidCheck(
                from, pos, vy, grounded, floorNormal, wasGrounded, jumpImpulse,
                horizOut.hitWall() || vertOut.hitWall(),
                horizOut.hitFloor() || vertOut.hitFloor(),
                horizOut.rolledBack() || vertOut.rolledBack(),
                floorCheck.isPresent()
        );
    }

    private Vector3f computeHorizontalMove(
            Vector3f from, Vector3f targetPos, VerticalBodyState state, float jumpImpulse) {
        Vector3f horiz = new Vector3f(targetPos.x() - from.x(), 0.0f, targetPos.z() - from.z());
        float len = horiz.length();
        if (len <= 1e-7f || !state.grounded() || jumpImpulse > 0.0f) {
            return horiz;
        }
        Vector3f normal = state.floorNormal();
        Vector3f side = horiz.cross(normal).normalize();
        if (side.lengthSquared() <= 1e-12f) {
            return horiz;
        }
        Vector3f tangent = normal.cross(side).normalize();
        if (tangent.y() > 0.0f) {
            tangent = new Vector3f(tangent.x(), 0.0f, tangent.z());
        }
        return tangent.mul(len);
    }

    private float computeNextVerticalVelocity(VerticalBodyState state, float dt, float jumpImpulse) {
        if (jumpImpulse > 0.0f) {
            return Math.min(config.fallMax(), -jumpImpulse + config.gravity() * dt);
        }
        float baseVy = state.grounded() ? 0.0f : state.verticalVelocity();
        return Math.min(config.fallMax(), baseVy + config.gravity() * dt);
    }

    private float computeVerticalStep(
            VerticalBodyState state,
            Vector3f horizMove,
            float horizMoved,
            boolean wasGrounded,
            float jumpImpulse,
            float vy,
            float dt
    ) {
        if (jumpImpulse > 0.0f) {
            return vy * dt;
        }
        if (wasGrounded) {
            return computeGroundedVerticalStep(state, horizMove, horizMoved, dt);
        }
        float step = vy * dt;
        return !state.fell() ? Math.min(step, FIRST_FALL_CAP) : step;
    }

    private float computeGroundedVerticalStep(
            VerticalBodyState state, Vector3f horizMove, float horizMoved, float dt) {
        float ticks = Math.max(1.0f, dt * RETAIL_TICKS_PER_SECOND);
        float drop = RETAIL_GRAVITY_PER_TICK * ticks;
        if (horizMoved > 0.01f && horizMoved < drop) {
            drop = horizMoved;
        }
        float absNy = Math.abs(state.floorNormal().y());
        if (horizMove.y() >= 0.0f && absNy > config.floorNormalYMin() && absNy < FLAT_NORMAL_Y_THRESHOLD) {
            float sinOverCos = (float) Math.sqrt(Math.max(0.0f, 1.0f - absNy * absNy)) / absNy;
            float slopeDrop = horizMoved * sinOverCos + 0.01f;
            drop = Math.max(drop, slopeDrop);
        }
        return Math.min(drop, MAX_GROUND_SLOPE_PROBE);
    }

    private Optional<CollisionMapQueries.FloorHitResult> queryFloorBelow(Vector3f pos) {
        if (collisionMap == null) {
            return Optional.empty();
        }
        return CollisionMapQueries.raycastFloor(
                collisionMap, pos, FLOOR_RAY_UP_OFFSET, config.voidCheckDepth() + FLOOR_RAY_UP_OFFSET, true);
    }

    private SweepMoveResult finalizeWithLiftsAndVoidCheck(
            Vector3f from,
            Vector3f pos,
            float vy,
            boolean grounded,
            Vector3f floorNormal,
            boolean wasGrounded,
            float jumpImpulse,
            boolean hitWall,
            boolean hitFloor,
            boolean rolledBack,
            boolean hasFloorBelow
    ) {
        if (dynamicRegistry != null) {
            Optional<LiftRide> lift = dynamicRegistry.queryLiftAt(from, pos);
            if (lift.isPresent()) {
                LiftRide ride = lift.get();
                Vector3f liftPos = new Vector3f(pos.x(), ride.floorY(), pos.z());
                VerticalBodyState nextState = new VerticalBodyState(0.0f, true, Vector3f.UP, true);
                return new SweepMoveResult(liftPos, nextState, hitWall, true, false, rolledBack, ride.surfaceType());
            }
        }

        boolean voidUndone = false;
        Vector3f finalPos = pos;
        float finalVy = vy;
        boolean finalGrounded = grounded;
        if (config.voidUndoEnabled() && wasGrounded && jumpImpulse <= 0.0f && !hasFloorBelow) {
            finalPos = from;
            finalVy = 0.0f;
            finalGrounded = true;
            voidUndone = true;
        }

        VerticalBodyState nextState = new VerticalBodyState(finalVy, finalGrounded, floorNormal, true);
        return new SweepMoveResult(finalPos, nextState, hitWall, hitFloor, voidUndone, rolledBack, (byte) 0);
    }
}
