package catalyst.dat.tables;


import catalyst.dat.io.FileTableManager;
import catalyst.dat.config.FfxiPathConfig;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.FTable;
import catalyst.dat.io.FileUtil;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.model.TextureResource;
import catalyst.dat.parser.DatParser;
import catalyst.dat.parser.InitSchedulerParser;
import catalyst.dat.parser.InitSchedulerParser.InitSchedulerResult;
import catalyst.dat.parser.ModelInfoParser;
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

    @Test
    @DisplayName("Retail: EquipmentModelTable & FfxiModelIndex enumerate populated model IDs and filter dummy/empty DATs")
    void testPopulatedEquipmentModelIdsAndFiltering() throws Exception {
        EquipmentModelTable eq = modelIndex.equipmentModelTable();

        // Raw non-hole IDs from DLL table
        for (ItemModelSlot slot : ItemModelSlot.values()) {
            List<Integer> rawIds = eq.getPopulatedModelIds(RaceGenderConfig.HumeM, slot);
            assertThat(rawIds).as("HumeM raw IDs for %s", slot).isNotEmpty();
            assertThat(rawIds).isSorted();
            for (int id : rawIds) {
                assertThat(eq.getFileTableIndex(RaceGenderConfig.HumeM, slot, id)).isGreaterThanOrEqualTo(0);
            }
        }

        // Disallowed slots & null guards
        assertThat(eq.getPopulatedModelIds(RaceGenderConfig.HumeChildM, ItemModelSlot.Main)).isEmpty();
        assertThat(eq.getPopulatedModelIds(RaceGenderConfig.HumeChildM, ItemModelSlot.Sub)).isEmpty();
        assertThat(eq.getPopulatedModelIds(RaceGenderConfig.HumeChildM, ItemModelSlot.Range)).isEmpty();
        assertThat(eq.getPopulatedModelIds(RaceGenderConfig.Chocobo, ItemModelSlot.Face)).isEmpty();
        assertThat(eq.getPopulatedModelIds(RaceGenderConfig.Chocobo, ItemModelSlot.Body)).isNotEmpty();
        assertThat(eq.getPopulatedModelIds(null, ItemModelSlot.Body)).isEmpty();
        assertThat(eq.getPopulatedModelIds(RaceGenderConfig.HumeM, null)).isEmpty();

        // FfxiModelIndex lazily filters against FileTableManager and >= 1024B / non-dummy rules
        String skelPath = modelIndex.getSkeletonPath(RaceGenderConfig.HumeM);
        String upperPath = modelIndex.getUpperBodyAnimationPath(RaceGenderConfig.HumeM);
        for (ItemModelSlot slot : List.of(ItemModelSlot.Face, ItemModelSlot.Head, ItemModelSlot.Body, ItemModelSlot.Main, ItemModelSlot.Range)) {
            List<Integer> rawIds = eq.getPopulatedModelIds(RaceGenderConfig.HumeM, slot);
            List<Integer> filteredIds = modelIndex.getPopulatedModelIds(RaceGenderConfig.HumeM, slot);
            assertThat(filteredIds).as("Filtered HumeM IDs for %s", slot).isNotEmpty();
            assertThat(filteredIds.size()).isLessThanOrEqualTo(rawIds.size());
            assertThat(filteredIds).isSorted();

            // Verify caching returns same instance
            assertThat(modelIndex.getPopulatedModelIds(RaceGenderConfig.HumeM, slot)).isSameAs(filteredIds);

            // Spot-check first, middle, and last filtered IDs on disk
            for (int idx : List.of(0, filteredIds.size() / 2, filteredIds.size() - 1)) {
                int id = filteredIds.get(idx);
                String pathStr = modelIndex.getEquipmentModelPath(RaceGenderConfig.HumeM, slot, id);
                assertThat(pathStr).isNotBlank();
                assertThat(pathStr).isNotEqualToIgnoringCase(skelPath);
                assertThat(pathStr).isNotEqualToIgnoringCase(upperPath);
                Path path = Path.of(pathStr);
                assertTrue(Files.isRegularFile(path), "Expected existing DAT for " + slot + " #" + id);
                assertThat(Files.size(path)).isGreaterThanOrEqualTo(FfxiModelIndex.MIN_EQUIPMENT_DAT_BYTES);
            }
        }
    }

    @Test
    @DisplayName("Retail: FfxiModelIndex exposes authentic emote DAT paths for all 8 playable races")
    void testEmoteAnimationPathsForAllPlayableRaces() throws Exception {
        for (RaceGenderConfig race : RaceGenderConfig.values()) {
            List<String> emotePaths = modelIndex.getEmoteAnimationPaths(race);
            if (!race.isPlayableRace()) {
                assertThat(emotePaths).as("Non-playable race %s should have no emote DATs", race).isEmpty();
                continue;
            }
            assertThat(emotePaths).as("Playable race %s emote DATs", race).hasSizeGreaterThanOrEqualTo(10);
            assertThat(emotePaths).doesNotHaveDuplicates();
            assertThat(modelIndex.getEmoteAnimationPaths(race)).isSameAs(emotePaths);

            for (String p : emotePaths) {
                Path dat = Path.of(p);
                assertTrue(Files.isRegularFile(dat), "Missing emote DAT for " + race + ": " + p);
                assertThat(Files.size(dat)).isGreaterThanOrEqualTo(FfxiModelIndex.MIN_EQUIPMENT_DAT_BYTES);
            }
        }
        assertThat(modelIndex.getEmoteAnimationPaths(null)).isEmpty();

        // Parse HumeM emote DATs and verify iconic retail emotes exist
        List<String> humeAnims = new ArrayList<>();
        for (String emotePath : modelIndex.getEmoteAnimationPaths(RaceGenderConfig.HumeM)) {
            byte[] raw = Files.readAllBytes(Path.of(emotePath));
            DatResourceGraph graph = DatParser.parseResourceGraph(new ByteReader(raw, Path.of(emotePath).getFileName().toString()));
            for (ResourceNode node : collectAllNodes(graph.rootDirectory())) {
                if (node instanceof SkeletonAnimationResource anim) {
                    humeAnims.add(anim.sectionId().trim().toLowerCase());
                }
            }
        }
        assertThat(humeAnims).contains(
                "bow0", "bow1",
                "wav0", "wav1",
                "che0", "che1",
                "clp0", "clp1",
                "dc00", "dc01",
                "lau0", "lau1",
                "sl10", "sl11",
                "kne0", "kne1"
        );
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
