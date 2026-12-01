package com.ffxi.tables;

import com.example.asset.config.FfxiPathConfig;
import com.ffxi.io.ByteReader;
import com.ffxi.io.FTable;
import com.ffxi.io.FileUtil;
import com.ffxi.model.DatResourceGraph;
import com.ffxi.model.DirectoryResource;
import com.ffxi.model.ResourceNode;
import com.ffxi.model.SkeletonMeshResource;
import com.ffxi.model.SkeletonResource;
import com.ffxi.model.TextureResource;
import com.ffxi.parser.DatParser;
import com.ffxi.parser.InitSchedulerParser;
import com.ffxi.parser.InitSchedulerParser.InitSchedulerResult;
import com.ffxi.parser.ModelInfoParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("requires-retail-assets")
class RetailModelDatIT {

    private static final Path FFXI_ROOT = FfxiPathConfig.resolveFfxiInstallDirectory();
    private static FfxiModelIndex modelIndex;

    @BeforeAll
    static void loadRetailIndex() throws Exception {
        assertTrue(Files.isDirectory(FFXI_ROOT),
                "Retail FFXI installation required at " + FFXI_ROOT + " (pass -Dffxi.home=/path/to/FFXI)");
        FfxiModelIndex.clearCache();
        modelIndex = FfxiModelIndex.getOrLoad(FFXI_ROOT);
    }

