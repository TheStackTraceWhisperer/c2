package catalyst.client.engine.render;

import catalyst.dat.model.TextureResource;

import java.util.Locale;

/**
 * Raw decoded-ready texture resource paired with the backing DAT byte array.
 */
public record TextureSource(TextureResource resource, byte[] rawData) {

    /** Trims, strips trailing underscores and lower-cases (no regex; safe for hot paths). */
    public static String normalizeName(String textureName) {
        if (textureName == null) {
            return "";
        }
        String trimmed = textureName.trim();
        int end = trimmed.length();
        while (end > 0 && trimmed.charAt(end - 1) == '_') {
            end--;
        }
        return trimmed.substring(0, end).toLowerCase(Locale.ROOT);
    }
}
