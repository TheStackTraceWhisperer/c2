package catalyst.client.engine.world;

import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ParticleKeyFrameResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.ZoneEffectGeneratorResource;
import catalyst.dat.model.ZoneMeshResource;

import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Package-private DAT resource directory lookup and identifier normalization helpers
 * shared across zone loading collaborators.
 */
final class ZoneDatHierarchyLookup {

    static final float MASK_DISCARD_THRESHOLD = 0.375f;

    record EffeGeneratorEntry(DirectoryResource dir, ZoneEffectGeneratorResource generator) {
    }

    private ZoneDatHierarchyLookup() {
    }

    static String sanitizeId(String rawId) {
        if (rawId == null) {
            return "";
        }
        return rawId.trim().replaceAll("[\\x00-\\x1F]", "");
    }

    static ParticleKeyFrameResource findKeyFrameResource(
            DirectoryResource startDir,
            DirectoryResource rootDir,
            String sectionId
    ) {
        if (sectionId == null || sectionId.isBlank()) {
            return null;
        }
        String target = sanitizeId(sectionId);
        return findInDirectoryHierarchy(
                startDir,
                rootDir,
                ParticleKeyFrameResource.class,
                kf -> sanitizeId(kf.sectionId()).equalsIgnoreCase(target)
        );
    }

    static ZoneMeshResource findEffectMeshResource(
            DirectoryResource startDir,
            DirectoryResource rootDir,
            String linkedDataId,
            Map<String, ZoneMeshResource> meshesByName
    ) {
        String target = sanitizeId(linkedDataId);
        if (target.isEmpty()) {
            return null;
        }
        ZoneMeshResource bySectionId = findInDirectoryHierarchy(
                startDir,
                rootDir,
                ZoneMeshResource.class,
                mesh -> sanitizeId(mesh.sectionId()).equalsIgnoreCase(target) && !mesh.meshChunks().isEmpty()
        );
        if (bySectionId != null) {
            return bySectionId;
        }
        ZoneMeshResource byMeshName = meshesByName.get(target.toLowerCase(Locale.ROOT));
        return (byMeshName != null && !byMeshName.meshChunks().isEmpty()) ? byMeshName : null;
    }

    private static <T extends ResourceNode> T findInDirectoryHierarchy(
            DirectoryResource startDir,
            DirectoryResource rootDir,
            Class<T> type,
            Predicate<T> predicate
    ) {
        DirectoryResource cursor = startDir;
        while (cursor != null) {
            T match = findDirectChild(cursor, type, predicate);
            if (match != null) {
                return match;
            }
            cursor = cursor.parent();
        }
        if (startDir != null && startDir.parent() != null) {
            T inParentSubtree = findRecursive(startDir.parent(), type, predicate);
            if (inParentSubtree != null) {
                return inParentSubtree;
            }
        }
        return findRecursive(rootDir, type, predicate);
    }

    private static <T extends ResourceNode> T findDirectChild(
            DirectoryResource dir,
            Class<T> type,
            Predicate<T> predicate
    ) {
        for (ResourceNode child : dir.children()) {
            if (type.isInstance(child)) {
                T typed = type.cast(child);
                if (predicate.test(typed)) {
                    return typed;
                }
            }
        }
        return null;
    }

    private static <T extends ResourceNode> T findRecursive(
            DirectoryResource dir,
            Class<T> type,
            Predicate<T> predicate
    ) {
        if (dir == null) {
            return null;
        }
        for (ResourceNode child : dir.children()) {
            if (type.isInstance(child)) {
                T typed = type.cast(child);
                if (predicate.test(typed)) {
                    return typed;
                }
            } else if (child instanceof DirectoryResource subDir) {
                T found = findRecursive(subDir, type, predicate);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
