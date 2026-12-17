package catalyst.patch.protocol;

import org.jspecify.annotations.Nullable;

import java.math.BigInteger;

/**
 * PlayOnline base-37 stamp comparison ({@code 0-9, A-Z}, skipping underscores).
 */
public final class VersionOrdering {

  private static final BigInteger BASE = BigInteger.valueOf(37);

  private VersionOrdering() {}

  public static BigInteger stampNumber(String stamp) {
    BigInteger acc = BigInteger.ZERO;
    for (int i = 0; i < stamp.length(); i++) {
      char ch = stamp.charAt(i);
      if (ch == ' ') {
        break;
      }
      if (ch == '_') {
        continue;
      }
      int digit = digitValue(ch);
      acc = acc.multiply(BASE).add(BigInteger.valueOf(digit));
    }
    return acc;
  }

  public static boolean isUpToDate(String serverVersion, @Nullable String appliedVersion) {
    if (appliedVersion == null || appliedVersion.isEmpty()) {
      return false;
    }
    if (serverVersion.length() != appliedVersion.length()) {
      return false;
    }
    return stampNumber(serverVersion).compareTo(stampNumber(appliedVersion)) <= 0;
  }

  private static int digitValue(char ch) {
    if (ch >= '0' && ch <= '9') {
      return ch - '0';
    }
    if (ch >= 'A' && ch <= 'Z') {
      return 10 + (ch - 'A');
    }
    return 0;
  }
}
