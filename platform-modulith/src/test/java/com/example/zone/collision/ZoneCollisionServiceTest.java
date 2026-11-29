// package com.example.zone.collision;
//
// import com.example.asset.collision.CollisionMap;
// import com.example.asset.config.FfxiPathConfig;
// import com.example.asset.geometry.RayHit;
// import com.example.asset.geometry.Vector3f;
// import com.example.config.ZoneServerProperties;
// import org.junit.jupiter.api.BeforeEach;
// import org.junit.jupiter.api.DisplayName;
// import org.junit.jupiter.api.Test;
//
// import java.util.Optional;
//
// import static org.junit.jupiter.api.Assertions.assertEquals;
// import static org.junit.jupiter.api.Assertions.assertFalse;
// import static org.junit.jupiter.api.Assertions.assertNotNull;
// import static org.junit.jupiter.api.Assertions.assertTrue;
// import static org.junit.jupiter.api.Assumptions.assumeTrue;
//
// class ZoneCollisionServiceTest {
//
//     private ZoneServerProperties props;
//     private ZoneCollisionService collisionService;
//
//     @BeforeEach
//     void setUp() {
//         props = new ZoneServerProperties();
//         props.setHost("127.0.0.1");
//         props.setPort(9000);
//         props.setZoneId(230); // South San d'Oria
//         props.setCollisionEnabled(true);
//         props.setMaxStepHeight(1.2f);
//         props.setMaxJumpHeight(3.5f);
//
//         collisionService = new ZoneCollisionService(props);
//         collisionService.init();
//     }
//
//     private static void assumeRetailZoneDatPresent() {
//         assumeTrue(
//                 FfxiPathConfig.resolveRomFile("ROM/1/31.DAT").isPresent(),
//                 "Skipping test: retail FFXI Zone 230 DAT (ROM/1/31.DAT) not present"
//         );
//     }
//
//     @Test
//     @DisplayName("ZoneCollisionService loads authoritative South San d'Oria (Zone 230) collision mesh")
//     void testLoadZoneCollision() {
//         assumeRetailZoneDatPresent();
//         assertTrue(collisionService.hasCollision(230), "Zone 230 should be loaded and present in collision cache");
//         assertTrue(collisionService.getCollisionMap(230).isPresent());
//         assertEquals(40, collisionService.getCollisionMap(230).get().numBlocksWide());
//     }
//
//     @Test
//     @DisplayName("Normal ground movement clamps to floor height without reconciliation flag")
//     void testGroundMovementClamping() {
//         assumeRetailZoneDatPresent();
//         // Spawn near (50, -30) in native FFXI coords, where floor is at y = 2.0f
//         ZoneCollisionService.MovementValidationResult res = collisionService.validateAndClamp(
//                 230,
//                 50.0f, 2.0f, -30.0f,
//                 49.5f, 1.8f, -30.0f
//         );
//
//         assertNotNull(res);
//         assertFalse(res.reconciled(), "Small step within maxStepHeight should not flag reconciliation");
//         assertEquals(2.0f, res.y(), 0.1f, "Height should be clamped to floor terrain level");
//     }
//
//     @Test
//     @DisplayName("Falling through the floor triggers reconciliation and snaps to ground")
//     void testFloorPenetrationReconciliation() {
//         assumeRetailZoneDatPresent();
//         // Target Y is far below floor (+Y=Down) at y = 10.0f
//         ZoneCollisionService.MovementValidationResult res = collisionService.validateAndClamp(
//                 230,
//                 50.0f, 2.0f, -30.0f,
//                 50.0f, 10.0f, -30.0f
//         );
//
//         assertTrue(res.reconciled(), "Penetrating below floor must flag reconciliation");
//         assertEquals("FLOOR_PENETRATION", res.reason());
//         assertEquals(2.0f, res.y(), 0.1f, "Height must be snapped back to floor level");
//     }
//
//     @Test
//     @DisplayName("Exceeding max jump/flight height triggers reconciliation and clamps to jump ceiling")
//     void testFlyHackReconciliation() {
//         assumeRetailZoneDatPresent();
//         // Target Y is 42m in the air (-Y=Up: floor is at y = 2.0f, maxJump is 3.5f -> ceiling = -1.5f)
//         ZoneCollisionService.MovementValidationResult res = collisionService.validateAndClamp(
//                 230,
//                 50.0f, 2.0f, -30.0f,
//                 50.0f, -40.0f, -30.0f
//         );
//
//         assertTrue(res.reconciled(), "Flying above max jump height must flag reconciliation");
//         assertEquals("EXCEEDED_MAX_JUMP_HEIGHT", res.reason());
//         assertEquals(-1.5f, res.y(), 0.15f, "Height must be clamped to floor - maxJumpHeight");
//     }
//
//     @Test
//     @DisplayName("Disabling collision in properties allows unconstrained movement")
//     void testCollisionDisabledPassThrough() {
//         props.setCollisionEnabled(false);
//         ZoneCollisionService unconstrainedService = new ZoneCollisionService(props);
//         unconstrainedService.init();
//
//         ZoneCollisionService.MovementValidationResult res = unconstrainedService.validateAndClamp(
//                 230,
//                 -50.0f, 2.0f, -30.0f,
//                 -50.0f, 100.0f, -30.0f
//         );
//
//         assertFalse(res.reconciled());
//         assertEquals(100.0f, res.y(), 0.001f);
//     }
//
//     @Test
//     @DisplayName("Dynamic ZoneDatLoader resolves West Ronfaure (100) and Port San d'Oria (232) collision meshes")
//     void testLoadZone100WestRonfaureAndOtherRetailZones() {
//         assumeTrue(
//                 FfxiPathConfig.resolveRomFile("ROM/0/120.DAT").isPresent(),
//                 "Skipping test: retail FFXI Zone 100 DAT (ROM/0/120.DAT) not present"
//         );
//
//         Optional<CollisionMap> westRonfaureOpt = collisionService.loadZoneCollision(100);
//         assertTrue(westRonfaureOpt.isPresent(), "Zone 100 (West Ronfaure) must resolve and load dynamically");
//         CollisionMap westRonfaure = westRonfaureOpt.get();
//         assertTrue(westRonfaure.allWorldSpaceTriangles().size() > 50_000,
//                 "Expected outdoor West Ronfaure collision mesh (>50k triangles), got "
//                         + westRonfaure.allWorldSpaceTriangles().size());
//
//         boolean foundGround = false;
//         for (int bz = 0; bz < westRonfaure.totalCellsZ() && !foundGround; bz += 4) {
//             for (int bx = 0; bx < westRonfaure.totalCellsX() && !foundGround; bx += 4) {
//                 float[] center = westRonfaure.getBlockCenterXZ(bx, bz);
//                 if (center == null) {
//                     continue;
//                 }
//                 Optional<RayHit> hit = westRonfaure.raycastFloor(
//                         new Vector3f(center[0], -2000.0f, center[1]), 0.0f, Float.POSITIVE_INFINITY, true);
//                 if (hit.isPresent() && Float.isFinite(hit.get().point().y())) {
//                     foundGround = true;
//                 }
//             }
//         }
//         assertTrue(foundGround, "Expected valid floor raycast hit in West Ronfaure (Zone 100)");
//     }
//
//     @Test
//     @DisplayName("Dynamic Zone 232 (Port San d'Oria) resolves and builds collision map when ROM/0/113.DAT is present")
//     void testLoadZone232PortSanDoria() {
//         assumeTrue(FfxiPathConfig.resolveRomFile("ROM/0/113.DAT").isPresent(),
//                 "Retail FFXI ROM/0/113.DAT not found");
//         Optional<CollisionMap> portSanDoriaOpt = collisionService.loadZoneCollision(232);
//         assertTrue(portSanDoriaOpt.isPresent(), "Zone 232 (Port San d'Oria) must resolve dynamically");
//         assertFalse(portSanDoriaOpt.get().allWorldSpaceTriangles().isEmpty());
//     }
// }
