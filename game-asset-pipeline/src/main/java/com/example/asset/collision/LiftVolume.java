package com.example.asset.collision;

import com.example.asset.geometry.Vector3f;

/**
 * Oriented elevator shaft volume used by {@link DynamicCollisionRegistry}.
 */
record LiftVolume(
        String liftId,
        Vector3f center,
        Vector3f halfExtents,
        float yawRadians,
        float floor0Y,
        float floor1Y,
        byte surfaceType
) {

    boolean contains(Vector3f point) {
        if (point == null) {
            return false;
        }
        float dx = point.x() - center.x();
        float dy = point.y() - center.y();
        float dz = point.z() - center.z();
        float sin = (float) Math.sin(-yawRadians);
        float cos = (float) Math.cos(-yawRadians);
        float lx = dx * cos + dz * sin;
        float lz = -dx * sin + dz * cos;
        return Math.abs(lx) <= halfExtents.x()
                && Math.abs(dy) <= halfExtents.y()
                && Math.abs(lz) <= halfExtents.z();
    }
}
