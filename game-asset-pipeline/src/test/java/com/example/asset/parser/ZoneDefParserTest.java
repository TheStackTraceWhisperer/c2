package com.example.asset.parser;

import com.example.asset.collision.CollisionMap;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.Vector3f;
import com.example.asset.model.SectionType;
import com.example.asset.reader.DatByteReader;
import com.ffxi.DatTestBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ZoneDefParserTest {

    @Test
    @DisplayName("Should return Optional.empty() safely when DAT has no S1C_ZONE_DEF section")
    void testParseDatWithoutZoneDefReturnsEmpty() {
        // A single S00_END-style empty buffer / zero-length DAT has no zone def section.
        DatByteReader reader = new DatByteReader(new byte[0]);
        assertFalse(ZoneDefParser.parseFromDat(reader).isPresent(), "DAT without S1C_ZONE_DEF should return Optional.empty()");

        DatByteReader zeros = new DatByteReader(new byte[64]);
        assertFalse(ZoneDefParser.parseFromDat(zeros).isPresent());
    }

    @Test
    @DisplayName("Parses synthetic in-memory S1C_ZONE_DEF collision mesh, transform, grid, and raycasts floor/segment")
    void testParseSyntheticZoneDefCollisionAndRaycast() {
        java.io.ByteArrayOutputStream p = new java.io.ByteArrayOutputStream();
        // 0x00..0x20: ZoneDef header (rel to dataStart)
        DatTestBuilder.le32(p, 0);    // decryptInfo (mode 0)
        DatTestBuilder.le32(p, 0);    // keyNodeData
        DatTestBuilder.le32(p, 0x20); // collisionMeshOffset
        p.write(1); p.write(1);       // zoneBlocksX=1, zoneBlocksZ=1
        p.write(4); p.write(4);       // blockWidth=4 (subBlocksX=1), blockLength=4 (subBlocksZ=1)
        DatTestBuilder.le32(p, 0);    // spacePartitioningTreeOffset
        DatTestBuilder.le32(p, 0);    // cullingTablesOffset
        DatTestBuilder.le32(p, 0);    // pointLightOffset
        DatTestBuilder.le32(p, 0);    // unk

        // 0x20..0x40: CollisionMesh header (32 bytes)
        DatTestBuilder.le32(p, 1);     // numMeshes
        DatTestBuilder.le32(p, 0x120); // firstMeshOffset
        DatTestBuilder.le32(p, 1);     // matrixMeshPairCount
        DatTestBuilder.le32(p, 0x40);  // matrixMeshPairsOffset
        DatTestBuilder.le32(p, 0x50);  // collisionMapOffset
        DatTestBuilder.le32(p, 0x60);  // collisionMeshTransformsOffset
        DatTestBuilder.le32(p, 0);     // spaceTreeCountMatch
        DatTestBuilder.le32(p, 0);     // zero

        // 0x40..0x50: 1 CollisionObjectGroup (16 bytes)
        DatTestBuilder.le32(p, 1);     // groupSize=1
        DatTestBuilder.le32(p, 0x60);  // matrixOffset
        DatTestBuilder.le32(p, 0x120); // meshOffset
        DatTestBuilder.le32(p, 0);     // padding

        // 0x50..0x60: Grid 1x1 cell + padding (16 bytes)
        DatTestBuilder.le32(p, 0x40);  // cell[0][0] -> group at rel 0x40
        DatTestBuilder.le32(p, 0);
        DatTestBuilder.le32(p, 0);
        DatTestBuilder.le32(p, 0);

        // 0x60..0x120: CollisionTransform (0xC0 = 192 bytes): two identity 4x4 matrices + 3 vec3 + 7 ints
        org.joml.Matrix4f idMat = new org.joml.Matrix4f();
        float[] matArr = new float[16];
        idMat.get(matArr);
        for (float f : matArr) DatTestBuilder.leFloat(p, f); // toWorldSpace
        for (float f : matArr) DatTestBuilder.leFloat(p, f); // toCollisionSpace
        for (int i = 0; i < 9; i++) DatTestBuilder.leFloat(p, 0f); // 3 vec3
        for (int i = 0; i < 7; i++) DatTestBuilder.le32(p, 0);    // miscFlags..subAreaLinkId

        // 0x120..0x130: Mesh header (16 bytes)
        DatTestBuilder.le32(p, 0x130); // positionOffset
        DatTestBuilder.le32(p, 0x160); // directionOffset
        DatTestBuilder.le32(p, 0x170); // indexOffset
        DatTestBuilder.le16(p, 1);     // numTris
        DatTestBuilder.le16(p, 0);     // unk

        // 0x130..0x160: 3 vertices (9 floats + 3 floats padding = 48 bytes) defining floor at y=0
        DatTestBuilder.leFloat(p, -10f); DatTestBuilder.leFloat(p, 0f); DatTestBuilder.leFloat(p, -10f);
        DatTestBuilder.leFloat(p, 10f);  DatTestBuilder.leFloat(p, 0f); DatTestBuilder.leFloat(p, -10f);
        DatTestBuilder.leFloat(p, 0f);   DatTestBuilder.leFloat(p, 0f); DatTestBuilder.leFloat(p, 10f);
        for (int i = 0; i < 3; i++) DatTestBuilder.leFloat(p, 0f);

        // 0x160..0x170: 1 normal (0, -1, 0) + 1 float padding (16 bytes)
        DatTestBuilder.leFloat(p, 0f); DatTestBuilder.leFloat(p, -1f); DatTestBuilder.leFloat(p, 0f);
        DatTestBuilder.leFloat(p, 0f);

        // 0x170..0x180: 1 index tuple + padding
        DatTestBuilder.le16(p, 0);
        DatTestBuilder.le16(p, 1);
        DatTestBuilder.le16(p, 2);
        DatTestBuilder.le16(p, 0);

        byte[] dat = DatTestBuilder.concat(
                DatTestBuilder.section("ZDEF", SectionType.S1C_ZONE_DEF.code(), p.toByteArray()),
                DatTestBuilder.section("END ", SectionType.S00_END.code(), new byte[0])
        );
        CollisionMap map = ZoneDefParser.parseFromDat(new DatByteReader(dat)).orElseThrow();
        assertEquals(1, map.numBlocksWide());
        assertEquals(1, map.numBlocksLong());
        assertEquals(1, map.allWorldSpaceTriangles().size());

        Optional<RayHit> floorHit = map.raycastFloor(new Vector3f(0f, -5f, 0f), 0f, 20f, true);
        assertTrue(floorHit.isPresent());
        assertEquals(0.0f, floorHit.get().point().y(), 1e-4f);

        Optional<RayHit> segHit = map.raycastSegment(new Vector3f(0f, -3f, 0f), new Vector3f(0f, 3f, 0f), false);
        assertTrue(segHit.isPresent());
        assertEquals(3.0f, segHit.get().distance(), 1e-4f);
    }
}
