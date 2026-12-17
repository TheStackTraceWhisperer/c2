package catalyst.patch.install;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Rar5VolumeExtractorTest {

  @Test
  void initializesSevenZipNativeLibraryAndRejectsMissingOrCorruptArchive(@TempDir Path tempDir)
      throws IOException {
    assertThatCode(Rar5VolumeExtractor::ensureInitialized).doesNotThrowAnyException();

    Path missing = tempDir.resolve("missing.part1.exe");
    assertThatThrownBy(() -> Rar5VolumeExtractor.extractPackage(
        missing, tempDir.resolve("out"), p -> true, InstallProgressListener.NOOP))
        .isInstanceOf(IOException.class);

    Path bogus = tempDir.resolve("bogus.part1.exe");
    Files.writeString(bogus, "not a rar5 archive");
    assertThatThrownBy(() -> Rar5VolumeExtractor.extractPackage(
        bogus, tempDir.resolve("out"), p -> true, InstallProgressListener.NOOP))
        .isInstanceOf(IOException.class);
  }
}
