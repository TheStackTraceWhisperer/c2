package catalyst.patch.install;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Package-private parser for Microsoft Cabinet ({@code MSCF}) headers, folders, and file entries.
 */
final class CabHeaderParser {

  static final int STREAM_BUFFER = 1 << 20;

  private CabHeaderParser() {}

  record Header(int dataReserve, List<Folder> folders, List<Entry> entries) {}

  record Folder(long offset, int blocks, int compression) {}

  record Entry(String name, long size, long folderOffset, int folder) {}

  static Header parse(SeekableByteChannel channel) throws IOException {
    channel.position(0L);
    InputStream in = new BufferedInputStream(Channels.newInputStream(channel), STREAM_BUFFER);
    byte[] hdr = readExact(in, 36);
    if (hdr[0] != 'M' || hdr[1] != 'S' || hdr[2] != 'C' || hdr[3] != 'F') {
      throw new IOException("Not a valid MSCF cabinet");
    }
    long filesOffset = u32le(hdr, 16);
    int nFolders = u16le(hdr, 26);
    int nFiles = u16le(hdr, 28);
    int flags = u16le(hdr, 30);
    if ((flags & 3) != 0) {
      throw new IOException("Multi-volume cabinets are not supported");
    }
    int folderReserve = 0;
    int dataReserve = 0;
    if ((flags & 4) != 0) {
      byte[] res = readExact(in, 4);
      folderReserve = res[2] & 0xFF;
      dataReserve = res[3] & 0xFF;
      skipExact(in, u16le(res, 0));
    }
    List<Folder> folders = readFolders(in, nFolders, folderReserve);
    channel.position(filesOffset);
    InputStream filesIn = new BufferedInputStream(Channels.newInputStream(channel), STREAM_BUFFER);
    List<Entry> entries = readEntries(filesIn, nFiles);
    return new Header(dataReserve, folders, entries);
  }

  static void skipExact(InputStream in, long bytes) throws IOException {
    long remaining = bytes;
    byte[] sink = new byte[4096];
    while (remaining > 0L) {
      int n = in.read(sink, 0, (int) Math.min(sink.length, remaining));
      if (n < 0) {
        throw new EOFException("Unexpected EOF while skipping " + remaining + " bytes in CAB");
      }
      remaining -= n;
    }
  }

  private static List<Folder> readFolders(InputStream in, int nFolders, int folderReserve)
      throws IOException {
    List<Folder> folders = new ArrayList<>(nFolders);
    for (int i = 0; i < nFolders; i++) {
      byte[] f = readExact(in, 8 + folderReserve);
      int compression = u16le(f, 6) & 0x0F;
      if (compression > 1) {
        throw new IOException("Unsupported CAB compression type: " + compression);
      }
      folders.add(new Folder(u32le(f, 0), u16le(f, 4), compression));
    }
    return folders;
  }

  private static List<Entry> readEntries(InputStream in, int nFiles) throws IOException {
    List<Entry> entries = new ArrayList<>(nFiles);
    for (int i = 0; i < nFiles; i++) {
      byte[] f = readExact(in, 16);
      String name = readCString(in);
      entries.add(new Entry(name, u32le(f, 0), u32le(f, 4), u16le(f, 8)));
    }
    return entries;
  }

  private static byte[] readExact(InputStream in, int len) throws IOException {
    byte[] bytes = in.readNBytes(len);
    if (bytes.length < len) {
      throw new EOFException("Unexpected EOF in CAB header: expected " + len + ", got " + bytes.length);
    }
    return bytes;
  }

  private static String readCString(InputStream in) throws IOException {
    byte[] buf = new byte[256];
    int len = 0;
    while (true) {
      int b = in.read();
      if (b < 0) {
        throw new EOFException("Unexpected EOF reading CAB filename");
      }
      if (b == 0) {
        return new String(buf, 0, len, StandardCharsets.UTF_8);
      }
      if (len == buf.length) {
        buf = Arrays.copyOf(buf, buf.length * 2);
      }
      buf[len++] = (byte) b;
    }
  }

  private static int u16le(byte[] b, int o) {
    return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
  }

  private static long u32le(byte[] b, int o) {
    return ((long) (b[o] & 0xFF))
        | ((long) (b[o + 1] & 0xFF) << 8)
        | ((long) (b[o + 2] & 0xFF) << 16)
        | ((long) (b[o + 3] & 0xFF) << 24);
  }
}
