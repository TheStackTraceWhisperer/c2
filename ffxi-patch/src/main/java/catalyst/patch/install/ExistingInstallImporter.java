package catalyst.patch.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Resolves and copies an existing on-disk FFXI installation into Catalyst's asset folder.
 */
final class ExistingInstallImporter {

  private ExistingInstallImporter() {}

  static Path resolveGameFolder(Path picked) throws IOException {
    Path norm = picked.toAbsolutePath().normalize();
    List<Path> candidates = List.of(
        norm,
        norm.resolve("FINAL FANTASY XI"),
        norm.resolve("SquareEnix").resolve("FINAL FANTASY XI"),
        norm.resolve("PlayOnline").resolve("SquareEnix").resolve("FINAL FANTASY XI"));
    for (Path candidate : candidates) {
      if (hasVtableAndDll(candidate)) {
        if (FfxiBaseInstaller.hasInterruptedInstall(candidate)) {
          throw new IOException(
              "Existing install in " + candidate + " was interrupted and is incomplete");
        }
        return candidate;
      }
    }
    throw new IOException(
        "No FFXI installation (VTABLE.DAT + FFXiMain.dll) found under " + picked);
  }

  static void copyGameFiles(Path sourceRoot, Path destRoot, InstallProgressListener listener)
      throws IOException {
    Path srcNorm = sourceRoot.toAbsolutePath().normalize();
    Path dstNorm = destRoot.toAbsolutePath().normalize();
    if (srcNorm.equals(dstNorm)) {
      return;
    }
    List<Path> files = collectSourceFiles(srcNorm);
    long total = 0L;
    for (Path f : files) {
      total += Files.size(f);
    }
    long copied = 0L;
    listener.onProgress(new InstallProgress("Copying existing FFXI files", 0L, total));
    for (Path src : files) {
      Path rel = srcNorm.relativize(src);
      Path target = dstNorm.resolve(rel);
      InstallFileOps.ensureParentDirectories(target);
      Files.copy(src, target, StandardCopyOption.REPLACE_EXISTING);
      copied += Files.size(src);
      listener.onProgress(new InstallProgress("Copying existing FFXI files", copied, total));
    }
  }

  static boolean hasVtableAndDll(Path dir) {
    return findChildIgnoreCase(dir, "VTABLE.DAT").isPresent()
        && findChildIgnoreCase(dir, "FFXiMain.dll").isPresent();
  }

  static Optional<Path> findChildIgnoreCase(Path dir, String name) {
    if (!Files.isDirectory(dir)) {
      return Optional.empty();
    }
    Path exact = dir.resolve(name);
    if (Files.isRegularFile(exact)) {
      return Optional.of(exact);
    }
    try (Stream<Path> list = Files.list(dir)) {
      return list
          .filter(Files::isRegularFile)
          .filter(p -> {
            Path fn = p.getFileName();
            return fn != null && fn.toString().equalsIgnoreCase(name);
          })
          .findFirst();
    } catch (IOException ex) {
      return Optional.empty();
    }
  }

  private static List<Path> collectSourceFiles(Path srcNorm) throws IOException {
    List<Path> files = new ArrayList<>();
    try (Stream<Path> walk = Files.walk(srcNorm)) {
      walk.filter(Files::isRegularFile)
          .filter(p -> !isInstallerMetadata(srcNorm.relativize(p)))
          .forEach(files::add);
    }
    return files;
  }

  private static boolean isInstallerMetadata(Path rel) {
    Path first = rel.getNameCount() > 0 ? rel.getName(0) : null;
    if (first == null) {
      return false;
    }
    String top = first.toString();
    return ".download".equals(top)
        || ".staging".equals(top)
        || FfxiBaseInstaller.INSTALLING_MARKER.equals(top);
  }
}
