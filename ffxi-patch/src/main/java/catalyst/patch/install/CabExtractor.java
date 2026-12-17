package catalyst.patch.install;

import catalyst.patch.codec.FileSignature;
import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.LongConsumer;

/**
 * Sequential Microsoft Cabinet ({@code .cab}) extractor handling Stored and MSZIP folders,
 * WiX duplicate shared-byte entries, and streaming MD5 calculation.
 */
public final class CabExtractor {

  private static final int IO_BUFFER = 64 * 1024;

  private CabExtractor() {}

  public record ExtractedFile(String key, Path path, byte[] md5) {
    public ExtractedFile {
      md5 = Arrays.copyOf(md5, md5.length);
    }

    @Override
    public byte[] md5() {
      return Arrays.copyOf(md5, md5.length);
    }
  }

  public static List<ExtractedFile> extractAll(
      Path cabPath,
      Function<String, @Nullable Path> destinationFor,
      LongConsumer onBytesWritten)
      throws IOException {
    try (RandomAccessFile raf = new RandomAccessFile(cabPath.toFile(), "r");
        SeekableByteChannel channel = raf.getChannel()) {
      return extractChannel(channel, destinationFor, onBytesWritten);
    }
  }

  public static List<ExtractedFile> extractBytes(
      byte[] cabBytes,
      Function<String, @Nullable Path> destinationFor,
      LongConsumer onBytesWritten)
      throws IOException {
    try (SeekableByteChannel channel = new ByteArraySeekableChannel(cabBytes)) {
      return extractChannel(channel, destinationFor, onBytesWritten);
    }
  }

  private static List<ExtractedFile> extractChannel(
      SeekableByteChannel channel,
      Function<String, @Nullable Path> destinationFor,
      LongConsumer onBytesWritten)
      throws IOException {
    CabHeaderParser.Header header = CabHeaderParser.parse(channel);
    List<ExtractedFile> done = new ArrayList<>();
    byte[] buffer = new byte[IO_BUFFER];
    for (int f = 0; f < header.folders().size(); f++) {
      extractFolder(channel, header, f, destinationFor, onBytesWritten, buffer, done);
    }
    return done;
  }

  private static void extractFolder(
      SeekableByteChannel channel,
      CabHeaderParser.Header header,
      int folderIndex,
      Function<String, @Nullable Path> destinationFor,
      LongConsumer onBytesWritten,
      byte[] buffer,
      List<ExtractedFile> done)
      throws IOException {
    CabHeaderParser.Folder folder = header.folders().get(folderIndex);
    List<CabHeaderParser.Entry> files = header.entries().stream()
        .filter(e -> e.folder() == folderIndex)
        .sorted(Comparator.comparingLong(CabHeaderParser.Entry::folderOffset))
        .toList();
    if (files.isEmpty()) {
      return;
    }
    List<@Nullable Path> dests = new ArrayList<>(files.size());
    Map<SpanKey, Path> firstWanted = new HashMap<>();
    for (CabHeaderParser.Entry e : files) {
      Path dest = destinationFor.apply(e.name());
      dests.add(dest);
      if (dest != null) {
        firstWanted.putIfAbsent(new SpanKey(e.folderOffset(), e.size()), dest);
      }
    }

    channel.position(folder.offset());
    InputStream raw = new BufferedInputStream(
        Channels.newInputStream(channel), CabHeaderParser.STREAM_BUFFER);
    try (CabFolderStream folderStream = new CabFolderStream(
        raw, folder.blocks(), header.dataReserve(), folder.compression())) {
      streamFolderEntries(
          folderStream, files, dests, firstWanted, onBytesWritten, buffer, done);
    }
  }

