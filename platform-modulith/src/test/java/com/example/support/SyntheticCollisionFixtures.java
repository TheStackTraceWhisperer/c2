package com.example.support;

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

import java.util.List;

/**
 * Shared synthetic {@link CollisionMap} fixtures for zone kinematics and patrol unit tests.
 */
public final class SyntheticCollisionFixtures {

  private SyntheticCollisionFixtures() {}

  public static CollisionMap flatFloorMap(float halfExtent, float floorY) {
    BoundingBox bbox = BoundingBox.builder()
      .include(new Vector3f(-halfExtent, floorY, -halfExtent))
      .include(new Vector3f(halfExtent, floorY, halfExtent))
      .build();

    CollisionTriangle t1 = new CollisionTriangle(
      new Vector3f(-halfExtent, floorY, -halfExtent),
      new Vector3f(halfExtent, floorY, -halfExtent),
      new Vector3f(halfExtent, floorY, halfExtent),
      new Vector3f(0.0f, -1.0f, 0.0f),
      new TriFlags(0),
      TerrainType.STONE
    );
    CollisionTriangle t2 = new CollisionTriangle(
      new Vector3f(-halfExtent, floorY, -halfExtent),
      new Vector3f(halfExtent, floorY, halfExtent),
      new Vector3f(-halfExtent, floorY, halfExtent),
      new Vector3f(0.0f, -1.0f, 0.0f),
      new TriFlags(0),
      TerrainType.STONE
    );

    CollisionMesh mesh = new CollisionMesh(1, List.of(t1, t2), bbox);
    Matrix4f id = new Matrix4f();
    CollisionTransform transform = new CollisionTransform(1, id, id, 0, 0, null, 0, "");
    CollisionObject obj = new CollisionObject(1, mesh, transform);
    CollisionObjectGroup group = new CollisionObjectGroup(1, List.of(obj));
    CollisionObjectGroup[][] grid = new CollisionObjectGroup[][]{{group}};

    int bw = Math.max(4, Math.round(halfExtent * 2));
    return new CollisionMap(1, 1, bw, bw, 1, 1, grid);
  }

  /**
   * Builds a synthetic 100x100m flat stone floor at {@code y = 0} with a vertical wall barrier at {@code x = wallX}.
   */
  public static CollisionMap flatFloorWithWallMap(float wallX) {
    List<CollisionTriangle> triangles = List.of(
      new CollisionTriangle(
        new Vector3f(-50f, 0f, -50f),
        new Vector3f(50f, 0f, -50f),
        new Vector3f(50f, 0f, 50f),
        Vector3f.UP,
        new TriFlags(0),
        TerrainType.STONE
      ),
      new CollisionTriangle(
        new Vector3f(-50f, 0f, -50f),
        new Vector3f(50f, 0f, 50f),
        new Vector3f(-50f, 0f, 50f),
        Vector3f.UP,
        new TriFlags(0),
        TerrainType.STONE
      ),
      new CollisionTriangle(
        new Vector3f(wallX, -10f, -50f),
        new Vector3f(wallX, 2f, -50f),
        new Vector3f(wallX, 2f, 50f),
        new Vector3f(-1f, 0f, 0f),
        new TriFlags(0x40),
        TerrainType.STONE
      ),
      new CollisionTriangle(
        new Vector3f(wallX, -10f, -50f),
        new Vector3f(wallX, 2f, 50f),
        new Vector3f(wallX, -10f, 50f),
        new Vector3f(-1f, 0f, 0f),
        new TriFlags(0x40),
        TerrainType.STONE
      )
    );

    BoundingBox box = new BoundingBox(new Vector3f(-50f, -10f, -50f), new Vector3f(50f, 2f, 50f));
    CollisionMesh mesh = new CollisionMesh(1, triangles, box);
    Matrix4f identity = new Matrix4f();
    CollisionTransform transform = new CollisionTransform(1, identity, identity, 0, 0, null, 0, "");
    CollisionObject obj = new CollisionObject(1, mesh, transform);
    CollisionObjectGroup group = new CollisionObjectGroup(1, List.of(obj));
    CollisionObjectGroup[][] grid = new CollisionObjectGroup[][]{{group}};
    return new CollisionMap(1, 1, 200, 200, 1, 1, grid);
  }
}
