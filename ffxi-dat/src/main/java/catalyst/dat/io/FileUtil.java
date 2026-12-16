package catalyst.dat.io;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;

public class FileUtil {

    public static File resolveCaseInsensitive(File baseDir, String relativePath) {
        if (baseDir == null || relativePath == null) return null;
        Path basePath = baseDir.toPath();
        Path resolvedPath = resolveCaseInsensitive(basePath, relativePath);
        return resolvedPath != null ? resolvedPath.toFile() : null;
    }

    /**
     * Resolves a relative path against a base Path (works for any java.nio.file.Path, including Jimfs VFS)
     * in a case-insensitive manner on Unix/Linux filesystems.
     */
    public static Path resolveCaseInsensitive(Path baseDir, String relativePath) {
        if (baseDir == null || relativePath == null) return null;

        Path direct = baseDir.resolve(relativePath);
        if (Files.exists(direct)) {
            return direct;
        }

        String[] parts = relativePath.replace('\\', '/').split("/");
        Path current = baseDir;
        for (String part : parts) {
            current = stepCaseInsensitive(current, part);
            if (current == null) {
                return null;
            }
        }
        return Files.exists(current) ? current : null;
    }

    private static Path stepCaseInsensitive(Path current, String part) {
        if (part.isEmpty() || ".".equals(part)) {
            return current;
        }
        if ("..".equals(part)) {
            return current.getParent();
        }
        Path exactChild = current.resolve(part);
        if (Files.exists(exactChild)) {
            return exactChild;
        }
        return findChildIgnoreCase(current, part);
    }

    private static Path findChildIgnoreCase(Path dir, String name) {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path entry : stream) {
                Path fileName = entry.getFileName();
                if (fileName != null && fileName.toString().equalsIgnoreCase(name)) {
                    return entry;
                }
            }
            return null;
        } catch (IOException e) {
            return null;
        }
    }
}
