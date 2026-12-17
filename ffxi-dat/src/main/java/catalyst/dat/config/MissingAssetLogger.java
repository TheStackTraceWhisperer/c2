package catalyst.dat.config;

import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deduplicated tracer for missing retail FFXI DAT/DLL files requested at runtime.
 */
@Slf4j
public final class MissingAssetLogger {

    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private MissingAssetLogger() {
    }

    /**
     * Logs a missing relative asset path once per {@code relativePath + context}.
     */
    public static void logMissing(String relativePath, String context) {
        if (relativePath == null || relativePath.isBlank()) {
            return;
        }
        String normalized = relativePath.replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        String safeContext = (context != null && !context.isBlank()) ? context : "unknown";
        if (LOGGED.add(normalized + "|" + safeContext)) {
            log.warn("[DAT-MISSING] {} ({})", normalized, safeContext);
        }
    }

    /**
     * Relativizes {@code resolvedPath} against {@code ffxiRoot} when possible and logs it via
     * {@link #logMissing(String, String)}.
     */
    public static void logMissingPath(Path ffxiRoot, Path resolvedPath, String context) {
        if (resolvedPath == null) {
            return;
        }
        String pathLabel = resolvedPath.toString();
        if (ffxiRoot != null) {
            Path normRoot = ffxiRoot.toAbsolutePath().normalize();
            Path normTarget = resolvedPath.toAbsolutePath().normalize();
            if (normTarget.startsWith(normRoot)) {
                pathLabel = normRoot.relativize(normTarget).toString();
            }
        }
        logMissing(pathLabel, context);
    }

    static void clearForTests() {
        LOGGED.clear();
    }
}
