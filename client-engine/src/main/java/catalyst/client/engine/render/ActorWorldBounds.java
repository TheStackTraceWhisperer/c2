package catalyst.client.engine.render;

/**
 * Axis-aligned world-space bounding box of a posed actor.
 */
public record ActorWorldBounds(float minX, float maxX, float minY, float maxY, float minZ, float maxZ) {
}
