package com.ffxi.viewer;

import com.ffxi.model.SkeletonBoundingBox;
import com.ffxi.model.SkeletonResource;
import com.ffxi.viewer.model.LoadedCharacter;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Immutable skeleton-local AABB used for fast 8-corner world-bounds transforms.
 */
record CharacterLocalBounds(
        float minX,
        float maxX,
        float minY,
        float maxY,
        float minZ,
        float maxZ
) {

    static CharacterLocalBounds fromCharacter(LoadedCharacter character) {
        SkeletonResource skeleton = character != null ? character.skeleton() : null;
        if (skeleton != null && !skeleton.boundingBoxes().isEmpty()) {
            SkeletonBoundingBox box = skeleton.boundingBoxes().getFirst();
            CharacterLocalBounds fromBox = tryFromSkeletonBox(box);
            if (fromBox != null) {
                return fromBox;
            }
        }
        return fallbackBounds(character);
    }

    AuthenticCharacterInstance.WorldBounds transform(
            Matrix4f modelMat,
            Vector3f scratchCorner,
            LoadedCharacter character,
            float posX,
            float posY,
            float posZ
    ) {
        float outMinX = Float.POSITIVE_INFINITY;
        float outMaxX = Float.NEGATIVE_INFINITY;
        float outMinY = Float.POSITIVE_INFINITY;
        float outMaxY = Float.NEGATIVE_INFINITY;
        float outMinZ = Float.POSITIVE_INFINITY;
        float outMaxZ = Float.NEGATIVE_INFINITY;

        for (int i = 0; i < 8; i++) {
            float cx = (i & 1) == 0 ? minX : maxX;
            float cy = (i & 2) == 0 ? minY : maxY;
            float cz = (i & 4) == 0 ? minZ : maxZ;
            modelMat.transformPosition(cx, cy, cz, scratchCorner);
            if (!Float.isFinite(scratchCorner.x) || !Float.isFinite(scratchCorner.y) || !Float.isFinite(scratchCorner.z)) {
                continue;
            }
            outMinX = Math.min(outMinX, scratchCorner.x);
            outMaxX = Math.max(outMaxX, scratchCorner.x);
            outMinY = Math.min(outMinY, scratchCorner.y);
            outMaxY = Math.max(outMaxY, scratchCorner.y);
            outMinZ = Math.min(outMinZ, scratchCorner.z);
            outMaxZ = Math.max(outMaxZ, scratchCorner.z);
        }

        if (!Float.isFinite(outMinX)) {
            return fallbackWorldBounds(character, posX, posY, posZ);
        }
        return new AuthenticCharacterInstance.WorldBounds(outMinX, outMaxX, outMinY, outMaxY, outMinZ, outMaxZ);
    }

    private static CharacterLocalBounds tryFromSkeletonBox(SkeletonBoundingBox box) {
        if (box == null || !isFiniteBox(box)) {
            return null;
        }
        float x0 = Math.min(box.xMin(), box.xMax());
        float x1 = Math.max(box.xMin(), box.xMax());
        float y0 = Math.min(box.yMin(), box.yMax());
        float y1 = Math.max(box.yMin(), box.yMax());
        float z0 = Math.min(box.zMin(), box.zMax());
        float z1 = Math.max(box.zMin(), box.zMax());
        if ((x1 - x0) <= 1e-4f && (y1 - y0) <= 1e-4f && (z1 - z0) <= 1e-4f) {
            return null;
        }
        return new CharacterLocalBounds(x0, x1, y0, y1, z0, z1);
    }

    private static boolean isFiniteBox(SkeletonBoundingBox b) {
        return Float.isFinite(b.xMin()) && Float.isFinite(b.xMax())
                && Float.isFinite(b.yMin()) && Float.isFinite(b.yMax())
                && Float.isFinite(b.zMin()) && Float.isFinite(b.zMax());
    }

    private static CharacterLocalBounds fallbackBounds(LoadedCharacter character) {
        if (character == null) {
            return new CharacterLocalBounds(-0.5f, 0.5f, -1.5f, 0.0f, -0.5f, 0.5f);
        }
        float halfR = Math.max(0.25f, character.radius());
        float maxY = character.feetLocalY();
        float minY = maxY - Math.max(0.5f, character.feetOffsetY() * 2.0f);
        return new CharacterLocalBounds(-halfR, halfR, minY, maxY, -halfR, halfR);
    }

    private static AuthenticCharacterInstance.WorldBounds fallbackWorldBounds(
            LoadedCharacter character,
            float posX,
            float posY,
            float posZ
    ) {
        float scale = character != null ? character.effectiveScale() : 1.0f;
        float halfRadius = character != null ? Math.max(0.25f, character.radius() * scale) : 0.25f;
        float height = character != null ? Math.max(0.5f, character.feetOffsetY() * 2.0f * scale) : 1.5f;
        return new AuthenticCharacterInstance.WorldBounds(
                posX - halfRadius, posX + halfRadius,
                posY - height, posY,
                posZ - halfRadius, posZ + halfRadius
        );
    }
}
