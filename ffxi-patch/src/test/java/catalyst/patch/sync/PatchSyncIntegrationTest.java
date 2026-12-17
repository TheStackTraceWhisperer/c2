package catalyst.patch.sync;

import catalyst.patch.codec.FileSignature;
import catalyst.patch.codec.PatchCodecException;
import catalyst.patch.codec.PatchVerCodec;
import catalyst.patch.protocol.PatchService;
import catalyst.patch.protocol.PatchSession;
import catalyst.patch.protocol.ServerVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.DeflaterOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PatchSyncIntegrationTest {

  private static final String SERVER_VER = "30261102_0";

  @Test
  void freshSyncDownloadsStoredZlibAndMultiChunkFilesAndWritesStamp(@TempDir Path tempDir)
      throws IOException {
    byte[] smallRaw = "hello-ftable".getBytes(StandardCharsets.US_ASCII);
    byte[] largeRaw = new byte[80_000];
    Arrays.fill(largeRaw, (byte) 0x5A);
    byte[] skippedCode = "exe".getBytes(StandardCharsets.US_ASCII);

    byte[] smallPayload = rawPayload(smallRaw);
    byte[] largePayload = rawPayload(largeRaw);
    String manifest = buildManifest(
        fileBlock("FTABLE.DAT", SERVER_VER, smallRaw, "dl/ftable.slc", smallPayload.length),
        fileBlock("ROM/__W20__27/82.DAT", SERVER_VER, largeRaw, "dl/82.slc", largePayload.length),
        fileBlock("polboot.exe", SERVER_VER, skippedCode, "dl/pol.slc", rawPayload(skippedCode).length));

    try (MockPolpServer server = new MockPolpServer(SERVER_VER, manifest)) {
      server.putPayload("dl/ftable.slc", smallPayload);
      server.putPayload("dl/82.slc", largePayload);
      server.putPayload("dl/pol.slc", rawPayload(skippedCode));

      FfxiPatchClient client = new FfxiPatchClient();
      PatchOptions options = PatchOptions.builder().service(server.service()).workers(2).build();
      PatchSyncResult first = client.sync(tempDir, options, PatchProgressListener.NOOP);

      assertThat(first.upToDate()).isFalse();
      assertThat(first.filesApplied()).isEqualTo(2);
      assertThat(first.filesSkipped()).isEqualTo(1);
      assertThat(Files.readAllBytes(tempDir.resolve("FTABLE.DAT"))).isEqualTo(smallRaw);
      assertThat(Files.readAllBytes(tempDir.resolve("ROM/27/82.DAT"))).isEqualTo(largeRaw);
      assertThat(Files.exists(tempDir.resolve("polboot.exe"))).isFalse();
      assertThat(PatchStampStore.readAppliedVersion(tempDir, PatchService.GAME)).contains(SERVER_VER);

      byte[] patchVer = Files.readAllBytes(tempDir.resolve(PatchStampStore.RETAIL_PATCH_VER_FILE));
      assertThat(PatchVerCodec.decode(patchVer, PatchVerCodec.TITLE_GAME, null)).contains(SERVER_VER);

      // Second sync short-circuits on matching version without fetching manifest
      PatchSyncResult second = client.sync(tempDir, options, PatchProgressListener.NOOP);
      assertThat(second.upToDate()).isTrue();
      assertThat(server.manifestRequests()).isEqualTo(1);
    }
  }

  @Test
  void unknownVersionRetriesBlankAndDeltaUpgradeWorks(@TempDir Path tempDir) throws IOException {
    byte[] v1 = "version-one-data".getBytes(StandardCharsets.US_ASCII);
    byte[] v2 = "version-two-data!!".getBytes(StandardCharsets.US_ASCII);
    byte[] delta = buildFullCopyDelta(v2);
    byte[] directV2 = zlibPayload(v2);

    Files.createDirectories(tempDir.resolve("ROM/0"));
    Files.write(tempDir.resolve("ROM/0/0.DAT"), v1);

    String manifest = """
        file ROM/0/0.DAT {
        30261001_0 %d %d %s dl/v1.slc %d
        %s %d %d %s dl/v2.slc %d dl/v2.olc %d
        }
        end
        """.formatted(
        v1.length, FileSignature.of(v1).signedByteSum(), FileSignature.of(v1).formatManifestMd5(), 100,
        SERVER_VER, v2.length, FileSignature.of(v2).signedByteSum(),
        FileSignature.of(v2).formatManifestMd5(), directV2.length + 50, delta.length);

    try (MockPolpServer server = new MockPolpServer(SERVER_VER, manifest)) {
      server.setUnknownTriggerVersion("STALE_UNKNOWN");
      server.putPayload("dl/v2.olc", delta);

      try (PatchSession session = new PatchSession(server.service(), PatchSession.DEFAULT_TIMEOUT)) {
        ServerVersion ver = session.checkVersion("STALE_UNKNOWN");
        assertThat(ver.version()).isEqualTo(SERVER_VER);
        assertThat(server.versionRequests()).isEqualTo(2);
      }

      PatchOptions options = PatchOptions.builder()
          .service(server.service())
          .forceFullScan(true)
          .build();
      PatchSyncResult result = new FfxiPatchClient().sync(tempDir, options, PatchProgressListener.NOOP);
      assertThat(result.filesApplied()).isEqualTo(1);
      assertThat(result.bytesDownloaded()).isEqualTo(delta.length);
      assertThat(Files.readAllBytes(tempDir.resolve("ROM/0/0.DAT"))).isEqualTo(v2);
    }
  }

  @Test
  void stagedTmp2ResumesWithoutRedownloadAndCorruptDownloadAborts(@TempDir Path tempDir)
      throws IOException {
    byte[] good = "already-staged".getBytes(StandardCharsets.US_ASCII);
    byte[] bad = "corrupt".getBytes(StandardCharsets.US_ASCII);
    Path stagedDir = Files.createDirectories(tempDir.resolve("staged"));
    Files.write(stagedDir.resolve("GOOD.DAT.tmp2"), good);

    String manifest = buildManifest(
        fileBlock("GOOD.DAT", SERVER_VER, good, "dl/good.slc", 999));

    try (MockPolpServer server = new MockPolpServer(SERVER_VER, manifest)) {
      PatchOptions opts = PatchOptions.builder().service(server.service()).build();
      PatchSyncResult res = new FfxiPatchClient().sync(stagedDir, opts, PatchProgressListener.NOOP);
      assertThat(res.filesApplied()).isEqualTo(1);
      assertThat(res.bytesDownloaded()).isEqualTo(0L);
      assertThat(Files.readAllBytes(stagedDir.resolve("GOOD.DAT"))).isEqualTo(good);
    }

    Path corruptDir = Files.createDirectories(tempDir.resolve("corrupt"));
    byte[] wrongPayload = rawPayload(bad);
    String corruptManifest = buildManifest(
        fileBlock("BAD.DAT", SERVER_VER, good, "dl/bad.slc", wrongPayload.length));
    try (MockPolpServer server = new MockPolpServer(SERVER_VER, corruptManifest)) {
      server.putPayload("dl/bad.slc", wrongPayload);
      PatchOptions opts = PatchOptions.builder().service(server.service()).build();
      assertThatThrownBy(() -> new FfxiPatchClient().sync(corruptDir, opts, PatchProgressListener.NOOP))
          .isInstanceOf(PatchCodecException.class)
          .hasMessageContaining("Signature mismatch");
      assertThat(Files.exists(corruptDir.resolve("BAD.DAT"))).isFalse();
    }
  }

  @Test
  void fetchOneAndFilteredSyncDoNotAdvancePatchVer(@TempDir Path tempDir) throws IOException {
    byte[] content = "single-rom".getBytes(StandardCharsets.US_ASCII);
    byte[] payload = zlibPayload(content);
    String manifest = buildManifest(
        fileBlock("ROM/1/31.DAT", SERVER_VER, content, "dl/31.slc", payload.length));

    try (MockPolpServer server = new MockPolpServer(SERVER_VER, manifest)) {
      server.putPayload("dl/31.slc", payload);
      FfxiPatchClient client = new FfxiPatchClient();

      PatchOptions filtered = PatchOptions.builder()
          .service(server.service())
          .pathFilter(p -> p.startsWith("ROM/1/"))
          .build();
      client.sync(tempDir, filtered, PatchProgressListener.NOOP);
      assertThat(Files.exists(tempDir.resolve(PatchStampStore.RETAIL_PATCH_VER_FILE))).isFalse();

      Path fetched = client.fetchOne(
          tempDir, "ROM/1/31.DAT", PatchOptions.builder().service(server.service()).build());
      assertThat(Files.readAllBytes(fetched)).isEqualTo(content);
    }
  }

  private static byte[] rawPayload(byte[] data) {
    byte[] out = new byte[1 + data.length];
    out[0] = 1;
    System.arraycopy(data, 0, out, 1, data.length);
    return out;
  }

  private static byte[] zlibPayload(byte[] data) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(3);
    try (DeflaterOutputStream def = new DeflaterOutputStream(out)) {
      def.write(data);
    }
    return out.toByteArray();
  }

  private static byte[] buildFullCopyDelta(byte[] targetBytes) {
    SlcTestEncoder enc = new SlcTestEncoder();
    for (byte b : targetBytes) {
      enc.writeBit(0);
      enc.writeBits(b & 0xFF, 8);
    }
    return enc.finish();
  }

  private static String fileBlock(
      String path, String stamp, byte[] raw, String dlPath, int dlSize) {
    FileSignature sig = FileSignature.of(raw);
    return """
        file %s {
        %s %d %d %s %s %d
        }
        """.formatted(path, stamp, sig.length(), sig.signedByteSum(), sig.formatManifestMd5(),
        dlPath, dlSize);
  }

  private static String buildManifest(String... blocks) {
    return String.join("", blocks) + "end\n";
  }
}
