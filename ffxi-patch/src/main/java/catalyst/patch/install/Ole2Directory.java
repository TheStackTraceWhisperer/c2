package catalyst.patch.install;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Package-private parser for OLE2 Compound File directory entries and root BST traversal.
 */
final class Ole2Directory {

  static final int ENTRY_BYTES = 128;

  private Ole2Directory() {}

  record Entry(
      String name,
      int type,
      int left,
      int right,
      int childId,
      int startSector,
      long streamSize) {}

  record StreamLocation(int startSector, long size) {}

  static Entry parseEntry(ByteBuffer buf, int off, boolean version3) {
    int nameBytes = Short.toUnsignedInt(buf.getShort(off + 64));
    int byteLen = Math.min(64, Math.max(0, nameBytes - 2));
    byte[] rawName = new byte[byteLen];
    buf.position(off);
    buf.get(rawName);
    String name = new String(rawName, StandardCharsets.UTF_16LE);
    int type = buf.get(off + 66) & 0xFF;
    int left = buf.getInt(off + 68);
    int right = buf.getInt(off + 72);
    int child = buf.getInt(off + 76);
    int startSec = buf.getInt(off + 116);
    long size = buf.getLong(off + 120);
    if (version3) {
      size &= 0xFFFF_FFFFL;
    }
    return new Entry(name, type, left, right, child, startSec, size);
  }

  static Map<String, StreamLocation> collectRootStreams(java.util.List<Entry> entries, int rootChildId) {
    Map<String, StreamLocation> result = new LinkedHashMap<>();
    if (rootChildId < 0 || rootChildId >= entries.size()) {
      return result;
    }
    Deque<Integer> stack = new ArrayDeque<>();
    stack.push(rootChildId);
    while (!stack.isEmpty()) {
      int id = stack.pop();
      if (id < 0 || id >= entries.size()) {
        continue;
      }
      Entry entry = entries.get(id);
      if (entry.type() == 2) {
        result.put(entry.name(), new StreamLocation(entry.startSector(), entry.streamSize()));
      }
      if (entry.left() >= 0) {
        stack.push(entry.left());
      }
      if (entry.right() >= 0) {
        stack.push(entry.right());
      }
    }
    return result;
  }
}
