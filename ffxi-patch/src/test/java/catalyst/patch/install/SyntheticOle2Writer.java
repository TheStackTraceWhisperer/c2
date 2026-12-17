package catalyst.patch.install;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Package-private test builder encoding an OLE2 CFB container from a map of named streams.
 */
final class SyntheticOle2Writer {

  private SyntheticOle2Writer() {}

  static byte[] writeCfb(Map<String, byte[]> streams) {
    ByteArrayOutputStream miniStream = new ByteArrayOutputStream();
    List<Integer> miniFat = new ArrayList<>();
    List<OleEntry> dirEntries = buildDirEntries(streams, miniStream, miniFat);

    List<byte[]> sectors = new ArrayList<>();
    List<Integer> fat = new ArrayList<>();
    appendRegularStreams(streams, dirEntries, sectors, fat);
    appendMiniStream(dirEntries.getFirst(), miniStream.toByteArray(), sectors, fat);

    int firstMiniFatSec = appendMiniFat(miniFat, sectors, fat);
    int firstDirSec = appendDirectorySectors(dirEntries, sectors, fat);
    int[] fatSecs = appendFatSectors(sectors, fat);

    ByteArrayOutputStream full = new ByteArrayOutputStream();
    full.writeBytes(buildHeader(fatSecs, firstDirSec, firstMiniFatSec, firstMiniFatSec >= 0 ? 1 : 0));
    for (byte[] s : sectors) {
      full.writeBytes(s);
    }
    return full.toByteArray();
  }

  private static List<OleEntry> buildDirEntries(
      Map<String, byte[]> streams, ByteArrayOutputStream miniStream, List<Integer> miniFat) {
    List<OleEntry> dirEntries = new ArrayList<>();
    dirEntries.add(new OleEntry("Root Entry", 5, -1, -1, 1, 0, 0));
    for (var entry : streams.entrySet()) {
      byte[] bytes = entry.getValue();
      if (bytes.length < 4096) {
        int startMini = writeMiniSectors(miniStream, miniFat, bytes);
        dirEntries.add(new OleEntry(entry.getKey(), 2, -1, -1, -1, startMini, bytes.length));
      } else {
        dirEntries.add(new OleEntry(entry.getKey(), 2, -1, -1, -1, 0, bytes.length));
      }
    }
    for (int i = 1; i < dirEntries.size(); i++) {
      dirEntries.get(i).right = (i + 1 < dirEntries.size()) ? (i + 1) : -1;
    }
    return dirEntries;
  }

  private static int writeMiniSectors(
      ByteArrayOutputStream miniStream, List<Integer> miniFat, byte[] bytes) {
    int startMini = miniFat.size();
    int chunks = Math.max(1, (bytes.length + 64 - 1) / 64);
    for (int i = 0; i < chunks; i++) {
      miniFat.add(i == chunks - 1 ? -2 : startMini + i + 1);
      byte[] pad = new byte[64];
      int copy = Math.min(64, Math.max(0, bytes.length - i * 64));
      if (copy > 0) {
        System.arraycopy(bytes, i * 64, pad, 0, copy);
      }
      miniStream.writeBytes(pad);
    }
    return startMini;
  }

  private static void appendRegularStreams(
      Map<String, byte[]> streams,
      List<OleEntry> dirEntries,
      List<byte[]> sectors,
      List<Integer> fat) {
    for (int d = 1; d < dirEntries.size(); d++) {
      OleEntry e = dirEntries.get(d);
      if (e.size >= 4096) {
        byte[] bytes = streams.get(e.name);
        if (bytes != null) {
          e.startSector = sectors.size();
          writeSectors(sectors, fat, bytes);
        }
      }
    }
  }

  private static void appendMiniStream(
      OleEntry root, byte[] miniBytes, List<byte[]> sectors, List<Integer> fat) {
    if (miniBytes.length > 0) {
      root.startSector = sectors.size();
      root.size = miniBytes.length;
      writeSectors(sectors, fat, miniBytes);
    } else {
      root.startSector = -2;
    }
  }

