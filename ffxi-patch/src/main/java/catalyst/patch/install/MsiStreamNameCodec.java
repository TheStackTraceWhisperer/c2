package catalyst.patch.install;

/**
 * Decodes and encodes compressed Windows Installer {@code _Tables}/{@code _Columns} CFB stream names.
 */
final class MsiStreamNameCodec {

  private static final char TABLE_PREFIX = '\u4840';

  private MsiStreamNameCodec() {}

  record DecodedName(String name, boolean table) {}

  static DecodedName decode(String raw) {
    StringBuilder out = new StringBuilder();
    int i = 0;
    boolean table = !raw.isEmpty() && raw.charAt(0) == TABLE_PREFIX;
    if (table) {
      i = 1;
    }
    while (i < raw.length()) {
      int ch = raw.charAt(i++);
      if (ch >= 0x3800 && ch < 0x4800) {
        int packed = ch - 0x3800;
        out.append(fromB64(packed & 0x3F));
        out.append(fromB64(packed >>> 6));
      } else if (ch >= 0x4800 && ch < 0x4840) {
        out.append(fromB64(ch - 0x4800));
      } else {
        out.append((char) ch);
      }
    }
    return new DecodedName(out.toString(), table);
  }

  static String encode(String name, boolean table) {
    StringBuilder out = new StringBuilder();
    if (table) {
      out.append(TABLE_PREFIX);
    }
    int i = 0;
    while (i < name.length()) {
      char c1 = name.charAt(i++);
      int b1 = toB64(c1);
      if (b1 < 0) {
        out.append(c1);
        continue;
      }
      if (i < name.length()) {
        int b2 = toB64(name.charAt(i));
        if (b2 >= 0) {
          i++;
          out.append((char) (0x3800 + (b2 << 6) + b1));
          continue;
        }
      }
      out.append((char) (0x4800 + b1));
    }
    return out.toString();
  }

  private static char fromB64(int val) {
    if (val < 10) {
      return (char) ('0' + val);
    }
    if (val < 36) {
      return (char) ('A' + (val - 10));
    }
    if (val < 62) {
      return (char) ('a' + (val - 36));
    }
    return val == 62 ? '.' : '_';
  }

  private static int toB64(char ch) {
    if (ch >= '0' && ch <= '9') {
      return ch - '0';
    }
    if (ch >= 'A' && ch <= 'Z') {
      return 10 + (ch - 'A');
    }
    if (ch >= 'a' && ch <= 'z') {
      return 36 + (ch - 'a');
    }
    if (ch == '.') {
      return 62;
    }
    return ch == '_' ? 63 : -1;
  }
}
