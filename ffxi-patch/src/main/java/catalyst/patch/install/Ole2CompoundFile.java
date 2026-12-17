package catalyst.patch.install;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Pure-Java read-only OLE2 Compound File Binary (CFB) reader for Windows Installer {@code .msi} files.
 */
final class Ole2CompoundFile implements AutoCloseable {

  private static final byte[] MAGIC = {
      (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
  };
  private static final int MAX_REGULAR_SECTOR = 0xFFFF_FFF9;
  private static final int HEADER_BYTES = 512;

  private final FileChannel channel;
  private final int sectorSize;
  private final int miniSectorSize;
  private final int miniStreamCutoff;
  private final int[] fat;
  private final int[] miniFat;
  private final int miniStreamStartSector;
  private final long miniStreamSize;
  private final Map<String, Ole2Directory.StreamLocation> streams;
  private byte @Nullable [] miniStreamCache;

  private Ole2CompoundFile(FileChannel channel) throws IOException {
    this.channel = channel;
    ByteBuffer hdr = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
    readFully(0L, hdr);
    hdr.flip();

    byte[] sig = new byte[8];
    hdr.get(sig);
    if (!Arrays.equals(sig, MAGIC)) {
      throw new IOException("Invalid OLE2 CFB header magic");
    }
    boolean version3 = Short.toUnsignedInt(hdr.getShort(26)) == 3;
    this.sectorSize = 1 << Short.toUnsignedInt(hdr.getShort(30));
    this.miniSectorSize = 1 << Short.toUnsignedInt(hdr.getShort(32));
    this.miniStreamCutoff = hdr.getInt(56);

    this.fat = loadFat(hdr, hdr.getInt(44), hdr.getInt(68), hdr.getInt(72));
    this.miniFat = loadMiniFat(hdr.getInt(60), hdr.getInt(64));

    List<Ole2Directory.Entry> dirEntries = loadDirectory(hdr.getInt(48), version3);
    if (dirEntries.isEmpty()) {
      throw new IOException("OLE2 CFB has no root directory entry");
    }
    Ole2Directory.Entry root = dirEntries.getFirst();
    this.miniStreamStartSector = root.startSector();
    this.miniStreamSize = root.streamSize();
    this.streams = Ole2Directory.collectRootStreams(dirEntries, root.childId());
  }

  static Ole2CompoundFile open(Path path) throws IOException {
    FileChannel channel = FileChannel.open(path, StandardOpenOption.READ);
    try {
      return new Ole2CompoundFile(channel);
    } catch (IOException | RuntimeException ex) {
      channel.close();
      throw ex;
    }
  }

  Set<String> streamNames() {
    return streams.keySet();
  }

  Optional<byte[]> readStream(String exactName) throws IOException {
    Ole2Directory.StreamLocation loc = streams.get(exactName);
    if (loc == null || loc.size() == 0L) {
      return loc == null ? Optional.empty() : Optional.of(new byte[0]);
    }
    if (loc.size() > Integer.MAX_VALUE) {
      throw new IOException("Stream too large: " + loc.size());
    }
    int len = (int) loc.size();
    byte[] data = loc.size() < miniStreamCutoff
        ? readMiniStreamSlice(loc.startSector(), len)
        : readRegularStream(loc.startSector(), len);
    return Optional.of(data);
  }

  @Override
  public void close() throws IOException {
    channel.close();
  }

  private int[] loadFat(
      ByteBuffer hdr, int numFatSectors, int firstDifatSector, int numDifatSectors)
      throws IOException {
    List<Integer> fatSectors = new ArrayList<>(numFatSectors);
    for (int i = 0; i < 109 && fatSectors.size() < numFatSectors; i++) {
      int sec = hdr.getInt(76 + i * 4);
      if (isValidSector(sec)) {
        fatSectors.add(sec);
      }
    }
    int difat = firstDifatSector;
    int perDifat = (sectorSize / 4) - 1;
    for (int d = 0; d < numDifatSectors && isValidSector(difat) && fatSectors.size() < numFatSectors; d++) {
      ByteBuffer buf = readSectorBuffer(difat);
      for (int j = 0; j < perDifat && fatSectors.size() < numFatSectors; j++) {
        int sec = buf.getInt(j * 4);
        if (isValidSector(sec)) {
          fatSectors.add(sec);
        }
      }
      difat = buf.getInt(perDifat * 4);
    }
    return readIntTable(fatSectors);
  }

  private int[] loadMiniFat(int firstMiniFatSector, int numMiniFatSectors) throws IOException {
    if (!isValidSector(firstMiniFatSector) || numMiniFatSectors <= 0) {
      return new int[0];
    }
    return readIntTable(collectChain(miniFatOrFat(true), firstMiniFatSector, numMiniFatSectors));
  }

  private int[] miniFatOrFat(boolean useMainFat) {
    return useMainFat ? fat : miniFat;
  }

  private int[] readIntTable(List<Integer> sectorIds) throws IOException {
    int intsPerSector = sectorSize / 4;
    int[] table = new int[sectorIds.size() * intsPerSector];
    for (int s = 0; s < sectorIds.size(); s++) {
      ByteBuffer buf = readSectorBuffer(sectorIds.get(s));
      int base = s * intsPerSector;
      for (int j = 0; j < intsPerSector; j++) {
        table[base + j] = buf.getInt(j * 4);
      }
    }
    return table;
  }

  private List<Ole2Directory.Entry> loadDirectory(int firstDirSector, boolean version3)
      throws IOException {
    List<Integer> dirSectors = collectChain(fat, firstDirSector, 1 << 20);
    int perSector = sectorSize / Ole2Directory.ENTRY_BYTES;
    List<Ole2Directory.Entry> entries = new ArrayList<>(dirSectors.size() * perSector);
    for (int sec : dirSectors) {
      ByteBuffer buf = readSectorBuffer(sec);
      for (int i = 0; i < perSector; i++) {
        entries.add(Ole2Directory.parseEntry(buf, i * Ole2Directory.ENTRY_BYTES, version3));
      }
    }
    return entries;
  }

  private byte[] readMiniStreamSlice(int startMiniSector, int length) throws IOException {
    if (miniStreamCache == null) {
      miniStreamCache = readRegularStream(miniStreamStartSector, (int) miniStreamSize);
    }
    int needed = (length + miniSectorSize - 1) / miniSectorSize;
    List<Integer> chain = collectChain(miniFat, startMiniSector, needed);
    byte[] out = new byte[length];
    int pos = 0;
    for (int miniSec : chain) {
      int copy = Math.min(miniSectorSize, length - pos);
      System.arraycopy(miniStreamCache, miniSec * miniSectorSize, out, pos, copy);
      pos += copy;
      if (pos >= length) {
        break;
      }
    }
    return out;
  }

  private byte[] readRegularStream(int startSector, int length) throws IOException {
    int needed = (length + sectorSize - 1) / sectorSize;
    List<Integer> chain = collectChain(fat, startSector, needed);
    byte[] out = new byte[length];
    int pos = 0;
    for (int sec : chain) {
      ByteBuffer buf = readSectorBuffer(sec);
      int copy = Math.min(sectorSize, length - pos);
      buf.get(out, pos, copy);
      pos += copy;
      if (pos >= length) {
        break;
      }
    }
    if (pos < length) {
      throw new IOException("Truncated OLE2 stream: read " + pos + " of " + length + " bytes");
    }
    return out;
  }

  private ByteBuffer readSectorBuffer(int sectorId) throws IOException {
    ByteBuffer buf = ByteBuffer.allocate(sectorSize).order(ByteOrder.LITTLE_ENDIAN);
    readFully(((long) sectorId + 1L) * sectorSize, buf);
    buf.flip();
    return buf;
  }

  private void readFully(long offset, ByteBuffer dst) throws IOException {
    long pos = offset;
    while (dst.hasRemaining()) {
      int read = channel.read(dst, pos);
      if (read < 0) {
        throw new IOException("Unexpected EOF reading OLE2 CFB at offset " + pos);
      }
      pos += read;
    }
  }

  private static List<Integer> collectChain(int[] table, int startSector, int maxSteps)
      throws IOException {
    List<Integer> chain = new ArrayList<>();
    int cur = startSector;
    while (isValidSector(cur) && chain.size() < maxSteps) {
      if (cur < 0 || cur >= table.length) {
        throw new IOException("Sector index out of FAT bounds: " + cur);
      }
      chain.add(cur);
      cur = table[cur];
    }
    return chain;
  }

  private static boolean isValidSector(int sector) {
    return Integer.compareUnsigned(sector, MAX_REGULAR_SECTOR) <= 0;
  }
}