  private static void streamFolderEntries(
      CabFolderStream stream,
      List<CabHeaderParser.Entry> files,
      List<@Nullable Path> dests,
      Map<SpanKey, Path> firstWanted,
      LongConsumer onBytesWritten,
      byte[] buffer,
      List<ExtractedFile> done)
      throws IOException {
    long at = 0L;
    Map<SpanKey, @Nullable StoredFile> stored = new HashMap<>();
    for (int i = 0; i < files.size(); i++) {
      CabHeaderParser.Entry entry = files.get(i);
      Path dest = dests.get(i);
      SpanKey key = new SpanKey(entry.folderOffset(), entry.size());
      if (entry.folderOffset() < at) {
        if (!stored.containsKey(key)) {
          throw new IOException("CAB entry overlaps another file: " + entry.name());
        }
        copyDuplicateEntry(entry, dest, stored.get(key), onBytesWritten, done);
        continue;
      }
      CabHeaderParser.skipExact(stream, entry.folderOffset() - at);
      at = entry.folderOffset() + entry.size();
      Path target = dest != null ? dest : firstWanted.get(key);
      if (target == null) {
        CabHeaderParser.skipExact(stream, entry.size());
        stored.put(key, null);
        continue;
      }
      byte[] md5 = writeStreamedEntry(stream, entry, target, buffer, onBytesWritten);
      stored.put(key, new StoredFile(target, md5));
      if (dest != null) {
        done.add(new ExtractedFile(entry.name(), target, md5));
      }
    }
  }

  private static void copyDuplicateEntry(
      CabHeaderParser.Entry entry,
      @Nullable Path dest,
      @Nullable StoredFile source,
      LongConsumer onBytesWritten,
      List<ExtractedFile> done)
      throws IOException {
    if (dest == null || source == null) {
      return;
    }
    if (!dest.equals(source.path())) {
      InstallFileOps.ensureParentDirectories(dest);
      Files.copy(source.path(), dest, StandardCopyOption.REPLACE_EXISTING);
      onBytesWritten.accept(entry.size());
    }
    done.add(new ExtractedFile(entry.name(), dest, source.md5()));
  }

  private static byte[] writeStreamedEntry(
      CabFolderStream stream,
      CabHeaderParser.Entry entry,
      Path target,
      byte[] buffer,
      LongConsumer onBytesWritten)
      throws IOException {
    InstallFileOps.ensureParentDirectories(target);
    MessageDigest md5 = FileSignature.newMd5();
    long remaining = entry.size();
    try (OutputStream out = new BufferedOutputStream(
        Files.newOutputStream(target), CabHeaderParser.STREAM_BUFFER)) {
      while (remaining > 0L) {
        int want = (int) Math.min(buffer.length, remaining);
        int read = stream.read(buffer, 0, want);
        if (read < 0) {
          throw new EOFException(
              entry.name() + ": cabinet ended with " + remaining + " bytes remaining");
        }
        md5.update(buffer, 0, read);
        out.write(buffer, 0, read);
        remaining -= read;
        onBytesWritten.accept(read);
      }
    }
    return md5.digest();
  }

  private record SpanKey(long offset, long size) {}

  private record StoredFile(Path path, byte[] md5) {}

  private static final class ByteArraySeekableChannel implements SeekableByteChannel {
    private final byte[] data;
    private int position;
    private boolean open = true;

    ByteArraySeekableChannel(byte[] data) {
      this.data = data;
    }

    @Override
    public int read(ByteBuffer dst) {
      if (position >= data.length) {
        return -1;
      }
      int copy = Math.min(dst.remaining(), data.length - position);
      dst.put(data, position, copy);
      position += copy;
      return copy;
    }

    @Override
    public int write(ByteBuffer src) throws IOException {
      throw new IOException("Read-only channel");
    }

    @Override
    public long position() {
      return position;
    }

    @Override
    public SeekableByteChannel position(long newPosition) {
      this.position = (int) Math.max(0L, Math.min(newPosition, data.length));
      return this;
    }

    @Override
    public long size() {
      return data.length;
    }

    @Override
    public SeekableByteChannel truncate(long size) throws IOException {
      throw new IOException("Read-only channel");
    }

    @Override
    public boolean isOpen() {
      return open;
    }

    @Override
    public void close() {
      open = false;
    }
  }
}
