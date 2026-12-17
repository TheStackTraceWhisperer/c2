package catalyst.patch.install;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

/**
 * Resumable HTTP downloader for Square Enix's public multi-volume FFXI installer
 * ({@code FFXIFullSetup_US.part1.exe} through {@code part5.rar}).
 */
public final class SquareEnixCdnDownloader {

  public static final String DEFAULT_CDN_BASE = "https://gdl.square-enix.com/ffxi/download/us";
  public static final int VOLUME_COUNT = 5;
  public static final long ESTIMATED_TOTAL_BYTES = 7_734_210_712L;

  private static final int BUFFER_BYTES = 64 * 1024;
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(30);
  private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(5);

  private SquareEnixCdnDownloader() {}

  public static String volumeFileName(int index) {
    if (index < 1 || index > VOLUME_COUNT) {
      throw new IllegalArgumentException("Volume index must be 1.." + VOLUME_COUNT + ": " + index);
    }
    return index == 1 ? "FFXIFullSetup_US.part1.exe" : "FFXIFullSetup_US.part" + index + ".rar";
  }

  public static Path downloadAllVolumes(Path downloadDir, InstallProgressListener listener)
      throws IOException {
    return downloadAllVolumes(downloadDir, DEFAULT_CDN_BASE, ESTIMATED_TOTAL_BYTES, listener);
  }

  public static Path downloadAllVolumes(
      Path downloadDir, String cdnBaseUrl, long totalHintBytes, InstallProgressListener listener)
      throws IOException {
    Files.createDirectories(downloadDir);
    String base = cdnBaseUrl.endsWith("/")
        ? cdnBaseUrl.substring(0, cdnBaseUrl.length() - 1)
        : cdnBaseUrl;
    long bytesBefore = 0L;
    try (HttpClient client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(CONNECT_TIMEOUT)
        .build()) {
      for (int i = 1; i <= VOLUME_COUNT; i++) {
        String name = volumeFileName(i);
        Path target = downloadDir.resolve(name);
        if (Files.isRegularFile(target) && Files.size(target) > 0) {
          bytesBefore += Files.size(target);
          listener.onProgress(new InstallProgress(
              volumePhase(i), bytesBefore, Math.max(totalHintBytes, bytesBefore)));
          continue;
        }
        String url = base + "/" + name;
        bytesBefore += downloadOne(client, url, target, i, bytesBefore, totalHintBytes, listener);
      }
    }
    return downloadDir.resolve(volumeFileName(1));
  }

  private static long downloadOne(
      HttpClient client,
      String url,
      Path target,
      int index,
      long bytesBefore,
      long totalHintBytes,
      InstallProgressListener listener)
      throws IOException {
    Path part = downloadPartPath(target);
    long existing = Files.isRegularFile(part) ? Files.size(part) : 0L;
    HttpResponse<InputStream> response = sendGet(client, url, existing);
    try (InputStream body = response.body()) {
      int status = response.statusCode();
      if (status == 416 && existing > 0) {
        InstallFileOps.moveReplacing(part, target);
        return Files.size(target);
      }
      boolean resume = isResumeResponse(status, existing, url);
      long startOffset = resume ? existing : 0L;
      writePart(body, part, resume, index, bytesBefore + startOffset, totalHintBytes, listener);
      InstallFileOps.moveReplacing(part, target);
      return Files.size(target);
    }
  }

  private static HttpResponse<InputStream> sendGet(HttpClient client, String url, long existing)
      throws IOException {
    HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
        .timeout(REQUEST_TIMEOUT)
        .GET();
    if (existing > 0) {
      req.header("Range", "bytes=" + existing + "-");
    }
    try {
      return client.send(req.build(), HttpResponse.BodyHandlers.ofInputStream());
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while downloading " + url, ex);
    }
  }

  private static boolean isResumeResponse(int status, long existing, String url)
      throws IOException {
    if (status == 206 && existing > 0) {
      return true;
    }
    if (status >= 200 && status < 300) {
      return false;
    }
    throw new IOException("Unexpected HTTP status " + status + " downloading " + url);
  }

  private static void writePart(
      InputStream body,
      Path part,
      boolean append,
      int index,
      long startDone,
      long totalHintBytes,
      InstallProgressListener listener)
      throws IOException {
    StandardOpenOption[] openOpts = append
        ? new StandardOpenOption[] {StandardOpenOption.CREATE, StandardOpenOption.APPEND}
        : new StandardOpenOption[] {
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE};
    String phase = volumePhase(index);
    byte[] buf = new byte[BUFFER_BYTES];
    long written = 0L;
    try (OutputStream out = Files.newOutputStream(part, openOpts)) {
      int read;
      while ((read = body.read(buf)) >= 0) {
        if (Thread.currentThread().isInterrupted()) {
          throw new IOException("Download cancelled");
        }
        out.write(buf, 0, read);
        written += read;
        long done = startDone + written;
        listener.onProgress(new InstallProgress(phase, done, Math.max(totalHintBytes, done)));
      }
    }
  }

  private static Path downloadPartPath(Path target) {
    Path fileName = target.getFileName();
    String name = (fileName != null ? fileName.toString() : "download") + ".part";
    return target.resolveSibling(name);
  }

  private static String volumePhase(int index) {
    return "Downloading from Square Enix (part " + index + " of " + VOLUME_COUNT + ")";
  }
}
