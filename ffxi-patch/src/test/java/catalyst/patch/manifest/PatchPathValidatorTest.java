package catalyst.patch.manifest;

import catalyst.patch.codec.PatchCodecException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PatchPathValidatorTest {

  @Test
  void rejectsTraversalControlCharsAndWindowsReservedNames() {
    String[] invalid = {
        "", "/ROM/0/0.DAT", "ROM/0/0.DAT/", "../secret.dat", "ROM/../x.dat",
        "ROM/./0.DAT", "ROM//0.DAT", "C:drive.dat", "ROM/bad\\path.dat",
        "ROM/tail.", "ROM/tail ", "CON", "ROM/nul.dat", "ROM/com1/0.dat"
    };
    for (String path : invalid) {
      assertThatThrownBy(() -> PatchPathValidator.validateRelativePath(path))
          .as("path '%s' should be rejected", path)
          .isInstanceOf(PatchCodecException.class);
    }
  }

  @Test
  void allowsValidNestedPath() throws IOException {
    assertThat(PatchPathValidator.validateRelativePath("ROM/27/82.DAT"))
        .isEqualTo("ROM/27/82.DAT");
  }

  @Test
  void rejectsSymlinkEscapeBelowInstallRoot(@TempDir Path tempDir) throws IOException {
    Path installRoot = Files.createDirectory(tempDir.resolve("ffxi"));
    Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
    Files.createSymbolicLink(installRoot.resolve("ROM"), outsideDir);

    assertThatThrownBy(() -> PatchPathValidator.resolveSafeTarget(installRoot, "ROM/0/0.DAT"))
        .isInstanceOf(PatchCodecException.class)
        .hasMessageContaining("symbolic link");
  }
}
