package com.example.client.desktop.input;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.CollisionMesh;
import com.example.asset.collision.CollisionObject;
import com.example.asset.collision.CollisionObjectGroup;
import com.example.asset.collision.CollisionTransform;
import com.example.asset.collision.VerticalBodyState;
import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.TriFlags;
import com.example.asset.geometry.Vector3f;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import com.example.asset.geometry.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientPredictionBufferTest {

    private static ZoneCollisionSystem flatFloorAtZero() {
        List<CollisionTriangle> tris = List.of(
                new CollisionTriangle(new Vector3f(-50, 0, -50), new Vector3f(50, 0, -50), new Vector3f(50, 0, 50),
                        Vector3f.UP, new TriFlags(0), TerrainType.STONE),
                new CollisionTriangle(new Vector3f(-50, 0, -50), new Vector3f(50, 0, 50), new Vector3f(-50, 0, 50),
                        Vector3f.UP, new TriFlags(0), TerrainType.STONE)
        );
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle tri : tris) {
            bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
        }
        CollisionMesh mesh = new CollisionMesh(1, tris, bbox.build());
        Matrix4f identity = new Matrix4f();
        CollisionTransform transform = new CollisionTransform(1, identity, identity, 0, 0, null, 0, "");
        CollisionObject obj = new CollisionObject(1, mesh, transform);
        CollisionObjectGroup group = new CollisionObjectGroup(1, List.of(obj));
        return new ZoneCollisionSystem(new CollisionMap(1, 1, 64, 64, 1, 1, new CollisionObjectGroup[][]{{group}}));
    }

    @Test
    void ringBufferEvictsOldestAndFiltersByAckTick() {
        ClientPredictionBuffer buffer = new ClientPredictionBuffer(3);
        for (long tick = 1; tick <= 5; tick++) {
            buffer.push(new ClientPredictionBuffer.PredictedFrame(
                    tick, 6.0f, 0.0f, false, 0.05f, tick, 0.0f, 0.0f, VerticalBodyState.INITIAL
            ));
        }
        assertEquals(3, buffer.size());
        var after3 = buffer.framesAfter(3L);
        assertEquals(2, after3.size());
        assertEquals(4L, after3.get(0).clientTick());
        assertEquals(5L, after3.get(1).clientTick());
    }

    @Test
    void replayDeterministicallyReconstructsStateThroughSweepMove() {
        ZoneCollisionSystem collision = flatFloorAtZero();
        ClientPredictionBuffer buffer = new ClientPredictionBuffer();

        VerticalBodyState grounded = new VerticalBodyState(0.0f, true, Vector3f.UP, false);
        buffer.push(new ClientPredictionBuffer.PredictedFrame(1L, 6.0f, 0.0f, false, 0.1f, 0.6f, 0.0f, 0.0f, grounded));
        buffer.push(new ClientPredictionBuffer.PredictedFrame(2L, 6.0f, 0.0f, false, 0.1f, 1.2f, 0.0f, 0.0f, grounded));
        buffer.push(new ClientPredictionBuffer.PredictedFrame(3L, 6.0f, 0.0f, false, 0.1f, 1.8f, 0.0f, 0.0f, grounded));

        var replayA = buffer.replayFrom(0.6f, 0.0f, 0.0f, grounded, 1L, collision, MovementInputHandler.JUMP_IMPULSE);
        assertEquals(2, replayA.replayedFrames());
        assertEquals(1.8f, replayA.simX(), 0.05f);
        assertEquals(0.0f, replayA.simY(), 0.05f);
        assertTrue(replayA.bodyState().grounded());

        assertEquals(2, buffer.size());
    }

    @Test
    void coalescesAndCapsReplayWorkForFullBuffer() {
        ZoneCollisionSystem collision = flatFloorAtZero();
        ClientPredictionBuffer buffer = new ClientPredictionBuffer();

        VerticalBodyState grounded = new VerticalBodyState(0.0f, true, Vector3f.UP, false);
        for (long tick = 1; tick <= ClientPredictionBuffer.DEFAULT_CAPACITY; tick++) {
            buffer.push(new ClientPredictionBuffer.PredictedFrame(
                    tick, 6.0f, 0.0f, false, 0.016f, tick * 0.096f, 0.0f, 0.0f, grounded
            ));
        }

        var replay = buffer.replayFrom(0.0f, 0.0f, 0.0f, grounded, 0L, collision, MovementInputHandler.JUMP_IMPULSE);
        assertEquals(ClientPredictionBuffer.DEFAULT_CAPACITY, replay.replayedFrames());
        assertTrue(Float.isFinite(replay.simX()));
        assertTrue(replay.simX() > 0.0f && replay.simX() <= ClientPredictionBuffer.MAX_REPLAY_STEPS * 0.35f);
        assertTrue(replay.bodyState().grounded());
    }

    @Test
    void findLatestFrameForTickReturnsLastMatchingFrameAndClearsOnDiscard() {
        ClientPredictionBuffer buffer = new ClientPredictionBuffer();
        buffer.push(new ClientPredictionBuffer.PredictedFrame(
                10L, 6.0f, 0.0f, false, 0.016f, 0.1f, 0.0f, 0.0f, VerticalBodyState.INITIAL));
        buffer.push(new ClientPredictionBuffer.PredictedFrame(
                10L, 6.0f, 0.0f, false, 0.016f, 0.2f, 0.0f, 0.0f, VerticalBodyState.INITIAL));
        buffer.push(new ClientPredictionBuffer.PredictedFrame(
                11L, 6.0f, 0.0f, false, 0.016f, 0.3f, 0.0f, 0.0f, VerticalBodyState.INITIAL));

        var found = buffer.findLatestFrameForTick(10L);
        assertTrue(found.isPresent());
        assertEquals(0.2f, found.get().simX(), 1e-6f);
        assertTrue(buffer.findLatestFrameForTick(99L).isEmpty());

        buffer.discardUpTo(10L);
        assertTrue(buffer.findLatestFrameForTick(10L).isEmpty());
        assertTrue(buffer.findLatestFrameForTick(11L).isPresent());
    }
}
