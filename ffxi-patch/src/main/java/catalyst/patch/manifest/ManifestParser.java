package catalyst.patch.manifest;

import catalyst.patch.codec.PatchCodecException;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Parses decompressed PlayOnline text manifests into validated {@link ManifestEntry} lists.
 */
public final class ManifestParser {

  private ManifestParser() {}

  public static List<ManifestEntry> parse(String manifestText) throws IOException {
    return parse(manifestText, "W20");
  }

  public static List<ManifestEntry> parse(String manifestText, String platformTag)
      throws IOException {
    String[] lines = manifestText.split("\\R", -1);
    List<ManifestEntry> entries = new ArrayList<>();
    ManifestAttr attr = ManifestAttr.NONE;
    int i = 0;
    while (i < lines.length) {
      String line = lines[i].trim();
      i++;
      if (line.isEmpty()) {
        continue;
      }
      String keyword = firstWordLower(line);
      if ("end".equals(keyword)) {
        break;
      }
      if ("}".equals(line)) {
        attr = ManifestAttr.NONE;
        continue;
      }
      ManifestAttr nextAttr = parseOuterAttr(keyword);
      if (nextAttr != null) {
        attr = nextAttr;
        continue;
      }
      if (line.startsWith("file ") && line.endsWith("{")) {
        i = readFileBlock(line, lines, i, attr, platformTag, entries);
      } else {
        throw new PatchCodecException("Unexpected manifest line: " + line);
      }
    }
    return List.copyOf(entries);
  }

  private static int readFileBlock(
      String header,
      String[] lines,
      int startIndex,
      ManifestAttr attr,
      String platformTag,
      List<ManifestEntry> entries)
      throws IOException {
    String rawPath = stripFileHeader(header);
    Optional<String> platformPath = applyPlatformMarker(rawPath, platformTag);
    List<ManifestVersion> versions = new ArrayList<>();
    int idx = startIndex;
    boolean closed = false;
    while (idx < lines.length) {
      String line = lines[idx].trim();
      idx++;
      if ("}".equals(line)) {
        closed = true;
        break;
      }
      if (!line.isEmpty() && platformPath.isPresent()) {
        versions.add(ManifestVersionParser.parseVersionLine(line));
      }
    }
    if (!closed) {
      throw new PatchCodecException("Unclosed file block in manifest: " + rawPath);
    }
    if (platformPath.isPresent() && !versions.isEmpty()) {
      String validated = PatchPathValidator.validateRelativePath(platformPath.get());
      entries.add(new ManifestEntry(validated, attr, versions));
    }
    return idx;
  }

  static Optional<String> applyPlatformMarker(String rawPath, String platformTag) {
    int markerStart = rawPath.indexOf("__");
    if (markerStart < 0 || markerStart + 7 > rawPath.length()) {
      return Optional.of(rawPath);
    }
    if (!rawPath.startsWith("__", markerStart + 5)) {
      return Optional.of(rawPath);
    }
    String expected = platformTag + "__";
    if (rawPath.startsWith(expected, markerStart + 2)) {
      String stripped = rawPath.substring(0, markerStart) + rawPath.substring(markerStart + 7);
      return Optional.of(stripped);
    }
    return Optional.empty();
  }

  private static String stripFileHeader(String header) {
    int end = header.length();
    while (end > 5) {
      char ch = header.charAt(end - 1);
      if (ch != '{' && ch != ' ' && ch != '\t') {
        break;
      }
      end--;
    }
    return header.substring(5, end);
  }

  private static String firstWordLower(String line) {
    int end = 0;
    while (end < line.length()) {
      char ch = line.charAt(end);
      if (ch == ' ' || ch == '\t' || ch == '{') {
        break;
      }
      end++;
    }
    return line.substring(0, end).toLowerCase(Locale.ROOT);
  }

  private static @Nullable ManifestAttr parseOuterAttr(String keyword) {
    return switch (keyword) {
      case "reset" -> ManifestAttr.RESET;
      case "reset2" -> ManifestAttr.RESET2;
      case "select" -> ManifestAttr.SELECT;
      case "option" -> ManifestAttr.OPTION;
      default -> null;
    };
  }
}
