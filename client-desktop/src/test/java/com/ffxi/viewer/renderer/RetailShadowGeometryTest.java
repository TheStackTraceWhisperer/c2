package com.ffxi.viewer.renderer;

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
import com.ffxi.viewer.AuthenticCharacterInstance;
import org.joml.FrustumIntersection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetailShadowGeometryTest {

    @Test
    void frustumCullingAndLightElevationClampMatchRetailShadowRules() {
        RetailShadowGeometry geometry = new RetailShadowGeometry();
        RetailShadowLightResolver lightResolver = new RetailShadowLightResolver();
        org.joml.Matrix4f proj = new org.joml.Matrix4f().setPerspective((float) Math.toRadians(50.0f), 16.0f / 9.0f, 0.1f, 500.0f);
        org.joml.Matrix4f view = new org.joml.Matrix4f().setLookAt(0, -2, -8, 0, -1, 0, 0, -1, 0);
        FrustumIntersection frustum = new FrustumIntersection(new org.joml.Matrix4f(proj).mul(view));

        assertTrue(geometry.isVisibleInFrustum(frustum, 0.0f, 0.0f, 0.0f, 3.5f));
        assertFalse(geometry.isVisibleInFrustum(frustum, 0.0f, 0.0f, -20.0f, 3.5f));

        org.joml.Vector3f shallowDir = new org.joml.Vector3f(1.0f, -0.1f, 0.0f);
        org.joml.Vector3f clamped = lightResolver.resolveShadowLightDirection(
                0.0f, 0.0f, 0.0f, null, List.of(), null, shallowDir
        );
        float horiz = (float) Math.hypot(clamped.x, clamped.z);
        assertEquals(0.8660254f, -clamped.y / horiz, 1e-4f,
                "Shallow directional light must apply retail -sin(pi/3) * horiz slope clamp");

        org.joml.Vector3f upwardDir = new org.joml.Vector3f(0.0f, 0.8f, 0.0f);
        org.joml.Vector3f flipped = lightResolver.resolveShadowLightDirection(
                0.0f, 0.0f, 0.0f, null, List.of(), null, upwardDir
        );
        assertTrue(flipped.y < -0.5f, "Upward light below horizon must fall back to overhead downward angle");

        float size = lightResolver.computeProjectedShadowSize(
                0.0f, 0.0f, 0.0f, clamped,
                new AuthenticCharacterInstance.WorldBounds(-0.5f, 0.5f, -2.0f, 0.0f, -0.5f, 0.5f)
        );
        assertTrue(Float.isFinite(size) && size >= 1.0f);
    }

    @Test
    void cachesFloorTransformUntilSignificantMovementOrMapChange() {
        RetailShadowGeometry geometry = new RetailShadowGeometry();
        CollisionMap mapA = buildFlatFloorMap("envA");
        CollisionMap mapB = buildFlatFloorMap("envB");
        StubShadowSource actor = new StubShadowSource(0.0f, 0.0f, 0.0f);

        CollisionTransform first = geometry.findFloorTransformCached(mapA, actor, 0.0f, 0.0f, 0.0f);
        assertNotNull(first);
        assertEquals("envA", first.environmentId());

        // Tiny sub-threshold movement (< 0.05m) reuses exact cached transform instance
        CollisionTransform reused = geometry.findFloorTransformCached(mapA, actor, 0.01f, 0.0f, 0.01f);
        assertSame(first, reused);

        // Moving > 0.05m re-queries the map
        CollisionTransform moved = geometry.findFloorTransformCached(mapA, actor, 1.0f, 0.0f, 1.0f);
        assertSame(first, moved);

        // Switching active CollisionMap invalidates cache cleanly
        CollisionTransform nextMapTx = geometry.findFloorTransformCached(mapB, actor, 1.0f, 0.0f, 1.0f);
        assertNotNull(nextMapTx);
        assertEquals("envB", nextMapTx.environmentId());
    }

    private static CollisionMap buildFlatFloorMap(String envId) {
        CollisionTriangle tri = new CollisionTriangle(
                new Vector3f(-5.0f, 0.0f, -5.0f),
                new Vector3f(5.0f, 0.0f, -5.0f),
                new Vector3f(0.0f, 0.0f, 5.0f),
                new Vector3f(0.0f, -1.0f, 0.0f),
                new TriFlags(0),
                TerrainType.STONE
        );
        CollisionMesh mesh = new CollisionMesh(0, List.of(tri), new BoundingBox(new Vector3f(-5, -1, -5), new Vector3f(5, 1, 5)));
        CollisionTransform tx = new CollisionTransform(0, new Matrix4f(), new Matrix4f(), 0, 0, null, -1, envId);
        CollisionObject obj = new CollisionObject(0, mesh, tx);
        CollisionObjectGroup[][] grid = new CollisionObjectGroup[][]{{new CollisionObjectGroup(0, List.of(obj))}};
        return new CollisionMap(1, 1, 20, 20, 1, 1, grid);
    }

    private record StubShadowSource(float x, float y, float z) implements RetailActorShadowRenderer.ActorShadowSource {
        @Override public boolean isVisible() { return true; }
        @Override public boolean isLocalPlayer() { return true; }
        @Override public AuthenticCharacterInstance getVisualModel() { return null; }
        @Override public float getX() { return x; }
        @Override public float getY() { return y; }
        @Override public float getZ() { return z; }
        @Override public float getYaw() { return 0.0f; }
    }
}
