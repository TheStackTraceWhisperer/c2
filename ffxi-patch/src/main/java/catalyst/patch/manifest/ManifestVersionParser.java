package catalyst.patch.manifest;

import catalyst.patch.codec.FileSignature;
import catalyst.patch.codec.PatchCodecException;

/**
 * Package-private parser for single version lines inside a PlayOnline manifest {@code file} block.
 */
final class ManifestVersionParser {

  private static final String SLC_MARKER = ".slc ";
  private static final String OLC_MARKER = ".olc ";

  private ManifestVersionParser() {}

  static ManifestVersion parseVersionLine(String line) throws PatchCodecException {
    String[] headerAndRest = splitWords(line, 4);
    String stamp = headerAndRest[0];
    long length = parseLong(headerAndRest[1], line);
    int signedSum = parseInt(headerAndRest[2], line);
    int md5Word = parseInt(headerAndRest[3], line);
    FileSignature sig = new FileSignature(length, signedSum, md5Word);

    String remainder = headerAndRest[4];
    int slcEnd = remainder.indexOf(SLC_MARKER);
    if (slcEnd < 0) {
      throw new PatchCodecException("Missing .slc marker in version line: " + line);
    }
    String directPath = remainder.substring(0, slcEnd + 4);
    String afterSlc = remainder.substring(slcEnd + SLC_MARKER.length()).trim();
    return parseDownloadSizes(stamp, sig, directPath, afterSlc, line);
  }

  private static ManifestVersion parseDownloadSizes(
      String stamp, FileSignature sig, String directPath, String afterSlc, String fullLine)
      throws PatchCodecException {
    int sp = afterSlc.indexOf(' ');
    if (sp < 0) {
      long directSize = parseLong(afterSlc, fullLine);
      return new ManifestVersion(stamp, sig, directPath, directSize, null, 0L);
    }
    long directSize = parseLong(afterSlc.substring(0, sp), fullLine);
    String deltaPart = afterSlc.substring(sp + 1).trim();
    int olcEnd = deltaPart.indexOf(OLC_MARKER);
    if (olcEnd < 0) {
      throw new PatchCodecException("Missing .olc marker in version line: " + fullLine);
    }
    String deltaPath = deltaPart.substring(0, olcEnd + 4);
    long deltaSize = parseLong(deltaPart.substring(olcEnd + OLC_MARKER.length()).trim(), fullLine);
    return new ManifestVersion(stamp, sig, directPath, directSize, deltaPath, deltaSize);
  }

  private static String[] splitWords(String text, int count) throws PatchCodecException {
    String[] out = new String[count + 1];
    int pos = 0;
    for (int i = 0; i < count; i++) {
      int next = text.indexOf(' ', pos);
      if (next < 0) {
        throw new PatchCodecException("Truncated manifest version line: " + text);
      }
      out[i] = text.substring(pos, next);
      pos = next + 1;
    }
    out[count] = text.substring(pos);
    return out;
  }

  private static long parseLong(String s, String context) throws PatchCodecException {
    try {
      return Long.parseLong(s);
    } catch (NumberFormatException ex) {
      throw new PatchCodecException("Invalid number '" + s + "' in: " + context, ex);
    }
  }

  private static int parseInt(String s, String context) throws PatchCodecException {
    try {
      return Integer.parseInt(s);
    } catch (NumberFormatException ex) {
      throw new PatchCodecException("Invalid integer '" + s + "' in: " + context, ex);
    }
  }
}
