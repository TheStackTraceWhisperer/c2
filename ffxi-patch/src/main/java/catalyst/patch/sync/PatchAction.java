package catalyst.patch.sync;

/**
 * Planned sync action for a single manifest file.
 */
public enum PatchAction {
  UP_TO_DATE,
  STAGE_READY,
  DIRECT,
  DELTA
}
