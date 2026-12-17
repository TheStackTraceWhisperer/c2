package catalyst.patch.install;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Package-private filesystem helpers for {@code catalyst.patch.install}.
 */
final class InstallFileOps {

  private InstallFileOps() {}

  static void ensureParentDirectories(Path target) throws IOException {
    Path parent = target.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
  }

  static void moveReplacing(Path source, Path target) throws IOException {
    ensureParentDirectories(target);
    try {
      Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (AtomicMoveNotSupportedException ex) {
      Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  static void deleteRecursivelyQuietly(Path dir) {
    if (!Files.exists(dir)) {
      return;
    }
    try (var walk = Files.walk(dir)) {
      walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
        try {
          Files.deleteIfExists(path);
        } catch (IOException ignored) {
          // Best-effort staging cleanup
        }
      });
    } catch (IOException ignored) {
      // Best-effort staging cleanup
    }
  }
}
