package catalyst.server.zone.collision;

import catalyst.dat.config.FfxiPathConfig;
import catalyst.dat.crypto.KeyTables;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.FileUtil;
import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.TextureResource;
import catalyst.dat.model.ZoneDefResource;
import catalyst.dat.model.ZoneMeshResource;
import catalyst.dat.parser.DatParser;
import catalyst.dat.parser.DatSectionScanner;
import catalyst.dat.parser.ZoneDefParser;
import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.RayHit;
import catalyst.sim.geometry.Vector3f;
import catalyst.sim.movement.SweepMoveResult;
import catalyst.sim.movement.SweptSphereMover;
import catalyst.sim.movement.VerticalBodyState;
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
import static org.assertj.core.data.Offset.offset;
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
        ByteReader reader = new ByteReader(zone31Bytes.clone());
        List<SectionHeader> sections = DatSectionScanner.scanSections(reader);

        assertThat(sections).isNotEmpty();
        assertThat(sections).extracting(SectionHeader::getSectionType)
                .contains(SectionType.S01_Directory, SectionType.S1C_ZoneDef, SectionType.S20_Texture, SectionType.S00_End);

        SectionHeader texHeader = sections.stream()
                .filter(s -> s.getSectionType() == SectionType.S20_Texture)
                .findFirst()
                .orElseThrow();
        ByteReader payload = DatSectionScanner.extractPayload(reader, texHeader);
        assertEquals(texHeader.getSectionSize() - 16, payload.remaining());
    }

    @Test
    @DisplayName("Retail: ZoneDefParser extracts S1C_ZoneDef collision map and SweptSphereMover climbs Zone 230 stairs")
    void testParseRealZoneDefCollisionAndStairs() {
        var rawData = ZoneDefParser.parseFromDat(new ByteReader(zone31Bytes.clone())).orElseThrow();
        CollisionMap map = ZoneCollisionService.toCollisionMap(rawData);

        assertThat(map.numBlocksWide()).isPositive();
        assertThat(map.numBlocksLong()).isPositive();
        assertThat(map.allWorldSpaceTriangles()).isNotEmpty();

        Optional<RayHit> floorHit = map.raycastFloor(new Vector3f(-86.077f, 0.0f, -34.793f), 2.0f, 50.0f, true);
        assertThat(floorHit).isPresent();
        assertThat(Float.isFinite(floorHit.get().point().y())).isTrue();

        SweptSphereMover mover = new SweptSphereMover(map);
        Vector3f pos = new Vector3f(-97.439f, -1.250f, 11.439f);
        Vector3f dir = new Vector3f(-0.7071f, 0f, 0.7071f);
        float dt = 1.0f / 144f;
        VerticalBodyState state = new VerticalBodyState(0f, true, Vector3f.UP, false);
        int wallHits = 0;
        for (int i = 0; i < 144; i++) {
            SweepMoveResult step = mover.move(pos, pos.add(dir.mul(5.0f * dt)), dt, state);
            if (step.hitWall()) {
                wallHits++;
            }
            assertThat(step.rolledBack()).isFalse();
            assertThat(step.bodyState().grounded()).isTrue();
            pos = step.position();
            state = step.bodyState();
        }
        assertThat(-1.250f - pos.y()).isCloseTo(0.750f, offset(0.01f));
        assertThat(pos.y()).isCloseTo(-2.000f, offset(0.01f));
        assertThat(wallHits).isZero();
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
