package catalyst.patch.cli;

import catalyst.patch.protocol.PatchService;
import catalyst.patch.sync.PatchOptions;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Parsed command-line arguments for {@link FfxiPatchCli}.
 */
public record CliArgs(
    @Nullable Path destDir,
    int workers,
    boolean fullScan,
    boolean checkOnly,
    boolean includeCodeFiles,
    @Nullable String singleFile,
    List<String> prefixes,
    @Nullable String hostOverride,
    @Nullable Integer portOverride,
    InstallMode installMode,
    boolean showHelp) {

  public record InstallMode(boolean cdnInstall, @Nullable Path installFrom, @Nullable Path importFrom) {}

  public static final String DEFAULT_XDG_DATA_RELATIVE_PATH = ".local/share/catalyst/ffxi";

  public CliArgs {
    prefixes = List.copyOf(prefixes);
  }

  public static CliArgs parse(String[] args) {
    MutableState s = new MutableState();
    for (int i = 0; i < args.length; i++) {
      i = parseArg(args, i, s);
    }
    return s.toArgs();
  }

  public Path resolveInstallDirectory() {
    return resolveInstallDirectory(System::getProperty, System::getenv);
  }

  Path resolveInstallDirectory(
      Function<String, @Nullable String> sysProps,
      Function<String, @Nullable String> env) {
    if (destDir != null) {
      return destDir;
    }
    String configured = firstNonBlank(
        sysProps.apply("ffxi.home"),
        sysProps.apply("c2.ffxi.dir"),
        env.apply("FFXI_HOME"),
        env.apply("FFXI_DIR"));
    if (configured != null) {
      return Path.of(expandTilde(configured, sysProps, env));
    }
    String osName = sysProps.apply("os.name");
    if (osName != null && osName.toLowerCase(Locale.ROOT).startsWith("win")) {
      String localAppData = firstNonBlank(env.apply("LOCALAPPDATA"));
      if (localAppData != null) {
        return Path.of(localAppData, "Catalyst", "ffxi");
      }
      String winHome = firstNonBlank(sysProps.apply("user.home"), env.apply("USERPROFILE"), env.apply("HOME"));
      return Path.of(winHome != null ? winHome : ".", "AppData", "Local", "Catalyst", "ffxi");
    }
    String xdgDataHome = firstNonBlank(env.apply("XDG_DATA_HOME"));
    if (xdgDataHome != null) {
      return Path.of(xdgDataHome, "catalyst", "ffxi");
    }
    String home = firstNonBlank(sysProps.apply("user.home"), env.apply("HOME"));
    return Path.of(home != null ? home : ".", DEFAULT_XDG_DATA_RELATIVE_PATH);
  }

  public PatchOptions toPatchOptions() {
    PatchService base = PatchService.GAME;
    String targetHost = hostOverride != null ? hostOverride : base.host();
    int targetPort = portOverride != null ? portOverride : base.port();
    PatchOptions.Builder builder = PatchOptions.builder()
        .service(base.withEndpoint(targetHost, targetPort))
        .workers(workers)
        .forceFullScan(fullScan)
        .includeCodeFiles(includeCodeFiles);
    if (!prefixes.isEmpty()) {
      List<String> copy = List.copyOf(prefixes);
      Predicate<String> prefixMatch = path -> matchesAnyPrefix(path, copy);
      builder.pathFilter(prefixMatch);
    }
    return builder.build();
  }

  private static boolean matchesAnyPrefix(String path, List<String> prefixes) {
    for (String prefix : prefixes) {
      if (path.startsWith(prefix)) {
        return true;
      }
    }
    return false;
  }

  private static int parseArg(String[] args, int index, MutableState s) {
    String arg = args[index];
    return switch (arg) {
      case "--help", "-h" -> {
        s.showHelp = true;
        yield index;
      }
      case "--full" -> {
        s.fullScan = true;
        yield index;
      }
      case "--check-only" -> {
        s.checkOnly = true;
        yield index;
      }
      case "--include-code" -> {
        s.includeCodeFiles = true;
        yield index;
      }
      case "--install" -> {
        s.cdnInstall = true;
        yield index;
      }
      default -> parseValueArg(args, index, arg, s);
    };
  }

  private static int parseValueArg(String[] args, int index, String flag, MutableState s) {
    return switch (flag) {
      case "--dest" -> {
        s.destDir = Path.of(nextValue(args, index, flag));
        yield index + 1;
      }
      case "--workers" -> {
        s.workers = Integer.parseInt(nextValue(args, index, flag));
        yield index + 1;
      }
      case "--file" -> {
        s.singleFile = nextValue(args, index, flag);
        yield index + 1;
      }
      case "--prefix" -> {
        s.prefixes.add(nextValue(args, index, flag));
        yield index + 1;
      }
      case "--host" -> {
        s.hostOverride = nextValue(args, index, flag);
        yield index + 1;
      }
      case "--port" -> {
        s.portOverride = Integer.parseInt(nextValue(args, index, flag));
        yield index + 1;
      }
      case "--install-from" -> {
        s.installFrom = Path.of(nextValue(args, index, flag));
        yield index + 1;
      }
      case "--import-from" -> {
        s.importFrom = Path.of(nextValue(args, index, flag));
        yield index + 1;
      }
      default -> throw new IllegalArgumentException("Unknown argument: " + flag);
    };
  }

  private static String nextValue(String[] args, int index, String flag) {
    if (index + 1 >= args.length) {
      throw new IllegalArgumentException("Missing value for " + flag);
    }
    return args[index + 1];
  }

  private static @Nullable String firstNonBlank(@Nullable String... values) {
    for (String value : values) {
      if (value != null && !value.isBlank()) {
        return value;
      }
    }
    return null;
  }

  private static String expandTilde(
      String path,
      Function<String, @Nullable String> sysProps,
      Function<String, @Nullable String> env) {
    if (path.startsWith("~/") || path.startsWith("~\\")) {
      String home = firstNonBlank(sysProps.apply("user.home"), env.apply("HOME"));
      if (home != null) {
        return home + path.substring(1);
      }
    }
    return path;
  }

  private static final class MutableState {
    @Nullable Path destDir;
    int workers = PatchOptions.DEFAULT_WORKERS;
    boolean fullScan;
    boolean checkOnly;
    boolean includeCodeFiles;
    @Nullable String singleFile;
    final List<String> prefixes = new ArrayList<>();
    @Nullable String hostOverride;
    @Nullable Integer portOverride;
    boolean cdnInstall;
    @Nullable Path installFrom;
    @Nullable Path importFrom;
    boolean showHelp;

    CliArgs toArgs() {
      return new CliArgs(
          destDir,
          workers,
          fullScan,
          checkOnly,
          includeCodeFiles,
          singleFile,
          prefixes,
          hostOverride,
          portOverride,
          new InstallMode(cdnInstall, installFrom, importFrom),
          showHelp);
    }
  }
}
