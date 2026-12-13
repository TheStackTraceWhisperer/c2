package com.example.zone.collision;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.CollisionMesh;
import com.example.asset.collision.CollisionObject;
import com.example.asset.collision.CollisionObjectGroup;
import com.example.asset.collision.CollisionTransform;
import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.Matrix4f;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.TriFlags;
import com.example.asset.geometry.Vector3f;
import com.example.common.protocol.MovementFlags;
import com.example.config.ZoneServerProperties;
import com.example.support.SyntheticCollisionFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class ZoneCollisionServiceEdgeCaseTest {

  private ZoneCollisionService collisionService;

  @BeforeEach
  void setUp() {
    ZoneServerProperties props = new ZoneServerProperties();
    props.setHost("127.0.0.1");
    props.setPort(9000);
    props.setZoneId(230);
    props.setCollisionEnabled(true);
    props.setMaxStepHeight(1.2f);
    props.setMaxJumpHeight(3.5f);

    CollisionMap syntheticMap = SyntheticCollisionFixtures.flatFloorWithWallMap(2.0f);
    collisionService = new ZoneCollisionService(
      props,
      zoneId -> zoneId == 230 ? Optional.of(syntheticMap) : Optional.empty()
    );
    collisionService.init();
  }

  @Test
  @DisplayName("Pure vertical movement skips zero-length wall segment normalization without producing NaN")
  void testPureVerticalMovementAvoidsNaN() {
    ZoneCollisionService.MovementValidationResult res = collisionService.validateAndClamp(
      230,
      1.95f, 0.0f, 0.0f,
      1.95f, -1.5f, 0.0f,
      MovementFlags.JUMP
    );

    assertThat(Float.isFinite(res.x())).isTrue();
    assertThat(Float.isFinite(res.y())).isTrue();
    assertThat(Float.isFinite(res.z())).isTrue();
    assertThat(res.x()).isEqualTo(1.95f);
    assertThat(res.y()).isCloseTo(-1.5f, offset(0.001f));
    assertThat(res.z()).isEqualTo(0.0f);
    assertThat(res.reconciled()).isFalse();
  }

  @Test
  @DisplayName("Airborne jump/falling flags preserve height within maxJump while still clamping floor penetration and ceiling")
  void testJumpMotionNotSnappedDownToFloor() {
    // 1. Upward jump motion (-Y=Up) within maxJump (0.8m <= 3.5m) must NOT snap down to floorY (0.0f)
    ZoneCollisionService.MovementValidationResult jumpRes = collisionService.validateAndClamp(
      230,
      0.0f, 0.0f, 0.0f,
      0.0f, -0.8f, 0.0f,
      MovementFlags.JUMP
    );
    assertThat(jumpRes.reconciled()).isFalse();
    assertThat(jumpRes.y()).isCloseTo(-0.8f, offset(0.001f));

    // 2. Falling motion above floor within maxJump also stays airborne until landing
    ZoneCollisionService.MovementValidationResult fallRes = collisionService.validateAndClamp(
      230,
      0.0f, -1.4f, 0.0f,
      0.0f, -0.9f, 0.0f,
      MovementFlags.FALLING
    );
    assertThat(fallRes.reconciled()).isFalse();
    assertThat(fallRes.y()).isCloseTo(-0.9f, offset(0.001f));

    // 3. Ground movement (no jump/falling flag) with heightAboveFloor <= maxStep still clamps to floorY
    ZoneCollisionService.MovementValidationResult groundRes = collisionService.validateAndClamp(
      230,
      0.0f, 0.0f, 0.0f,
      0.5f, -0.2f, 0.0f
    );
    assertThat(groundRes.reconciled()).isFalse();
    assertThat(groundRes.y()).isCloseTo(0.0f, offset(0.001f));

    // 4. Jumping above maxJump is still clamped to floorY - maxJump
    ZoneCollisionService.MovementValidationResult overJumpRes = collisionService.validateAndClamp(
      230,
      0.0f, 0.0f, 0.0f,
      0.0f, -5.0f, 0.0f,
      MovementFlags.JUMP
    );
    assertThat(overJumpRes.reconciled()).isTrue();
    assertThat(overJumpRes.reason()).isEqualTo("EXCEEDED_MAX_JUMP_HEIGHT");
    assertThat(overJumpRes.y()).isCloseTo(-3.5f, offset(0.001f));

    // 5. Falling below floor (+Y=Down) still snaps up to floorY
    ZoneCollisionService.MovementValidationResult underFloorRes = collisionService.validateAndClamp(
      230,
      0.0f, -0.5f, 0.0f,
      0.0f, 1.0f, 0.0f,
      MovementFlags.FALLING
    );
    assertThat(underFloorRes.reconciled()).isTrue();
    assertThat(underFloorRes.reason()).isEqualTo("FLOOR_PENETRATION");
    assertThat(underFloorRes.y()).isCloseTo(0.0f, offset(0.001f));
  }

  @Test
  @DisplayName("Swept-sphere wall check blocks penetration at radius 0.5m and slides diagonally")
  void testWallBlockedReconciliation() {
    ZoneCollisionService.MovementValidationResult wallRes = collisionService.validateAndClamp(
      230,
      1.2f, 0.0f, 0.0f,
      2.5f, 0.0f, 0.0f,
      MovementFlags.FORWARD
    );
    assertThat(wallRes.reconciled()).isTrue();
    assertThat(wallRes.reason()).isEqualTo("WALL_BLOCKED");
    assertThat(wallRes.x()).isBetween(1.2f, 1.5f);

    ZoneCollisionService.MovementValidationResult slideRes = collisionService.validateAndClamp(
      230,
      1.4f, 0.0f, 0.0f,
      2.4f, 0.0f, 1.0f,
      MovementFlags.FORWARD
    );
    assertThat(slideRes.reconciled()).isTrue();
    assertThat(slideRes.x()).isLessThanOrEqualTo(1.55f);
    assertThat(slideRes.z()).isGreaterThan(0.5f);
  }

  @Test
  @DisplayName("50m and 80m free-falls descend smoothly without maxJump teleport, while upward fly-hacks and excessive fall teleports are clamped")
  void testLongDropsAndFlyHackDistinction() {
    // 50m drop descending smoothly
    ZoneCollisionService.MovementValidationResult drop50 = collisionService.validateAndClamp(
      230,
      0.0f, -50.0f, 0.0f,
      0.0f, -48.0f, 0.0f,
      MovementFlags.FALLING
    );
    assertThat(drop50.reconciled()).isFalse();
    assertThat(drop50.y()).isCloseTo(-48.0f, offset(0.001f));

    // 80m drop descending at terminal velocity (~2.5m per 50ms tick)
    ZoneCollisionService.MovementValidationResult drop80 = collisionService.validateAndClamp(
      230,
      0.0f, -80.0f, 0.0f,
      0.0f, -77.5f, 0.0f,
      MovementFlags.FALLING
    );
    assertThat(drop80.reconciled()).isFalse();
    assertThat(drop80.y()).isCloseTo(-77.5f, offset(0.001f));

    // Downward teleport exceeding terminal fall step is clamped
    ZoneCollisionService.MovementValidationResult fastDrop = collisionService.validateAndClamp(
      230,
      0.0f, -80.0f, 0.0f,
      0.0f, -20.0f, 0.0f,
      MovementFlags.FALLING
    );
    assertThat(fastDrop.reconciled()).isTrue();
    assertThat(fastDrop.reason()).isEqualTo("EXCEEDED_TERMINAL_FALL_VELOCITY");
    assertThat(fastDrop.y()).isCloseTo(-80.0f + ZoneCollisionService.MAX_TERMINAL_FALL_STEP, offset(0.001f));

    // Upward fly-hack while airborne at -50m is clamped back to startY
    ZoneCollisionService.MovementValidationResult flyHack = collisionService.validateAndClamp(
      230,
      0.0f, -50.0f, 0.0f,
      0.0f, -52.0f, 0.0f,
      MovementFlags.JUMP
    );
    assertThat(flyHack.reconciled()).isTrue();
    assertThat(flyHack.reason()).isEqualTo("EXCEEDED_MAX_JUMP_HEIGHT");
    assertThat(flyHack.y()).isCloseTo(-50.0f, offset(0.001f));
  }

  @Test
  @DisplayName("Eliminates (1.2m, 3.5m] grounded floating dead zone and 15cm airborne underground blind spot")
  void testFloatingDeadZoneAndAirborneUndergroundBlindSpotEliminated() {
    // Grounded entity floating at 2.5m (inside old (1.2, 3.5] dead zone) must snap to floorY
    ZoneCollisionService.MovementValidationResult floatingGrounded = collisionService.validateAndClamp(
      230,
      0.0f, -2.5f, 0.0f,
      0.2f, -2.5f, 0.0f,
      MovementFlags.FORWARD
    );
    assertThat(floatingGrounded.reconciled()).isTrue();
    assertThat(floatingGrounded.y()).isCloseTo(0.0f, offset(0.001f));

    // Airborne entity 8cm below floor (+0.08f in +Y=Down) must clamp to floorY (old 15cm blind spot)
    ZoneCollisionService.MovementValidationResult shallowUnderground = collisionService.validateAndClamp(
      230,
      0.0f, -0.3f, 0.0f,
      0.0f, 0.08f, 0.0f,
      MovementFlags.FALLING
    );
    assertThat(shallowUnderground.reconciled()).isTrue();
    assertThat(shallowUnderground.reason()).isEqualTo("FLOOR_PENETRATION");
    assertThat(shallowUnderground.y()).isCloseTo(0.0f, offset(0.001f));
  }

  @Test
  @DisplayName("Walking or jumping under a 1.8m overpass/bridge never teleports onto the bridge deck")
  void testOverpassNonTeleport() {
    CollisionMap bridgeMap = buildOverpassMap(-1.8f);
    ZoneServerProperties props = new ZoneServerProperties();
    props.setHost("127.0.0.1");
    props.setPort(9000);
    props.setZoneId(230);
    props.setCollisionEnabled(true);
    props.setMaxStepHeight(1.2f);
    props.setMaxJumpHeight(3.5f);

    ZoneCollisionService svc = new ZoneCollisionService(props, id -> Optional.of(bridgeMap));
    svc.init();

    // Walking horizontally under bridge at y=0.0 must stay at y=0.0 (old 2.0f ray offset grabbed -1.8f bridge!)
    ZoneCollisionService.MovementValidationResult underWalk = svc.validateAndClamp(
      230,
      0.0f, 0.0f, 0.0f,
      0.5f, 0.0f, 0.0f,
      MovementFlags.FORWARD
    );
    assertThat(underWalk.reconciled()).isFalse();
    assertThat(underWalk.y()).isCloseTo(0.0f, offset(0.001f));

    // Jumping 0.7m under bridge must stay at -0.7f, not snap onto -1.8f bridge
    ZoneCollisionService.MovementValidationResult underJump = svc.validateAndClamp(
      230,
      0.0f, 0.0f, 0.0f,
      0.2f, -0.7f, 0.0f,
      MovementFlags.JUMP
    );
    assertThat(underJump.reconciled()).isFalse();
    assertThat(underJump.y()).isCloseTo(-0.7f, offset(0.001f));

    // Walking on top of the bridge stays on the bridge deck (-1.8f)
    ZoneCollisionService.MovementValidationResult onBridge = svc.validateAndClamp(
      230,
      0.0f, -1.8f, 0.0f,
      0.5f, -1.8f, 0.0f,
      MovementFlags.FORWARD
    );
    assertThat(onBridge.reconciled()).isFalse();
    assertThat(onBridge.y()).isCloseTo(-1.8f, offset(0.001f));

    // findGroundedFloorY beneath bridge returns ground (0.0f), from high spawn returns bridge (-1.8f)
    assertThat(svc.findGroundedFloorY(0.0f, 0.0f, 0.0f)).isPresent()
      .get().satisfies(y -> assertThat(y).isCloseTo(0.0f, offset(0.001f)));
    assertThat(svc.findGroundedFloorY(0.0f, -80.0f, 0.0f)).isPresent()
      .get().satisfies(y -> assertThat(y).isCloseTo(-1.8f, offset(0.001f)));
  }

  @Test
  @DisplayName("Sloped wall raycast catches elevated barriers intersected along diagonal climb/fall paths")
  void testSlopedWallRaycastDetectsElevatedBarrier() {
    // Floor at y=0, plus an elevated hanging wall at x=2.0 spanning y in [-4.0, -1.5] (clear at ground waist -0.8f)
    List<CollisionTriangle> tris = List.of(
      new CollisionTriangle(new Vector3f(-50f, 0f, -50f), new Vector3f(50f, 0f, -50f), new Vector3f(50f, 0f, 50f),
        Vector3f.UP, new TriFlags(0), TerrainType.STONE),
      new CollisionTriangle(new Vector3f(-50f, 0f, -50f), new Vector3f(50f, 0f, 50f), new Vector3f(-50f, 0f, 50f),
        Vector3f.UP, new TriFlags(0), TerrainType.STONE),
      new CollisionTriangle(new Vector3f(2f, -4f, -10f), new Vector3f(2f, -1.5f, -10f), new Vector3f(2f, -1.5f, 10f),
        new Vector3f(-1f, 0f, 0f), new TriFlags(0), TerrainType.STONE),
      new CollisionTriangle(new Vector3f(2f, -4f, -10f), new Vector3f(2f, -1.5f, 10f), new Vector3f(2f, -4f, 10f),
        new Vector3f(-1f, 0f, 0f), new TriFlags(0), TerrainType.STONE)
    );
    CollisionMap map = singleCellMap(tris);
    ZoneServerProperties props = new ZoneServerProperties();
    props.setHost("127.0.0.1");
    props.setPort(9000);
    props.setZoneId(230);
    props.setCollisionEnabled(true);
    ZoneCollisionService svc = new ZoneCollisionService(props, id -> Optional.of(map));
    svc.init();

    // Walking flat under hanging wall (waist at -0.8f) passes cleanly
    ZoneCollisionService.MovementValidationResult flatWalk = svc.validateAndClamp(
      230,
      1.5f, 0.0f, 0.0f,
      2.5f, 0.0f, 0.0f,
      MovementFlags.FORWARD
    );
    assertThat(flatWalk.reconciled()).isFalse();
    assertThat(flatWalk.x()).isCloseTo(2.5f, offset(0.001f));

    // Jumping diagonally into the elevated wall (waist -0.8f -> -2.8f crosses x=2.0 at y=-1.8f) is blocked
    ZoneCollisionService.MovementValidationResult diagonalJump = svc.validateAndClamp(
      230,
      1.5f, 0.0f, 0.0f,
      2.5f, -2.0f, 0.0f,
      MovementFlags.JUMP
    );
    assertThat(diagonalJump.reconciled()).isTrue();
    assertThat(diagonalJump.reason()).isEqualTo("WALL_BLOCKED");
    assertThat(diagonalJump.x()).isBetween(1.2f, 1.5f);
  }

  @Test
  @DisplayName("findGroundedFloorY locates floors up to 256m below high spawn coordinates")
  void testFindGroundedFloorYLongRange() {
    assertThat(collisionService.findGroundedFloorY(0.0f, -80.0f, 0.0f)).isPresent()
      .get().satisfies(y -> assertThat(y).isCloseTo(0.0f, offset(0.001f)));
    assertThat(collisionService.findGroundedFloorY(0.0f, -200.0f, 0.0f)).isPresent()
      .get().satisfies(y -> assertThat(y).isCloseTo(0.0f, offset(0.001f)));
    assertThat(collisionService.findGroundedFloorY(999, 0.0f, -10.0f, 0.0f)).isEmpty();
  }

  private static CollisionMap buildOverpassMap(float bridgeY) {
    List<CollisionTriangle> tris = List.of(
      // Ground floor at y = 0.0
      new CollisionTriangle(new Vector3f(-50f, 0f, -50f), new Vector3f(50f, 0f, -50f), new Vector3f(50f, 0f, 50f),
        Vector3f.UP, new TriFlags(0), TerrainType.STONE),
      new CollisionTriangle(new Vector3f(-50f, 0f, -50f), new Vector3f(50f, 0f, 50f), new Vector3f(-50f, 0f, 50f),
        Vector3f.UP, new TriFlags(0), TerrainType.STONE),
      // Overhead bridge deck at y = bridgeY
      new CollisionTriangle(new Vector3f(-50f, bridgeY, -50f), new Vector3f(50f, bridgeY, -50f), new Vector3f(50f, bridgeY, 50f),
        Vector3f.UP, new TriFlags(0), TerrainType.WOOD),
      new CollisionTriangle(new Vector3f(-50f, bridgeY, -50f), new Vector3f(50f, bridgeY, 50f), new Vector3f(-50f, bridgeY, 50f),
        Vector3f.UP, new TriFlags(0), TerrainType.WOOD)
    );
    return singleCellMap(tris);
  }

  private static CollisionMap singleCellMap(List<CollisionTriangle> tris) {
    BoundingBox.Builder bbox = BoundingBox.builder();
    for (CollisionTriangle tri : tris) {
      bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
    }
    CollisionMesh mesh = new CollisionMesh(1, tris, bbox.build());
    Matrix4f id = new Matrix4f();
    CollisionTransform transform = new CollisionTransform(1, id, id, 0, 0, null, 0, "");
    CollisionObject obj = new CollisionObject(1, mesh, transform);
    CollisionObjectGroup group = new CollisionObjectGroup(1, List.of(obj));
    return new CollisionMap(1, 1, 200, 200, 1, 1, new CollisionObjectGroup[][]{{group}});
  }
}
