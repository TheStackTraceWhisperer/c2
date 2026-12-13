package com.ffxi.viewer.renderer;

import com.example.asset.config.FfxiPathConfig;
import com.ffxi.export.TextureDecoder;
import com.ffxi.io.ByteReader;
import com.ffxi.io.FileTableManager;
import com.ffxi.model.DatResourceGraph;
import com.ffxi.model.DirectoryResource;
import com.ffxi.model.ResourceNode;
import com.ffxi.model.TextureResource;
import com.ffxi.parser.DatParser;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.BufferUtils;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

import static org.lwjgl.opengl.GL11C.GL_LINEAR;
import static org.lwjgl.opengl.GL11C.GL_RGBA;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_BORDER_COLOR;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_MAG_FILTER;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_MIN_FILTER;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_WRAP_S;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_WRAP_T;
import static org.lwjgl.opengl.GL11C.GL_UNPACK_ALIGNMENT;
import static org.lwjgl.opengl.GL11C.GL_UNSIGNED_BYTE;
import static org.lwjgl.opengl.GL11C.glBindTexture;
import static org.lwjgl.opengl.GL11C.glGenTextures;
import static org.lwjgl.opengl.GL11C.glPixelStorei;
import static org.lwjgl.opengl.GL11C.glTexImage2D;
import static org.lwjgl.opengl.GL11C.glTexParameterfv;
import static org.lwjgl.opengl.GL11C.glTexParameteri;
import static org.lwjgl.opengl.GL13C.GL_CLAMP_TO_BORDER;
import static org.lwjgl.opengl.GL30C.GL_RGBA8;

/**
 * Package-private retail {@code system  kage_tex} ({@code 0x1b8c} / {@code ROM/27/81.DAT})
 * texture decoder and fallback radial blob generator for {@link RetailActorShadowRenderer}.
 */
@Slf4j
final class RetailKageTextureLoader {

    private static final int FALLBACK_RES = 32;

    private RetailKageTextureLoader() {
    }

    static int[] createKageTexture(Path ffxiRoot, FileTableManager existingTable) {
        int[] retailResult = tryLoadRetailKage(ffxiRoot, existingTable);
        if (retailResult != null) {
            return retailResult;
        }
        return new int[]{buildFallbackBlobTexture(), 0};
    }

    private static int[] tryLoadRetailKage(Path ffxiRoot, FileTableManager existingTable) {
        try {
            Path kageDatPath = resolveKageDatPath(ffxiRoot, existingTable);
            if (kageDatPath == null || !Files.isRegularFile(kageDatPath)) {
                return null;
            }
            byte[] rawData = Files.readAllBytes(kageDatPath);
            Path fileName = kageDatPath.getFileName();
            DatResourceGraph graph = DatParser.parseResourceGraph(
                    new ByteReader(rawData, fileName != null ? fileName.toString() : "kage.dat")
            );
            TextureResource kageTex = findTexture(graph.rootDirectory());
            if (kageTex == null) {
                return null;
            }
            byte[] rgba = TextureDecoder.decode(rawData, kageTex);
            if (rgba == null) {
                return null;
            }
            ByteBuffer buf = BufferUtils.createByteBuffer(rgba.length);
            buf.put(rgba).flip();
            int texId = uploadKageGlTexture(buf, kageTex.width(), kageTex.height());
            log.info("Loaded retail system kage_tex ({}x{}) from {}",
                    kageTex.width(), kageTex.height(), kageDatPath);
            return new int[]{texId, 1};
        } catch (Exception e) {
            log.warn("Unable to decode retail kage_tex from 0x{}: {}",
                    Integer.toHexString(RetailActorShadowRenderer.KAGE_FILE_ID), e.getMessage());
            return null;
        }
    }

    private static int buildFallbackBlobTexture() {
        ByteBuffer fallback = BufferUtils.createByteBuffer(FALLBACK_RES * FALLBACK_RES * 4);
        for (int y = 0; y < FALLBACK_RES; y++) {
            float dy = (y + 0.5f) / FALLBACK_RES * 2.0f - 1.0f;
            for (int x = 0; x < FALLBACK_RES; x++) {
                float dx = (x + 0.5f) / FALLBACK_RES * 2.0f - 1.0f;
                float r = (float) Math.hypot(dx, dy);
                float v = Math.max(0.0f, 1.0f - r);
                byte b = (byte) Math.min(255, Math.round(v * v * 255.0f));
                fallback.put(b).put(b).put(b).put((byte) 255);
            }
        }
        fallback.flip();
        return uploadKageGlTexture(fallback, FALLBACK_RES, FALLBACK_RES);
    }

    private static Path resolveKageDatPath(Path ffxiRoot, FileTableManager existingTable) {
        try {
            Path fromExisting = existingTable != null ? existingTable.getFileNioPath(RetailActorShadowRenderer.KAGE_FILE_ID) : null;
            if (fromExisting != null && Files.isRegularFile(fromExisting)) {
                return fromExisting;
            }
            if (ffxiRoot != null && Files.isDirectory(ffxiRoot)) {
                FileTableManager ftm = new FileTableManager();
                ftm.loadFromDirectory(ffxiRoot.toFile());
                Path p = ftm.getFileNioPath(RetailActorShadowRenderer.KAGE_FILE_ID);
                if (p != null && Files.isRegularFile(p)) {
                    return p;
                }
            }
        } catch (Exception ignored) {
        }
        Optional<Path> fallback = FfxiPathConfig.resolveRomFile("ROM/27/81.DAT");
        return fallback.orElse(null);
    }

    private static TextureResource findTexture(DirectoryResource dir) {
        if (dir == null) {
            return null;
        }
        TextureResource firstAny = null;
        for (ResourceNode child : dir.children()) {
            TextureResource match = findTextureNode(child);
            if (match == null) {
                continue;
            }
            if (isKageTextureName(match)) {
                return match;
            }
            if (firstAny == null) {
                firstAny = match;
            }
        }
        return firstAny;
    }

    private static TextureResource findTextureNode(ResourceNode node) {
        if (node instanceof TextureResource tex) {
            return tex;
        }
        if (node instanceof DirectoryResource subDir) {
            return findTexture(subDir);
        }
        return null;
    }

    private static boolean isKageTextureName(TextureResource tex) {
        String name = tex.textureName() != null ? tex.textureName().toLowerCase(Locale.ROOT) : "";
        return name.contains("kage_tex");
    }

    private static int uploadKageGlTexture(ByteBuffer rgba, int width, int height) {
        int texId = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, texId);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
        glTexParameterfv(GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, new float[]{0f, 0f, 0f, 0f});
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        glBindTexture(GL_TEXTURE_2D, 0);
        return texId;
    }
}
