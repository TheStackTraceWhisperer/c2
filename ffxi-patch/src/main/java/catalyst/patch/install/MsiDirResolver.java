package catalyst.patch.install;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves MSI {@code Directory} chains relative to pinned root directory IDs.
 */
final class MsiDirResolver {

  private final MsiDatabase db;
  private final Map<String, String> cache;

  MsiDirResolver(MsiDatabase db, Map<String, String> roots) {
    this.db = db;
    this.cache = new HashMap<>(roots);
  }

  Optional<String> resolve(String directoryId) {
    return resolveInternal(directoryId, new HashSet<>());
  }

  private Optional<String> resolveInternal(String id, Set<String> visiting) {
    String cached = cache.get(id);
    if (cached != null) {
      return Optional.of(cached);
    }
    if (!visiting.add(id)) {
      return Optional.empty();
    }
    MsiDatabase.DirectoryRow dir = db.directories().get(id);
    String parentId = dir != null ? dir.parent() : null;
    if (dir == null || parentId == null || parentId.equals(id)) {
      return Optional.empty();
    }
    Optional<String> parentPath = resolveInternal(parentId, visiting);
    if (parentPath.isEmpty()) {
      return Optional.empty();
    }
    String rawDir = dir.defaultDir();
    int colon = rawDir.indexOf(':');
    String targetPart = colon >= 0 ? rawDir.substring(0, colon) : rawDir;
    String segment = MsiDatabase.longName(targetPart);
    String resolved = (".".equals(segment) || segment.isEmpty())
        ? parentPath.get()
        : parentPath.get() + segment + "/";
    cache.put(id, resolved);
    return Optional.of(resolved);
  }
}
