package catalyst.client.engine.character;

import catalyst.client.engine.render.TextureSource;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.model.TextureResource;
import catalyst.dat.parser.DatParser;
import catalyst.dat.parser.InitSchedulerParser;
import catalyst.dat.parser.ModelInfoParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private DAT parsing and resource tree collection helpers for character model loading.
 */
final class DatResourceScanner {

    record ParsedDat(Path path, DatResourceGraph graph, byte[] rawData) {
    }

    record ScannedModelAssets(
            ParsedDat dat,
            InitSchedulerParser.InitSchedulerResult init,
            int[] sizeInfo,
            SkeletonResource skeleton,
            List<SkeletonMeshResource> meshResources,
            List<SkeletonAnimationResource> slot0Animations,
            Map<String, TextureSource> textureSources
    ) {
    }

    private DatResourceScanner() {
    }

    static ScannedModelAssets scanModelAssets(Path path) throws IOException {
        ParsedDat dat = loadDat(path);
        InitSchedulerParser.InitSchedulerResult init = InitSchedulerParser.parse(dat.rawData());
        int[] sizeInfo = ModelInfoParser.parseSizeInfo(dat.rawData());

        List<SkeletonResource> skeletons = new ArrayList<>();
        List<SkeletonMeshResource> meshResources = new ArrayList<>();
        List<SkeletonAnimationResource> slot0Animations = new ArrayList<>();
        Map<String, TextureSource> textureSources = new LinkedHashMap<>();

        collectSkeletons(dat.graph().rootDirectory(), skeletons);
        collectSkeletonMeshes(dat.graph().rootDirectory(), meshResources);
        collectAnimations(dat.graph().rootDirectory(), slot0Animations);
        collectTextureSources(dat.graph().rootDirectory(), dat.rawData(), textureSources);

        SkeletonResource skeleton = skeletons.stream()
                .filter(candidate -> !candidate.joints().isEmpty())
                .findFirst()
                .orElse(null);
        return new ScannedModelAssets(
                dat, init, sizeInfo, skeleton, meshResources, slot0Animations, textureSources
        );
    }

    static ParsedDat loadDat(Path path) throws IOException {
        byte[] rawData = Files.readAllBytes(path);
        Path fileName = path.getFileName();
        String sourceName = (fileName != null) ? fileName.toString() : path.toString();
        DatResourceGraph graph = DatParser.parseResourceGraph(new ByteReader(rawData, sourceName));
        return new ParsedDat(path, graph, rawData);
    }

    static void collectSkeletons(ResourceNode node, List<SkeletonResource> skeletons) {
        if (node instanceof SkeletonResource skeleton) {
            skeletons.add(skeleton);
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectSkeletons(child, skeletons);
            }
        }
    }

    static void collectSkeletonMeshes(ResourceNode node, List<SkeletonMeshResource> meshes) {
        if (node instanceof SkeletonMeshResource meshResource) {
            meshes.add(meshResource);
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectSkeletonMeshes(child, meshes);
            }
        }
    }

    static void collectAnimations(ResourceNode node, List<SkeletonAnimationResource> animations) {
        if (node instanceof SkeletonAnimationResource animation) {
            animations.add(animation);
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectAnimations(child, animations);
            }
        }
    }

    static void collectTextureSources(
            ResourceNode node,
            byte[] rawData,
            Map<String, TextureSource> textureSources
    ) {
        if (node instanceof TextureResource textureResource) {
            String name = TextureSource.normalizeName(textureResource.textureName());
            if (!name.isBlank()) {
                textureSources.putIfAbsent(name, new TextureSource(textureResource, rawData));
            }
            return;
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectTextureSources(child, rawData, textureSources);
            }
        }
    }

    static SkeletonAnimationResource findAnimation(List<SkeletonAnimationResource> animations, String sectionId) {
        for (SkeletonAnimationResource animation : animations) {
            if (animation.sectionId().equalsIgnoreCase(sectionId)) {
                return animation;
            }
        }
        return null;
    }

    static int parseSkirtSelector(byte[] rawDatBytes) {
        return ModelInfoParser.parseSkirtSelector(rawDatBytes);
    }

    static boolean isDummyEquipmentPath(String meshPath, String skeletonPath, String upperAnimPath) {
        if (meshPath == null || meshPath.isBlank()) {
            return true;
        }
        try {
            Path path = Path.of(meshPath);
            if (!Files.isRegularFile(path) || Files.size(path) < 1024) {
                return true;
            }
            if (skeletonPath != null && meshPath.equalsIgnoreCase(skeletonPath)) {
                return true;
            }
            return upperAnimPath != null && meshPath.equalsIgnoreCase(upperAnimPath);
        } catch (Exception ignored) {
            return true;
        }
    }
}
