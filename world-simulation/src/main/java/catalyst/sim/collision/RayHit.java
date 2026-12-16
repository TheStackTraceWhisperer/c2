package catalyst.sim.collision;


import catalyst.sim.geometry.Vector3f;
/**
 * Result of a ray intersection query.
 */
public record RayHit(Vector3f point, float distance) {
}
