package catalyst.client.engine.world;

import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ParticleKeyFrameResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.Vec3f;
import catalyst.dat.model.ZoneDefResource;
import catalyst.dat.model.ZoneEffectGeneratorResource;
import catalyst.dat.model.ZoneMeshMath;
import catalyst.client.engine.environment.ZonePointLight;
import catalyst.client.engine.world.ZoneDatHierarchyLookup.EffeGeneratorEntry;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Package-private retail S05 point-light collector and resolver for {@link ZoneModelLoader}.
 */
final class ZonePointLightLoader {

    private ZonePointLightLoader() {
    }

    static List<ZonePointLight> loadZonePointLights(DirectoryResource rootDir) {
        List<String> pointLightLinks = new ArrayList<>();
        collectPointLightLinks(rootDir, pointLightLinks);
        if (pointLightLinks.isEmpty()) {
            return List.of();
        }
        Map<String, EffeGeneratorEntry> generators = new LinkedHashMap<>();
        collectPointLightGenerators(rootDir, false, generators);
        if (generators.size() < pointLightLinks.size()) {
            collectPointLightGenerators(rootDir, true, generators);
        }

        List<ZonePointLight> resolved = new ArrayList<>(pointLightLinks.size());
        for (String linkId : pointLightLinks) {
            resolved.add(resolveSingleLight(rootDir, linkId, generators));
        }
        return Collections.unmodifiableList(resolved);
    }

    private static ZonePointLight resolveSingleLight(
            DirectoryResource rootDir,
            String linkId,
            Map<String, EffeGeneratorEntry> generators
    ) {
        String id = ZoneDatHierarchyLookup.sanitizeId(linkId);
        EffeGeneratorEntry entry = generators.get(id.toLowerCase(Locale.ROOT));
        if (entry == null) {
            return new ZonePointLight(id, new Vector3f(), new Vector3f(), 0.0f, 0.0f, 0.0f, null);
        }
        ZoneEffectGeneratorResource gen = entry.generator();
        Vec3f pos = gen.basePosition();
        Vector3f worldPos = new Vector3f(
                ZoneMeshMath.sanitizeFinite(pos.x()),
                ZoneMeshMath.sanitizeFinite(pos.y()),
                ZoneMeshMath.sanitizeFinite(pos.z())
        );
        boolean hasColor = gen.hasColor();
        float r = (hasColor ? gen.colorR() : 128) / 128.0f;
        float g = (hasColor ? gen.colorG() : 128) / 128.0f;
        float b = (hasColor ? gen.colorB() : 128) / 128.0f;
        boolean hasParams = gen.hasPointLightParams();
        float range = hasParams ? Math.max(0.0f, gen.pointLightRange() * gen.pointLightRangeMultiplier()) : 0.0f;
        float baseTheta = hasParams ? gen.pointLightTheta() : 0.0f;
        float thetaMult = hasParams ? gen.pointLightThetaMultiplier() : 1.0f;
        ParticleKeyFrameResource todTheta = ZoneDatHierarchyLookup.findKeyFrameResource(
                entry.dir(), rootDir, gen.todPointLightThetaKeyFrameId());
        return new ZonePointLight(id, worldPos, new Vector3f(r, g, b), range, baseTheta, thetaMult, todTheta);
    }

    private static void collectPointLightLinks(ResourceNode node, List<String> out) {
        if (node instanceof ZoneDefResource zoneDef) {
            out.addAll(zoneDef.pointLightLinks());
            return;
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectPointLightLinks(child, out);
            }
        }
    }

    private static void collectPointLightGenerators(
            DirectoryResource dir,
            boolean acceptAnyDirectory,
            Map<String, EffeGeneratorEntry> out
    ) {
        if (dir == null) {
            return;
        }
        boolean insideEffe = acceptAnyDirectory || "effe".equalsIgnoreCase(ZoneDatHierarchyLookup.sanitizeId(dir.sectionId()));
        for (ResourceNode child : dir.children()) {
            if (insideEffe && child instanceof ZoneEffectGeneratorResource gen && gen.isPointLight()) {
                String key = ZoneDatHierarchyLookup.sanitizeId(gen.sectionId()).toLowerCase(Locale.ROOT);
                if (!key.isEmpty()) {
                    out.putIfAbsent(key, new EffeGeneratorEntry(dir, gen));
                }
            } else if (child instanceof DirectoryResource subDir) {
                collectPointLightGenerators(subDir, insideEffe, out);
            }
        }
    }
}
