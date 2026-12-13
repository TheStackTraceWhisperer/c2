package com.ffxi.viewer.model;

import com.ffxi.io.ByteReader;
import com.ffxi.model.DatResourceGraph;
import com.ffxi.model.DirectoryResource;
import com.ffxi.model.ResourceNode;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.model.SkeletonMeshResource;
import com.ffxi.model.SkeletonResource;
import com.ffxi.model.TextureResource;
import com.ffxi.parser.DatParser;
import com.ffxi.parser.SectionHeader;
import com.ffxi.parser.SectionType;
import com.ffxi.viewer.renderer.CharacterTextureLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Package-private DAT parsing and resource tree collection helpers for character model loading.
 */
final class DatResourceScanner {

    private static final int INFO_SKIRT_OFFSET = 9;
    private static final int INFO_MIN_BYTES = 16;

    record ParsedDat(Path path, DatResourceGraph graph, byte[] rawData) {
    }

    private DatResourceScanner() {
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
            Map<String, CharacterTextureLoader.TextureSource> textureSources
    ) {
        if (node instanceof TextureResource textureResource) {
            String name = CharacterTextureLoader.normalizeName(textureResource.textureName());
            if (!name.isBlank()) {
                textureSources.putIfAbsent(name, new CharacterTextureLoader.TextureSource(textureResource, rawData));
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
        if (rawDatBytes == null || rawDatBytes.length < 0x20) {
            return 0;
        }
        List<SectionHeader> headers = DatParser.parseSections(new ByteReader(rawDatBytes));
        for (SectionHeader header : headers) {
            if (header.getSectionType() != SectionType.S45_Info) {
                continue;
            }
            String sectionId = header.getSectionId() == null ? "" : header.getSectionId().trim();
            if ("moun".equalsIgnoreCase(sectionId)) {
                continue;
            }
            int dataStart = header.getDataStartPosition();
            int dataEnd = Math.min(rawDatBytes.length, header.getNextSectionOffset());
            if (dataStart >= 0 && dataEnd - dataStart >= INFO_MIN_BYTES) {
                return Math.max(0, (int) rawDatBytes[dataStart + INFO_SKIRT_OFFSET]);
            }
        }
        return 0;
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
