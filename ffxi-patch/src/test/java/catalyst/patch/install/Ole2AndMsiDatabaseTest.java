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

class Ole2AndMsiDatabaseTest {

  @Test
  void streamNameCodecRoundTripsTablesAndBinaryNames() {
    for (String name : List.of("_Columns", "_StringPool", "_StringData", "MsiFileHash", "File")) {
      String encoded = MsiStreamNameCodec.encode(name, true);
      var decoded = MsiStreamNameCodec.decode(encoded);
      assertThat(decoded.table()).isTrue();
      assertThat(decoded.name()).isEqualTo(name);
    }
  }

  @Test
  void opensSyntheticMsiResolvesDirsAndVerifiesHashes(@TempDir Path tempDir) throws IOException {
    byte[] vtable = "vtable-bytes".getBytes(StandardCharsets.US_ASCII);
    byte[] rom = new byte[5000];
    rom[0] = 42;
    rom[4999] = 99;

    byte[] msiBytes = SyntheticInstallFixtures.buildMinimalMsi(
        Map.of("INSTALL_ME", "1"),
        List.of(
            new SyntheticInstallFixtures.MsiSpecFile("k_vtable", "VTABLE.DAT", "DIR_FF11", ".", vtable),
            new SyntheticInstallFixtures.MsiSpecFile("k_rom", "31.DAT|31.DAT", "DIR_ROM_1", "ROM|ROM", rom)),
        "#cab1.cab",
        new byte[4500]);
    Path msiPath = tempDir.resolve("test.msi");
    Files.write(msiPath, msiBytes);

    try (MsiDatabase db = MsiDatabase.open(msiPath)) {
      assertThat(db.files()).hasSize(2);
      assertThat(db.media()).singleElement().extracting(MsiDatabase.MediaRow::cabinet).isEqualTo("#cab1.cab");
      assertThat(db.conditionHolds("INSTALL_ME=\"1\"")).isTrue();
      assertThat(db.conditionHolds("INSTALL_ME=\"0\"")).isFalse();
      assertThat(db.conditionHolds("INSTALL_ME")).isTrue();
      assertThat(db.componentInstalled("Comp_k_vtable")).isTrue();

      MsiDirResolver resolver = new MsiDirResolver(db, Map.of("DIR_FF11", ""));
      assertThat(resolver.resolve("DIR_FF11")).contains("");
      assertThat(resolver.resolve("DIR_ROM_1")).contains("ROM/");

      byte[] expectedVtableMd5 = FileSignature.newMd5().digest(vtable);
      assertThat(db.expectedMd5("k_vtable")).contains(expectedVtableMd5);
      assertThat(db.readStream("#cab1.cab")).hasValueSatisfying(b -> assertThat(b).hasSize(4500));
    }
  }
}
