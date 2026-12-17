package catalyst.patch.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FfxiPatchCliTest {

  @Test
  void parsesFlagsAndResolvesInstallDir(@TempDir Path tempDir) {
    CliArgs args = CliArgs.parse(new String[] {
        "--dest", tempDir.toString(),
        "--workers", "3",
        "--full",
        "--check-only",
        "--prefix", "ROM/27/",
        "--host", "127.0.0.1",
        "--port", "53001"
    });

    assertThat(args.resolveInstallDirectory()).isEqualTo(tempDir);
    assertThat(args.toPatchOptions().workers()).isEqualTo(3);
    assertThat(args.toPatchOptions().forceFullScan()).isTrue();
    assertThat(args.toPatchOptions().filtered()).isTrue();
    assertThat(args.toPatchOptions().pathFilter().test("ROM/27/82.DAT")).isTrue();
    assertThat(args.toPatchOptions().pathFilter().test("ROM/0/0.DAT")).isFalse();
    assertThat(args.toPatchOptions().service().host()).isEqualTo("127.0.0.1");
  }

  @Test
  void resolvesPlatformDefaultAssetDirectories() {
    CliArgs empty = CliArgs.parse(new String[0]);
    Map<String, String> unixProps = Map.of("user.home", "/home/alice", "os.name", "Linux");
    assertThat(empty.resolveInstallDirectory(unixProps::get, k -> null))
        .isEqualTo(Path.of("/home/alice", CliArgs.DEFAULT_XDG_DATA_RELATIVE_PATH));

    Map<String, String> xdgEnv = Map.of("XDG_DATA_HOME", "/srv/data");
    assertThat(empty.resolveInstallDirectory(unixProps::get, xdgEnv::get))
        .isEqualTo(Path.of("/srv/data", "catalyst", "ffxi"));

    Map<String, String> winProps = Map.of("user.home", "C:/Users/alice", "os.name", "Windows 11");
    Map<String, String> winEnv = Map.of("LOCALAPPDATA", "D:/AppData");
    assertThat(empty.resolveInstallDirectory(winProps::get, winEnv::get))
        .isEqualTo(Path.of("D:/AppData", "Catalyst", "ffxi"));
  }

  @Test
  void printsHelpAndRejectsUnknownFlag() {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    int code = FfxiPatchCli.run(
        new String[] {"--help"},
        new catalyst.patch.sync.FfxiPatchClient(),
        new PrintStream(out, true, StandardCharsets.UTF_8),
        new PrintStream(err, true, StandardCharsets.UTF_8));
    assertThat(code).isZero();
    assertThat(out.toString(StandardCharsets.UTF_8)).contains("--dest");

    assertThatThrownBy(() -> CliArgs.parse(new String[] {"--unknown"}))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesInstallModes() {
    CliArgs cdn = CliArgs.parse(new String[] {"--install"});
    assertThat(cdn.installMode().cdnInstall()).isTrue();

    CliArgs local = CliArgs.parse(new String[] {"--install-from", "/tmp/FFXIFullSetup_US.part1.exe"});
    assertThat(local.installMode().installFrom())
        .isEqualTo(Path.of("/tmp/FFXIFullSetup_US.part1.exe"));

    CliArgs imp = CliArgs.parse(new String[] {"--import-from", "/tmp/wine-ffxi"});
    assertThat(imp.installMode().importFrom()).isEqualTo(Path.of("/tmp/wine-ffxi"));
  }
}
