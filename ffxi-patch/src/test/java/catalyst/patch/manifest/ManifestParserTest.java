package catalyst.patch.manifest;

import catalyst.patch.codec.PatchCodecException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManifestParserTest {

  @Test
  void parsesBlocksSignedMd5PlatformMarkersSpacesAndDeltas() throws IOException {
    String manifest = """
        RESET {
        file ROM/__W20__0/0.DAT {
        30260101_0 100 -5 -1977655372 dl/path with space/0.slc 80
        30260202_0 120 12 300000000 dl/path with space/1.slc 90 dl/delta path/1.olc 25
        }
        }
        Select {
        file ROM/__PS2__1/1.DAT {
        30260101_0 50 10 100 dl/ps2/1.slc 40
        }
        file EMPTY_BLOCK.DAT {
        }
        file FTABLE__long_tag__.DAT {
        30260202_0 16 0 99 dl/ftable.slc 12
        }
        }
        END
        file IGNORED_AFTER_END.DAT {
        30260202_0 1 0 1 dl/a.slc 1
        }
        """;

    List<ManifestEntry> entries = ManifestParser.parse(manifest, "W20");
    assertThat(entries).hasSize(2);

    ManifestEntry rom0 = entries.get(0);
    assertThat(rom0.relativePath()).isEqualTo("ROM/0/0.DAT");
    assertThat(rom0.attribute()).isEqualTo(ManifestAttr.RESET);
    assertThat(rom0.versions()).hasSize(2);
    assertThat(rom0.versions().get(0).signature().md5FirstWordLe()).isEqualTo(-1977655372);
    assertThat(rom0.current().directPath()).isEqualTo("dl/path with space/1.slc");
    assertThat(rom0.current().deltaPath()).isEqualTo("dl/delta path/1.olc");
    assertThat(rom0.current().deltaSize()).isEqualTo(25L);

    ManifestEntry ftable = entries.get(1);
    assertThat(ftable.relativePath()).isEqualTo("FTABLE__long_tag__.DAT");
    assertThat(ftable.attribute()).isEqualTo(ManifestAttr.SELECT);
  }

  @Test
  void parsesLiveRetailPatchTxtNegativeMd5Line() throws IOException {
    String manifest = """
        file patch.txt {
        30020917_0 833977 62439499 -1977655372 30020917_0/Direct/patch.txt.slc 372355
        }
        end
        """;

    List<ManifestEntry> entries = ManifestParser.parse(manifest, "W20");
    assertThat(entries).hasSize(1);
    assertThat(entries.getFirst().current().signature().md5FirstWordLe()).isEqualTo(-1977655372);
  }

  @Test
  void rejectsMaliciousPathInManifest() {
    String manifest = """
        file ../escape.dat {
        30260101_0 10 0 1 dl/x.slc 10
        }
        end
        """;

    assertThatThrownBy(() -> ManifestParser.parse(manifest))
        .isInstanceOf(PatchCodecException.class);
  }
}
