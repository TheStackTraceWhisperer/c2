package catalyst.client.engine.world;

import catalyst.dat.model.ZoneMeshChunk;
import catalyst.dat.model.ZoneMeshMath;
import catalyst.dat.model.ZoneMeshResource;
import catalyst.dat.model.ZoneMeshVertex;
import catalyst.dat.model.ZoneObject;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Package-private scenery object & LOD mesh chunk builder for {@link ZoneModelLoader}.
 */
final class ZoneSceneryLoader {

    private ZoneSceneryLoader() {
    }

    static int[] appendSceneryChunks(
            List<ZoneObject> zoneObjects,
            Map<String, ZoneMeshResource> meshesByName,
            List<LoadedZone.ZoneChunkInstance> chunkInstances
    ) {
        int objects = 0;
        int chunks = 0;
        for (ZoneObject object : zoneObjects) {
            String effectLink = ZoneDatHierarchyLookup.sanitizeId(object.effectLink());
            if (!effectLink.isEmpty() && !effectLink.startsWith("_") && !effectLink.startsWith("@")) {
                continue;
            }
            String objId = ZoneDatHierarchyLookup.sanitizeId(object.id()).toLowerCase(Locale.ROOT);
            ZoneMeshResource mesh = (!objId.isBlank() && !isSkyMesh(objId))
                    ? resolveLodMesh(objId, meshesByName) : null;
            if (mesh == null || mesh.meshChunks().isEmpty()) {
                continue;
            }
            objects++;
            chunks += appendObjectChunks(object, objId, mesh, chunkInstances);
        }
        return new int[]{objects, chunks};
    }

    private static int appendObjectChunks(
            ZoneObject object,
            String objId,
            ZoneMeshResource mesh,
            List<LoadedZone.ZoneChunkInstance> chunkInstances
    ) {
        Matrix4f modelMatrix = buildObjectTransform(object);
        String meshName = ZoneDatHierarchyLookup.sanitizeId(mesh.meshName()).toLowerCase(Locale.ROOT);
        float cutoutThreshold = (objId.startsWith("_") || meshName.startsWith("_"))
                ? ZoneDatHierarchyLookup.MASK_DISCARD_THRESHOLD : 0.0f;
        int[] lightIdx = {object.pointLight0(), object.pointLight1(), object.pointLight2(), object.pointLight3()};
        String envLink = ZoneDatHierarchyLookup.sanitizeId(object.environmentLink()).toLowerCase(Locale.ROOT);
        int added = 0;
        for (ZoneMeshChunk chunk : mesh.meshChunks()) {
            if (isCollisionMesh(objId, chunk)) {
                continue;
            }
            chunkInstances.add(new LoadedZone.ZoneChunkInstance(
                    chunk, modelMatrix, chunk.invertCull(), chunk.renderBlend() ? 0.0f : cutoutThreshold,
                    object.index(), null, lightIdx, envLink));
            added++;
        }
        return added;
    }

    private static Matrix4f buildObjectTransform(ZoneObject object) {
        float[] rotation = ZoneMeshMath.quaternionFromZYXEuler(object.rotX(), object.rotY(), object.rotZ());
        return new Matrix4f()
                .translate(ZoneMeshMath.sanitizeFinite(object.posX()),
                        ZoneMeshMath.sanitizeFinite(object.posY()),
                        ZoneMeshMath.sanitizeFinite(object.posZ()))
                .rotate(new Quaternionf(rotation[0], rotation[1], rotation[2], rotation[3]))
                .scale(ZoneMeshMath.sanitizeFinite(object.scaleX()),
                        ZoneMeshMath.sanitizeFinite(object.scaleY()),
                        ZoneMeshMath.sanitizeFinite(object.scaleZ()));
    }

    private static ZoneMeshResource resolveLodMesh(String objId, Map<String, ZoneMeshResource> meshesByName) {
        boolean hasLodSuffix = objId.endsWith("_h") || objId.endsWith("_m") || objId.endsWith("_l");
        String base = hasLodSuffix ? objId.substring(0, objId.length() - 2) : objId;
        String[] candidates = hasLodSuffix
                ? new String[]{base + "_h", base + "_m", base + "_l", objId}
                : new String[]{base, base + "_h", base + "_m", base + "_l"};
        for (String key : candidates) {
            ZoneMeshResource candidate = meshesByName.get(key);
            if (candidate != null && !candidate.meshChunks().isEmpty()) {
                return candidate;
            }
        }
        return null;
    }

    static boolean isSkyMesh(String name) {
        if (name == null) {
            return false;
        }
        String n = name.trim().toLowerCase(Locale.ROOT);
        return n.startsWith("sunsphere") || n.startsWith("moonsphere") || n.startsWith("star")
                || n.startsWith("clod_") || n.startsWith("cld_") || n.startsWith("suny_")
                || n.startsWith("mist_") || "awan".equals(n);
    }

    static boolean isCollisionMesh(String meshName, ZoneMeshChunk chunk) {
        if (meshName == null) {
            return false;
        }
        String n = meshName.trim().toLowerCase(Locale.ROOT);
        String tex = chunk.textureName();
        if (tex != null && !tex.isBlank() && !"none".equals(tex)) {
            return false;
        }
        if (n.contains("col") || n.contains("cube") || n.contains("cut")
                || n.contains("warp") || n.contains("shadow")
                || (n.contains("light") && chunk.vertices().size() <= 8)) {
            return true;
        }
        return chunk.renderBlend() && chunk.vertices().size() <= 8 && isDegenerateUv(chunk.vertices());
    }

    private static boolean isDegenerateUv(List<ZoneMeshVertex> verts) {
        if (verts.isEmpty()) {
            return false;
        }
        float u0 = verts.get(0).u();
        float v0 = verts.get(0).v();
        for (int i = 1; i < verts.size(); i++) {
            if (Math.abs(verts.get(i).u() - u0) > 1e-4f || Math.abs(verts.get(i).v() - v0) > 1e-4f) {
                return false;
            }
        }
        return true;
    }
}
