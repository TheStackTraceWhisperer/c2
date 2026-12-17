package catalyst.patch.install;

import catalyst.patch.manifest.PatchPathValidator;
import net.sf.sevenzipjbinding.ArchiveFormat;
import net.sf.sevenzipjbinding.ExtractAskMode;
import net.sf.sevenzipjbinding.ExtractOperationResult;
import net.sf.sevenzipjbinding.IArchiveExtractCallback;
import net.sf.sevenzipjbinding.IArchiveOpenCallback;
import net.sf.sevenzipjbinding.IArchiveOpenVolumeCallback;
import net.sf.sevenzipjbinding.IInArchive;
import net.sf.sevenzipjbinding.IInStream;
import net.sf.sevenzipjbinding.ISequentialOutStream;
import net.sf.sevenzipjbinding.PropID;
import net.sf.sevenzipjbinding.SevenZip;
import net.sf.sevenzipjbinding.SevenZipException;
import net.sf.sevenzipjbinding.SevenZipNativeInitializationException;
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream;
import org.jspecify.annotations.Nullable;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Multi-volume RAR5 SFX archive extractor backed by {@code 7-Zip-JBinding}.
 */
public final class Rar5VolumeExtractor {

  private static final Object INIT_LOCK = new Object();
  private static volatile boolean initialized;

  private Rar5VolumeExtractor() {}

  public static void ensureInitialized() throws IOException {
    if (initialized) {
      return;
    }
    synchronized (INIT_LOCK) {
      if (!initialized) {
        try {
          SevenZip.initSevenZipFromPlatformJAR();
          initialized = true;
        } catch (SevenZipNativeInitializationException ex) {
          throw new IOException("Failed to initialize 7-Zip native library", ex);
        }
      }
    }
  }

  public static Path extractPackage(
      Path firstVolume,
      Path stagingDir,
      Predicate<String> entryFilter,
      InstallProgressListener listener)
      throws IOException {
    if (!Files.isRegularFile(firstVolume)) {
      throw new IOException("RAR5 first volume does not exist: " + firstVolume);
    }
    ensureInitialized();
    Files.createDirectories(stagingDir);
    Path volumeDir = firstVolume.toAbsolutePath().normalize().getParent();
    if (volumeDir == null) {
      throw new IOException("Cannot determine directory of " + firstVolume);
    }
    Path fileName = firstVolume.getFileName();
    String firstVolumeName = fileName != null ? fileName.toString() : "archive.part1.exe";

    try (VolumeOpenCallback volumes = new VolumeOpenCallback(volumeDir, firstVolumeName);
        RandomAccessFile firstRaf = new RandomAccessFile(firstVolume.toFile(), "r");
        IInArchive archive = SevenZip.openInArchive(
            ArchiveFormat.RAR5, new RandomAccessFileInStream(firstRaf), volumes)) {
      ExtractPlan plan = buildPlan(archive, stagingDir, entryFilter);
      listener.onProgress(new InstallProgress("Unpacking installer archive", 0L, plan.totalBytes));
      if (!plan.targets.isEmpty()) {
        int[] indices = plan.targets.keySet().stream().mapToInt(Integer::intValue).toArray();
        try (StreamExtractCallback cb = new StreamExtractCallback(
            plan.targets, plan.names, plan.totalBytes, listener)) {
          archive.extract(indices, false, cb);
        }
      }
    } catch (SevenZipException ex) {
      throw new IOException("Failed extracting RAR5 archive: " + firstVolume, ex);
    }
    return stagingDir;
  }

  private static ExtractPlan buildPlan(
      IInArchive archive, Path stagingDir, Predicate<String> entryFilter)
      throws IOException, SevenZipException {
    Map<Integer, Path> targets = new LinkedHashMap<>();
    Map<Integer, String> names = new LinkedHashMap<>();
    long totalBytes = 0L;
    int count = archive.getNumberOfItems();
    for (int i = 0; i < count; i++) {
      boolean isFolder = Boolean.TRUE.equals(archive.getProperty(i, PropID.IS_FOLDER));
      Object rawPath = archive.getProperty(i, PropID.PATH);
      if (isFolder || rawPath == null) {
        continue;
      }
      String normalized = rawPath.toString().replace('\\', '/');
      if (!entryFilter.test(normalized)) {
        continue;
      }
      Path dest = PatchPathValidator.resolveSafeTarget(stagingDir, normalized);
      targets.put(i, dest);
      names.put(i, normalized);
      Object sizeObj = archive.getProperty(i, PropID.SIZE);
      if (sizeObj instanceof Number num) {
        totalBytes += num.longValue();
      }
    }
    return new ExtractPlan(targets, names, totalBytes);
  }

