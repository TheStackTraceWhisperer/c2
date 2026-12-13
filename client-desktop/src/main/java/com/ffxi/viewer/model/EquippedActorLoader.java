package com.ffxi.viewer.model;

import com.example.zone.dto.ActorAppearance;
import com.example.zone.dto.ActorLookType;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.model.SkeletonMeshMesh;
import com.ffxi.model.SkeletonMeshOcclusion;
import com.ffxi.model.SkeletonMeshResource;
import com.ffxi.model.SkeletonResource;
import com.ffxi.parser.ModelInfoParser;
import com.ffxi.tables.FfxiModelIndex;
import com.ffxi.tables.ItemModelSlot;
import com.ffxi.tables.RaceGenderConfig;
import com.ffxi.viewer.CharacterAnimator;
import com.ffxi.viewer.model.CharacterBoundsCalculator.Bounds;
import com.ffxi.viewer.model.DatResourceScanner.ParsedDat;
import com.ffxi.viewer.renderer.CharacterTextureLoader;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Package-private loader for equipped player/NPC/chocobo actors, including
 * race skeleton, upper-body motion, battle motion, skirt motion, and equipment slots.
 */
@Slf4j
final class EquippedActorLoader {

    private EquippedActorLoader() {
    }

    static LoadedCharacter loadEquippedActor(
            FfxiModelIndex index,
            ActorAppearance appearance,
            int[] preferredSizeInfo,
            int hiddenWeaponMask
    ) throws IOException {
        RaceGenderConfig race = (appearance.lookType() == ActorLookType.CHOCOBO)
                ? RaceGenderConfig.fromRaceIdOrDefault(appearance.raceId(), RaceGenderConfig.Chocobo)
                : RaceGenderConfig.fromRaceIdOrDefault(appearance.raceId(), RaceGenderConfig.HumeM);

        int[] sizeInfo = ModelInfoParser.emptySizeInfo();
        ModelInfoParser.mergeSizeInfo(sizeInfo, preferredSizeInfo);

        String skeletonPath = CharacterModelLoader.requirePath(index.getSkeletonPath(race), "race skeleton for " + race.name());
        ParsedDat skeletonDat = DatResourceScanner.loadDat(Path.of(skeletonPath));
        ModelInfoParser.mergeSizeInfo(sizeInfo, ModelInfoParser.parseSizeInfo(skeletonDat.rawData()));

        String upperAnimPath = index.getUpperBodyAnimationPath(race);
        ParsedDat upperAnimationDat = (upperAnimPath != null && !upperAnimPath.isBlank())
                ? DatResourceScanner.loadDat(Path.of(upperAnimPath))
                : null;
        if (upperAnimationDat != null) {
            ModelInfoParser.mergeSizeInfo(sizeInfo, ModelInfoParser.parseSizeInfo(upperAnimationDat.rawData()));
        }

        ActorLoadState state = new ActorLoadState(sizeInfo, skeletonPath, upperAnimPath);
        loadBaseResources(skeletonDat, upperAnimationDat, state);
        loadBattleAnimations(index, race, state.slot0Animations);

        int bodySkirtSelector = new EquipmentSlotLoader(index, race, state).loadAllEquipmentSlots(appearance);
        loadSkirtAnimations(index, race, bodySkirtSelector, state);

        return buildLoadedCharacter(race, appearance, hiddenWeaponMask, state);
    }

    private static void loadBaseResources(ParsedDat skeletonDat, ParsedDat upperAnimationDat, ActorLoadState state) {
        DatResourceScanner.collectSkeletons(skeletonDat.graph().rootDirectory(), state.skeletons);
        DatResourceScanner.collectSkeletonMeshes(skeletonDat.graph().rootDirectory(), state.meshResources);
        state.bodyMeshResources.addAll(state.meshResources);
        DatResourceScanner.collectAnimations(skeletonDat.graph().rootDirectory(), state.slot0Animations);
        DatResourceScanner.collectTextureSources(skeletonDat.graph().rootDirectory(), skeletonDat.rawData(), state.textureSources);

        if (upperAnimationDat != null) {
            List<SkeletonMeshResource> upperMeshes = new ArrayList<>();
            DatResourceScanner.collectSkeletonMeshes(upperAnimationDat.graph().rootDirectory(), upperMeshes);
            state.meshResources.addAll(upperMeshes);
            state.bodyMeshResources.addAll(upperMeshes);
            DatResourceScanner.collectAnimations(upperAnimationDat.graph().rootDirectory(), state.slot1Animations);
            DatResourceScanner.collectTextureSources(upperAnimationDat.graph().rootDirectory(), upperAnimationDat.rawData(), state.textureSources);
        }
    }

    private static void loadBattleAnimations(
            FfxiModelIndex index,
            RaceGenderConfig race,
            List<SkeletonAnimationResource> slot0Animations
    ) {
        String battleAnimPath = index.getBattleAnimationPath(race);
        if (battleAnimPath == null || battleAnimPath.isBlank()) {
            return;
        }
        try {
            ParsedDat battleDat = DatResourceScanner.loadDat(Path.of(battleAnimPath));
            List<SkeletonAnimationResource> battleAnims = new ArrayList<>();
            DatResourceScanner.collectAnimations(battleDat.graph().rootDirectory(), battleAnims);
            mergeBattleAnimations(battleAnims, slot0Animations);
        } catch (Exception e) {
            log.debug("Skipping unreadable battle animation DAT {} for {}: {}", battleAnimPath, race.name(), e.getMessage());
        }
    }

