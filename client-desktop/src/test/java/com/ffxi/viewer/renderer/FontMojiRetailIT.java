package com.ffxi.viewer.renderer;

import com.example.asset.config.FfxiPathConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("requires-retail-assets")
class FontMojiRetailIT {

    @Test
    @DisplayName("Retail ROM/0/1.DAT FontMoji atlas loads and produces GPU layout quads")
    void testRetailFontMojiAtlasLayout() throws IOException {
        Path ffxiRoot = FfxiPathConfig.resolveFfxiInstallDirectory();
        Path fontDat = ffxiRoot.resolve("ROM/0/1.DAT");
        assertTrue(Files.isRegularFile(fontDat),
                "Retail FFXI ROM/0/1.DAT required at " + fontDat + " (pass -Dffxi.home=/path/to/FFXI)");

        FontMojiRenderer font = FontMojiRenderer.load(ffxiRoot);
        assertEquals(1024, font.getTexWidth());
        assertEquals(2048, font.getTexHeight());
        assertTrue(font.measureStringWidth("[NPC] Raminel", 1.0f) > 0.0f);
        assertFalse(font.layoutString("[NPC] Raminel", 100.0f, 50.0f, 1.0f).isEmpty());
    }
}
