package implementation.fileStatus;

import com.intellij.openapi.vcs.FileStatus;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ChangeListManager;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileVisitor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Derives the status of a directory from the changes of the files below it.
 * ADDED when every file below it is new in the scope, MODIFIED when it contains any change.
 * Files that git does not track (unversioned or ignored, such as {@code .DS_Store}) do not count.
 */
final class DirectoryStatusCalculator {

    private record Index(Map<String, Change> changes, Set<String> changedDirs, Set<String> dirsWithOldFiles) {
    }

    private final ChangeListManager changeListManager;
    private volatile Index index;
    private final Map<String, FileStatus> addedCheckCache = new ConcurrentHashMap<>();

    DirectoryStatusCalculator(@NotNull ChangeListManager changeListManager) {
        this.changeListManager = changeListManager;
    }

    @Nullable FileStatus getStatus(@NotNull VirtualFile dir, @NotNull Map<String, Change> changes, @NotNull String basePath) {
        Index current = indexFor(changes, basePath);
        String path = dir.getPath();
        if (!current.changedDirs().contains(path)) {
            return null;
        }

        if (current.dirsWithOldFiles().contains(path)) {
            return FileStatus.MODIFIED;
        }

        return addedCheckCache.computeIfAbsent(path, p -> onlyNewFilesBelow(dir, current.changes()) ? FileStatus.ADDED : FileStatus.MODIFIED);
    }

    private Index indexFor(Map<String, Change> changes, String basePath) {
        Index current = index;
        if (current != null && current.changes() == changes) {
            return current;
        }

        Set<String> changedDirs = new HashSet<>();
        Set<String> dirsWithOldFiles = new HashSet<>();
        for (Map.Entry<String, Change> entry : new HashMap<>(changes).entrySet()) {
            boolean oldFile = entry.getValue().getType() != Change.Type.NEW;
            String dir = parentOf(entry.getKey());
            while (dir != null && dir.startsWith(basePath)) {
                changedDirs.add(dir);
                if (oldFile) {
                    dirsWithOldFiles.add(dir);
                }
                dir = parentOf(dir);
            }
        }

        current = new Index(changes, changedDirs, dirsWithOldFiles);
        addedCheckCache.clear();
        index = current;

        return current;
    }

    /** True when every tracked file below the directory is in the changes, so the directory did not exist before. */
    private boolean onlyNewFilesBelow(VirtualFile dir, Map<String, Change> changes) {
        boolean[] foundOldFile = {false};
        VfsUtilCore.visitChildrenRecursively(dir, new VirtualFileVisitor<Void>() {
            @Override
            public @NotNull Result visitFileEx(@NotNull VirtualFile file) {
                if (foundOldFile[0] || changeListManager.isIgnoredFile(file)) {
                    return SKIP_CHILDREN;
                }

                if (!file.isDirectory() && !changes.containsKey(file.getPath()) && !changeListManager.isUnversioned(file)) {
                    foundOldFile[0] = true;
                    return SKIP_CHILDREN;
                }

                return CONTINUE;
            }
        });

        return !foundOldFile[0];
    }

    private static @Nullable String parentOf(String path) {
        int slash = path.lastIndexOf('/');

        return slash > 0 ? path.substring(0, slash) : null;
    }
}
