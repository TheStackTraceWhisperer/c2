package catalyst.patch.install;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;

import catalyst.patch.codec.FileSignature;

/**
 * Shared test builders for valid OLE2 CFB {@code .msi} and Stored/MSZIP {@code .cab} fixtures.
 */
final class SyntheticInstallFixtures {

  private SyntheticInstallFixtures() {}

  record CabSpecEntry(String name, byte[] content, int offset, int size) {}

  static byte[] buildStoredCab(byte[] data, List<CabSpecEntry> entries) throws IOException {
    return buildCab(List.of(data), 0, entries);
  }

  static byte[] buildMszipCab(List<byte[]> blocks, List<CabSpecEntry> entries) throws IOException {
    return buildCab(blocks, 1, entries);
  }

  private static byte[] buildCab(List<byte[]> rawBlocks, int compression, List<CabSpecEntry> entries)
      throws IOException {
    byte[] encodedEntries = encodeCabEntries(entries);
    int filesOffset = 36 + 8;
    int folderOffset = filesOffset + encodedEntries.length;

    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(buildCabHeader(filesOffset, entries.size(), folderOffset, rawBlocks.size(), compression));
    out.write(encodedEntries);

    byte[] prevDict = new byte[0];
    for (byte[] block : rawBlocks) {
      byte[] packed = compression == 0 ? block : mszipEncode(block, prevDict);
      prevDict = block;
      ByteBuffer bh = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
      bh.putInt(0);
      bh.putShort((short) packed.length);
      bh.putShort((short) block.length);
      out.write(bh.array());
      out.write(packed);
    }
    return out.toByteArray();
  }

  private static byte[] encodeCabEntries(List<CabSpecEntry> entries) throws IOException {
    ByteArrayOutputStream entriesOut = new ByteArrayOutputStream();
    for (CabSpecEntry e : entries) {
      ByteBuffer b = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
      b.putInt(e.size());
      b.putInt(e.offset());
      b.putShort((short) 0);
      b.putShort((short) 0);
      b.putShort((short) 0);
      b.putShort((short) 0);
      entriesOut.write(b.array());
      entriesOut.write(e.name().getBytes(StandardCharsets.UTF_8));
      entriesOut.write(0);
    }
    return entriesOut.toByteArray();
  }

  private static byte[] buildCabHeader(
      int filesOffset, int entryCount, int folderOffset, int blockCount, int compression) {
    ByteBuffer hdr = ByteBuffer.allocate(36 + 8).order(ByteOrder.LITTLE_ENDIAN);
    hdr.put("MSCF".getBytes(StandardCharsets.US_ASCII));
    hdr.putInt(0);
    hdr.putInt(0);
    hdr.putInt(0);
    hdr.putInt(filesOffset);
    hdr.putInt(0);
    hdr.put((byte) 3);
    hdr.put((byte) 1);
    hdr.putShort((short) 1);
    hdr.putShort((short) entryCount);
    hdr.putShort((short) 0);
    hdr.putInt(0);
    hdr.putInt(folderOffset);
    hdr.putShort((short) blockCount);
    hdr.putShort((short) compression);
    return hdr.array();
  }

  private static byte[] mszipEncode(byte[] raw, byte[] prevDict) {
    Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
    try {
      if (prevDict.length > 0) {
        deflater.setDictionary(prevDict);
      }
      deflater.setInput(raw);
      deflater.finish();
      byte[] buf = new byte[raw.length + 128];
      int n = deflater.deflate(buf);
      byte[] out = new byte[2 + n];
      out[0] = 'C';
      out[1] = 'K';
      System.arraycopy(buf, 0, out, 2, n);
      return out;
    } finally {
      deflater.end();
    }
  }

  static byte[] buildMinimalMsi(
      Map<String, String> properties,
      List<MsiSpecFile> files,
      String cabinetName,
      byte[] cabStreamBytes)
      throws IOException {
    MsiTableBuilder msi = new MsiTableBuilder(properties, files, cabinetName, cabStreamBytes);
    return SyntheticOle2Writer.writeCfb(msi.streams);
  }

  record MsiSpecFile(String key, String name, String dirId, String defaultDir, byte[] content) {}

  private static final class MsiTableBuilder {
    private final List<String> poolStrings = new ArrayList<>();
    private final Map<String, Integer> poolIndex = new LinkedHashMap<>();
    private final Map<String, byte[]> streams = new LinkedHashMap<>();

    MsiTableBuilder(
        Map<String, String> props,
        List<MsiSpecFile> files,
        String cabName,
        byte[] cabBytes) {
      buildColumnsTable();
      buildPropertyTable(props);
      buildDirectoryTable(files);
      buildComponentTable(files);
      buildFileAndHashTables(files);
      buildMediaTable(files.size(), cabName);
      encodePool();
      if (cabBytes.length > 0) {
        streams.put(cabName, cabBytes);
      }
    }

    private int ref(String s) {
      return poolIndex.computeIfAbsent(s, k -> {
        poolStrings.add(k);
        return poolStrings.size();
      });
    }

