package catalyst.patch.install;

import catalyst.patch.codec.FileSignature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CabExtractorTest {

  @Test
  void extractsStoredCabWithSharedWixEntriesAndRejectsOverlaps(@TempDir Path tempDir)
      throws IOException {
    byte[] cab = SyntheticInstallFixtures.buildStoredCab(
        "abcdwxyz".getBytes(StandardCharsets.US_ASCII),
        List.of(
            new SyntheticInstallFixtures.CabSpecEntry("one", "abcd".getBytes(StandardCharsets.US_ASCII), 0, 4),
            new SyntheticInstallFixtures.CabSpecEntry("two", "abcd".getBytes(StandardCharsets.US_ASCII), 0, 4),
            new SyntheticInstallFixtures.CabSpecEntry("three", "wxyz".getBytes(StandardCharsets.US_ASCII), 4, 4)));

    Map<String, Path> wantTwo = Map.of("two", tempDir.resolve("sub/two.bin"));
    var extracted = CabExtractor.extractBytes(cab, wantTwo::get, b -> {});
    assertThat(extracted).singleElement().satisfies(e -> {
      assertThat(e.key()).isEqualTo("two");
      assertThat(e.md5()).isEqualTo(FileSignature.newMd5().digest("abcd".getBytes(StandardCharsets.US_ASCII)));
    });
    assertThat(Files.readString(tempDir.resolve("sub/two.bin"))).isEqualTo("abcd");

    byte[] overlapping = SyntheticInstallFixtures.buildStoredCab(
        "abcdwxyz".getBytes(StandardCharsets.US_ASCII),
        List.of(
            new SyntheticInstallFixtures.CabSpecEntry("one", new byte[4], 0, 4),
            new SyntheticInstallFixtures.CabSpecEntry("odd", new byte[4], 2, 4)));
    assertThatThrownBy(() -> CabExtractor.extractBytes(
        overlapping, name -> tempDir.resolve("bad/" + name), b -> {}))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("overlaps");
  }

  @Test
  void extractsMultiBlockMszipWithSlidingWindowReplay(@TempDir Path tempDir) throws IOException {
    byte[] block1 = ("FFXI-MSZIP-BLOCK-ONE-" + "REPEATED-SEED-".repeat(20))
        .getBytes(StandardCharsets.US_ASCII);
    byte[] block2 = ("FFXI-MSZIP-BLOCK-TWO-" + "REPEATED-SEED-".repeat(20))
        .getBytes(StandardCharsets.US_ASCII);
    byte[] combined = new byte[block1.length + block2.length];
    System.arraycopy(block1, 0, combined, 0, block1.length);
    System.arraycopy(block2, 0, combined, block1.length, block2.length);

    byte[] cab = SyntheticInstallFixtures.buildMszipCab(
        List.of(block1, block2),
        List.of(
            new SyntheticInstallFixtures.CabSpecEntry("first.dat", block1, 0, block1.length),
            new SyntheticInstallFixtures.CabSpecEntry("second.dat", block2, block1.length, block2.length)));

    Path cabPath = tempDir.resolve("mszip.cab");
    Files.write(cabPath, cab);
    var extracted = CabExtractor.extractAll(cabPath, name -> tempDir.resolve("out/" + name), b -> {});
    assertThat(extracted).hasSize(2);
    assertThat(Files.readAllBytes(tempDir.resolve("out/first.dat"))).isEqualTo(block1);
    assertThat(Files.readAllBytes(tempDir.resolve("out/second.dat"))).isEqualTo(block2);
  }
}
