package catalyst.patch.sync;

import catalyst.patch.protocol.PolpFrame;
import catalyst.patch.protocol.PolpFrameCodec;
import catalyst.patch.protocol.PolpFrameKind;
import catalyst.patch.protocol.PatchService;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ephemeral local POLP TCP patch server for integration tests.
 */
public final class MockPolpServer implements AutoCloseable {

  private final ServerSocket serverSocket;
  private final String serverVersion;
  private final String manifestText;
  private final Map<String, byte[]> payloads = new ConcurrentHashMap<>();
  private final AtomicInteger versionRequests = new AtomicInteger(0);
  private final AtomicInteger manifestRequests = new AtomicInteger(0);
  private volatile String unknownTriggerVersion = "UNKNOWN_STAMP";

  public MockPolpServer(String serverVersion, String manifestText) throws IOException {
    this.serverVersion = serverVersion;
    this.manifestText = manifestText;
    this.serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    Thread acceptThread = new Thread(this::acceptLoop, "mock-polp-accept");
    acceptThread.setDaemon(true);
    acceptThread.start();
  }

  int port() {
    return serverSocket.getLocalPort();
  }

  public PatchService service() {
    return PatchService.GAME.withEndpoint("127.0.0.1", port());
  }

  public void putPayload(String remotePath, byte[] compressedPayload) {
    payloads.put(remotePath, compressedPayload);
  }

  void setUnknownTriggerVersion(String trigger) {
    this.unknownTriggerVersion = trigger;
  }

  int manifestRequests() {
    return manifestRequests.get();
  }

  int versionRequests() {
    return versionRequests.get();
  }

  private void acceptLoop() {
    while (!serverSocket.isClosed()) {
      try {
        Socket client = serverSocket.accept();
        Thread worker = new Thread(() -> serveClient(client), "mock-polp-client");
        worker.setDaemon(true);
        worker.start();
      } catch (IOException ignored) {
        return;
      }
    }
  }

  private void serveClient(Socket socket) {
    try (socket;
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream()) {
      while (true) {
        PolpFrame frame = PolpFrameCodec.readFrame(in);
        handleFrame(frame, out);
      }
    } catch (EOFException ignored) {
      // Client closed connection cleanly
    } catch (IOException ignored) {
      // Socket closed during shutdown
    }
  }

  private void handleFrame(PolpFrame frame, OutputStream out) throws IOException {
    switch (frame.kind()) {
      case PolpFrameKind.VERSION -> sendVersionReply(frame.body(), out);
      case PolpFrameKind.HELLO -> sendManifestReply(out);
      case PolpFrameKind.FILE_REQUEST -> sendFileChunk(frame.body(), out);
      default -> writeFrame(out, PolpFrameKind.REJECT, new byte[0]);
    }
  }

  private void sendVersionReply(byte[] reqBody, OutputStream out) throws IOException {
    versionRequests.incrementAndGet();
    String clientVer = readCString(reqBody, 8, reqBody.length - 8);
    boolean sendUnknown = !clientVer.isEmpty() && clientVer.equals(unknownTriggerVersion);
    String label = sendUnknown ? "unknown" : "registered";
    String replyVer = sendUnknown ? "" : serverVersion;
    byte[] verBytes = (replyVer + "\0").getBytes(StandardCharsets.UTF_8);

    byte[] body = new byte[76 + verBytes.length];
    writeLe32(body, 0, 1);
    writeLe32(body, 4, 0);
    byte[] info = (label + "\0" + "127.0.0.1\0" + "11800\0").getBytes(StandardCharsets.UTF_8);
    System.arraycopy(info, 0, body, 8, Math.min(info.length, 64));
    writeLe32(body, 72, verBytes.length);
    System.arraycopy(verBytes, 0, body, 76, verBytes.length);
    writeFrame(out, PolpFrameKind.VERSION_REPLY, body);
  }

  private void sendManifestReply(OutputStream out) throws IOException {
    manifestRequests.incrementAndGet();
    byte[] compressed = SlcTestEncoder.encodeSlcLiterals(manifestText.getBytes(StandardCharsets.UTF_8));
    byte[] body = new byte[1 + compressed.length];
    body[0] = 2;
    System.arraycopy(compressed, 0, body, 1, compressed.length);
    writeFrame(out, PolpFrameKind.MANIFEST, body);
  }

  private void sendFileChunk(byte[] reqBody, OutputStream out) throws IOException {
    int offset = readLe32(reqBody, 0);
    int len = readLe32(reqBody, 4);
    String remotePath = readCString(reqBody, 20, reqBody.length - 20);
    byte[] data = payloads.get(remotePath);
    if (data == null || offset < 0 || offset >= data.length) {
      writeFrame(out, PolpFrameKind.REJECT, new byte[0]);
      return;
    }
    int sliceLen = Math.min(len, data.length - offset);
    byte[] body = new byte[12 + sliceLen];
    writeLe32(body, 0, offset);
    writeLe32(body, 4, sliceLen);
    writeLe32(body, 8, 0);
    System.arraycopy(data, offset, body, 12, sliceLen);
    writeFrame(out, PolpFrameKind.FILE_CHUNK, body);
  }

  private static void writeFrame(OutputStream out, int kind, byte[] body) throws IOException {
    out.write(PolpFrameCodec.encode(kind, body));
    out.flush();
  }

  private static String readCString(byte[] data, int off, int maxLen) {
    int end = off;
    int limit = Math.min(data.length, off + maxLen);
    while (end < limit && data[end] != 0) {
      end++;
    }
    return new String(Arrays.copyOfRange(data, off, end), StandardCharsets.UTF_8);
  }

  private static int readLe32(byte[] data, int offset) {
    return (data[offset] & 0xFF)
        | ((data[offset + 1] & 0xFF) << 8)
        | ((data[offset + 2] & 0xFF) << 16)
        | ((data[offset + 3] & 0xFF) << 24);
  }

  private static void writeLe32(byte[] data, int offset, int value) {
    data[offset] = (byte) value;
    data[offset + 1] = (byte) (value >>> 8);
    data[offset + 2] = (byte) (value >>> 16);
    data[offset + 3] = (byte) (value >>> 24);
  }

  @Override
  public void close() throws IOException {
    serverSocket.close();
  }
}
