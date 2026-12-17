package catalyst.patch.install;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads column-major Windows Installer ({@code .msi}) tables via {@code _Columns} metadata.
 */
final class MsiTableReader {

  enum ColumnType {
    INT16,
    INT32,
    STRING,
    BINARY;

    int widthBytes(boolean longStringRefs) {
      return switch (this) {
        case INT16, BINARY -> 2;
        case INT32 -> 4;
        case STRING -> longStringRefs ? 3 : 2;
      };
    }

    static ColumnType fromBitfield(int typeBits) throws IOException {
      int fieldSize = typeBits & 0xFF;
      if ((typeBits & ~0x1000) == (0x0800 | 0x0100)) {
        return BINARY;
      }
      if ((typeBits & 0x0800) != 0) {
        return STRING;
      }
      if (fieldSize == 4) {
        return (typeBits & 0x0400) == 0 ? INT32 : BINARY;
      }
      if (fieldSize <= 2) {
        return INT16;
      }
      throw new IOException("Unsupported MSI column type bitfield: 0x" + Integer.toHexString(typeBits));
    }
  }

  record ColumnDef(int number, String name, ColumnType type) {}

  record Row(Map<String, @Nullable Object> values) {
    String reqStr(String col) {
      Object val = values.get(col);
      return val instanceof String s ? s : "";
    }

    @Nullable String optStr(String col) {
      Object val = values.get(col);
      return val instanceof String s ? s : null;
    }

    int intVal(String col) {
      Object val = values.get(col);
      return val instanceof Integer i ? i : 0;
    }
  }

  private final Map<String, byte[]> tableStreams;
  private final MsiStringPool stringPool;
  private final Map<String, List<ColumnDef>> schemas;

  private MsiTableReader(
      Map<String, byte[]> tableStreams,
      MsiStringPool stringPool,
      Map<String, List<ColumnDef>> schemas) {
    this.tableStreams = tableStreams;
    this.stringPool = stringPool;
    this.schemas = schemas;
  }

  static MsiTableReader load(Ole2CompoundFile cfb) throws IOException {
    Map<String, byte[]> tables = new LinkedHashMap<>();
    for (String streamName : cfb.streamNames()) {
      MsiStreamNameCodec.DecodedName decoded = MsiStreamNameCodec.decode(streamName);
      if (decoded.table()) {
        byte[] bytes = cfb.readStream(streamName).orElse(new byte[0]);
        tables.put(decoded.name(), bytes);
      }
    }
    byte[] poolBytes = requireStream(tables, "_StringPool");
    byte[] dataBytes = requireStream(tables, "_StringData");
    MsiStringPool pool = MsiStringPool.load(poolBytes, dataBytes);

    byte[] colsBytes = requireStream(tables, "_Columns");
    List<ColumnDef> colsSchema = List.of(
        new ColumnDef(1, "Table", ColumnType.STRING),
        new ColumnDef(2, "Number", ColumnType.INT16),
        new ColumnDef(3, "Name", ColumnType.STRING),
        new ColumnDef(4, "Type", ColumnType.INT16)
    );
    List<Row> colRows = parseRows(colsBytes, colsSchema, pool);
    Map<String, List<ColumnDef>> schemas = buildSchemas(colRows);
    return new MsiTableReader(tables, pool, schemas);
  }

  List<Row> readTable(String tableName) throws IOException {
    byte[] bytes = tableStreams.get(tableName);
    List<ColumnDef> cols = schemas.get(tableName);
    if (bytes == null || cols == null || cols.isEmpty()) {
      return List.of();
    }
    return parseRows(bytes, cols, stringPool);
  }

  private static Map<String, List<ColumnDef>> buildSchemas(List<Row> colRows) throws IOException {
    Map<String, List<ColumnDef>> map = new LinkedHashMap<>();
    for (Row r : colRows) {
      String table = r.reqStr("Table");
      int num = r.intVal("Number");
      String name = r.reqStr("Name");
      ColumnType type = ColumnType.fromBitfield(r.intVal("Type"));
      map.computeIfAbsent(table, ignored -> new ArrayList<>()).add(new ColumnDef(num, name, type));
    }
    for (List<ColumnDef> list : map.values()) {
      list.sort(Comparator.comparingInt(ColumnDef::number));
    }
    return map;
  }

  private static List<Row> parseRows(
      byte[] bytes, List<ColumnDef> columns, MsiStringPool pool) throws IOException {
    int rowWidth = 0;
    for (ColumnDef col : columns) {
      rowWidth += col.type().widthBytes(pool.longStringRefs());
    }
    if (rowWidth == 0 || bytes.length == 0) {
      return List.of();
    }
    if (bytes.length % rowWidth != 0) {
      throw new IOException(
          "MSI table length " + bytes.length + " not divisible by rowWidth " + rowWidth);
    }
    int rowCount = bytes.length / rowWidth;
    List<Map<String, @Nullable Object>> rows = new ArrayList<>(rowCount);
    for (int r = 0; r < rowCount; r++) {
      rows.add(new LinkedHashMap<>());
    }

    ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    for (ColumnDef col : columns) {
      for (int r = 0; r < rowCount; r++) {
        rows.get(r).put(col.name(), readCell(buf, col.type(), pool));
      }
    }
    List<Row> wrapped = new ArrayList<>(rowCount);
    for (Map<String, @Nullable Object> values : rows) {
      wrapped.add(new Row(values));
    }
    return wrapped;
  }

  private static @Nullable Object readCell(
      ByteBuffer buf, ColumnType type, MsiStringPool pool) throws IOException {
    return switch (type) {
      case INT16 -> {
        short raw = buf.getShort();
        yield raw == 0 ? null : (int) (short) (raw ^ 0x8000);
      }
      case INT32 -> {
        int raw = buf.getInt();
        yield raw == 0 ? null : (raw ^ 0x8000_0000);
      }
      case BINARY -> {
        buf.getShort();
        yield null;
      }
      case STRING -> {
        int ref = Short.toUnsignedInt(buf.getShort());
        if (pool.longStringRefs()) {
          ref |= (buf.get() & 0xFF) << 16;
        }
        yield ref == 0 ? null : pool.get(ref);
      }
    };
  }

  private static byte[] requireStream(Map<String, byte[]> tables, String name) throws IOException {
    byte[] bytes = tables.get(name);
    if (bytes == null) {
      throw new IOException("Missing required MSI stream: " + name);
    }
    return bytes;
  }
}
