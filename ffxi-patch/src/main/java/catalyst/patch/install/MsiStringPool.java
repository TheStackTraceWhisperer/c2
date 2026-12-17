package catalyst.patch.install;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Decodes Windows Installer {@code _StringPool} and {@code _StringData} into 1-based indexed strings.
 */
final class MsiStringPool {

  private static final int LONG_STRING_REFS_BIT = 0x8000_0000;

  private final boolean longStringRefs;
  private final List<String> strings;

  private MsiStringPool(boolean longStringRefs, List<String> strings) {
    this.longStringRefs = longStringRefs;
    this.strings = strings;
  }

  static MsiStringPool load(byte[] poolBytes, byte[] dataBytes) throws IOException {
    if (poolBytes.length < 4) {
      throw new IOException("MSI _StringPool truncated");
    }
    ByteBuffer pool = ByteBuffer.wrap(poolBytes).order(ByteOrder.LITTLE_ENDIAN);
    int header = pool.getInt();
    boolean longRefs = (header & LONG_STRING_REFS_BIT) != 0;
    int codepageId = header & ~LONG_STRING_REFS_BIT;
    Charset charset = resolveCharset(codepageId);

    List<Integer> lengths = new ArrayList<>();
    while (pool.remaining() >= 4) {
      int len = Short.toUnsignedInt(pool.getShort());
      int refcount = Short.toUnsignedInt(pool.getShort());
      if (len == 0 && refcount > 0 && pool.remaining() >= 4) {
        len = pool.getInt();
      }
      lengths.add(len);
    }

    List<String> values = new ArrayList<>(lengths.size());
    int offset = 0;
    for (int len : lengths) {
      if (offset + len > dataBytes.length) {
        throw new IOException("MSI _StringData truncated at offset " + offset);
      }
      values.add(new String(dataBytes, offset, len, charset));
      offset += len;
    }
    return new MsiStringPool(longRefs, values);
  }

  boolean longStringRefs() {
    return longStringRefs;
  }

  String get(int oneBasedRef) throws IOException {
    int idx = oneBasedRef - 1;
    if (idx < 0 || idx >= strings.size()) {
      throw new IOException("MSI string ref out of range: " + oneBasedRef);
    }
    return strings.get(idx);
  }

  private static Charset resolveCharset(int codepageId) {
    if (codepageId == 65001) {
      return StandardCharsets.UTF_8;
    }
    if (codepageId == 0 || codepageId == 1252) {
      return Charset.forName("windows-1252");
    }
    try {
      return Charset.forName("windows-" + codepageId);
    } catch (IllegalArgumentException ex) {
      return StandardCharsets.ISO_8859_1;
    }
  }
}
