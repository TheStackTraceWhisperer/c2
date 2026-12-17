package catalyst.patch.install;

/**
 * Listener receiving progress updates during base game data installation.
 */
@FunctionalInterface
public interface InstallProgressListener {

  InstallProgressListener NOOP = progress -> {};

  void onProgress(InstallProgress progress);
}
