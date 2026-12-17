package catalyst.patch.sync;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Package-private helpers for atomic staging and safe parent directory creation.
 */
final class PatchFileOps {

  private PatchFileOps() {}

  static Path siblingWithSuffix(Path target, String suffix) throws IOException {
    Path fileName = target.getFileName();
    if (fileName == null) {
      throw new IOException("Target path has no file name: " + target);
    }
    return target.resolveSibling(fileName.toString() + suffix);
  }

  static void ensureParentDirectories(Path target) throws IOException {
    Path parent = target.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
  }

  static void moveAtomically(Path source, Path destination) throws IOException {
    ensureParentDirectories(destination);
    try {
      Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (AtomicMoveNotSupportedException ex) {
      Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  static void writeAtomically(Path target, byte[] bytes) throws IOException {
    Path temp = siblingWithSuffix(target, ".tmp");
    ensureParentDirectories(temp);
    Files.write(temp, bytes);
    moveAtomically(temp, target);
  }
}
