package com.example.asset.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class FfxiPathConfigTest {

    @Test
    @DisplayName("FfxiPathConfig resolves default Linux Lutris/Wine path deterministically")
    void testDefaultLinuxInstallPath() {
        Map<String, String> sysProps = Map.of("user.home", "/home/tester");
        Map<String, String> env = Map.of("HOME", "/home/ignored", "FFXI_HOME", "", "FFXI_DIR", "");

        Path installDir = FfxiPathConfig.resolveFfxiInstallDirectory(sysProps::get, env::get);
        assertNotNull(installDir);

        Path expected = Path.of("/home/tester", FfxiPathConfig.DEFAULT_LINUX_INSTALL_RELATIVE_PATH);
        assertEquals(expected.toAbsolutePath(), installDir.toAbsolutePath());
    }

    @Test
    @DisplayName("FfxiPathConfig honors override precedence: ffxi.home > c2.ffxi.dir > FFXI_HOME > FFXI_DIR")
    void testOverridePrecedence() {
        assertEquals(
                Path.of("/from-ffxi-home"),
                FfxiPathConfig.resolveFfxiInstallDirectory(
                        Map.of("ffxi.home", "/from-ffxi-home", "c2.ffxi.dir", "/from-c2-dir")::get,
                        Map.of("FFXI_HOME", "/from-env-home", "FFXI_DIR", "/from-env-dir")::get
                )
        );
        assertEquals(
                Path.of("/from-c2-dir"),
                FfxiPathConfig.resolveFfxiInstallDirectory(
                        Map.of("c2.ffxi.dir", "/from-c2-dir")::get,
                        Map.of("FFXI_HOME", "/from-env-home", "FFXI_DIR", "/from-env-dir")::get
                )
        );
        assertEquals(
                Path.of("/from-env-home"),
                FfxiPathConfig.resolveFfxiInstallDirectory(
                        k -> null,
                        Map.of("FFXI_HOME", "/from-env-home", "FFXI_DIR", "/from-env-dir")::get
                )
        );
        assertEquals(
                Path.of("/from-env-dir"),
                FfxiPathConfig.resolveFfxiInstallDirectory(
                        k -> null,
                        Map.of("FFXI_DIR", "/from-env-dir")::get
                )
        );
    }

    @Test
    @DisplayName("FfxiPathConfig respects system property override ffxi.home")
    void testSystemPropertyOverride(@TempDir Path tempDir) {
        String prev = System.getProperty("ffxi.home");
        try {
            System.setProperty("ffxi.home", tempDir.toAbsolutePath().toString());
            Path resolved = FfxiPathConfig.resolveFfxiInstallDirectory();
            assertEquals(tempDir.toAbsolutePath(), resolved.toAbsolutePath());
        } finally {
            if (prev != null) {
                System.setProperty("ffxi.home", prev);
            } else {
                System.clearProperty("ffxi.home");
            }
        }
    }

    @Test
    @DisplayName("FfxiPathConfig resolves files case-insensitively")
    void testCaseInsensitiveResolution(@TempDir Path tempDir) throws IOException {
        String prev = System.getProperty("ffxi.home");
        try {
            System.setProperty("ffxi.home", tempDir.toAbsolutePath().toString());

            // Create nested structure: rom/27/82.dat (lowercase)
            Path romDir = tempDir.resolve("rom").resolve("27");
            Files.createDirectories(romDir);
            Path datFile = romDir.resolve("82.dat");
            Files.writeString(datFile, "TEST_DATA");

            // Look up as ROM/27/82.DAT (uppercase)
            Optional<Path> found = FfxiPathConfig.resolveRomFile("ROM/27/82.DAT");
            assertTrue(found.isPresent(), "Should locate lowercase rom/27/82.dat when querying ROM/27/82.DAT");
            assertEquals(datFile.toAbsolutePath(), found.get().toAbsolutePath());
        } finally {
            if (prev != null) {
                System.setProperty("ffxi.home", prev);
            } else {
                System.clearProperty("ffxi.home");
            }
        }
    }
}