    @Test
    @DisplayName("Retail: FfxiModelIndex & EquipmentModelTable resolve playable/NPC/Chocobo DAT paths and enforce slot rules")
    void testModelIndexAndEquipmentTableFromRealDll() {
        for (RaceGenderConfig playable : List.of(RaceGenderConfig.HumeM, RaceGenderConfig.HumeF, RaceGenderConfig.ElvaanM)) {
            String skelPath = modelIndex.getSkeletonPath(playable);
            String upperAnimPath = modelIndex.getUpperBodyAnimationPath(playable);
            assertThat(skelPath).isNotBlank();
            assertThat(upperAnimPath).isNotBlank();
            assertTrue(Files.isRegularFile(Path.of(skelPath)), "Missing skeleton DAT: " + skelPath);
            assertTrue(Files.isRegularFile(Path.of(upperAnimPath)), "Missing upper anim DAT: " + upperAnimPath);
        }

        // Non-playable races carry animations in their skeleton DAT and return null upper-body animation path
        assertThat(modelIndex.getSkeletonPath(RaceGenderConfig.HumeChildM)).isNotBlank();
        assertThat(modelIndex.getUpperBodyAnimationPath(RaceGenderConfig.HumeChildM)).isNull();
        assertThat(modelIndex.getSkeletonPath(RaceGenderConfig.Chocobo)).isNotBlank();
        assertThat(modelIndex.getUpperBodyAnimationPath(RaceGenderConfig.Chocobo)).isNull();
        assertThat(modelIndex.getUpperBodyAnimationPath(null)).isNull();

        EquipmentModelTable eq = modelIndex.equipmentModelTable();
        assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Face, 1)).isGreaterThanOrEqualTo(0);
        assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Body, 1)).isGreaterThanOrEqualTo(0);
        assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, 1)).isGreaterThanOrEqualTo(0);

        // NPC child blocks weapon/shield/range slots
        assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Face, 20)).isGreaterThanOrEqualTo(0);
        assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Main, 0)).isEqualTo(-1);
        assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Sub, 0)).isEqualTo(-1);
        assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Range, 0)).isEqualTo(-1);

        // Chocobo blocks Face & weapon slots while keeping Body
        assertThat(eq.getFileTableIndex(RaceGenderConfig.Chocobo, ItemModelSlot.Face, 0)).isEqualTo(-1);
        assertThat(eq.getFileTableIndex(RaceGenderConfig.Chocobo, ItemModelSlot.Body, 0)).isGreaterThanOrEqualTo(0);
        assertThat(eq.getFileTableIndex(RaceGenderConfig.Chocobo, ItemModelSlot.Main, 0)).isEqualTo(-1);

        // Null guards
        assertThat(eq.getFileTableIndex(null, ItemModelSlot.Body, 0)).isEqualTo(-1);
        assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeM, null, 0)).isEqualTo(-1);
        assertThat(eq.getItemModelPath(RaceGenderConfig.HumeM, ItemModelSlot.Main, 0, null)).isNull();
    }

    @Test
    @DisplayName("Retail: FTable handles concurrent lookups over real FTABLE.DAT without mutating reader state")
    void testFTableConcurrentLookupsOnRealFTableDat() throws Exception {
        Path ftablePath = FileUtil.resolveCaseInsensitive(FFXI_ROOT, "FTABLE.DAT");
        assertNotNull(ftablePath, "FTABLE.DAT not found in " + FFXI_ROOT);
        byte[] raw = Files.readAllBytes(ftablePath);
        int entries = raw.length / 2;
        assertThat(entries).isGreaterThan(5000);

        ByteReader sharedReader = new ByteReader(raw, "FTABLE.DAT");
        sharedReader.setPosition(123);
        FTable ftable = new FTable(sharedReader);

        int trionIdx = NpcModelTable.getNpcModelFileIndex(64);
        FTable.FileLocation expectedTrion = ftable.getFile(trionIdx);

        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier barrier = new CyclicBarrier(threads);
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                tasks.add(() -> {
                    barrier.await();
                    for (int step = 0; step < 2000; step++) {
                        FTable.FileLocation loc = ftable.getFile(trionIdx);
                        assertThat(loc.folderNumber).isEqualTo(expectedTrion.folderNumber);
                        assertThat(loc.fileNumber).isEqualTo(expectedTrion.fileNumber);
                    }
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(sharedReader.getPosition()).isEqualTo(123);
        assertThatThrownBy(() -> ftable.getFile(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ftable.getFile(entries)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Retail: InitSchedulerParser extracts real Trion wep4 hide mask and model 1977 -> 1976 baseModelId")
    void testInitSchedulerParserOnRealRetailNpcDats() throws Exception {
        Path trionPath = Path.of(modelIndex.getNpcModelPath(64));
        InitSchedulerResult trionInit = InitSchedulerParser.parse(Files.readAllBytes(trionPath));
        assertThat(trionInit.hiddenWeaponMask() & (1 << 4)).isNotZero();

        Path variant1977Path = Path.of(modelIndex.getNpcModelPath(1977));
        InitSchedulerResult variantInit = InitSchedulerParser.parse(Files.readAllBytes(variant1977Path));
        assertThat(variantInit.baseModelId()).isEqualTo(Optional.of(1976));
    }

    @Test
    @DisplayName("Retail: DatParser & ModelInfoParser parse real HumeM skeleton/armor and Raminel 2474 DATs")
    void testDatParserAndModelInfoParserOnRealCharacterDats() throws Exception {
        byte[] humeMSkelBytes = Files.readAllBytes(Path.of(modelIndex.getSkeletonPath(RaceGenderConfig.HumeM)));
        DatResourceGraph skelGraph = DatParser.parseResourceGraph(new ByteReader(humeMSkelBytes, "humeM_skel.dat"));
        List<ResourceNode> skelNodes = collectAllNodes(skelGraph.rootDirectory());
        assertThat(skelNodes).anyMatch(SkeletonResource.class::isInstance);

        byte[] raminelBytes = Files.readAllBytes(Path.of(modelIndex.getNpcModelPath(2474)));
        DatResourceGraph raminelGraph = DatParser.parseResourceGraph(new ByteReader(raminelBytes, "raminel2474.dat"));
        List<ResourceNode> raminelNodes = collectAllNodes(raminelGraph.rootDirectory());
        assertThat(raminelNodes).anyMatch(SkeletonResource.class::isInstance);
        assertThat(raminelNodes).anyMatch(SkeletonMeshResource.class::isInstance);
        assertThat(raminelNodes).anyMatch(TextureResource.class::isInstance);

        int[] raminelSizeInfo = ModelInfoParser.parseSizeInfo(raminelBytes);
        assertThat(ModelInfoParser.resolveScale(raminelSizeInfo, 1)).isCloseTo(0.95f, within(1e-4f));
    }

    private static List<ResourceNode> collectAllNodes(ResourceNode root) {
        List<ResourceNode> out = new ArrayList<>();
        collectRecursive(root, out);
        return out;
    }

    private static void collectRecursive(ResourceNode node, List<ResourceNode> out) {
        out.add(node);
        if (node instanceof DirectoryResource dir) {
            for (ResourceNode child : dir.children()) {
                collectRecursive(child, out);
            }
        }
    }
}
