package catalyst.patch.sync;

import catalyst.patch.codec.DirectPayloadDecoder;
import catalyst.patch.codec.FileSignature;
import catalyst.patch.codec.OlcDecoder;
import catalyst.patch.codec.PatchCodecException;
import catalyst.patch.manifest.ManifestVersion;
import catalyst.patch.manifest.PatchPathValidator;
import catalyst.patch.protocol.PatchService;
import catalyst.patch.protocol.PatchSession;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Downloads direct or delta payloads in parallel, stages them to {@code .tmp}/{@code .tmp2},
 * verifies {@link FileSignature} at every step, and atomically commits them.
 */
public final class PatchApplier {

  private PatchApplier() {}

  public static PatchSyncResult apply(
      Path installDir,
      PatchPlan plan,
      PatchOptions options,
      PatchProgressListener listener)
      throws IOException {
    List<PatchPlanItem> applyItems = plan.applyItems();
    if (applyItems.isEmpty()) {
      return new PatchSyncResult(plan.serverVersion(), true, 0, plan.skippedEntries(), 0L);
    }
    List<PatchPlanItem> workItems = plan.workItems();
    long downloaded = downloadAndStage(installDir, plan, workItems, options, listener);
    commitStaged(installDir, applyItems, listener, downloaded, plan.totalDownloadBytes());
    return new PatchSyncResult(
        plan.serverVersion(), false, applyItems.size(), plan.skippedEntries(), downloaded);
  }

  private static long downloadAndStage(
      Path installDir,
      PatchPlan plan,
      List<PatchPlanItem> workItems,
      PatchOptions options,
      PatchProgressListener listener)
      throws IOException {
    if (workItems.isEmpty()) {
      return 0L;
    }
    int workerCount = Math.min(options.workers(), workItems.size());
    WorkerContext ctx = new WorkerContext(
        installDir, options.service(), plan.downloadHost(), options, workItems, plan.totalDownloadBytes(), listener);
    CountDownLatch done = new CountDownLatch(workerCount);
    try (ExecutorService pool = Executors.newFixedThreadPool(workerCount)) {
      for (int w = 0; w < workerCount; w++) {
        pool.execute(() -> {
          runWorker(ctx);
          done.countDown();
        });
      }
      awaitWorkers(done);
    }
    rethrowIfFailed(ctx.failure.get());
    return ctx.bytesDone.get();
  }

  private static void runWorker(WorkerContext ctx) {
    try (PatchSession session = PatchSession.openWithFallback(
        ctx.service, ctx.downloadHost, ctx.options.socketTimeout())) {
      while (ctx.failure.get() == null) {
        int idx = ctx.nextIndex.getAndIncrement();
        if (idx >= ctx.workItems.size()) {
          return;
        }
        PatchPlanItem item = ctx.workItems.get(idx);
        stageItem(session, ctx.installDir, item);
        long nowBytes = ctx.bytesDone.addAndGet(item.downloadBytes());
        int nowDone = ctx.completed.incrementAndGet();
        ctx.listener.onProgress(new PatchProgress(
            "download",
            item.entry().relativePath(),
            nowDone,
            ctx.workItems.size(),
            nowBytes,
            ctx.totalBytes));
      }
    } catch (Throwable ex) {
      ctx.failure.compareAndSet(null, ex);
    }
  }

  static void stageItem(PatchSession session, Path installDir, PatchPlanItem item)
      throws IOException {
    Path target = PatchPathValidator.resolveSafeTarget(installDir, item.entry().relativePath());
    byte[] decoded = (item.action() == PatchAction.DELTA)
        ? applyDeltaChain(session, target, item.entry().relativePath(), item.deltaChain())
        : fetchDirect(session, item.entry().relativePath(), item.entry().current());
    Path tmp = PatchFileOps.siblingWithSuffix(target, ".tmp");
    Path staged = PatchFileOps.siblingWithSuffix(target, ".tmp2");
    PatchFileOps.ensureParentDirectories(tmp);
    Files.write(tmp, decoded);
    PatchFileOps.moveAtomically(tmp, staged);
  }

  private static byte[] fetchDirect(
      PatchSession session, String relPath, ManifestVersion version) throws IOException {
    byte[] payload = session.fetchFile(version.directPath(), version.directSize());
    byte[] decoded = DirectPayloadDecoder.decode(payload);
    verifySignature(relPath, version, decoded);
    return decoded;
  }

  private static byte[] applyDeltaChain(
      PatchSession session, Path target, String relPath, List<ManifestVersion> chain)
      throws IOException {
    byte[] currentBytes = Files.readAllBytes(target);
    for (ManifestVersion step : chain) {
      String deltaPath = step.deltaPath();
      if (deltaPath == null) {
        throw new PatchCodecException("Missing delta path for " + relPath + " at " + step.stamp());
      }
      byte[] deltaPayload = session.fetchFile(deltaPath, step.deltaSize());
      currentBytes = OlcDecoder.decode(currentBytes, deltaPayload);
      verifySignature(relPath, step, currentBytes);
    }
    return currentBytes;
  }

  private static void verifySignature(String relPath, ManifestVersion expected, byte[] actual)
      throws PatchCodecException {
    FileSignature sig = FileSignature.of(actual);
    if (!sig.equals(expected.signature())) {
      throw new PatchCodecException(
          "Signature mismatch for " + relPath + " (" + expected.stamp() + "): expected="
              + expected.signature() + ", actual=" + sig);
    }
  }

  private static void commitStaged(
      Path installDir,
      List<PatchPlanItem> applyItems,
      PatchProgressListener listener,
      long downloadedBytes,
      long totalDownloadBytes)
      throws IOException {
    int total = applyItems.size();
    for (int i = 0; i < total; i++) {
      PatchPlanItem item = applyItems.get(i);
      Path target = PatchPathValidator.resolveSafeTarget(installDir, item.entry().relativePath());
      Path staged = PatchFileOps.siblingWithSuffix(target, ".tmp2");
      PatchFileOps.moveAtomically(staged, target);
      listener.onProgress(new PatchProgress(
          "commit", item.entry().relativePath(), i + 1, total, downloadedBytes, totalDownloadBytes));
    }
  }

  private static void awaitWorkers(CountDownLatch done) throws IOException {
    try {
      done.await();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted waiting for patch download workers", ex);
    }
  }

  private static void rethrowIfFailed(@Nullable Throwable failure) throws IOException {
    if (failure == null) {
      return;
    }
    if (failure instanceof IOException io) {
      throw io;
    }
    if (failure instanceof RuntimeException runtime) {
      throw runtime;
    }
    throw new IOException("Patch download worker failed", failure);
  }

  private static final class WorkerContext {

    final Path installDir;
    final PatchService service;
    final String downloadHost;
    final PatchOptions options;
    final List<PatchPlanItem> workItems;
    final long totalBytes;
    final PatchProgressListener listener;
    final AtomicInteger nextIndex = new AtomicInteger(0);
    final AtomicInteger completed = new AtomicInteger(0);
    final AtomicLong bytesDone = new AtomicLong(0L);
    final AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();

    WorkerContext(
        Path installDir,
        PatchService service,
        String downloadHost,
        PatchOptions options,
        List<PatchPlanItem> workItems,
        long totalBytes,
        PatchProgressListener listener) {
      this.installDir = installDir;
      this.service = service;
      this.downloadHost = downloadHost;
      this.options = options;
      this.workItems = workItems;
      this.totalBytes = totalBytes;
      this.listener = listener;
    }
  }
}
