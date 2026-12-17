package catalyst.dat.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfxiPathConfigTest {

    @Test
    @DisplayName("FfxiPathConfig defaults to ~/.local/share/catalyst/ffxi on Unix when XDG_DATA_HOME is unset")
    void testDefaultUnixInstallPath() {
        Map<String, String> sysProps = Map.of("user.home", "/home/tester", "os.name", "Linux");
        Map<String, String> env = Map.of("HOME", "/home/ignored", "FFXI_HOME", "", "FFXI_DIR", "");

        Path installDir = FfxiPathConfig.resolveFfxiInstallDirectory(sysProps::get, env::get);
        assertNotNull(installDir);
        assertEquals(
                Path.of("/home/tester", FfxiPathConfig.DEFAULT_XDG_DATA_RELATIVE_PATH).toAbsolutePath(),
                installDir.toAbsolutePath()
        );
    }

    @Test
    @DisplayName("FfxiPathConfig honors XDG_DATA_HOME on Unix and LOCALAPPDATA on Windows")
    void testPlatformDataDirectories() {
        Map<String, String> linuxProps = Map.of("user.home", "/home/tester", "os.name", "Linux");
        Map<String, String> xdgEnv = Map.of("XDG_DATA_HOME", "/var/xdg");
        assertEquals(
                Path.of("/var/xdg", "catalyst", "ffxi"),
                FfxiPathConfig.resolveFfxiInstallDirectory(linuxProps::get, xdgEnv::get)
        );

        Map<String, String> winProps = Map.of("user.home", "C:/Users/tester", "os.name", "Windows 11");
        Map<String, String> winEnv = Map.of("LOCALAPPDATA", "D:/LocalData");
        assertEquals(
                Path.of("D:/LocalData", "Catalyst", "ffxi"),
                FfxiPathConfig.resolveFfxiInstallDirectory(winProps::get, winEnv::get)
        );

        Map<String, String> emptyEnv = Map.of();
        assertEquals(
                Path.of("C:/Users/tester", "AppData", "Local", "Catalyst", "ffxi"),
                FfxiPathConfig.resolveFfxiInstallDirectory(winProps::get, emptyEnv::get)
        );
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
    @DisplayName("FfxiPathConfig resolves files case-insensitively and logs missing paths safely")
    void testCaseInsensitiveResolution(@TempDir Path tempDir) throws IOException {
        MissingAssetLogger.clearForTests();
        String prev = System.getProperty("ffxi.home");
        try {
            System.setProperty("ffxi.home", tempDir.toAbsolutePath().toString());

            Path romDir = tempDir.resolve("rom").resolve("27");
            Files.createDirectories(romDir);
            Path datFile = romDir.resolve("82.dat");
            Files.writeString(datFile, "TEST_DATA");

            Optional<Path> found = FfxiPathConfig.resolveRomFile("ROM/27/82.DAT");
            assertTrue(found.isPresent(), "Should locate lowercase rom/27/82.dat when querying ROM/27/82.DAT");
            assertEquals(datFile.toAbsolutePath(), found.get().toAbsolutePath());

            Optional<Path> missing = FfxiPathConfig.resolveRomFile("ROM/99/999.DAT");
            assertTrue(missing.isEmpty());
            MissingAssetLogger.logMissingPath(tempDir, tempDir.resolve("ROM/99/999.DAT"), "unitTest");
        } finally {
            if (prev != null) {
                System.setProperty("ffxi.home", prev);
            } else {
                System.clearProperty("ffxi.home");
            }
        }
    }
}
