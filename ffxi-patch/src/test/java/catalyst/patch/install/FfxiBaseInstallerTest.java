package catalyst.patch.install;

import catalyst.patch.codec.FileSignature;
import catalyst.patch.sync.MockPolpServer;
import catalyst.patch.sync.PatchOptions;
import catalyst.patch.sync.PatchStampStore;
import catalyst.patch.sync.PatchSyncResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FfxiBaseInstallerTest {

  private static final String SERVER_VER = "30261204_0";

  @Test
  void extractsMsiAndCabThenPatchesAndImportsExistingFolder(@TempDir Path tempDir)
      throws IOException {
    byte[] vtable = "vtable-base".getBytes(StandardCharsets.US_ASCII);
    byte[] dllOld = "dll-old".getBytes(StandardCharsets.US_ASCII);
    byte[] dllNew = "dll-new".getBytes(StandardCharsets.US_ASCII);
    byte[] rom = "zone-base".getBytes(StandardCharsets.US_ASCII);

    Path pkgRoot = tempDir.resolve("pkg/FFXIFullSetup_US/FINAL_FANTASY_XI");
    Files.createDirectories(pkgRoot);

    byte[] cab = buildCabBytes(vtable, dllOld, rom);
    Files.write(pkgRoot.resolve("Data1.cab"), cab);

    byte[] msi = SyntheticInstallFixtures.buildMinimalMsi(
        Map.of("INSTALL_ME", "1"),
        List.of(
            new SyntheticInstallFixtures.MsiSpecFile("k_vtable", "VTABLE.DAT", "DIR_FF11", ".", vtable),
            new SyntheticInstallFixtures.MsiSpecFile("k_dll", "FFXiMain.dll", "DIR_FF11", ".", dllOld),
            new SyntheticInstallFixtures.MsiSpecFile("k_rom", "31.DAT", "DIR_ROM_1", "ROM", rom)),
        "Data1.cab",
        new byte[0]);
    Files.write(pkgRoot.resolve("FINAL_FANTASY_XI.msi"), msi);

    Path dest = tempDir.resolve("installed");
    FfxiBaseInstaller installer = new FfxiBaseInstaller();
    assertThat(FfxiBaseInstaller.isInstalled(dest)).isFalse();

    installer.installFromLocalArchive(
        tempDir.resolve("pkg/FFXIFullSetup_US"), dest, true, false, InstallProgressListener.NOOP);

    assertThat(Files.readAllBytes(dest.resolve("VTABLE.DAT"))).isEqualTo(vtable);
    assertThat(Files.readAllBytes(dest.resolve("ROM/31.DAT"))).isEqualTo(rom);

    byte[] dllPayload = rawPayload(dllNew);
    FileSignature sig = FileSignature.of(dllNew);
    String manifest = """
        file FFXiMain.dll {
        %s %d %d %s dl/ffximain.slc %d
        }
        end
        """.formatted(SERVER_VER, sig.length(), sig.signedByteSum(), sig.formatManifestMd5(), dllPayload.length);

    try (MockPolpServer server = new MockPolpServer(SERVER_VER, manifest)) {
      server.putPayload("dl/ffximain.slc", dllPayload);
      PatchOptions opts = PatchOptions.builder().service(server.service()).includeFfxiMain(true).build();
      PatchSyncResult res = installer.updateExisting(dest, opts, InstallProgressListener.NOOP);

      assertThat(res.filesApplied()).isEqualTo(1);
      assertThat(Files.readAllBytes(dest.resolve("FFXiMain.dll"))).isEqualTo(dllNew);
      assertThat(FfxiBaseInstaller.isInstalled(dest)).isTrue();
      assertThat(PatchStampStore.readAppliedVersion(dest, server.service())).contains(SERVER_VER);

      // Test importing from a nested Windows-style PlayOnline/SquareEnix/FINAL FANTASY XI directory
      Path legacyRoot = tempDir.resolve("legacy");
      Path nestedFfxi = legacyRoot.resolve("PlayOnline/SquareEnix/FINAL FANTASY XI");
      Files.createDirectories(nestedFfxi);
      Files.write(nestedFfxi.resolve("VTABLE.DAT"), vtable);
      Files.write(nestedFfxi.resolve("FFXiMain.dll"), dllNew);

      Path importedDest = tempDir.resolve("imported");
      PatchSyncResult importRes = installer.importExistingAndPatch(
          legacyRoot, importedDest, opts, InstallProgressListener.NOOP);
      assertThat(importRes.serverVersion()).isEqualTo(SERVER_VER);
      assertThat(FfxiBaseInstaller.isInstalled(importedDest)).isTrue();
    }
  }

  private static byte[] buildCabBytes(byte[] vtable, byte[] dllOld, byte[] rom) throws IOException {
    byte[] combined = new byte[vtable.length + dllOld.length + rom.length];
    System.arraycopy(vtable, 0, combined, 0, vtable.length);
    System.arraycopy(dllOld, 0, combined, vtable.length, dllOld.length);
    System.arraycopy(rom, 0, combined, vtable.length + dllOld.length, rom.length);
    return SyntheticInstallFixtures.buildMszipCab(
        List.of(combined),
        List.of(
            new SyntheticInstallFixtures.CabSpecEntry("k_vtable", vtable, 0, vtable.length),
            new SyntheticInstallFixtures.CabSpecEntry("k_dll", dllOld, vtable.length, dllOld.length),
            new SyntheticInstallFixtures.CabSpecEntry("k_rom", rom, vtable.length + dllOld.length, rom.length)));
  }

  private static byte[] rawPayload(byte[] data) {
    byte[] out = new byte[1 + data.length];
    out[0] = 1;
    System.arraycopy(data, 0, out, 1, data.length);
    return out;
  }
}
