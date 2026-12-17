package catalyst.patch.install;

import catalyst.patch.manifest.PatchPathValidator;
import catalyst.patch.sync.PatchStampStore;

import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Unpacks {@code FINAL_FANTASY_XI.msi} and its {@code .cab} media archives into an install directory.
 */
final class MsiCabUnpacker {

  private static final int MAX_CAB_THREADS = 4;

  private MsiCabUnpacker() {}

  static void unpack(
      Path packageRoot, Path installDir, boolean verifyMd5, InstallProgressListener listener)
      throws IOException {
    Path msiPath = packageRoot.resolve(FfxiBaseInstaller.FFXI_MSI);
    Path cabDir = packageRoot.resolve("FINAL_FANTASY_XI");
    try (MsiDatabase db = MsiDatabase.open(msiPath)) {
      Map<String, Path> targets = resolveFileTargets(db, installDir);
      long totalBytes = computeTotalBytes(db, targets);
      listener.onProgress(new InstallProgress(
          "Installing " + targets.size() + " base files", 0L, totalBytes));
      PatchStampStore.clearAppliedVersion(installDir);

      List<CabExtractor.ExtractedFile> extracted = extractMedia(
          cabDir, db.media(), targets, totalBytes, listener);
      verifyExtractedFiles(db, targets.size(), extracted, verifyMd5);
    }
  }

  private static Map<String, Path> resolveFileTargets(MsiDatabase db, Path installDir)
      throws IOException {
    MsiDirResolver resolver = new MsiDirResolver(db, Map.of("DIR_FF11", ""));
    Map<String, Path> targets = new LinkedHashMap<>();
    for (MsiDatabase.FileRow file : db.files()) {
      if (!db.componentInstalled(file.component())) {
        continue;
      }
      MsiDatabase.ComponentRow comp = db.components().get(file.component());
      if (comp == null) {
        continue;
      }
      var dirOpt = resolver.resolve(comp.directory());
      if (dirOpt.isEmpty()) {
        continue;
      }
      String relPath = (dirOpt.get() + file.name()).replace('\\', '/');
      targets.put(file.key(), PatchPathValidator.resolveSafeTarget(installDir, relPath));
    }
    return targets;
  }

  private static long computeTotalBytes(MsiDatabase db, Map<String, Path> targets) {
    long total = 0L;
    for (MsiDatabase.FileRow file : db.files()) {
      if (targets.containsKey(file.key())) {
        total += file.size();
      }
    }
    return total;
  }

  private static List<CabExtractor.ExtractedFile> extractMedia(
      Path cabDir,
      List<MsiDatabase.MediaRow> mediaRows,
      Map<String, Path> targets,
      long totalBytes,
      InstallProgressListener listener)
      throws IOException {
    if (mediaRows.isEmpty()) {
      return List.of();
    }
    String phase = "Installing " + targets.size() + " base files";
    AtomicLong done = new AtomicLong(0L);
    int threads = Math.clamp(mediaRows.size(), 1, MAX_CAB_THREADS);
    List<Future<List<CabExtractor.ExtractedFile>>> futures = new ArrayList<>(mediaRows.size());
    try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
      for (MsiDatabase.MediaRow media : mediaRows) {
        Path cabPath = resolveCabPath(cabDir, media.cabinet());
        futures.add(pool.submit(() -> CabExtractor.extractAll(
            cabPath,
            targets::get,
            bytes -> listener.onProgress(
                new InstallProgress(phase, done.addAndGet(bytes), totalBytes)))));
      }
      List<CabExtractor.ExtractedFile> all = new ArrayList<>();
      for (Future<List<CabExtractor.ExtractedFile>> f : futures) {
        all.addAll(unwrapFuture(f));
      }
      return all;
    }
  }

  private static Path resolveCabPath(Path cabDir, String cabinetName) throws IOException {
    Path direct = cabDir.resolve(cabinetName);
    if (java.nio.file.Files.isRegularFile(direct)) {
      return direct;
    }
    return ExistingInstallImporter.findChildIgnoreCase(cabDir, cabinetName)
        .orElseThrow(() -> new IOException("Missing CAB file: " + direct));
  }

  private static void verifyExtractedFiles(
      MsiDatabase db,
      int expectedCount,
      List<CabExtractor.ExtractedFile> extracted,
      boolean verifyMd5)
      throws IOException {
    if (extracted.size() != expectedCount) {
      throw new IOException(
          "Cabinets held " + extracted.size() + " of " + expectedCount + " expected files");
    }
    if (!verifyMd5) {
      return;
    }
    for (CabExtractor.ExtractedFile item : extracted) {
      var want = db.expectedMd5(item.key());
      if (want.isPresent() && !MessageDigest.isEqual(want.get(), item.md5())) {
        throw new IOException("MD5 mismatch for extracted base file: " + item.path());
      }
    }
  }

  private static List<CabExtractor.ExtractedFile> unwrapFuture(
      Future<List<CabExtractor.ExtractedFile>> future) throws IOException {
    try {
      return future.get();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted extracting CAB archives", ex);
    } catch (ExecutionException ex) {
      Throwable cause = ex.getCause();
      if (cause instanceof IOException io) {
        throw io;
      }
      if (cause instanceof RuntimeException runtime) {
        throw runtime;
      }
      throw new IOException("CAB extraction failed", cause);
    }
  }
}
