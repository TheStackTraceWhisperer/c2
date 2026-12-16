package catalyst.client.engine.character;

import catalyst.client.engine.animation.AnimationController;
import catalyst.dat.config.FfxiPathConfig;
import catalyst.domain.character.ActorAppearance;
import catalyst.domain.character.ActorLookType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonMeshOcclusion;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.parser.DatParser;
import catalyst.dat.parser.InitSchedulerParser;
import catalyst.dat.tables.FfxiModelIndex;
import catalyst.dat.tables.ItemModelSlot;
import catalyst.dat.tables.RaceGenderConfig;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("requires-retail-assets")
class CharacterModelLoaderRetailIT {

    private static final Path FFXI_ROOT = FfxiPathConfig.resolveFfxiInstallDirectory();

    @BeforeAll
    static void requireRetailAssets() {
        assertTrue(Files.isDirectory(FFXI_ROOT),
                "Retail FFXI installation required at " + FFXI_ROOT + " (pass -Dffxi.home=/path/to/FFXI)");
    }

    @Test
    @DisplayName("Retail: loadActor loads equipped ElvaanM Aubejart (face 8, armor 28)")
    void testLoadAubejart() throws Exception {
        ActorAppearance aubejart = ActorAppearance.fromRawNpcLook(
                "equipped", 3, 8,
                4124, 8220, 12316, 16412, 20508, 24576, 28672, 0,
                0, 1, 27, 32
        );
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, aubejart);
        assertValidActor(loaded, "Aubejart");
        assertEquals(8, loaded.loadedModelIds().get(ItemModelSlot.Face));
        assertEquals(28, loaded.loadedModelIds().get(ItemModelSlot.Head));
        assertEquals(28, loaded.loadedModelIds().get(ItemModelSlot.Body));
        assertEquals(28, loaded.loadedModelIds().get(ItemModelSlot.Hands));
        assertEquals(28, loaded.loadedModelIds().get(ItemModelSlot.Legs));
        assertEquals(28, loaded.loadedModelIds().get(ItemModelSlot.Feet));
    }

    @Test
    @DisplayName("Retail: loadActor loads equipped ElvaanM Ceraule (face 2, armor 12)")
    void testLoadCeraule() throws Exception {
        ActorAppearance ceraule = ActorAppearance.fromRawNpcLook(
                "equipped", 3, 2,
                4108, 8204, 12300, 16396, 20492, 24576, 28672, 0,
                0, 1, 27, 32
        );
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, ceraule);
        assertValidActor(loaded, "Ceraule");
        assertEquals(2, loaded.loadedModelIds().get(ItemModelSlot.Face));
        assertEquals(12, loaded.loadedModelIds().get(ItemModelSlot.Head));
        assertEquals(12, loaded.loadedModelIds().get(ItemModelSlot.Body));
    }

    @Test
    @DisplayName("Retail: loadActor loads equipped ElvaanF Machielle (face 4, body 19)")
    void testLoadMachielle() throws Exception {
        ActorAppearance machielle = ActorAppearance.fromRawNpcLook(
                "equipped", 4, 4,
                4096, 8211, 12288, 16392, 20488, 24576, 28672, 0,
                0, 1, 27, 32
        );
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, machielle);
        assertValidActor(loaded, "Machielle");
        assertEquals(4, loaded.loadedModelIds().get(ItemModelSlot.Face));
        assertEquals(19, loaded.loadedModelIds().get(ItemModelSlot.Body));
    }

    @Test
    @DisplayName("Retail: loadActor loads HumeChildM Leuveret (race 31, face 20, armor 20) without upper-body dummy DAT")
    void testLoadLeuveretChild() throws Exception {
        ActorAppearance leuveret = ActorAppearance.fromRawNpcLook(
                "equipped", 31, 20,
                4116, 8212, 12308, 16404, 20500, 24576, 28672, 0,
                0, 1, 27, 32
        );
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, leuveret);
        assertValidActor(loaded, "Leuveret");
        assertTrue(loaded.slot1Animations().isEmpty(), "Non-playable child race 31 must not load upper-body animation DAT");
        assertFalse(loaded.loadedModelIds().containsKey(ItemModelSlot.Main), "NPC child race must skip weapon slots");
    }

    @Test
    @DisplayName("Retail: loadActor loads standard NPC Corua (model 142)")
    void testLoadCoruaStandard() throws Exception {
        ActorAppearance corua = standardModel(142, 0, 27, 32);
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, corua);
        assertValidActor(loaded, "Corua");
        assertFalse(loaded.slot0Animations().isEmpty(), "Corua must have standard model animations");
    }

    @Test
    @DisplayName("Retail: loadActor loads standard NPC Aldo (model 78)")
    void testLoadAldoStandard() throws Exception {
        ActorAppearance aldo = standardModel(78, 0, 27, 32);
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, aldo);
        assertValidActor(loaded, "Aldo");
        assertFalse(loaded.slot0Animations().isEmpty(), "Aldo must have standard model animations");
    }

    @Test
    @DisplayName("Retail: loadActor loads standard NPC Trion (model 64) and excludes hidden wep4 meshes")
    void testLoadTrionStandardExcludesWep4() throws Exception {
        FfxiModelIndex index = FfxiModelIndex.getOrLoad(FFXI_ROOT);
        String datPath = index.getNpcModelPath(64);
        assertNotNull(datPath, "Trion model 64 DAT path must resolve");
        byte[] raw = Files.readAllBytes(Path.of(datPath));
        InitSchedulerParser.InitSchedulerResult init = InitSchedulerParser.parse(raw);
        assertTrue((init.hiddenWeaponMask() & (1 << 4)) != 0, "Trion init routine must hide wep4");

        DatResourceGraph graph = DatParser.parseResourceGraph(new ByteReader(raw, "trion64.dat"));
        List<SkeletonMeshResource> allResources = new ArrayList<>();
        collectMeshes(graph.rootDirectory(), allResources);

        int wep4MeshCount = 0;
        int totalRawMeshes = 0;
        for (SkeletonMeshResource res : allResources) {
            totalRawMeshes += res.meshes().size();
            if ("wep4".equalsIgnoreCase(res.sectionId().trim())) {
                wep4MeshCount += res.meshes().size();
            }
        }
        assertTrue(wep4MeshCount > 0, "Trion DAT must contain wep4 meshes to verify exclusion");

        ActorAppearance trion = standardModel(64, 0, 27, 32);
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, trion);
        assertValidActor(loaded, "Trion");
        assertTrue(
                loaded.meshes().size() <= totalRawMeshes - wep4MeshCount,
                "Loaded Trion meshes (" + loaded.meshes().size() + ") must exclude all " + wep4MeshCount
                        + " wep4 meshes from total " + totalRawMeshes
        );
    }

    @Test
    @DisplayName("Retail: loadActor loads Chocobo (race 32)")
    void testLoadChocobo() throws Exception {
        ActorAppearance chocobo = new ActorAppearance(
                ActorLookType.CHOCOBO,
                32, 0,
                0, 0, 0, 0, 0, 0, 0, 0,
                0, 1, 0, 27, 32
        );
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, chocobo);
        assertValidActor(loaded, "Chocobo");
        assertTrue(loaded.slot1Animations().isEmpty(), "Chocobo must not load upper-body animation DAT");
        assertFalse(loaded.loadedModelIds().containsKey(ItemModelSlot.Face), "Chocobo must skip Face slot");
    }

    @Test
    @DisplayName("Retail: loadActor loads skeleton-less variant model 1977 inheriting base model 1976")
    void testLoadModel1977InheritsBase1976() throws Exception {
        ActorAppearance model1977 = standardModel(1977, 0, 27, 32);
        LoadedCharacter loaded = CharacterModelLoader.loadActor(FFXI_ROOT, model1977);
        assertValidActor(loaded, "Model 1977");
        assertFalse(loaded.slot0Animations().isEmpty(), "Model 1977 must inherit animations from base model 1976");
    }

    @Test
    @DisplayName("Retail: loadActor resolves 0x45 size_info model scale across children, PCs, Chocobo, and standard NPCs")
    void testModelScaleFromSizeInfo() throws Exception {
        LoadedCharacter raminel = CharacterModelLoader.loadActor(FFXI_ROOT, standardModel(2474, 4, 4194331, 32));
        assertValidActor(raminel, "Raminel");
        assertEquals(0.95f, raminel.modelScale(), 1e-4f, "Raminel (model 2474, size 1) must scale to 0.95f");

        LoadedCharacter aldo = CharacterModelLoader.loadActor(FFXI_ROOT, standardModel(78, 0, 27, 32));
        assertValidActor(aldo, "Aldo");
        assertEquals(1.00f, aldo.modelScale(), 1e-4f);

        LoadedCharacter trion = CharacterModelLoader.loadActor(FFXI_ROOT, standardModel(64, 0, 27, 32));
        assertValidActor(trion, "Trion");
        assertEquals(1.00f, trion.modelScale(), 1e-4f);

        LoadedCharacter chocobo = CharacterModelLoader.loadActor(FFXI_ROOT, new ActorAppearance(
                ActorLookType.CHOCOBO, 32, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 27, 32
        ));
        assertValidActor(chocobo, "Chocobo");
        assertEquals(1.00f, chocobo.modelScale(), 1e-4f, "Unmounted Chocobo must remain at 1.00f base scale");

        assertEquals(0.82f, CharacterModelLoader.loadActor(FFXI_ROOT, ActorAppearance.forPlayer(5, 0, 0)).modelScale(), 1e-4f);
        assertEquals(0.87f, CharacterModelLoader.loadActor(FFXI_ROOT, ActorAppearance.forPlayer(5, 0, 1)).modelScale(), 1e-4f);
        assertEquals(0.92f, CharacterModelLoader.loadActor(FFXI_ROOT, ActorAppearance.forPlayer(5, 0, 2)).modelScale(), 1e-4f);

        assertEquals(0.95f, CharacterModelLoader.loadActor(FFXI_ROOT, ActorAppearance.forPlayer(1, 2, 0)).modelScale(), 1e-4f);
        assertEquals(1.00f, CharacterModelLoader.loadActor(FFXI_ROOT, ActorAppearance.forPlayer(1, 2, 1)).modelScale(), 1e-4f);
        assertEquals(1.05f, CharacterModelLoader.loadActor(FFXI_ROOT, ActorAppearance.forPlayer(1, 2, 2)).modelScale(), 1e-4f);
    }

    @Test
    @DisplayName("Retail: SlotLoadInfo records populated vs fallback slots and hiddenWeaponMask=0 reveals ranged wep2 meshes")
    void testSlotLoadInfoAndHiddenWeaponMaskOverride() throws Exception {
        FfxiModelIndex index = FfxiModelIndex.getOrLoad(FFXI_ROOT);
        List<Integer> populatedRangeIds = index.getPopulatedModelIds(RaceGenderConfig.HumeM, ItemModelSlot.Range);
        assertFalse(populatedRangeIds.isEmpty(), "HumeM must have populated Range weapon models");
        // Retail HumeM Range model 24 (ROM/31/83.DAT) carries a real wep2 bow mesh
        int rangeId = 24;
        assertTrue(populatedRangeIds.contains(rangeId), "HumeM populated Range IDs must include retail bow model 24");

        // Request an out-of-range 12-bit Body ID (3999 -> fallback to default torso 0), populated Hands (1), and populated Range weapon
        ActorAppearance archerWithInvalidBody = new ActorAppearance(
                ActorLookType.EQUIPPED,
                RaceGenderConfig.HumeM.index,
                1,
                0,
                3999,
                1,
                0,
                0,
                0,
                0,
                rangeId,
                0,
                1,
                0,
                0,
                0
        );

        LoadedCharacter defaultMasked = CharacterModelLoader.loadActor(
                FFXI_ROOT,
                archerWithInvalidBody,
                SkeletonMeshOcclusion.DEFAULT_HIDDEN_WEAPON_MASK
        );
        LoadedCharacter unmasked = CharacterModelLoader.loadActor(FFXI_ROOT, archerWithInvalidBody, 0);

        assertValidActor(defaultMasked, "HumeM defaultMasked");
        assertValidActor(unmasked, "HumeM unmasked");

        LoadedCharacter.SlotLoadInfo bodyInfo = defaultMasked.slotLoadInfos().get(ItemModelSlot.Body);
        assertNotNull(bodyInfo);
        assertEquals(3999, bodyInfo.requestedId());
        assertEquals(0, bodyInfo.actualId());
        assertTrue(bodyInfo.fallbackToZero(), "Out-of-range Body model 3999 must record fallbackToZero=true");
        assertTrue(bodyInfo.meshCount() > 0, "Fallback Body 0 must have torso meshes");
        assertNotNull(bodyInfo.datPath());

        LoadedCharacter.SlotLoadInfo handsInfo = defaultMasked.slotLoadInfos().get(ItemModelSlot.Hands);
        assertNotNull(handsInfo);
        assertEquals(1, handsInfo.requestedId());
        assertEquals(1, handsInfo.actualId());
        assertFalse(handsInfo.fallbackToZero());
        assertTrue(handsInfo.meshCount() > 0);

        LoadedCharacter.SlotLoadInfo rangeInfo = unmasked.slotLoadInfos().get(ItemModelSlot.Range);
        assertNotNull(rangeInfo);
        assertEquals(rangeId, rangeInfo.requestedId());
        assertEquals(rangeId, rangeInfo.actualId());
        assertTrue(rangeInfo.meshCount() > 0, "Populated ranged weapon DAT must have meshes");
        assertTrue(
                unmasked.meshes().size() > defaultMasked.meshes().size(),
                "hiddenWeaponMask=0 must reveal hidden wep2 ranged weapon meshes (" + unmasked.meshes().size()
                        + " vs " + defaultMasked.meshes().size() + ")"
        );
    }

    @Test
    @DisplayName("Retail: CharacterAssetCache lazily loads per-race emotes and drives AuthenticLocomotionController poses")
    void testLazyRaceEmotesAndCacheStats() throws Exception {
        try (CharacterAssetCache cache = new CharacterAssetCache()) {
            ActorAppearance hume = ActorAppearance.forPlayer(RaceGenderConfig.HumeM.index, 0, 1);
            LoadedCharacter loaded = cache.getOrLoadActor(FFXI_ROOT, hume);
            assertValidActor(loaded, "HumeM");

            // Normal character loading must NOT eagerly load emote DATs
            assertFalse(cache.hasLoadedRaceEmotes(FFXI_ROOT, RaceGenderConfig.HumeM));
            assertEquals(1, cache.getStats().cpuEntries());

            // Lazy emote load populates and caches authentic retail clips
            List<SkeletonAnimationResource> emotes = cache.getOrLoadRaceEmotes(FFXI_ROOT, RaceGenderConfig.HumeM);
            assertTrue(cache.hasLoadedRaceEmotes(FFXI_ROOT, RaceGenderConfig.HumeM));
            assertFalse(emotes.isEmpty());
            assertSame(emotes, cache.getOrLoadRaceEmotes(FFXI_ROOT, RaceGenderConfig.HumeM));

            AnimationController controller = new AnimationController(
                    loaded.skeleton(),
                    loaded.slot0Animations(),
                    loaded.slot1Animations()
            );
            controller.setExtraAnimations(emotes);

            for (String clipId : List.of("bow", "wav", "che", "clp", "dc0", "lau", "sl1", "kne", "si1", "rx1")) {
                assertTrue(controller.setOverrideClip(clipId), "Expected authentic clip " + clipId + " to be available");
                controller.update(0.25f, 0, 0.0f);
                Matrix4f[] pose = controller.computePoseMatrices();
                assertEquals(loaded.skeleton().joints().size(), pose.length);
                assertTrue(Float.isFinite(pose[0].m30()) && Float.isFinite(pose[0].m31()) && Float.isFinite(pose[0].m32()),
                        "Root joint matrix must remain finite for clip " + clipId);
            }
        }
    }

    private static ActorAppearance standardModel(int modelId, int animationSub, int entityFlags, int namePrefix) {
        return ActorAppearance.fromRawNpcLook(
                "standard", 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0,
                modelId, animationSub, entityFlags, namePrefix
        );
    }

    private static void assertValidActor(LoadedCharacter loaded, String label) {
        assertNotNull(loaded, label + " must not be null");
        assertNotNull(loaded.skeleton(), label + " skeleton must not be null");
        assertFalse(loaded.skeleton().joints().isEmpty(), label + " skeleton must have joints");
        assertFalse(loaded.meshes().isEmpty(), label + " must have visible meshes");
        assertFalse(loaded.textures().isEmpty(), label + " must have textures");
        assertTrue(Float.isFinite(loaded.radius()) && loaded.radius() > 0.0f, label + " radius must be positive finite");
        assertTrue(Float.isFinite(loaded.feetOffsetY()) && loaded.feetOffsetY() >= 0.0f, label + " feetOffsetY must be finite");
        assertTrue(Float.isFinite(loaded.feetLocalY()), label + " feetLocalY must be finite");
    }

    private static void collectMeshes(ResourceNode node, List<SkeletonMeshResource> out) {
        if (node instanceof SkeletonMeshResource smr) {
            out.add(smr);
            return;
        }
        if (node instanceof DirectoryResource dir) {
            for (ResourceNode child : dir.children()) {
                collectMeshes(child, out);
            }
        }
    }
}