  private record ExtractPlan(Map<Integer, Path> targets, Map<Integer, String> names, long totalBytes) {}

  private static final class VolumeOpenCallback
      implements IArchiveOpenCallback, IArchiveOpenVolumeCallback, Closeable {

    private final Path volumeDir;
    private final String firstVolumeName;
    private final List<RandomAccessFile> opened = new ArrayList<>();

    VolumeOpenCallback(Path volumeDir, String firstVolumeName) {
      this.volumeDir = volumeDir;
      this.firstVolumeName = firstVolumeName;
    }

    @Override
    public @Nullable Object getProperty(PropID propID) {
      return propID == PropID.NAME ? firstVolumeName : null;
    }

    @Override
    public @Nullable IInStream getStream(String filename) throws SevenZipException {
      Path volume = volumeDir.resolve(filename);
      if (!Files.isRegularFile(volume)) {
        return null;
      }
      try {
        RandomAccessFile raf = new RandomAccessFile(volume.toFile(), "r");
        opened.add(raf);
        return new RandomAccessFileInStream(raf);
      } catch (IOException ex) {
        throw new SevenZipException("Failed opening volume " + filename, ex);
      }
    }

    @Override
    public void setTotal(@Nullable Long files, @Nullable Long bytes) {}

    @Override
    public void setCompleted(@Nullable Long files, @Nullable Long bytes) {}

    @Override
    public void close() throws IOException {
      for (RandomAccessFile raf : opened) {
        raf.close();
      }
      opened.clear();
    }
  }

  private static final class StreamExtractCallback implements IArchiveExtractCallback, Closeable {

    private static final int IO_BUFFER = 64 * 1024;
    private final Map<Integer, Path> targets;
    private final Map<Integer, String> names;
    private final long totalBytes;
    private final InstallProgressListener listener;
    private final AtomicLong doneBytes = new AtomicLong(0L);
    private @Nullable OutputStream currentStream;
    private @Nullable String currentName;

    StreamExtractCallback(
        Map<Integer, Path> targets,
        Map<Integer, String> names,
        long totalBytes,
        InstallProgressListener listener) {
      this.targets = targets;
      this.names = names;
      this.totalBytes = totalBytes;
      this.listener = listener;
    }

    @Override
    public @Nullable ISequentialOutStream getStream(int index, ExtractAskMode extractAskMode)
        throws SevenZipException {
      closeCurrentStream();
      if (extractAskMode != ExtractAskMode.EXTRACT) {
        return null;
      }
      Path target = targets.get(index);
      if (target == null) {
        return null;
      }
      String name = names.getOrDefault(index, "");
      this.currentName = name;
      try {
        InstallFileOps.ensureParentDirectories(target);
        OutputStream out = new BufferedOutputStream(Files.newOutputStream(target), IO_BUFFER);
        this.currentStream = out;
        return data -> writeChunk(out, name, data);
      } catch (IOException ex) {
        throw new SevenZipException("Failed creating output file " + target, ex);
      }
    }

    private int writeChunk(OutputStream out, String name, byte[] data) throws SevenZipException {
      try {
        out.write(data);
        long done = doneBytes.addAndGet(data.length);
        listener.onProgress(new InstallProgress("Unpacking " + shortName(name), done, totalBytes));
        return data.length;
      } catch (IOException ex) {
        throw new SevenZipException("Failed writing unpacked entry " + name, ex);
      }
    }

    @Override
    public void prepareOperation(ExtractAskMode extractAskMode) {}

    @Override
    public void setOperationResult(ExtractOperationResult result) throws SevenZipException {
      closeCurrentStream();
      if (result != ExtractOperationResult.OK) {
        throw new SevenZipException("RAR5 extraction failed (" + result + ") for " + currentName);
      }
    }

    @Override
    public void setTotal(long total) {}

    @Override
    public void setCompleted(long complete) {}

    @Override
    public void close() {
      closeQuietly();
    }

    private void closeCurrentStream() throws SevenZipException {
      OutputStream out = this.currentStream;
      if (out != null) {
        this.currentStream = null;
        try {
          out.close();
        } catch (IOException ex) {
          throw new SevenZipException("Failed closing extracted stream", ex);
        }
      }
    }

    private void closeQuietly() {
      OutputStream out = this.currentStream;
      if (out != null) {
        this.currentStream = null;
        try {
          out.close();
        } catch (IOException ignored) {
          // Best effort cleanup on close
        }
      }
    }

    private static String shortName(String path) {
      int slash = path.lastIndexOf('/');
      return slash >= 0 ? path.substring(slash + 1) : path;
    }
  }
}
