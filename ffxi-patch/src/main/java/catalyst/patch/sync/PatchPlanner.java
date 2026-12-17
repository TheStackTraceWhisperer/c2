package catalyst.patch.sync;

import catalyst.patch.codec.FileSignature;
import catalyst.patch.manifest.ManifestEntry;
import catalyst.patch.manifest.ManifestVersion;
import catalyst.patch.manifest.PatchPathValidator;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Compares manifest entries against local files and staged {@code .tmp2} files to build a {@link PatchPlan}.
 */
public final class PatchPlanner {

  private static final int MAX_SCAN_THREADS = 8;

  private PatchPlanner() {}

  public static PatchPlan plan(
      Path installDir,
      String serverVersion,
      String downloadHost,
      List<ManifestEntry> entries,
      PatchOptions options)
      throws IOException {
    List<ManifestEntry> selected = new ArrayList<>();
    int skipped = 0;
    for (ManifestEntry entry : entries) {
      if (shouldInclude(entry.relativePath(), options)) {
        selected.add(entry);
      } else {
        skipped++;
      }
    }
    List<PatchPlanItem> items = evaluateInParallel(installDir, selected);
    return new PatchPlan(serverVersion, downloadHost, entries.size(), skipped, items);
  }

  static boolean shouldInclude(String relativePath, PatchOptions options) {
    if (!options.includeCodeFiles() && isCodeFile(relativePath)) {
      boolean isFfxiMain = "ffximain.dll".equals(relativePath.toLowerCase(Locale.ROOT));
      if (!(options.includeFfxiMain() && isFfxiMain)) {
        return false;
      }
    }
    return options.pathFilter().test(relativePath);
  }

  private static boolean isCodeFile(String relativePath) {
    String lower = relativePath.toLowerCase(Locale.ROOT);
    return lower.endsWith(".dll") || lower.endsWith(".exe");
  }

  private static List<PatchPlanItem> evaluateInParallel(
      Path installDir, List<ManifestEntry> selected) throws IOException {
    if (selected.isEmpty()) {
      return List.of();
    }
    int threads = Math.clamp(Runtime.getRuntime().availableProcessors(), 1, MAX_SCAN_THREADS);
    List<Future<PatchPlanItem>> futures = new ArrayList<>(selected.size());
    try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
      for (ManifestEntry entry : selected) {
        futures.add(pool.submit(() -> classifyEntry(installDir, entry)));
      }
      List<PatchPlanItem> results = new ArrayList<>(selected.size());
      for (Future<PatchPlanItem> future : futures) {
        results.add(unwrapFuture(future));
      }
      return results;
    }
  }

  private static PatchPlanItem unwrapFuture(Future<PatchPlanItem> future) throws IOException {
    try {
      return future.get();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while scanning local FFXI files", ex);
    } catch (ExecutionException ex) {
      Throwable cause = ex.getCause();
      if (cause instanceof IOException io) {
        throw io;
      }
      if (cause instanceof RuntimeException runtime) {
        throw runtime;
      }
      throw new IOException("Failed while scanning local FFXI files", cause);
    }
  }

  static PatchPlanItem classifyEntry(Path installDir, ManifestEntry entry) throws IOException {
    Path target = PatchPathValidator.resolveSafeTarget(installDir, entry.relativePath());
    ManifestVersion current = entry.current();
    Path staged = PatchFileOps.siblingWithSuffix(target, ".tmp2");
    if (Files.isRegularFile(staged)) {
      FileSignature stagedSig = FileSignature.ofFile(staged);
      if (stagedSig.equals(current.signature())) {
        return new PatchPlanItem(entry, PatchAction.STAGE_READY, List.of(), 0L);
      }
    }
    if (!Files.isRegularFile(target)) {
      return new PatchPlanItem(entry, PatchAction.DIRECT, List.of(), current.directSize());
    }
    FileSignature localSig = FileSignature.ofFile(target);
    if (localSig.equals(current.signature())) {
      return new PatchPlanItem(entry, PatchAction.UP_TO_DATE, List.of(), 0L);
    }
    PatchPlanItem deltaItem = findDeltaChain(entry, localSig);
    if (deltaItem != null) {
      return deltaItem;
    }
    return new PatchPlanItem(entry, PatchAction.DIRECT, List.of(), current.directSize());
  }

  private static @Nullable PatchPlanItem findDeltaChain(
      ManifestEntry entry, FileSignature localSig) {
    List<ManifestVersion> versions = entry.versions();
    int lastIdx = versions.size() - 1;
    long directBytes = versions.get(lastIdx).directSize();
    for (int i = lastIdx - 1; i >= 0; i--) {
      if (!versions.get(i).signature().equals(localSig)) {
        continue;
      }
      List<ManifestVersion> chain = versions.subList(i + 1, lastIdx + 1);
      long deltaBytes = sumDeltaBytes(chain);
      if (deltaBytes >= 0 && deltaBytes < directBytes) {
        return new PatchPlanItem(entry, PatchAction.DELTA, chain, deltaBytes);
      }
      return null;
    }
    return null;
  }

  private static long sumDeltaBytes(List<ManifestVersion> chain) {
    long total = 0L;
    for (ManifestVersion step : chain) {
      if (!step.hasDelta()) {
        return -1L;
      }
      total += step.deltaSize();
    }
    return total;
  }
}
