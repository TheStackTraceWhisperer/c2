package com.example.asset.collision;

import com.example.asset.geometry.Vector3f;

/**
 * Per-actor vertical and ground-contact state across swept-sphere movement steps.
 */
public record VerticalBodyState(
        float verticalVelocity,
        boolean grounded,
        Vector3f floorNormal,
        boolean fell
) {

    public static final VerticalBodyState INITIAL =
            new VerticalBodyState(0.0f, false, Vector3f.UP, false);

    public VerticalBodyState {
        floorNormal = floorNormal != null ? floorNormal : Vector3f.UP;
    }
}
