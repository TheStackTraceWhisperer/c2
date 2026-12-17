package catalyst.patch.install;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Windows Installer ({@code .msi}) database tables required for unpacking FFXI base media.
 */
public final class MsiDatabase implements AutoCloseable {

  public record DirectoryRow(@Nullable String parent, String defaultDir) {}

  public record ComponentRow(String directory, @Nullable String condition) {}

  public record FileRow(String key, String component, String name, long size) {}

  public record MediaRow(int lastSequence, String cabinet) {}

  private final Ole2CompoundFile cfb;
  private final Map<String, String> properties;
  private final Map<String, DirectoryRow> directories;
  private final Map<String, ComponentRow> components;
  private final List<FileRow> files;
  private final List<MediaRow> media;
  private final Map<String, byte[]> fileHashes;

  private MsiDatabase(
      Ole2CompoundFile cfb,
      Map<String, String> properties,
      Map<String, DirectoryRow> directories,
      Map<String, ComponentRow> components,
      List<FileRow> files,
      List<MediaRow> media,
      Map<String, byte[]> fileHashes) {
    this.cfb = cfb;
    this.properties = properties;
    this.directories = directories;
    this.components = components;
    this.files = files;
    this.media = media;
    this.fileHashes = fileHashes;
  }

  public static MsiDatabase open(Path msiPath) throws IOException {
    Ole2CompoundFile cfb = Ole2CompoundFile.open(msiPath);
    try {
      MsiTableReader reader = MsiTableReader.load(cfb);
      return new MsiDatabase(
          cfb,
          MsiDatabaseLoader.loadProperties(reader),
          MsiDatabaseLoader.loadDirectories(reader),
          MsiDatabaseLoader.loadComponents(reader),
          MsiDatabaseLoader.loadFiles(reader),
          MsiDatabaseLoader.loadMedia(reader),
          MsiDatabaseLoader.loadHashes(reader));
    } catch (IOException | RuntimeException ex) {
      cfb.close();
      throw ex;
    }
  }

  public Optional<byte[]> readStream(String streamName) throws IOException {
    return cfb.readStream(streamName);
  }

  public Map<String, DirectoryRow> directories() {
    return directories;
  }

  public Map<String, ComponentRow> components() {
    return components;
  }

  public List<FileRow> files() {
    return files;
  }

  public List<MediaRow> media() {
    return media;
  }

  public Optional<byte[]> expectedMd5(String fileKey) {
    byte[] md5 = fileHashes.get(fileKey);
    return md5 != null ? Optional.of(md5.clone()) : Optional.empty();
  }

  public boolean componentInstalled(String component) {
    ComponentRow row = components.get(component);
    return row != null && conditionHolds(row.condition());
  }

  public boolean conditionHolds(@Nullable String condition) {
    if (condition == null) {
      return true;
    }
    String trimmed = condition.trim();
    if (trimmed.isEmpty()) {
      return true;
    }
    int eq = trimmed.indexOf('=');
    if (eq < 0) {
      String val = properties.get(trimmed);
      return val != null && !val.isEmpty();
    }
    String prop = trimmed.substring(0, eq).trim();
    String want = trimmed.substring(eq + 1).trim();
    if (want.length() >= 2 && want.startsWith("\"") && want.endsWith("\"")) {
      want = want.substring(1, want.length() - 1);
    }
    return want.equals(properties.getOrDefault(prop, ""));
  }

  public static String longName(String shortOrLong) {
    int pipe = shortOrLong.lastIndexOf('|');
    return pipe >= 0 ? shortOrLong.substring(pipe + 1) : shortOrLong;
  }

  @Override
  public void close() throws IOException {
    cfb.close();
  }
}
