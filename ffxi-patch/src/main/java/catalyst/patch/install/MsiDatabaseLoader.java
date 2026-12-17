package catalyst.patch.install;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private table loader converting raw {@link MsiTableReader} rows into domain records.
 */
final class MsiDatabaseLoader {

  private MsiDatabaseLoader() {}

  static Map<String, String> loadProperties(MsiTableReader reader) throws IOException {
    Map<String, String> out = new LinkedHashMap<>();
    for (MsiTableReader.Row row : reader.readTable("Property")) {
      out.put(row.reqStr("Property"), row.reqStr("Value"));
    }
    return Map.copyOf(out);
  }

  static Map<String, MsiDatabase.DirectoryRow> loadDirectories(MsiTableReader reader)
      throws IOException {
    Map<String, MsiDatabase.DirectoryRow> out = new LinkedHashMap<>();
    for (MsiTableReader.Row row : reader.readTable("Directory")) {
      out.put(
          row.reqStr("Directory"),
          new MsiDatabase.DirectoryRow(row.optStr("Directory_Parent"), row.reqStr("DefaultDir")));
    }
    return Map.copyOf(out);
  }

  static Map<String, MsiDatabase.ComponentRow> loadComponents(MsiTableReader reader)
      throws IOException {
    Map<String, MsiDatabase.ComponentRow> out = new LinkedHashMap<>();
    for (MsiTableReader.Row row : reader.readTable("Component")) {
      out.put(
          row.reqStr("Component"),
          new MsiDatabase.ComponentRow(row.reqStr("Directory_"), row.optStr("Condition")));
    }
    return Map.copyOf(out);
  }

  static List<MsiDatabase.FileRow> loadFiles(MsiTableReader reader) throws IOException {
    List<MsiTableReader.Row> rows = reader.readTable("File");
    List<MsiDatabase.FileRow> out = new ArrayList<>(rows.size());
    for (MsiTableReader.Row row : rows) {
      long size = Integer.toUnsignedLong(row.intVal("FileSize"));
      out.add(new MsiDatabase.FileRow(
          row.reqStr("File"),
          row.reqStr("Component_"),
          MsiDatabase.longName(row.reqStr("FileName")),
          size));
    }
    return List.copyOf(out);
  }

  static List<MsiDatabase.MediaRow> loadMedia(MsiTableReader reader) throws IOException {
    List<MsiTableReader.Row> rows = reader.readTable("Media");
    List<MsiDatabase.MediaRow> out = new ArrayList<>(rows.size());
    for (MsiTableReader.Row row : rows) {
      out.add(new MsiDatabase.MediaRow(row.intVal("LastSequence"), row.reqStr("Cabinet")));
    }
    out.sort(Comparator.comparingInt(MsiDatabase.MediaRow::lastSequence));
    return List.copyOf(out);
  }

  static Map<String, byte[]> loadHashes(MsiTableReader reader) throws IOException {
    Map<String, byte[]> out = new LinkedHashMap<>();
    for (MsiTableReader.Row row : reader.readTable("MsiFileHash")) {
      byte[] md5 = new byte[16];
      writeLe32(md5, 0, row.intVal("HashPart1"));
      writeLe32(md5, 4, row.intVal("HashPart2"));
      writeLe32(md5, 8, row.intVal("HashPart3"));
      writeLe32(md5, 12, row.intVal("HashPart4"));
      out.put(row.reqStr("File_"), md5);
    }
    return out;
  }

  private static void writeLe32(byte[] dst, int off, int value) {
    dst[off] = (byte) value;
    dst[off + 1] = (byte) (value >>> 8);
    dst[off + 2] = (byte) (value >>> 16);
    dst[off + 3] = (byte) (value >>> 24);
  }
}
