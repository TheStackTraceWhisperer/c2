package catalyst.client.engine.character;

import catalyst.client.engine.render.TextureSource;
import catalyst.domain.character.ActorAppearance;
import catalyst.domain.character.ActorLookType;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonMeshMesh;
import catalyst.dat.model.SkeletonMeshOcclusion;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.parser.InitSchedulerParser;
import catalyst.dat.parser.ModelInfoParser;
import catalyst.dat.tables.FfxiModelIndex;
import catalyst.client.engine.animation.CharacterAnimator;
import catalyst.client.engine.character.CharacterBoundsCalculator.Bounds;
import catalyst.client.engine.character.DatResourceScanner.ScannedModelAssets;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private loader for standard (NPC / monster / automaton) DAT models
 * including {@code init} {@code 0x98} inheritance and scripted look redirects.
 */
final class NpcActorLoader {

    private static final int MAX_INIT_INHERITANCE_DEPTH = 4;

    private record StandardModelComponents(
            SkeletonResource skeleton,
            List<SkeletonMeshResource> meshResources,
            List<SkeletonAnimationResource> slot0Animations,
            Map<String, TextureSource> textureSources,
            int hiddenWeaponMask,
            InitSchedulerParser.ScriptedLook scriptedLook,
            int[] sizeInfo
    ) {
    }

    private NpcActorLoader() {
    }

    static LoadedCharacter loadStandardActor(
            FfxiModelIndex index,
            ActorAppearance appearance,
            int hiddenWeaponMask
    ) throws IOException {
        int modelId = appearance.modelId();
        StandardModelComponents components = loadStandardModelComponents(index, modelId, 0);

        if (components.scriptedLook() != null) {
            return loadScriptedLook(index, appearance, components, hiddenWeaponMask);
        }

        SkeletonResource skeleton = components.skeleton();
        if (skeleton == null || skeleton.joints().isEmpty()) {
            throw new IllegalStateException("No skeleton resource found for standard model " + modelId);
        }

        int effectiveMask = (hiddenWeaponMask == 0) ? 0 : (hiddenWeaponMask | components.hiddenWeaponMask());
        List<SkeletonMeshMesh> meshes = SkeletonMeshOcclusion.filterVisibleMeshes(components.meshResources(), effectiveMask);
        if (meshes.isEmpty()) {
            throw new IllegalStateException("No visible skeleton meshes found for standard model " + modelId);
        }

        return buildStandardCharacter(appearance, components, skeleton, meshes);
    }

    private static LoadedCharacter loadScriptedLook(
            FfxiModelIndex index,
            ActorAppearance appearance,
            StandardModelComponents components,
            int hiddenWeaponMask
    ) throws IOException {
        InitSchedulerParser.ScriptedLook sl = components.scriptedLook();
        ActorLookType lookType = (sl.race() >= 32 && sl.race() <= 36)
                ? ActorLookType.CHOCOBO
                : ActorLookType.EQUIPPED;
        ActorAppearance scriptedAppearance = new ActorAppearance(
                lookType,
                sl.race(),
                ActorAppearance.stripSlotPrefix(sl.face()),
                ActorAppearance.stripSlotPrefix(sl.head()),
                ActorAppearance.stripSlotPrefix(sl.body()),
                ActorAppearance.stripSlotPrefix(sl.hands()),
                ActorAppearance.stripSlotPrefix(sl.legs()),
                ActorAppearance.stripSlotPrefix(sl.feet()),
                ActorAppearance.stripSlotPrefix(sl.main()),
                ActorAppearance.stripSlotPrefix(sl.sub()),
                0,
                0,
                appearance.size(),
                appearance.animationSub(),
                appearance.entityFlags(),
                appearance.namePrefix()
        );
        return EquippedActorLoader.loadEquippedActor(index, scriptedAppearance, components.sizeInfo(), hiddenWeaponMask);
    }