    private static void mergeBattleAnimations(
            List<SkeletonAnimationResource> battleAnims,
            List<SkeletonAnimationResource> slot0Animations
    ) {
        Set<String> existingIds = new HashSet<>(slot0Animations.size());
        for (SkeletonAnimationResource existing : slot0Animations) {
            if (existing.sectionId() != null) {
                existingIds.add(existing.sectionId().trim().toLowerCase(Locale.ROOT));
            }
        }
        for (SkeletonAnimationResource anim : battleAnims) {
            String id = anim.sectionId() != null ? anim.sectionId().trim().toLowerCase(Locale.ROOT) : "";
            if (id.isEmpty() || existingIds.contains(id)) {
                continue;
            }
            if (id.startsWith("btl") || id.startsWith("in") || id.startsWith("ot") || id.startsWith("at")) {
                slot0Animations.add(anim);
                existingIds.add(id);
            }
        }
    }

    private static void loadSkirtAnimations(
            FfxiModelIndex index,
            RaceGenderConfig race,
            int bodySkirtSelector,
            ActorLoadState state
    ) {
        if (!race.isPlayableRace()) {
            return;
        }
        int skelIndex = index.getSkeletonFileIndex(race);
        if (skelIndex < 0) {
            return;
        }
        int skirtVariant = Math.min(1, Math.max(0, bodySkirtSelector - 1));
        String skirtPath = index.getFilePath(skelIndex + 3 + skirtVariant);
        if (DatResourceScanner.isDummyEquipmentPath(skirtPath, state.skeletonPath, state.upperAnimPath)) {
            return;
        }
        try {
            ParsedDat skirtDat = DatResourceScanner.loadDat(Path.of(skirtPath));
            DatResourceScanner.collectAnimations(skirtDat.graph().rootDirectory(), state.slot1Animations);
        } catch (Exception e) {
            log.debug("Skipping unreadable skirt motion DAT {} for {}: {}", skirtPath, race.name(), e.getMessage());
        }
    }

    private static LoadedCharacter buildLoadedCharacter(
            RaceGenderConfig race,
            ActorAppearance appearance,
            int hiddenWeaponMask,
            ActorLoadState state
    ) {
        SkeletonResource skeleton = state.skeletons.stream()
                .filter(candidate -> !candidate.joints().isEmpty())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No skeleton resource found for " + race.name()));

        List<SkeletonMeshMesh> meshes = SkeletonMeshOcclusion.filterVisibleMeshes(state.meshResources, hiddenWeaponMask);
        if (meshes.isEmpty()) {
            throw new IllegalStateException("No skeleton meshes found for " + race.name());
        }

        SkeletonAnimationResource idleLower = DatResourceScanner.findAnimation(state.slot0Animations, "idl0");
        SkeletonAnimationResource idleUpper = DatResourceScanner.findAnimation(state.slot1Animations, "idl1");
        CharacterAnimator animator = new CharacterAnimator(skeleton, idleLower, idleUpper);

        List<SkeletonMeshMesh> boundsMeshes = SkeletonMeshOcclusion.filterVisibleMeshes(
                state.bodyMeshResources,
                SkeletonMeshOcclusion.ALL_WEAPONS_MASK
        );
        if (boundsMeshes.isEmpty()) {
            boundsMeshes = meshes;
        }
        Bounds bounds = CharacterBoundsCalculator.computeBounds(boundsMeshes, animator.computeTPoseMatrices());
        Vector3f modelOffset = new Vector3f(-bounds.center().x(), -bounds.center().y(), -bounds.center().z());
        int scaleSizeIndex = race.isChocobo() ? 0 : appearance.size();
        float modelScale = ModelInfoParser.resolveScale(state.sizeInfo, scaleSizeIndex);

        return new LoadedCharacter(
                skeleton,
                meshes,
                state.textureSources,
                state.slot0Animations,
                state.slot1Animations,
                bounds.radius(),
                bounds.feetOffsetY(),
                modelOffset,
                state.actualModelIds,
                modelScale,
                state.slotLoadInfos
        );
    }

    static final class ActorLoadState {
        final int[] sizeInfo;
        final String skeletonPath;
        final String upperAnimPath;
        final List<SkeletonResource> skeletons = new ArrayList<>();
        final List<SkeletonMeshResource> meshResources = new ArrayList<>();
        final List<SkeletonMeshResource> bodyMeshResources = new ArrayList<>();
        final List<SkeletonAnimationResource> slot0Animations = new ArrayList<>();
        final List<SkeletonAnimationResource> slot1Animations = new ArrayList<>();
        final Map<String, CharacterTextureLoader.TextureSource> textureSources = new LinkedHashMap<>();
        final Map<ItemModelSlot, Integer> actualModelIds = new LinkedHashMap<>();
        final Map<ItemModelSlot, LoadedCharacter.SlotLoadInfo> slotLoadInfos = new LinkedHashMap<>();

        ActorLoadState(int[] sizeInfo, String skeletonPath, String upperAnimPath) {
            this.sizeInfo = sizeInfo;
            this.skeletonPath = skeletonPath;
            this.upperAnimPath = upperAnimPath;
        }
    }
}