    private void buildColumnsTable() {
      List<Object[]> rows = List.of(
          new Object[] {ref("_Columns"), 1, ref("Table"), 0x2840},
          new Object[] {ref("_Columns"), 2, ref("Number"), 0x2002},
          new Object[] {ref("_Columns"), 3, ref("Name"), 0x2840},
          new Object[] {ref("_Columns"), 4, ref("Type"), 0x0002},
          new Object[] {ref("Property"), 1, ref("Property"), 0x2848},
          new Object[] {ref("Property"), 2, ref("Value"), 0x0800},
          new Object[] {ref("Directory"), 1, ref("Directory"), 0x2848},
          new Object[] {ref("Directory"), 2, ref("Directory_Parent"), 0x1848},
          new Object[] {ref("Directory"), 3, ref("DefaultDir"), 0x08FF},
          new Object[] {ref("Component"), 1, ref("Component"), 0x2848},
          new Object[] {ref("Component"), 2, ref("Directory_"), 0x0848},
          new Object[] {ref("Component"), 3, ref("Condition"), 0x18FF},
          new Object[] {ref("File"), 1, ref("File"), 0x2848},
          new Object[] {ref("File"), 2, ref("Component_"), 0x0848},
          new Object[] {ref("File"), 3, ref("FileName"), 0x08FF},
          new Object[] {ref("File"), 4, ref("FileSize"), 0x0004},
          new Object[] {ref("Media"), 1, ref("LastSequence"), 0x0002},
          new Object[] {ref("Media"), 2, ref("Cabinet"), 0x18FF},
          new Object[] {ref("MsiFileHash"), 1, ref("File_"), 0x2848},
          new Object[] {ref("MsiFileHash"), 2, ref("HashPart1"), 0x0004},
          new Object[] {ref("MsiFileHash"), 3, ref("HashPart2"), 0x0004},
          new Object[] {ref("MsiFileHash"), 4, ref("HashPart3"), 0x0004},
          new Object[] {ref("MsiFileHash"), 5, ref("HashPart4"), 0x0004}
      );
      streams.put(MsiStreamNameCodec.encode("_Columns", true),
          encodeTable(rows, new int[] {2, 16, 2, 16}));
    }

    private void buildPropertyTable(Map<String, String> props) {
      List<Object[]> rows = new ArrayList<>();
      for (var e : props.entrySet()) {
        rows.add(new Object[] {ref(e.getKey()), ref(e.getValue())});
      }
      streams.put(MsiStreamNameCodec.encode("Property", true), encodeTable(rows, new int[] {2, 2}));
    }

    private void buildDirectoryTable(List<MsiSpecFile> files) {
      List<Object[]> rows = new ArrayList<>();
      rows.add(new Object[] {ref("DIR_FF11"), 0, ref("TARGET~1|TARGET")});
      Map<String, String> seen = new LinkedHashMap<>();
      for (MsiSpecFile f : files) {
        if (!"DIR_FF11".equals(f.dirId()) && seen.putIfAbsent(f.dirId(), f.defaultDir()) == null) {
          rows.add(new Object[] {ref(f.dirId()), ref("DIR_FF11"), ref(f.defaultDir())});
        }
      }
      streams.put(MsiStreamNameCodec.encode("Directory", true), encodeTable(rows, new int[] {2, 2, 2}));
    }

    private void buildComponentTable(List<MsiSpecFile> files) {
      List<Object[]> rows = new ArrayList<>();
      for (MsiSpecFile f : files) {
        rows.add(new Object[] {ref("Comp_" + f.key()), ref(f.dirId()), ref("INSTALL_ME=\"1\"")});
      }
      streams.put(MsiStreamNameCodec.encode("Component", true), encodeTable(rows, new int[] {2, 2, 2}));
    }

    private void buildFileAndHashTables(List<MsiSpecFile> files) {
      List<Object[]> fileRows = new ArrayList<>();
      List<Object[]> hashRows = new ArrayList<>();
      MessageDigest md5 = FileSignature.newMd5();
      for (MsiSpecFile f : files) {
        fileRows.add(new Object[] {ref(f.key()), ref("Comp_" + f.key()), ref(f.name()), f.content().length});
        byte[] digest = md5.digest(f.content());
        ByteBuffer db = ByteBuffer.wrap(digest).order(ByteOrder.LITTLE_ENDIAN);
        hashRows.add(new Object[] {ref(f.key()), db.getInt(), db.getInt(), db.getInt(), db.getInt()});
      }
      streams.put(MsiStreamNameCodec.encode("File", true), encodeTable(fileRows, new int[] {2, 2, 2, 32}));
      streams.put(MsiStreamNameCodec.encode("MsiFileHash", true), encodeTable(hashRows, new int[] {2, 32, 32, 32, 32}));
    }

    private void buildMediaTable(int count, String cabName) {
      List<Object[]> rows = List.<Object[]>of(new Object[] {count, ref(cabName)});
      streams.put(MsiStreamNameCodec.encode("Media", true), encodeTable(rows, new int[] {16, 2}));
    }

    private void encodePool() {
      ByteArrayOutputStream pool = new ByteArrayOutputStream();
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      ByteBuffer hdr = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1252);
      pool.writeBytes(hdr.array());
      for (String s : poolStrings) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        data.writeBytes(b);
        ByteBuffer rec = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort((short) b.length).putShort((short) 1);
        pool.writeBytes(rec.array());
      }
      streams.put(MsiStreamNameCodec.encode("_StringPool", true), pool.toByteArray());
      streams.put(MsiStreamNameCodec.encode("_StringData", true), data.toByteArray());
    }

    private static byte[] encodeTable(List<Object[]> rows, int[] colSpecs) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      for (int c = 0; c < colSpecs.length; c++) {
        int spec = colSpecs[c];
        for (Object[] r : rows) {
          encodeCell(out, spec, (int) r[c]);
        }
      }
      return out.toByteArray();
    }

    private static void encodeCell(ByteArrayOutputStream out, int spec, int val) {
      if (spec == 2) {
        out.writeBytes(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort((short) val).array());
      } else if (spec == 16) {
        short raw = val == 0 ? 0 : (short) (val ^ 0x8000);
        out.writeBytes(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(raw).array());
      } else {
        int raw = val == 0 ? 0 : (val ^ 0x8000_0000);
        out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(raw).array());
      }
    }
  }
}
