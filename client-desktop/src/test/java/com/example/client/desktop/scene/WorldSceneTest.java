package com.example.client.desktop.scene;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.CollisionMesh;
import com.example.asset.collision.CollisionObject;
import com.example.asset.collision.CollisionObjectGroup;
import com.example.asset.collision.CollisionTransform;
import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.TriFlags;
import com.example.asset.interaction.ZoneInteraction;
import com.example.client.desktop.renderer.ZoneLineRenderer;
import com.ffxi.model.SkeletonResource;
import com.ffxi.viewer.AuthenticCharacterInstance;
import com.ffxi.viewer.model.LoadedCharacter;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class WorldSceneTest {

    @Test
    @DisplayName("WorldScene shares injected SceneCamera and syncs target from localPlayerActor in THIRD_PERSON update()")
    void testWorldSceneSharedSceneCameraAndVectors() {
        SceneCamera sharedCamera = new SceneCamera();
        try (WorldScene scene = new WorldScene(sharedCamera)) {
            assertSame(sharedCamera, scene.getCamera());

            SceneActor player = new SceneActor(1L, "Aldo", SceneActor.ActorType.PLAYER);
            player.setPosition(12.5f, -3.0f, 44.0f);
            scene.setLocalPlayer(player);

            scene.update(0.016f, com.example.common.time.VanadielTime.now());

            assertEquals(12.5f, scene.getCamera().getTargetX(), 1e-4f);
            assertEquals(-3.0f, scene.getCamera().getTargetY(), 1e-4f);
            assertEquals(44.0f, scene.getCamera().getTargetZ(), 1e-4f);
        }
    }

    @Test
    @DisplayName("WorldScene manages scene actors, normalizes yaw into [0, 360), and disposes visual instances on remove/close")
    void testWorldSceneActorManagementAndDisposal() {
        LoadedCharacter dummyChar = new LoadedCharacter(
                new SkeletonResource("skel", "29", 0, 0, 0, 0, 0, 0, 0, 0, 0),
                List.of(),
                Map.of(),
                List.of(),
                List.of(),
                1.0f,
                0.0f,
                new Vector3f(),
                Map.of(),
                1.0f
        );

        AtomicBoolean playerClosed = new AtomicBoolean(false);
        AtomicBoolean npcClosed = new AtomicBoolean(false);
        AtomicBoolean remote2Closed = new AtomicBoolean(false);

        AuthenticCharacterInstance playerModel = new AuthenticCharacterInstance(
                dummyChar, List.of(), null, false, () -> playerClosed.set(true));
        AuthenticCharacterInstance npcModel = new AuthenticCharacterInstance(
                dummyChar, List.of(), null, false, () -> npcClosed.set(true));

        try (WorldScene scene = new WorldScene()) {
            SceneActor player = new SceneActor(1L, "Aldo", SceneActor.ActorType.PLAYER);
            player.setPosition(15.0f, 0.0f, -30.0f);
            player.setRotation(-45.0f);
            player.setVisualModel(playerModel);
            scene.setLocalPlayer(player);

            assertEquals(315.0f, player.getYaw(), 1e-4f);
            assertSame(player, scene.getLocalPlayerActor());
            assertTrue(player.isLocalPlayer());

            SceneActor npc = new SceneActor(2L, "Kupipi", SceneActor.ActorType.NPC);
            npc.setPosition(12.0f, 0.0f, -25.0f);
            npc.setYaw(355.0f);
            npc.setTargetTransform(14.0f, 0.0f, -25.0f, 725.0f, 0f, 0f, 0f);
            npc.setVisualModel(npcModel);
            scene.addActor(npc);

            scene.update(0.016f, com.example.common.time.VanadielTime.now());
            assertTrue(npc.getYaw() > 355.0f && npc.getYaw() < 360.0f,
                    "Normalized target yaw (725 -> 5 deg) must turn clockwise across 360 toward 5 deg, got " + npc.getYaw());
            assertEquals(2, scene.getActors().size());
            assertSame(npc, scene.getActor(2L));

            scene.removeActor(2L);
            assertNull(scene.getActor(2L));
            assertTrue(npcClosed.get(), "removeActor must dispose AuthenticCharacterInstance");
            assertEquals(1, scene.getActors().size());

            SceneActor remote2 = new SceneActor(3L, "Curilla", SceneActor.ActorType.NPC);
            AuthenticCharacterInstance remote2Model = new AuthenticCharacterInstance(
                    dummyChar, List.of(), null, false, () -> remote2Closed.set(true));
            remote2.setVisualModel(remote2Model);
            scene.addActor(remote2);
            scene.clearRemoteActors();
            assertTrue(remote2Closed.get(), "clearRemoteActors must dispose remote actors");
            assertFalse(playerClosed.get(), "clearRemoteActors must keep local player active");
            assertSame(player, scene.getActor(1L));
        }
        assertTrue(playerClosed.get(), "WorldScene.close must dispose remaining actor visual models");
    }


    @Test
    @DisplayName("WorldScene.resolveEffectModelMatrix aligns local +X toward camera for BillboardMode.CAMERA")
    void testCameraOrientationModeAlignsLocalXAxisTowardCamera() {
        Vector3f camPos = new Vector3f(12.0f, -5.0f, 34.0f);
        Matrix4f viewMat = new Matrix4f();
        float scale = 70.0f;

        Vector3f[] positions = {
                new Vector3f(camPos.x + 1000.0f, camPos.y, camPos.z),          // East horizon (dawn)
                new Vector3f(camPos.x - 600.0f, camPos.y - 500.0f, camPos.z + 250.0f), // Elevated dusk/sky
                new Vector3f(camPos.x, camPos.y - 1000.0f, camPos.z)           // Overhead zenith (noon, +Y down so sun is at camY - 1000)
        };

        for (Vector3f objPos : positions) {
            Matrix4f baseModel = new Matrix4f().translation(objPos).scale(scale);
            Matrix4f resolved = WorldScene.resolveEffectModelMatrix(
                    baseModel,
                    com.ffxi.viewer.renderer.ZoneEffectParams.BillboardMode.CAMERA,
                    camPos,
                    viewMat
            );
            Vector3f tip = resolved.transformPosition(new Vector3f(1.0f, 0.0f, 0.0f));
            Vector3f actualAxis = tip.sub(objPos, new Vector3f());
            assertTrue(Float.isFinite(actualAxis.x) && Float.isFinite(actualAxis.y) && Float.isFinite(actualAxis.z));
            assertEquals(scale, actualAxis.length(), 1e-2f, "Scale must be preserved");
            Vector3f expectedDir = new Vector3f(camPos).sub(objPos).normalize();
            actualAxis.normalize();
            assertEquals(expectedDir.x, actualAxis.x, 1e-4f);
            assertEquals(expectedDir.y, actualAxis.y, 1e-4f);
            assertEquals(expectedDir.z, actualAxis.z, 1e-4f);
        }
    }

    @Test
    @DisplayName("WorldScene defaults renderZoneLines=true, swaps/unloads local player visuals leak-free, and clears stale state on missing zone")
    void testWorldSceneZoneLineToggleVisualSwapAndFailedLoadCleanup() {
        LoadedCharacter dummyChar = new LoadedCharacter(
                new SkeletonResource("skel", "29", 0, 0, 0, 0, 0, 0, 0, 0, 0),
                List.of(), Map.of(), List.of(), List.of(),
                1.0f, 0.0f, new Vector3f(), Map.of(), 1.0f
        );
        AtomicBoolean firstClosed = new AtomicBoolean(false);
        AtomicBoolean secondClosed = new AtomicBoolean(false);
        AuthenticCharacterInstance visual1 = new AuthenticCharacterInstance(
                dummyChar, List.of(), null, false, () -> firstClosed.set(true));
        AuthenticCharacterInstance visual2 = new AuthenticCharacterInstance(
                dummyChar, List.of(), null, false, () -> secondClosed.set(true));

        try (WorldScene scene = new WorldScene()) {
            assertTrue(scene.isRenderZoneLines(), "1px zone line renderer must be enabled by default");
            scene.setRenderZoneLines(false);
            assertFalse(scene.isRenderZoneLines());
            scene.setRenderZoneLines(true);
            assertTrue(scene.isRenderZoneLines());

            SceneActor player = new SceneActor(1L, "Aldo", SceneActor.ActorType.PLAYER);
            player.setVisualModel(visual1);
            scene.setLocalPlayer(player);

            scene.replaceLocalPlayerVisual(visual2);
            assertTrue(firstClosed.get(), "Previous local visual must be closed on swap");
            assertFalse(secondClosed.get());
            assertSame(visual2, player.getVisualModel());

            scene.unloadLocalPlayerVisual();
            assertTrue(secondClosed.get(), "Current local visual must be closed on unload");
            assertNull(player.getVisualModel());

            // Loading a non-existent zone must clear stale loadedZone & zoneInteractions
            scene.loadZone(java.nio.file.Path.of("/nonexistent-ffxi-root"), 99999);
            assertNull(scene.getLoadedZone());
            assertTrue(scene.getZoneInteractions().isEmpty());
        }
    }

    @Test
    @DisplayName("ZoneLineRenderer builds floor-sampled 1px vertices with -0.05f FFXI upward offset and excludes Mog House/entrances")
    void testZoneLineRendererBuildsFloorSampledVerticesExcludingMogHouse() {
        // Build a flat floor at y = -2.0f in native FFXI coords (-Y = Up)
        var v0 = new com.example.asset.geometry.Vector3f(-50f, -2.0f, -50f);
        var v1 = new com.example.asset.geometry.Vector3f(50f, -2.0f, -50f);
        var v2 = new com.example.asset.geometry.Vector3f(50f, -2.0f, 50f);
        var v3 = new com.example.asset.geometry.Vector3f(-50f, -2.0f, 50f);
        var upNormal = new com.example.asset.geometry.Vector3f(0f, -1f, 0f);
        List<CollisionTriangle> floorTris = List.of(
                new CollisionTriangle(v0, v1, v2, upNormal, new TriFlags(0), TerrainType.STONE),
                new CollisionTriangle(v0, v2, v3, upNormal, new TriFlags(0), TerrainType.STONE)
        );
        BoundingBox bbox = BoundingBox.builder().include(v0).include(v1).include(v2).include(v3).build();
        CollisionMesh mesh = new CollisionMesh(0, floorTris, bbox);
        var identity = com.example.asset.geometry.Matrix4f.translation(0f, 0f, 0f);
        CollisionObject obj = new CollisionObject(
                0,
                mesh,
                new CollisionTransform(0, identity, identity, 0, 0, null, 0, "")
        );
        CollisionMap flatFloor = new CollisionMap(
                1, 1, 100, 100, 1, 1,
                new CollisionObjectGroup[][]{ { new CollisionObjectGroup(0, List.of(obj)) } }
        );

        ZoneInteraction realGate = new ZoneInteraction(
                new com.example.asset.geometry.Vector3f(0f, -5.0f, 10f),
                new com.example.asset.geometry.Vector3f(0f, 0f, 0f),
                new com.example.asset.geometry.Vector3f(8f, 10f, 2f),
                "z6e4", "z6f1", 0, 0
        );
        ZoneInteraction mogHouseGate = new ZoneInteraction(
                new com.example.asset.geometry.Vector3f(10f, -5.0f, 10f),
                new com.example.asset.geometry.Vector3f(0f, 0f, 0f),
                new com.example.asset.geometry.Vector3f(8f, 10f, 2f),
                "zmr0", "zmr1", 0, 0
        );
        ZoneInteraction entranceOnly = new ZoneInteraction(
                new com.example.asset.geometry.Vector3f(0f, -2.0f, 5f),
                new com.example.asset.geometry.Vector3f(0f, 0f, 0f),
                new com.example.asset.geometry.Vector3f(2f, 4f, 4f),
                "z6e5", null, 0, 0
        );

        float[] verts = ZoneLineRenderer.buildZoneLineVertices(
                List.of(realGate, mogHouseGate, entranceOnly),
                flatFloor
        );
        assertTrue(verts.length > 0);
        assertEquals(0, verts.length % 14, "Must emit complete GL_LINES vertex pairs (2 vertices * 7 floats)");

        // Mog House and entrance-only interactions must produce zero vertices
        float[] skippedOnly = ZoneLineRenderer.buildZoneLineVertices(List.of(mogHouseGate, entranceOnly), flatFloor);
        assertEquals(0, skippedOnly.length);

        // First segment lies on floorY (-2.0) offset -0.05f upward (-2.05f) in FFXI -Y=Up coordinates
        assertEquals(-4.0f, verts[0], 1e-3f);
        assertEquals(-2.05f, verts[1], 1e-3f);
        assertEquals(10.0f, verts[2], 1e-3f);
    }
}
