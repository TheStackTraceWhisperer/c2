package catalyst.patch.sync;

import catalyst.patch.protocol.PatchService;
import catalyst.patch.protocol.PatchSession;

import java.time.Duration;
import java.util.function.Predicate;

/**
 * Configuration controlling POLP endpoint selection, concurrency, filtering, and stamp behavior.
 */
public record PatchOptions(
    PatchService service,
    int workers,
    Duration socketTimeout,
    boolean includeCodeFiles,
    boolean includeFfxiMain,
    boolean forceFullScan,
    Predicate<String> pathFilter,
    boolean filtered,
    boolean writePatchVer) {

  public static final int DEFAULT_WORKERS = 4;
  public static final int MAX_WORKERS = 6;

  public PatchOptions {
    workers = Math.clamp(workers, 1, MAX_WORKERS);
    if (socketTimeout.isNegative() || socketTimeout.isZero()) {
      socketTimeout = PatchSession.DEFAULT_TIMEOUT;
    }
  }

  public static PatchOptions forGameData() {
    return builder().build();
  }

  public static PatchOptions forPaths(Predicate<String> pathFilter) {
    return builder().pathFilter(pathFilter).build();
  }

  public static Builder builder() {
    return new Builder();
  }

  public static final class Builder {

    private PatchService service = PatchService.GAME;
    private int workers = DEFAULT_WORKERS;
    private Duration socketTimeout = PatchSession.DEFAULT_TIMEOUT;
    private boolean includeCodeFiles = false;
    private boolean includeFfxiMain = false;
    private boolean forceFullScan = false;
    private Predicate<String> pathFilter = path -> true;
    private boolean filtered = false;
    private boolean writePatchVer = true;

    private Builder() {}

    public Builder service(PatchService service) {
      this.service = service;
      return this;
    }

    public Builder workers(int workers) {
      this.workers = workers;
      return this;
    }

    public Builder socketTimeout(Duration socketTimeout) {
      this.socketTimeout = socketTimeout;
      return this;
    }

    public Builder includeCodeFiles(boolean includeCodeFiles) {
      this.includeCodeFiles = includeCodeFiles;
      return this;
    }

    public Builder includeFfxiMain(boolean includeFfxiMain) {
      this.includeFfxiMain = includeFfxiMain;
      return this;
    }

    public Builder forceFullScan(boolean forceFullScan) {
      this.forceFullScan = forceFullScan;
      return this;
    }

    public Builder pathFilter(Predicate<String> pathFilter) {
      this.pathFilter = pathFilter;
      this.filtered = true;
      return this;
    }

    public Builder writePatchVer(boolean writePatchVer) {
      this.writePatchVer = writePatchVer;
      return this;
    }

    public PatchOptions build() {
      return new PatchOptions(
          service,
          workers,
          socketTimeout,
          includeCodeFiles,
          includeFfxiMain,
          forceFullScan,
          pathFilter,
          filtered,
          writePatchVer);
    }
  }
}
