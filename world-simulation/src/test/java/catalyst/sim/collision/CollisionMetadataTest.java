package catalyst.sim.collision;


import catalyst.sim.collision.CollisionMesh;
import catalyst.sim.collision.CollisionObject;
import catalyst.sim.collision.CollisionTransform;
import catalyst.sim.geometry.BoundingBox;
import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.geometry.Matrix4f;
import catalyst.sim.geometry.TerrainType;
import catalyst.sim.geometry.TriFlags;
import catalyst.sim.geometry.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class CollisionMetadataTest {

    @Test
    void collisionTransformDecodesFlagsAndWaterHeightMatchingRetail() {
        CollisionTransform mirrored = new CollisionTransform(
                0, new Matrix4f(), new Matrix4f(), 0, 0x03FE4007, null, 0, "zone", -10.0f, 5.0f);

        assertThat(mirrored.isMirrored()).isTrue();
        assertThat(mirrored.isLateResolved()).isTrue();
        assertThat(mirrored.isCovered()).isTrue();
        assertThat(mirrored.waterHeight()).isCloseTo(-7.0f, offset(1e-4f));
        assertThat(mirrored.yMin()).isEqualTo(-10.0f);
        assertThat(mirrored.yMax()).isEqualTo(5.0f);

        CollisionTransform water58 = new CollisionTransform(
                0, new Matrix4f(), new Matrix4f(), 0, 0x03F18000, null, 0, "");
        assertThat(water58.waterHeight()).isCloseTo(-58.0f, offset(1e-4f));
        assertThat(water58.isMirrored()).isFalse();
        assertThat(water58.yMin()).isEqualTo(Float.NEGATIVE_INFINITY);
        assertThat(water58.yMax()).isEqualTo(Float.POSITIVE_INFINITY);
    }

    @Test
    void mirroredCollisionObjectSwapsTriangleWindingV1AndV2() {
        CollisionTriangle tri = new CollisionTriangle(
                new Vector3f(0f, 0f, 0f),
                new Vector3f(1f, 0f, 0f),
                new Vector3f(0f, 0f, 1f),
                Vector3f.UP,
                new TriFlags(0),
                TerrainType.STONE
        );
        CollisionMesh mesh = new CollisionMesh(0, List.of(tri),
                new BoundingBox(new Vector3f(0f, 0f, 0f), new Vector3f(1f, 0f, 1f)));
        CollisionTransform mirroredXf = new CollisionTransform(
                0, new Matrix4f(), new Matrix4f(), 0, 0x1, null, 0, "");

        CollisionObject obj = new CollisionObject(0, mesh, mirroredXf);
        CollisionTriangle worldTri = obj.worldSpaceTriangles().getFirst();

        assertThat(worldTri.v0()).isEqualTo(new Vector3f(0f, 0f, 0f));
        assertThat(worldTri.v1()).isEqualTo(new Vector3f(0f, 0f, 1f));
        assertThat(worldTri.v2()).isEqualTo(new Vector3f(1f, 0f, 0f));
    }

    @Test
    void triFlagsCameraPassThroughRequiresNonZeroObjectMiscFlagsAndHitWall() {
        TriFlags wall = new TriFlags(0x40);
        TriFlags plain = new TriFlags(0x00);

        assertThat(wall.isHitWall()).isTrue();
        assertThat(wall.isCameraPassThrough(0)).isFalse();
        assertThat(wall.isCameraPassThrough(1)).isTrue();
        assertThat(plain.isCameraPassThrough(1)).isFalse();
    }
}
