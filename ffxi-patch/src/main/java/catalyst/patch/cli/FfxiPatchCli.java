package catalyst.patch.cli;

import catalyst.patch.install.FfxiBaseInstaller;
import catalyst.patch.install.InstallProgress;
import catalyst.patch.sync.FfxiPatchClient;
import catalyst.patch.sync.PatchOptions;
import catalyst.patch.sync.PatchPlan;
import catalyst.patch.sync.PatchProgress;
import catalyst.patch.sync.PatchSyncResult;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;

/**
 * CLI entrypoint for installing base FFXI game files from Square Enix CDN/archives
 * and synchronizing retail DAT files over PlayOnline POLP.
 */
public final class FfxiPatchCli {

  private FfxiPatchCli() {}

  public static void main(String[] args) {
    int exitCode = run(args, new FfxiPatchClient(), System.out, System.err);
    if (exitCode != 0) {
      System.exit(exitCode);
    }
  }

  static int run(String[] args, FfxiPatchClient client, PrintStream out, PrintStream err) {
    CliArgs parsed;
    try {
      parsed = CliArgs.parse(args);
    } catch (IllegalArgumentException ex) {
      err.println("Argument error: " + ex.getMessage());
      printUsage(err);
      return 2;
    }
    if (parsed.showHelp()) {
      printUsage(out);
      return 0;
    }
    try {
      execute(parsed, client, out);
      return 0;
    } catch (IOException ex) {
      err.println("Patch failed: " + ex.getMessage());
      return 1;
    }
  }

  private static void execute(CliArgs args, FfxiPatchClient client, PrintStream out)
      throws IOException {
    Path installDir = args.resolveInstallDirectory();
    PatchOptions options = args.toPatchOptions();
    out.println("Install directory: " + installDir);

    if (executeInstallMode(args.installMode(), installDir, options, client, out)) {
      return;
    }
    String single = args.singleFile();
    if (single != null) {
      Path written = client.fetchOne(installDir, single, options);
      out.println("Fetched single file: " + written);
      return;
    }
    if (args.checkOnly()) {
      PatchPlan plan = client.plan(installDir, options);
      out.printf(
          "Server version: %s (%s), work=%d files (%d bytes), skipped=%d%n",
          plan.serverVersion(),
          plan.downloadHost(),
          plan.workItems().size(),
          plan.totalDownloadBytes(),
          plan.skippedEntries());
      return;
    }
    printSyncResult(out, client.sync(installDir, options, progress -> logProgress(out, progress)));
  }

  private static boolean executeInstallMode(
      CliArgs.InstallMode mode,
      Path installDir,
      PatchOptions options,
      FfxiPatchClient client,
      PrintStream out)
      throws IOException {
    FfxiBaseInstaller installer = new FfxiBaseInstaller();
    if (mode.cdnInstall()) {
      printSyncResult(out, installer.installFromCdnAndPatch(
          installDir,
          catalyst.patch.install.SquareEnixCdnDownloader.DEFAULT_CDN_BASE,
          options,
          p -> logInstallProgress(out, p)));
      return true;
    }
    Path installFrom = mode.installFrom();
    if (installFrom != null) {
      installer.installFromLocalArchive(
          installFrom, installDir, true, false, p -> logInstallProgress(out, p));
      printSyncResult(out, client.sync(installDir, withIncludeFfxiMain(options), p -> logProgress(out, p)));
      return true;
    }
    Path importFrom = mode.importFrom();
    if (importFrom != null) {
      printSyncResult(out, installer.importExistingAndPatch(
          importFrom, installDir, options, p -> logInstallProgress(out, p)));
      return true;
    }
    return false;
  }

  private static PatchOptions withIncludeFfxiMain(PatchOptions opts) {
    return new PatchOptions(
        opts.service(),
        opts.workers(),
        opts.socketTimeout(),
        opts.includeCodeFiles(),
        true,
        opts.forceFullScan(),
        opts.pathFilter(),
        opts.filtered(),
        opts.writePatchVer());
  }

  private static void printSyncResult(PrintStream out, PatchSyncResult result) {
    out.printf(
        "Sync complete: version=%s upToDate=%s applied=%d skipped=%d downloaded=%d bytes%n",
        result.serverVersion(),
        result.upToDate(),
        result.filesApplied(),
        result.filesSkipped(),
        result.bytesDownloaded());
  }

  private static void logInstallProgress(PrintStream out, InstallProgress p) {
    out.printf("[install] %s (%d/%d bytes)%n", p.phase(), p.doneBytes(), p.totalBytes());
  }

  private static void logProgress(PrintStream out, PatchProgress progress) {
    out.printf(
        "[%s] (%d/%d) %s (%d/%d bytes)%n",
        progress.phase(),
        progress.completedFiles(),
        progress.totalFiles(),
        progress.currentFile(),
        progress.downloadedBytes(),
        progress.totalBytes());
  }

  private static void printUsage(PrintStream out) {
    out.println("Usage: FfxiPatchCli [options]");
    out.println("  --dest <dir>         Target FFXI installation directory");
    out.println("  --install            Download FFXIFullSetup_US from Square Enix, install, and patch");
    out.println("  --install-from <p>   Install from local FFXIFullSetup_US.part1.exe or dir, then patch");
    out.println("  --import-from <dir>  Copy existing FFXI installation into --dest and patch");
    out.println("  --workers <1..6>     Parallel download sessions (default 4)");
    out.println("  --full               Force full file signature scan");
    out.println("  --check-only         Inspect server version and plan without downloading");
    out.println("  --file <relPath>     Fetch a single manifest file (e.g. ROM/0/0.DAT)");
    out.println("  --prefix <prefix>    Filter manifest paths by prefix (repeatable)");
    out.println("  --include-code       Include .dll and .exe files");
    out.println("  --host <host>        Override patch server host");
    out.println("  --port <port>        Override patch server port");
    out.println("  --help               Show this help");
  }
}
