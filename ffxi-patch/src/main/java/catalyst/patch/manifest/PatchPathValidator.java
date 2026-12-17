package catalyst.patch.manifest;

import catalyst.patch.codec.PatchCodecException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * Validates relative manifest paths against traversal, Windows reserved device names, and symlinks.
 */
public final class PatchPathValidator {

  private static final Set<String> WINDOWS_RESERVED = Set.of(
      "CON", "PRN", "AUX", "NUL",
      "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
      "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
      "CONIN$", "CONOUT$"
  );

  private PatchPathValidator() {}

  public static String validateRelativePath(String rawPath) throws IOException {
    if (rawPath.isEmpty() || rawPath.startsWith("/") || rawPath.endsWith("/")) {
      throw new PatchCodecException("Invalid patch path: " + rawPath);
    }
    for (int i = 0; i < rawPath.length(); i++) {
      char ch = rawPath.charAt(i);
      if (ch <= 0x1F || ch == 0x7F || ch == ':' || ch == '\\') {
        throw new PatchCodecException("Illegal character in patch path: " + rawPath);
      }
    }
    String[] segments = rawPath.split("/", -1);
    for (String segment : segments) {
      validateSegment(segment, rawPath);
    }
    return rawPath;
  }

  public static Path resolveSafeTarget(Path root, String validatedRelPath) throws IOException {
    validateRelativePath(validatedRelPath);
    Path normalizedRoot = root.toAbsolutePath().normalize();
    Path current = normalizedRoot;
    for (String segment : validatedRelPath.split("/", -1)) {
      if (Files.isSymbolicLink(current)) {
        throw new PatchCodecException("Refusing to traverse symbolic link: " + current);
      }
      current = current.resolve(segment);
      if (Files.exists(current) && Files.isSymbolicLink(current)) {
        throw new PatchCodecException("Refusing to write to symbolic link: " + current);
      }
    }
    if (!current.normalize().startsWith(normalizedRoot)) {
      throw new PatchCodecException("Path escapes install root: " + validatedRelPath);
    }
    return current;
  }

  private static void validateSegment(String segment, String rawPath) throws PatchCodecException {
    if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
      throw new PatchCodecException("Unsafe path segment in: " + rawPath);
    }
    char last = segment.charAt(segment.length() - 1);
    if (last == '.' || last == ' ') {
      throw new PatchCodecException("Segment ends with dot or space in: " + rawPath);
    }
    int dot = segment.indexOf('.');
    String stem = (dot >= 0 ? segment.substring(0, dot) : segment).toUpperCase(Locale.ROOT);
    if (WINDOWS_RESERVED.contains(stem)) {
      throw new PatchCodecException("Reserved Windows device name in: " + rawPath);
    }
  }
}
