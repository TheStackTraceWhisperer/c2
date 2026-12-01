package com.example.asset.parser;

import com.example.asset.collision.CollisionMap;
import com.example.asset.config.FfxiPathConfig;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.Vector3f;
import com.example.asset.model.DatSectionHeader;
import com.example.asset.model.SectionType;
import com.example.asset.reader.DatByteReader;
import com.ffxi.crypto.KeyTables;
import com.ffxi.io.ByteReader;
import com.ffxi.io.FileUtil;
import com.ffxi.model.DatResourceGraph;
import com.ffxi.model.DirectoryResource;
import com.ffxi.model.ResourceNode;
import com.ffxi.model.TextureResource;
import com.ffxi.model.ZoneDefResource;
import com.ffxi.model.ZoneMeshResource;
import com.ffxi.parser.DatParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("requires-retail-assets")
class RetailZoneDatIT {

    private static final Path FFXI_ROOT = FfxiPathConfig.resolveFfxiInstallDirectory();
    private static byte[] zone31Bytes;

    @BeforeAll
    static void loadRetailZoneDat() throws Exception {
        assertTrue(Files.isDirectory(FFXI_ROOT),
                "Retail FFXI installation required at " + FFXI_ROOT + " (pass -Dffxi.home=/path/to/FFXI)");
        Path dllPath = FileUtil.resolveCaseInsensitive(FFXI_ROOT, "FFXiMain.dll");
        assertNotNull(dllPath, "FFXiMain.dll not found in " + FFXI_ROOT);
        assertTrue(Files.isRegularFile(dllPath), "FFXiMain.dll missing at " + dllPath);
        KeyTables.loadFromDll(new ByteReader(Files.readAllBytes(dllPath), dllPath.getFileName().toString()));

        Path zonePath = FileUtil.resolveCaseInsensitive(FFXI_ROOT, "ROM/1/31.DAT");
        assertNotNull(zonePath, "Retail Southern San d'Oria ROM/1/31.DAT not found in " + FFXI_ROOT);
        assertTrue(Files.isRegularFile(zonePath), "Retail zone DAT missing at " + zonePath);
        zone31Bytes = Files.readAllBytes(zonePath);
    }

    @Test
    @DisplayName("Retail: DatSectionScanner indexes real zone DAT sections and extracts payloads accurately")
    void testScanRealZoneDatSectionsAndExtractPayload() {
        DatByteReader reader = new DatByteReader(zone31Bytes.clone());
        List<DatSectionHeader> sections = DatSectionScanner.scanSections(reader);

        assertThat(sections).isNotEmpty();
        assertThat(sections).extracting(DatSectionHeader::sectionType)
                .contains(SectionType.S01_DIRECTORY, SectionType.S1C_ZONE_DEF, SectionType.S20_TEXTURE, SectionType.S00_END);

        DatSectionHeader texHeader = sections.stream()
                .filter(s -> s.sectionType() == SectionType.S20_TEXTURE)
                .findFirst()
                .orElseThrow();
        DatByteReader payload = DatSectionScanner.extractPayload(reader, texHeader);
        assertEquals(texHeader.sectionSize() - 16, payload.remaining());
    }

    @Test
    @DisplayName("Retail: ZoneDefParser extracts S1C_ZONE_DEF collision map from ROM/1/31.DAT and hits floor at Ceraule's coordinates")
    void testParseRealZoneDefCollisionAndFloorRaycast() {
        CollisionMap map = ZoneDefParser.parseFromDat(new DatByteReader(zone31Bytes.clone())).orElseThrow();

        assertThat(map.numBlocksWide()).isPositive();
        assertThat(map.numBlocksLong()).isPositive();
        assertThat(map.allWorldSpaceTriangles()).isNotEmpty();

        // Ceraule coordinates in Southern San d'Oria (V2__npc_list.sql: -86.077, 1.999, -34.793)
        Optional<RayHit> floorHit = map.raycastFloor(new Vector3f(-86.077f, 0.0f, -34.793f), 2.0f, 50.0f, true);
        assertThat(floorHit).isPresent();
        assertThat(Float.isFinite(floorHit.get().point().y())).isTrue();
    }

    @Test
    @DisplayName("Retail: KeyTables defensive copies + DatParser decrypts ROM/1/31.DAT deterministically without mutating input")
    void testParseRealZoneDatGraphNonDestructiveAndDeterministic() {
        byte[] t1 = KeyTables.getKeyTable1();
        byte[] t2 = KeyTables.getKeyTable2();
        assertThat(t1).hasSize(256);
        assertThat(t2).hasSize(256);
        assertThat(KeyTables.keyTable1At(0)).isEqualTo(0xE2);
        assertThat(t2[0] & 0xFF).isEqualTo(0xB8);

        int orig10 = t1[10] & 0xFF;
        t1[10] = (byte) ~t1[10];
        assertThat(KeyTables.getKeyTable1()[10] & 0xFF).isEqualTo(orig10);
        assertThatThrownBy(() -> KeyTables.keyTable1At(-1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> KeyTables.keyTable1At(256)).isInstanceOf(IndexOutOfBoundsException.class);

        byte[] snapshot = zone31Bytes.clone();
        ByteReader reader = new ByteReader(zone31Bytes, "31.DAT");
        DatResourceGraph g1 = DatParser.parseResourceGraph(reader);
        DatResourceGraph g2 = DatParser.parseResourceGraph(reader);

        assertThat(zone31Bytes).isEqualTo(snapshot);
        assertThat(reader.getPosition()).isZero();

        List<ResourceNode> nodes = new ArrayList<>();
        collectNodes(g1.rootDirectory(), nodes);
        assertThat(nodes).anyMatch(ZoneDefResource.class::isInstance);
        assertThat(nodes).anyMatch(ZoneMeshResource.class::isInstance);
        assertThat(nodes).anyMatch(TextureResource.class::isInstance);
        assertThat(nodes.stream().filter(ZoneMeshResource.class::isInstance)
                .map(n -> ((ZoneMeshResource) n).meshName()))
                .containsAll(nodesFor(g2.rootDirectory()));
    }

    private static List<String> nodesFor(ResourceNode root) {
        List<ResourceNode> all = new ArrayList<>();
        collectNodes(root, all);
        return all.stream()
                .filter(ZoneMeshResource.class::isInstance)
                .map(n -> ((ZoneMeshResource) n).meshName())
                .toList();
    }

    private static void collectNodes(ResourceNode node, List<ResourceNode> out) {
        out.add(node);
        if (node instanceof DirectoryResource dir) {
            for (ResourceNode child : dir.children()) {
                collectNodes(child, out);
            }
        }
    }
}
