package com.ffxi.viewer;

import com.ffxi.model.Quat4f;
import com.ffxi.model.SkeletonBoundingBox;
import com.ffxi.model.SkeletonJoint;
import com.ffxi.model.SkeletonResource;
import com.ffxi.model.Vec3f;
import com.ffxi.viewer.model.LoadedCharacter;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CharacterLocalBoundsTest {

    private static AuthenticCharacterInstance createInstance(List<SkeletonBoundingBox> boxes, float radius, float feetOffsetY) {
        SkeletonResource skeleton = new SkeletonResource(
                "skel", "S29_Skeleton", 0, 0x40, 0x30,
                0, 0, 1, 0, 0, 0,
                List.of(new SkeletonJoint(0, 255, new Quat4f(0, 0, 0, 1), new Vec3f(0, 0, 0))),
                List.of(),
                boxes
        );
        LoadedCharacter character = new LoadedCharacter(
                skeleton, List.of(), Map.of(), List.of(), List.of(),
                radius, feetOffsetY, new Vector3f(), Map.of(), 1.0f
        );
        return new AuthenticCharacterInstance(character, List.of(), null, false, null);
    }

    @Test
    void transformsSkeletonBoundingBoxUnderTranslationAndYawRotation() {
        SkeletonBoundingBox box = new SkeletonBoundingBox(0.0f, -2.0f, 0.4f, -0.4f, 0.8f, -0.8f);
        AuthenticCharacterInstance instance = createInstance(List.of(box), 0.5f, 1.0f);

        // yaw = 90 -> rotateY(0 rad): local X=[-0.4, 0.4], local Z=[-0.8, 0.8] stay unswapped
        AuthenticCharacterInstance.WorldBounds boundsUnrotated = instance.computePosedWorldBounds(10.0f, 5.0f, 20.0f, 90.0f);
        assertEquals(9.6f, boundsUnrotated.minX(), 1e-4f);
        assertEquals(10.4f, boundsUnrotated.maxX(), 1e-4f);
        assertEquals(19.2f, boundsUnrotated.minZ(), 1e-4f);
        assertEquals(20.8f, boundsUnrotated.maxZ(), 1e-4f);
        assertEquals(2.0f, boundsUnrotated.maxY() - boundsUnrotated.minY(), 1e-4f);

        // yaw = 0 -> rotateY(-90 deg): local X and local Z extents swap
        AuthenticCharacterInstance.WorldBounds boundsRotated = instance.computePosedWorldBounds(10.0f, 5.0f, 20.0f, 0.0f);
        assertEquals(9.2f, boundsRotated.minX(), 1e-4f);
        assertEquals(10.8f, boundsRotated.maxX(), 1e-4f);
        assertEquals(19.6f, boundsRotated.minZ(), 1e-4f);
        assertEquals(20.4f, boundsRotated.maxZ(), 1e-4f);
    }

    @Test
    void fallsBackToRadiusAndHeightWhenSkeletonBoundingBoxMissing() {
        AuthenticCharacterInstance instance = createInstance(List.of(), 0.75f, 1.1f);
        AuthenticCharacterInstance.WorldBounds bounds = instance.computePosedWorldBounds(0.0f, 0.0f, 0.0f, 90.0f);
        assertEquals(-0.75f, bounds.minX(), 1e-4f);
        assertEquals(0.75f, bounds.maxX(), 1e-4f);
        assertEquals(-2.2f, bounds.minY(), 1e-4f);
        assertEquals(0.0f, bounds.maxY(), 1e-4f);
        assertEquals(-0.75f, bounds.minZ(), 1e-4f);
        assertEquals(0.75f, bounds.maxZ(), 1e-4f);
    }
}
