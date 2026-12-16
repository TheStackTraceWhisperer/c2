package catalyst.client.engine.character;

import catalyst.client.engine.render.TextureSource;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.tables.ItemModelSlot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private mutable accumulator populated while loading equipped actor slots.
 */
final class ActorLoadState {
    final int[] sizeInfo;
    final String skeletonPath;
    final String upperAnimPath;
    final List<SkeletonResource> skeletons = new ArrayList<>();
    final List<SkeletonMeshResource> meshResources = new ArrayList<>();
    final List<SkeletonMeshResource> bodyMeshResources = new ArrayList<>();
    final List<SkeletonAnimationResource> slot0Animations = new ArrayList<>();
    final List<SkeletonAnimationResource> slot1Animations = new ArrayList<>();
    final Map<String, TextureSource> textureSources = new LinkedHashMap<>();
    final Map<ItemModelSlot, Integer> actualModelIds = new LinkedHashMap<>();
    final Map<ItemModelSlot, LoadedCharacter.SlotLoadInfo> slotLoadInfos = new LinkedHashMap<>();

    ActorLoadState(int[] sizeInfo, String skeletonPath, String upperAnimPath) {
        this.sizeInfo = sizeInfo;
        this.skeletonPath = skeletonPath;
        this.upperAnimPath = upperAnimPath;
    }
}