  private static int appendMiniFat(
      List<Integer> miniFat, List<byte[]> sectors, List<Integer> fat) {
    if (miniFat.isEmpty()) {
      return -2;
    }
    int first = sectors.size();
    ByteArrayOutputStream mfOut = new ByteArrayOutputStream();
    for (int v : miniFat) {
      mfOut.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array());
    }
    writeSectors(sectors, fat, mfOut.toByteArray());
    return first;
  }

  private static int appendDirectorySectors(
      List<OleEntry> dirEntries, List<byte[]> sectors, List<Integer> fat) {
    int first = sectors.size();
    ByteArrayOutputStream dirOut = new ByteArrayOutputStream();
    for (OleEntry e : dirEntries) {
      dirOut.writeBytes(e.encode());
    }
    writeSectors(sectors, fat, dirOut.toByteArray());
    return first;
  }

  private static int[] appendFatSectors(List<byte[]> sectors, List<Integer> fat) {
    int fatSecCount = Math.max(1, (sectors.size() + 128 + 127) / 128);
    int[] fatSecs = new int[fatSecCount];
    for (int i = 0; i < fatSecCount; i++) {
      fatSecs[i] = sectors.size() + i;
      fat.add(-3);
    }
    for (int f = 0; f < fatSecCount; f++) {
      ByteBuffer fb = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
      for (int j = 0; j < 128; j++) {
        int idx = f * 128 + j;
        fb.putInt(idx < fat.size() ? fat.get(idx) : -1);
      }
      sectors.add(fb.array());
    }
    return fatSecs;
  }

  private static byte[] buildHeader(
      int[] fatSecs, int firstDirSec, int firstMiniFatSec, int numMiniFatSecs) {
    ByteBuffer hdr = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
    hdr.put(new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1});
    hdr.putShort(24, (short) 0x003E);
    hdr.putShort(26, (short) 3);
    hdr.putShort(28, (short) 0xFFFE);
    hdr.putShort(30, (short) 9);
    hdr.putShort(32, (short) 6);
    hdr.putInt(44, fatSecs.length);
    hdr.putInt(48, firstDirSec);
    hdr.putInt(56, 4096);
    hdr.putInt(60, firstMiniFatSec);
    hdr.putInt(64, numMiniFatSecs);
    hdr.putInt(68, -2);
    hdr.putInt(72, 0);
    for (int i = 0; i < 109; i++) {
      hdr.putInt(76 + i * 4, i < fatSecs.length ? fatSecs[i] : -1);
    }
    return hdr.array();
  }

  private static void writeSectors(List<byte[]> sectors, List<Integer> fat, byte[] data) {
    int count = Math.max(1, (data.length + 512 - 1) / 512);
    int start = sectors.size();
    for (int i = 0; i < count; i++) {
      byte[] sec = new byte[512];
      int copy = Math.min(512, Math.max(0, data.length - i * 512));
      if (copy > 0) {
        System.arraycopy(data, i * 512, sec, 0, copy);
      }
      sectors.add(sec);
      fat.add(i == count - 1 ? -2 : start + i + 1);
    }
  }

  private static final class OleEntry {
    final String name;
    final int type;
    final int left;
    int right;
    final int child;
    int startSector;
    int size;

    OleEntry(String name, int type, int left, int right, int child, int startSector, int size) {
      this.name = name;
      this.type = type;
      this.left = left;
      this.right = right;
      this.child = child;
      this.startSector = startSector;
      this.size = size;
    }

    byte[] encode() {
      ByteBuffer b = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN);
      byte[] u16 = name.getBytes(StandardCharsets.UTF_16LE);
      b.put(u16, 0, Math.min(62, u16.length));
      b.putShort(64, (short) (Math.min(62, u16.length) + 2));
      b.put(66, (byte) type);
      b.put(67, (byte) 1);
      b.putInt(68, left);
      b.putInt(72, right);
      b.putInt(76, child);
      b.putInt(116, startSector);
      b.putLong(120, size);
      return b.array();
    }
  }
}
