package catalyst.dat.config;

import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/**
 * Authoritative path configuration for Final Fantasy XI asset directories.
 * Configurable via {@code -Dffxi.home}, {@code -Dc2.ffxi.dir}, or {@code FFXI_HOME} / {@code FFXI_DIR}
 * environment variables; otherwise defaults to {@code $XDG_DATA_HOME/catalyst/ffxi}
 * ({@code ~/.local/share/catalyst/ffxi}) on Unix and {@code %LOCALAPPDATA%\Catalyst\ffxi} on Windows.
 */
@Slf4j
public final class FfxiPathConfig {

    public static final String DEFAULT_XDG_DATA_RELATIVE_PATH = ".local/share/catalyst/ffxi";
    public static final String CATALYST_SUBDIR_UNIX = "catalyst/ffxi";
    public static final String CATALYST_SUBDIR_WINDOWS = "Catalyst/ffxi";

    private FfxiPathConfig() {
    }

    /**
     * Resolves the configured or platform-default Catalyst FFXI asset directory.
     */
    public static Path resolveFfxiInstallDirectory() {
        return resolveFfxiInstallDirectory(System::getProperty, System::getenv);
    }

    static Path resolveFfxiInstallDirectory(
            Function<String, String> sysPropLookup,
            Function<String, String> envLookup
    ) {
        String sysProp = firstNonBlank(sysPropLookup.apply("ffxi.home"), sysPropLookup.apply("c2.ffxi.dir"));
        if (sysProp != null) {
            return Path.of(expandTilde(sysProp, sysPropLookup, envLookup));
        }

        String env = firstNonBlank(envLookup.apply("FFXI_HOME"), envLookup.apply("FFXI_DIR"));
        if (env != null) {
            return Path.of(expandTilde(env, sysPropLookup, envLookup));
        }

        return resolvePlatformDefaultDirectory(sysPropLookup, envLookup);
    }

    private static Path resolvePlatformDefaultDirectory(
            Function<String, String> sysPropLookup,
            Function<String, String> envLookup
    ) {
        String osName = sysPropLookup.apply("os.name");
        if (osName != null && osName.toLowerCase(Locale.ROOT).startsWith("win")) {
            String localAppData = firstNonBlank(envLookup.apply("LOCALAPPDATA"));
            if (localAppData != null) {
                return Path.of(localAppData, "Catalyst", "ffxi");
            }
            return Path.of(resolveUserHome(sysPropLookup, envLookup), "AppData", "Local", "Catalyst", "ffxi");
        }
        String xdgDataHome = firstNonBlank(envLookup.apply("XDG_DATA_HOME"));
        if (xdgDataHome != null) {
            return Path.of(xdgDataHome, "catalyst", "ffxi");
        }
        return Path.of(resolveUserHome(sysPropLookup, envLookup), DEFAULT_XDG_DATA_RELATIVE_PATH);
    }

    private static String resolveUserHome(
            Function<String, String> sysPropLookup,
            Function<String, String> envLookup
    ) {
        String home = firstNonBlank(sysPropLookup.apply("user.home"), envLookup.apply("HOME"));
        return home != null ? home : ".";
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Resolves a relative ROM path (e.g. "ROM/27/82.DAT" or "ROM/1/31.DAT") against the FFXI install directory,
     * supporting case-insensitive directory and file lookups.
     */
    public static Optional<Path> resolveRomFile(String relativeRomPath) {
        Path installDir = resolveFfxiInstallDirectory();
        String clean = relativeRomPath.startsWith("/") ? relativeRomPath.substring(1) : relativeRomPath;
        if (!Files.isDirectory(installDir)) {
            MissingAssetLogger.logMissing(clean, "resolveRomFile");
            return Optional.empty();
        }

        Path direct = installDir.resolve(clean);
        if (Files.isRegularFile(direct)) {
            return Optional.of(direct);
        }

        Path current = resolveCaseInsensitivePath(installDir, clean);
        if (current != null && Files.isRegularFile(current)) {
            return Optional.of(current);
        }
        MissingAssetLogger.logMissing(clean, "resolveRomFile");
        return Optional.empty();
    }

    public static Path resolveRelativeFile(Path rootDir, String relativePath) {
        if (rootDir == null || relativePath == null) {
            return null;
        }
        String clean = relativePath.startsWith("/") ? relativePath.substring(1) : relativePath;
        Path direct = rootDir.resolve(clean);
        if (Files.exists(direct)) {
            return direct;
        }
        return resolveCaseInsensitivePath(rootDir, clean);
    }

    private static Path resolveCaseInsensitivePath(Path rootDir, String clean) {
        Path current = rootDir;
        String[] segments = clean.replace('\\', '/').split("/", -1);
        for (String segment : segments) {
            Path next = findChildCaseInsensitive(current, segment);
            if (next == null) {
                return null;
            }
            current = next;
        }
        return current;
    }

    private static Path findChildCaseInsensitive(Path parent, String name) {
        if (!Files.isDirectory(parent)) {
            return null;
        }
        Path direct = parent.resolve(name);
        if (Files.exists(direct)) {
            return direct;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(parent)) {
            for (Path entry : stream) {
                Path fileName = entry.getFileName();
                if (fileName != null && fileName.toString().equalsIgnoreCase(name)) {
                    return entry;
                }
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    private static String expandTilde(
            String path,
            Function<String, String> sysPropLookup,
            Function<String, String> envLookup
    ) {
        if (path.startsWith("~" + File.separator) || path.startsWith("~/")) {
            return resolveUserHome(sysPropLookup, envLookup) + path.substring(1);
        }
        return path;
    }
}