    private static LoadedCharacter buildStandardCharacter(
            ActorAppearance appearance,
            StandardModelComponents components,
            SkeletonResource skeleton,
            List<SkeletonMeshMesh> meshes
    ) {
        List<SkeletonAnimationResource> slot0Animations = components.slot0Animations();
        SkeletonAnimationResource idleLower = DatResourceScanner.findAnimation(slot0Animations, "idl0");
        CharacterAnimator animator = new CharacterAnimator(skeleton, idleLower, null);
        List<SkeletonMeshMesh> boundsMeshes = SkeletonMeshOcclusion.filterVisibleMeshes(
                components.meshResources(),
                SkeletonMeshOcclusion.ALL_WEAPONS_MASK
        );
        if (boundsMeshes.isEmpty()) {
            boundsMeshes = meshes;
        }
        Bounds bounds = CharacterBoundsCalculator.computeBounds(boundsMeshes, animator.computeTPoseMatrices());
        Vector3f modelOffset = new Vector3f(-bounds.center().x(), -bounds.center().y(), -bounds.center().z());
        float modelScale = ModelInfoParser.resolveScale(components.sizeInfo(), appearance.size());

        return new LoadedCharacter(
                skeleton,
                meshes,
                components.textureSources(),
                slot0Animations,
                List.of(),
                bounds.radius(),
                bounds.feetOffsetY(),
                modelOffset,
                Map.of(),
                modelScale
        );
    }

    private static StandardModelComponents loadStandardModelComponents(
            FfxiModelIndex index,
            int modelId,
            int depth
    ) throws IOException {
        String datPath = CharacterModelLoader.requirePath(index.getNpcModelPath(modelId), "standard NPC model " + modelId);
        ScannedModelAssets scanned = DatResourceScanner.scanModelAssets(Path.of(datPath));
        InitSchedulerParser.InitSchedulerResult init = scanned.init();
        int[] localSizeInfo = scanned.sizeInfo();
        SkeletonResource localSkeleton = scanned.skeleton();
        List<SkeletonMeshResource> meshResources = scanned.meshResources();
        List<SkeletonAnimationResource> slot0Animations = scanned.slot0Animations();
        Map<String, TextureSource> textureSources = scanned.textureSources();

        if (localSkeleton != null) {
            return new StandardModelComponents(
                    localSkeleton, meshResources, slot0Animations, textureSources,
                    init.hiddenWeaponMask(), null, localSizeInfo
            );
        }

        if (init.baseModelId().isPresent() && depth < MAX_INIT_INHERITANCE_DEPTH) {
            int baseId = init.baseModelId().get();
            if (baseId != modelId && baseId > 0) {
                return mergeInheritedModel(index, baseId, depth, init, localSizeInfo,
                        meshResources, textureSources, slot0Animations);
            }
        }

        if (init.scriptedLook().isPresent()) {
            return new StandardModelComponents(
                    null, List.of(), List.of(), Map.of(),
                    init.hiddenWeaponMask(), init.scriptedLook().get(), localSizeInfo
            );
        }

        throw new IllegalStateException("Standard model " + modelId + " has no skeleton and no resolvable init redirect");
    }

    private static StandardModelComponents mergeInheritedModel(
            FfxiModelIndex index,
            int baseId,
            int depth,
            InitSchedulerParser.InitSchedulerResult init,
            int[] localSizeInfo,
            List<SkeletonMeshResource> meshResources,
            Map<String, TextureSource> textureSources,
            List<SkeletonAnimationResource> slot0Animations
    ) throws IOException {
        StandardModelComponents base = loadStandardModelComponents(index, baseId, depth + 1);
        int[] mergedSizeInfo = base.sizeInfo() != null ? base.sizeInfo().clone() : ModelInfoParser.emptySizeInfo();
        ModelInfoParser.preferSizeInfo(mergedSizeInfo, localSizeInfo);
        int mergedMask = base.hiddenWeaponMask() | init.hiddenWeaponMask();

        if (base.scriptedLook() != null) {
            return new StandardModelComponents(
                    null, List.of(), List.of(), Map.of(),
                    mergedMask, base.scriptedLook(), mergedSizeInfo
            );
        }
        List<SkeletonMeshResource> mergedMeshes = new ArrayList<>(base.meshResources());
        mergedMeshes.addAll(meshResources);

        Map<String, TextureSource> mergedTextures = new LinkedHashMap<>(base.textureSources());
        mergedTextures.putAll(textureSources);

        List<SkeletonAnimationResource> mergedAnimations = new ArrayList<>(slot0Animations);
        mergedAnimations.addAll(base.slot0Animations());

        return new StandardModelComponents(
                base.skeleton(), mergedMeshes, mergedAnimations, mergedTextures,
                mergedMask, null, mergedSizeInfo
        );
    }
}
