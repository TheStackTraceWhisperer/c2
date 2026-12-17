package catalyst.patch.install;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SquareEnixCdnDownloaderTest {

  @Test
  void downloadsAndResumesMultiVolumeSetupFromHttpRangeServer(@TempDir Path tempDir)
      throws IOException {
    Map<String, byte[]> payloads = Map.of(
        "FFXIFullSetup_US.part1.exe", "PART1-EXE-PAYLOAD-DATA".getBytes(StandardCharsets.US_ASCII),
        "FFXIFullSetup_US.part2.rar", "PART2-RAR-DATA".getBytes(StandardCharsets.US_ASCII),
        "FFXIFullSetup_US.part3.rar", "PART3-RAR-DATA".getBytes(StandardCharsets.US_ASCII),
        "FFXIFullSetup_US.part4.rar", "PART4-RAR-DATA".getBytes(StandardCharsets.US_ASCII),
        "FFXIFullSetup_US.part5.rar", "PART5-RAR-DATA".getBytes(StandardCharsets.US_ASCII));

    Path dlDir = tempDir.resolve("dl");
    Files.createDirectories(dlDir);
    // Pre-seed completed part5 and partial part1 to test skip + Range resume
    Files.write(dlDir.resolve("FFXIFullSetup_US.part5.rar"), payloads.get("FFXIFullSetup_US.part5.rar"));
    Files.write(
        dlDir.resolve("FFXIFullSetup_US.part1.exe.part"),
        "PART1-EXE".getBytes(StandardCharsets.US_ASCII));

    HttpServer server = startRangeServer(payloads);
    try {
      String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
      List<InstallProgress> updates = new ArrayList<>();
      Path part1 = SquareEnixCdnDownloader.downloadAllVolumes(dlDir, baseUrl, 100L, updates::add);

      assertThat(part1).isEqualTo(dlDir.resolve("FFXIFullSetup_US.part1.exe"));
      for (var entry : payloads.entrySet()) {
        assertThat(Files.readAllBytes(dlDir.resolve(entry.getKey()))).isEqualTo(entry.getValue());
      }
      assertThat(updates).isNotEmpty();
    } finally {
      server.stop(0);
    }
  }

  private static HttpServer startRangeServer(Map<String, byte[]> payloads) throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/", exchange -> {
      String name = exchange.getRequestURI().getPath().replaceFirst("^/", "");
      byte[] data = payloads.get(name);
      if (data == null) {
        exchange.sendResponseHeaders(404, -1);
        exchange.close();
        return;
      }
      String range = exchange.getRequestHeaders().getFirst("Range");
      int start = parseRangeStart(range);
      if (start > 0 && start < data.length) {
        int len = data.length - start;
        exchange.getResponseHeaders().add("Content-Range", "bytes " + start + "-" + (data.length - 1) + "/" + data.length);
        exchange.sendResponseHeaders(206, len);
        try (OutputStream out = exchange.getResponseBody()) {
          out.write(data, start, len);
        }
        return;
      }
      exchange.sendResponseHeaders(200, data.length);
      try (OutputStream out = exchange.getResponseBody()) {
        out.write(data);
      }
    });
    server.start();
    return server;
  }

  private static int parseRangeStart(String header) {
    if (header == null || !header.startsWith("bytes=")) {
      return 0;
    }
    int dash = header.indexOf('-', 6);
    if (dash <= 6) {
      return 0;
    }
    return Integer.parseInt(header.substring(6, dash));
  }
}
