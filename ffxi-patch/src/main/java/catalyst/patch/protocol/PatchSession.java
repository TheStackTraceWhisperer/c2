package catalyst.patch.protocol;

import catalyst.patch.codec.PatchCodecException;
import catalyst.patch.codec.SlcDecoder;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

/**
 * Single TCP session to a PlayOnline POLP patch server supporting version checks,
 * manifest retrieval, and 64 KiB chunked file downloads.
 */
@Slf4j
public final class PatchSession implements AutoCloseable {

  public static final int CHUNK_SIZE = PolpMessageCodec.CHUNK_SIZE;
  public static final Duration KEEPALIVE_IDLE = Duration.ofSeconds(60);
  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

  private static final int MANIFEST_STATUS_OK = 2;

  private final PatchService service;
  private final Socket socket;
  private final InputStream in;
  private final OutputStream out;
  private Instant lastIo;

  public PatchSession(PatchService service, Duration timeout) throws IOException {
    this.service = service;
    this.socket = new Socket();
    int timeoutMs = (int) Math.clamp(timeout.toMillis(), 100L, Integer.MAX_VALUE);
    try {
      this.socket.connect(new InetSocketAddress(service.host(), service.port()), timeoutMs);
      this.socket.setSoTimeout(timeoutMs);
      this.socket.setTcpNoDelay(true);
      this.in = new BufferedInputStream(this.socket.getInputStream());
      this.out = this.socket.getOutputStream();
      this.lastIo = Instant.now();
    } catch (IOException ex) {
      this.socket.close();
      throw ex;
    }
  }

  public static PatchSession openWithFallback(
      PatchService primary, @Nullable String preferredHost, Duration timeout) throws IOException {
    if (preferredHost != null && !preferredHost.isBlank() && !preferredHost.equals(primary.host())) {
      try {
        return new PatchSession(primary.withEndpoint(preferredHost, primary.port()), timeout);
      } catch (IOException ex) {
        log.debug("Preferred patch host {}:{} failed ({}); falling back to {}",
            preferredHost, primary.port(), ex.getMessage(), primary.host());
      }
    }
    return new PatchSession(primary, timeout);
  }

  public ServerVersion checkVersion(@Nullable String appliedVersion) throws IOException {
    ServerVersion reply = checkVersionOnce(appliedVersion);
    if (reply.isUnknown() && appliedVersion != null && !appliedVersion.isBlank()) {
      return checkVersionOnce("");
    }
    return reply;
  }

  public String fetchManifest() throws IOException {
    maybeKeepAlive();
    sendFrame(PolpFrameKind.HELLO, service.tags());
    PolpFrame reply = expectFrame(PolpFrameKind.MANIFEST, "manifest");
    byte[] body = reply.body();
    if (body.length < 1 || (body[0] & 0xFF) != MANIFEST_STATUS_OK) {
      int status = body.length > 0 ? (body[0] & 0xFF) : -1;
      throw new PatchCodecException("Unexpected manifest reply status: " + status);
    }
    byte[] decoded = SlcDecoder.decode(body, 1, body.length - 1);
    return new String(decoded, StandardCharsets.UTF_8);
  }

  public byte[] fetchFile(String remotePath, long expectedCompressedSize) throws IOException {
    if (expectedCompressedSize < 0 || expectedCompressedSize > Integer.MAX_VALUE) {
      throw new PatchCodecException("Invalid expected file size: " + expectedCompressedSize);
    }
    maybeKeepAlive();
    int total = (int) expectedCompressedSize;
    byte[] buffer = new byte[total];
    byte[] pathBytes = remotePath.getBytes(StandardCharsets.UTF_8);
    int offset = 0;
    while (offset < total) {
      int reqLen = Math.min(CHUNK_SIZE, total - offset);
      byte[] req = PolpMessageCodec.encodeFileRequest(service, pathBytes, offset, reqLen);
      sendFrame(PolpFrameKind.FILE_REQUEST, req);
      byte[] chunk = PolpMessageCodec.parseChunkReply(
          expectFrame(PolpFrameKind.FILE_CHUNK, remotePath), offset, remotePath);
      if (offset + chunk.length > total) {
        throw new PatchCodecException("Server sent excess data for " + remotePath);
      }
      System.arraycopy(chunk, 0, buffer, offset, chunk.length);
      offset += chunk.length;
    }
    return buffer;
  }

  @Override
  public void close() throws IOException {
    socket.close();
  }

  private ServerVersion checkVersionOnce(@Nullable String appliedVersion) throws IOException {
    sendFrame(PolpFrameKind.VERSION, PolpMessageCodec.encodeVersionRequest(service, appliedVersion));
    PolpFrame reply = expectFrame(PolpFrameKind.VERSION_REPLY, "version check");
    return PolpMessageCodec.parseVersionReply(reply.body());
  }

  private void maybeKeepAlive() throws IOException {
    if (Duration.between(lastIo, Instant.now()).compareTo(KEEPALIVE_IDLE) > 0) {
      checkVersionOnce("");
    }
  }

  private void sendFrame(int kind, byte[] body) throws IOException {
    out.write(PolpFrameCodec.encode(kind, body));
    out.flush();
    lastIo = Instant.now();
  }

  private PolpFrame expectFrame(int expectedKind, String context) throws IOException {
    PolpFrame frame = PolpFrameCodec.readFrame(in);
    lastIo = Instant.now();
    if (frame.kind() == PolpFrameKind.REJECT) {
      throw new PatchCodecException("Patch server rejected request for " + context);
    }
    if (frame.kind() != expectedKind) {
      throw new PatchCodecException(
          "Unexpected POLP frame kind " + frame.kind() + " (expected " + expectedKind + ")");
    }
    return frame;
  }
}
