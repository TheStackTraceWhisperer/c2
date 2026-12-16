package catalyst.client.engine.character;

import catalyst.client.engine.render.TextureSource;
import catalyst.domain.character.ActorAppearance;
import catalyst.domain.character.ActorLookType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonMeshMesh;
import catalyst.dat.model.SkeletonMeshOcclusion;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.model.SkeletonMeshVertex;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.model.TextureResource;
import catalyst.dat.model.Vec3f;
import catalyst.dat.parser.DatParser;
import catalyst.dat.parser.InitSchedulerParser;
import catalyst.dat.parser.ModelInfoParser;
import catalyst.dat.tables.FfxiModelIndex;
import catalyst.dat.tables.ItemModelSlot;
import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.animation.CharacterAnimator;
import catalyst.client.engine.character.CharacterBoundsCalculator.Bounds;
import catalyst.client.engine.character.DatResourceScanner.ParsedDat;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Slf4j
public final class CharacterModelLoader {

    private static final int MAX_INIT_INHERITANCE_DEPTH = 4;

    private CharacterModelLoader() {
    }

    public static LoadedCharacter loadCharacter(Path ffxiRoot, RaceGenderConfig race) throws IOException {
        return loadCharacter(ffxiRoot, race, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public static LoadedCharacter loadCharacter(
            Path ffxiRoot,
            RaceGenderConfig race,
            int faceModelId,
            int headModelId,
            int bodyModelId,
            int handsModelId,
            int legsModelId,
            int feetModelId
    ) throws IOException {
        return loadCharacter(
                ffxiRoot,
                race,
                faceModelId,
                headModelId,
                bodyModelId,
                handsModelId,
                legsModelId,
                feetModelId,
                0,
                0,
                0
        );
    }

    public static LoadedCharacter loadCharacter(
            Path ffxiRoot,
            RaceGenderConfig race,
            int faceModelId,
            int headModelId,
            int bodyModelId,
            int handsModelId,
            int legsModelId,
            int feetModelId,
            int mainWeaponId,
            int subShieldId,
            int rangedId
    ) throws IOException {
        RaceGenderConfig resolvedRace = race != null ? race : RaceGenderConfig.HumeM;
        ActorLookType lookType = resolvedRace.isChocobo() ? ActorLookType.CHOCOBO : ActorLookType.EQUIPPED;
        ActorAppearance appearance = new ActorAppearance(
                lookType,
                resolvedRace.index,
                ActorAppearance.stripSlotPrefix(faceModelId),
                ActorAppearance.stripSlotPrefix(headModelId),
                ActorAppearance.stripSlotPrefix(bodyModelId),
                ActorAppearance.stripSlotPrefix(handsModelId),
                ActorAppearance.stripSlotPrefix(legsModelId),
                ActorAppearance.stripSlotPrefix(feetModelId),
                ActorAppearance.stripSlotPrefix(mainWeaponId),
                ActorAppearance.stripSlotPrefix(subShieldId),
                ActorAppearance.stripSlotPrefix(rangedId),
                0,
                1,
                0,
                0,
                0
        );
        return loadActor(ffxiRoot, appearance);
    }

    public static LoadedCharacter loadActor(Path ffxiRoot, ActorAppearance appearance) throws IOException {
        return loadActor(ffxiRoot, appearance, SkeletonMeshOcclusion.DEFAULT_HIDDEN_WEAPON_MASK);
    }

    public static LoadedCharacter loadActor(
            Path ffxiRoot,
            ActorAppearance appearance,
            int hiddenWeaponMask
    ) throws IOException {
        if (appearance == null || appearance.lookType() == ActorLookType.NONE) {
            return loadActor(ffxiRoot, ActorAppearance.forPlayer(RaceGenderConfig.HumeM.index, 0, 1), hiddenWeaponMask);
        }

        FfxiModelIndex index = FfxiModelIndex.getOrLoad(ffxiRoot);

        return switch (appearance.lookType()) {
            case EQUIPPED, CHOCOBO -> loadEquippedActor(index, appearance, null, hiddenWeaponMask);
            case STANDARD, AUTOMATON -> loadStandardActor(index, appearance, hiddenWeaponMask);
            case NONE -> loadEquippedActor(
                    index,
                    ActorAppearance.forPlayer(RaceGenderConfig.HumeM.index, 0, 1),
                    null,
                    hiddenWeaponMask
            );
        };
    }

    /**
     * Loads and deduplicates authentic retail emote / action {@link SkeletonAnimationResource} clips
     * for a playable race from the DAT paths indexed by {@link FfxiModelIndex#getEmoteAnimationPaths(RaceGenderConfig)}.
     */
    public static List<SkeletonAnimationResource> loadRaceEmoteAnimations(
            Path ffxiRoot,
            RaceGenderConfig race
    ) throws IOException {
        if (ffxiRoot == null || race == null || !race.isPlayableRace()) {
            return List.of();
        }
        FfxiModelIndex index = FfxiModelIndex.getOrLoad(ffxiRoot);
        List<String> emotePaths = index.getEmoteAnimationPaths(race);
        if (emotePaths.isEmpty()) {
            return List.of();
        }

        Map<String, SkeletonAnimationResource> uniqueById = new LinkedHashMap<>();
        for (String datPath : emotePaths) {
            try {
                ParsedDat parsed = DatResourceScanner.loadDat(Path.of(datPath));
                List<SkeletonAnimationResource> datAnims = new ArrayList<>();
                DatResourceScanner.collectAnimations(parsed.graph().rootDirectory(), datAnims);
                for (SkeletonAnimationResource anim : datAnims) {
                    String key = anim.sectionId() != null ? anim.sectionId().trim().toLowerCase(Locale.ROOT) : "";
                    if (!key.isEmpty()) {
                        uniqueById.putIfAbsent(key, anim);
                    }
                }
            } catch (Exception e) {
                log.debug("Skipping unreadable emote DAT {} for {}: {}", datPath, race.name(), e.getMessage());
            }
        }
        return List.copyOf(uniqueById.values());
    }

    /**
     * Loads a standalone character/NPC/monster DAT directly from disk without requiring {@link FfxiModelIndex}.
     */
    public static LoadedCharacter loadStandaloneDat(Path datPath) throws IOException {
        DatResourceScanner.ScannedModelAssets scanned = DatResourceScanner.scanModelAssets(datPath);
        InitSchedulerParser.InitSchedulerResult init = scanned.init();
        int[] sizeInfo = scanned.sizeInfo();
        SkeletonResource skeleton = scanned.skeleton();
        if (skeleton == null) {
            throw new IllegalStateException("No skeleton resource found in " + datPath);
        }
        List<SkeletonMeshResource> meshResources = scanned.meshResources();
        List<SkeletonAnimationResource> slot0Animations = scanned.slot0Animations();
        Map<String, TextureSource> textureSources = scanned.textureSources();

        int effectiveMask = SkeletonMeshOcclusion.DEFAULT_HIDDEN_WEAPON_MASK | init.hiddenWeaponMask();
        List<SkeletonMeshMesh> meshes = SkeletonMeshOcclusion.filterVisibleMeshes(meshResources, effectiveMask);
        if (meshes.isEmpty()) {
            meshes = SkeletonMeshOcclusion.filterVisibleMeshes(meshResources, 0);
        }
        if (meshes.isEmpty()) {
            throw new IllegalStateException("No skeleton meshes found in " + datPath);
        }

        SkeletonAnimationResource idleLower = DatResourceScanner.findAnimation(slot0Animations, "idl0");
        CharacterAnimator animator = new CharacterAnimator(skeleton, idleLower, null);
        List<SkeletonMeshMesh> boundsMeshes = SkeletonMeshOcclusion.filterVisibleMeshes(
                meshResources,
                SkeletonMeshOcclusion.ALL_WEAPONS_MASK
        );
        if (boundsMeshes.isEmpty()) {
            boundsMeshes = meshes;
        }
        Bounds bounds = CharacterBoundsCalculator.computeBounds(boundsMeshes, animator.computeTPoseMatrices());
        Vector3f modelOffset = new Vector3f(-bounds.center().x(), -bounds.center().y(), -bounds.center().z());
        float modelScale = ModelInfoParser.resolveScale(sizeInfo, 1);

        return new LoadedCharacter(
                skeleton,
                meshes,
                textureSources,
                slot0Animations,
                List.of(),
                bounds.radius(),
                bounds.feetOffsetY(),
                modelOffset,
                Map.of(),
                modelScale
        );
    }

    private static LoadedCharacter loadEquippedActor(
            FfxiModelIndex index,
            ActorAppearance appearance,
            int[] preferredSizeInfo,
            int hiddenWeaponMask
    ) throws IOException {
        return EquippedActorLoader.loadEquippedActor(index, appearance, preferredSizeInfo, hiddenWeaponMask);
    }

    private static LoadedCharacter loadStandardActor(
            FfxiModelIndex index,
            ActorAppearance appearance,
            int hiddenWeaponMask
    ) throws IOException {
        return NpcActorLoader.loadStandardActor(index, appearance, hiddenWeaponMask);
    }

    static String requirePath(String path, String description) {
        if (path == null || path.isBlank()) {
            throw new IllegalStateException("Unable to resolve " + description + " DAT path");
        }
        return path;
    }
}
