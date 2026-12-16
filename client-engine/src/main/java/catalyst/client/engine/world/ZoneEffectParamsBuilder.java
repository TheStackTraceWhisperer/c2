package catalyst.client.engine.world;

import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ParticleKeyFrameResource;
import catalyst.dat.model.Vec3f;
import catalyst.dat.model.ZoneEffectGeneratorResource;
import catalyst.dat.model.ZoneMeshMath;
import catalyst.dat.model.ZoneMeshResource;
import org.joml.Matrix4f;

import java.util.Locale;

/**
 * Package-private builder of {@link ZoneEffectParams} and transform matrices for
 * {@link ZoneEffectLoader}.
 */
final class ZoneEffectParamsBuilder {

    private ZoneEffectParamsBuilder() {
    }

    static ZoneEffectParams buildEffectParams(
            DirectoryResource dir,
            DirectoryResource rootDir,
            ZoneEffectGeneratorResource gen,
            boolean skyLayer
    ) {
        float colorA = resolveEffectAlpha(dir, rootDir, gen, skyLayer);
        ParticleKeyFrameResource kfA = ZoneDatHierarchyLookup.findKeyFrameResource(
                dir, rootDir, gen.todAKeyFrameId());
        if (colorA <= 0.001f && kfA == null) {
            return null;
        }
        boolean hasColor = gen.hasColor();
        float colorR = (hasColor ? gen.colorR() : 128) / 255.0f;
        float colorG = (hasColor ? gen.colorG() : 128) / 255.0f;
        float colorB = (hasColor ? gen.colorB() : 128) / 255.0f;
        boolean hasSpec = gen.hasSpecularParams();

        return new ZoneEffectParams(
                ZoneDatHierarchyLookup.sanitizeId(gen.sectionId()),
                ZoneEffectParams.blendModeFromByte(gen.blendFuncByte()),
                resolveBillboardMode(gen),
                !skyLayer && gen.depthWrite(),
                !skyLayer && gen.specularEnabled(),
                !skyLayer && gen.fogEnabled(),
                gen.ignoreTextureAlpha(),
                colorR, colorG, colorB, colorA,
                hasSpec ? gen.specularR() / 255.0f : 0.0f,
                hasSpec ? gen.specularG() / 255.0f : 0.0f,
                hasSpec ? gen.specularB() / 255.0f : 0.0f,
                hasSpec ? gen.specularA() / 255.0f : 0.0f,
                gen.uvScrollU(), gen.uvScrollV(),
                ZoneDatHierarchyLookup.findKeyFrameResource(dir, rootDir, gen.todRKeyFrameId()),
                ZoneDatHierarchyLookup.findKeyFrameResource(dir, rootDir, gen.todGKeyFrameId()),
                ZoneDatHierarchyLookup.findKeyFrameResource(dir, rootDir, gen.todBKeyFrameId()),
                kfA,
                gen.attachType(), gen.followCamera(), skyLayer
        );
    }

    static float computeEffectDiscard(
            ZoneEffectParams params,
            ZoneMeshResource effectMesh,
            ZoneEffectGeneratorResource gen
    ) {
        if (params.blendMode() == ZoneEffectParams.BlendMode.OPAQUE) {
            return 0.0f;
        }
        String effectMeshName = ZoneDatHierarchyLookup.sanitizeId(effectMesh.meshName()).toLowerCase(Locale.ROOT);
        if (effectMeshName.startsWith("_")) {
            return ZoneDatHierarchyLookup.MASK_DISCARD_THRESHOLD;
        }
        return gen.depthWrite() ? 0.01f : 0.0f;
    }

    static Matrix4f buildEffectTransform(ZoneEffectGeneratorResource gen) {
        Vec3f pos = gen.basePosition();
        Vec3f rot = gen.baseRotation();
        Vec3f scl = gen.baseScale();
        Matrix4f m = new Matrix4f().translate(
                ZoneMeshMath.sanitizeFinite(pos.x()),
                ZoneMeshMath.sanitizeFinite(pos.y()),
                ZoneMeshMath.sanitizeFinite(pos.z())
        );
        float rx = ZoneMeshMath.sanitizeFinite(rot.x());
        float ry = ZoneMeshMath.sanitizeFinite(rot.y());
        float rz = ZoneMeshMath.sanitizeFinite(rot.z());
        float sx = ZoneMeshMath.sanitizeFinite(scl.x());
        float sy = ZoneMeshMath.sanitizeFinite(scl.y());
        float sz = ZoneMeshMath.sanitizeFinite(scl.z());
        boolean scaleBeforeRotate = (gen.billboardFlags() & 0x0002) != 0;
        if (scaleBeforeRotate) {
            m.scale(sx, sy, sz);
        }
        if ((gen.billboardFlags() & 0x0200) != 0) {
            m.rotateZ(rz).rotateY(ry).rotateX(rx);
        } else {
            m.rotateX(rx).rotateY(ry).rotateZ(rz);
        }
        if (!scaleBeforeRotate) {
            m.scale(sx, sy, sz);
        }
        return m;
    }

    private static float resolveEffectAlpha(
            DirectoryResource dir,
            DirectoryResource rootDir,
            ZoneEffectGeneratorResource gen,
            boolean skyLayer
    ) {
        float colorA = gen.alphaOverride() >= 0
                ? gen.alphaOverride() / 255.0f
                : ((gen.hasColor() ? gen.colorA() : 128) / 255.0f);
        if (skyLayer || !gen.isStationaryLampConeMesh()) {
            return colorA;
        }
        ParticleKeyFrameResource lifeKf = ZoneDatHierarchyLookup.findKeyFrameResource(
                dir, rootDir, gen.lifeAlphaKeyFrameId());
        if (lifeKf == null) {
            return colorA;
        }
        float steadyAlpha = Math.max(
                lifeKf.sampleNormalized(0.25f),
                Math.max(lifeKf.sampleNormalized(0.5f), lifeKf.sampleNormalized(0.75f))
        );
        return gen.alphaOverride() < 0 ? steadyAlpha : colorA * steadyAlpha;
    }

    private static ZoneEffectParams.BillboardMode resolveBillboardMode(ZoneEffectGeneratorResource gen) {
        if (gen.billboardCamera()) {
            return ZoneEffectParams.BillboardMode.CAMERA;
        }
        if (gen.billboardXZ()) {
            return ZoneEffectParams.BillboardMode.XZ;
        }
        if (gen.billboardXYZ()) {
            return ZoneEffectParams.BillboardMode.XYZ;
        }
        return ZoneEffectParams.BillboardMode.NONE;
    }
}
