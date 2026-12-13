package com.ffxi.viewer.model;

import com.example.zone.dto.ActorAppearance;
import com.example.zone.dto.ActorLookType;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.model.SkeletonMeshMesh;
import com.ffxi.model.SkeletonMeshOcclusion;
import com.ffxi.model.SkeletonMeshResource;
import com.ffxi.model.SkeletonResource;
import com.ffxi.parser.InitSchedulerParser;
import com.ffxi.parser.ModelInfoParser;
import com.ffxi.tables.FfxiModelIndex;
import com.ffxi.viewer.CharacterAnimator;
import com.ffxi.viewer.model.CharacterBoundsCalculator.Bounds;
import com.ffxi.viewer.model.DatResourceScanner.ParsedDat;
import com.ffxi.viewer.renderer.CharacterTextureLoader;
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
final class StandardActorLoader {

    private static final int MAX_INIT_INHERITANCE_DEPTH = 4;

    private record StandardModelComponents(
            SkeletonResource skeleton,
            List<SkeletonMeshResource> meshResources,
            List<SkeletonAnimationResource> slot0Animations,
            Map<String, CharacterTextureLoader.TextureSource> textureSources,
            int hiddenWeaponMask,
            InitSchedulerParser.ScriptedLook scriptedLook,
            int[] sizeInfo
    ) {
    }

    private StandardActorLoader() {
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
        ParsedDat dat = DatResourceScanner.loadDat(Path.of(datPath));
        InitSchedulerParser.InitSchedulerResult init = InitSchedulerParser.parse(dat.rawData());
        int[] localSizeInfo = ModelInfoParser.parseSizeInfo(dat.rawData());

        List<SkeletonResource> skeletons = new ArrayList<>();
        List<SkeletonMeshResource> meshResources = new ArrayList<>();
        List<SkeletonAnimationResource> slot0Animations = new ArrayList<>();
        Map<String, CharacterTextureLoader.TextureSource> textureSources = new LinkedHashMap<>();

        DatResourceScanner.collectSkeletons(dat.graph().rootDirectory(), skeletons);
        DatResourceScanner.collectSkeletonMeshes(dat.graph().rootDirectory(), meshResources);
        DatResourceScanner.collectAnimations(dat.graph().rootDirectory(), slot0Animations);
        DatResourceScanner.collectTextureSources(dat.graph().rootDirectory(), dat.rawData(), textureSources);

        SkeletonResource localSkeleton = skeletons.stream()
                .filter(candidate -> !candidate.joints().isEmpty())
                .findFirst()
                .orElse(null);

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
            Map<String, CharacterTextureLoader.TextureSource> textureSources,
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

        Map<String, CharacterTextureLoader.TextureSource> mergedTextures = new LinkedHashMap<>(base.textureSources());
        mergedTextures.putAll(textureSources);

        List<SkeletonAnimationResource> mergedAnimations = new ArrayList<>(slot0Animations);
        mergedAnimations.addAll(base.slot0Animations());

        return new StandardModelComponents(
                base.skeleton(), mergedMeshes, mergedAnimations, mergedTextures,
                mergedMask, null, mergedSizeInfo
        );
    }
}
