package catalyst.sim.collision;


import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.geometry.TerrainType;
import catalyst.sim.geometry.TriFlags;
import catalyst.sim.geometry.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class SphereTriangleColliderTest {

    @Test
    void closestPointAndSphereIntersectionWorkAcrossTriangleAndEdges() {
        Vector3f a = new Vector3f(0f, 0f, 0f);
        Vector3f b = new Vector3f(2f, 0f, 0f);
        Vector3f c = new Vector3f(0f, 0f, 2f);
        CollisionTriangle tri = new CollisionTriangle(a, b, c, Vector3f.UP, new TriFlags(0), TerrainType.STONE);

        Vector3f closestInterior = SphereTriangleCollider.closestPointOnTriangle(new Vector3f(0.5f, -0.3f, 0.5f), tri);
        assertThat(closestInterior.x()).isCloseTo(0.5f, offset(1e-4f));
        assertThat(closestInterior.y()).isCloseTo(0.0f, offset(1e-4f));
        assertThat(closestInterior.z()).isCloseTo(0.5f, offset(1e-4f));

        assertThat(SphereTriangleCollider.intersectsSphere(tri, new Vector3f(0.5f, -0.4f, 0.5f), 0.5f)).isTrue();
        assertThat(SphereTriangleCollider.intersectsSphere(tri, new Vector3f(0.5f, -0.6f, 0.5f), 0.5f)).isFalse();
    }

    @Test
    void wallPushOutAppliesHalfChordAndYDamping() {
        // Sloped wall facing (-0.8, -0.6, 0) -> |ny| = 0.6 < 0.708
        CollisionTriangle wall = new CollisionTriangle(
                new Vector3f(2f, -2f, -5f),
                new Vector3f(2f, 2f, -5f),
                new Vector3f(2f, 2f, 5f),
                new Vector3f(-1f, 0f, 0f),
                new TriFlags(0),
                TerrainType.STONE
        );
        Optional<Vector3f> push = SphereTriangleCollider.computeWallPushOut(wall, new Vector3f(1.7f, 0.5f, 0f), 0.5f);
        assertThat(push).isPresent();
        // d = 0.3, R = 0.5 -> half-chord sqrt(0.25 - 0.09) = 0.4 along -X
        assertThat(push.get().x()).isCloseTo(-0.4f, offset(1e-3f));
        assertThat(push.get().y()).isCloseTo(0.0f, offset(1e-4f));
    }
}
