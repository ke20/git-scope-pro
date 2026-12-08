package implementation.fileStatus;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.FileStatus;
import com.intellij.openapi.vcs.FileStatusManager;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ChangeListManager;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileVisitor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Derives the status of a directory from the changes of the files below it.
 * ADDED when every file below it is new in the scope, MODIFIED when it contains any change.
 * Files that git does not track (unversioned or ignored, such as {@code .DS_Store}) do not count.
 */
public final class DirectoryStatusCalculator {

    /** A tracked file of the scope: its path, its old path when it moved, and whether it is new. */
    record PathChange(@NotNull String path, @Nullable String movedFrom, boolean newFile) {
    }

    /** Directories with a change below them, and among them those that held files before the scope. */
    record DirectoryIndex(Set<String> changedDirs, Set<String> dirsWithOldFiles) {
        static final DirectoryIndex EMPTY = new DirectoryIndex(Set.of(), Set.of());
    }

    /** Index built for one changes map, with the ADDED checks already done for it. */
    private record Index(Map<String, Change> changes, DirectoryIndex dirs, Map<String, FileStatus> addedChecks) {
    }

    private final Project project;
    private volatile Index index;

    DirectoryStatusCalculator(@NotNull Project project) {
        this.project = project;
    }

    @Nullable FileStatus getStatus(@NotNull VirtualFile dir, @NotNull Map<String, Change> changes, @NotNull String basePath) {
        Index current = indexFor(changes, basePath);
        String path = dir.getPath();
        if (!current.dirs().changedDirs().contains(path)) {
            return null;
        }

        if (current.dirs().dirsWithOldFiles().contains(path)) {
            return FileStatus.MODIFIED;
        }

        return current.addedChecks().computeIfAbsent(path, p -> onlyNewFilesBelow(dir, current.changes()) ? FileStatus.ADDED : FileStatus.MODIFIED);
    }

    /**
     * Asks the platform to recompute only the directories whose status may differ between two changes maps.
     * Local edits change the map without a full file status refresh, so without this a directory keeps its old color.
     */
    public static void refreshChangedDirectories(@NotNull Project project, @Nullable Map<String, Change> previous, @Nullable Map<String, Change> current) {
        String basePath = project.getBasePath();
        if (basePath == null || previous == current) {
            return;
        }

        DirectoryIndex before = previous == null ? DirectoryIndex.EMPTY : buildIndex(toPathChanges(previous), basePath);
        DirectoryIndex after = current == null ? DirectoryIndex.EMPTY : buildIndex(toPathChanges(current), basePath);
        Set<String> dirs = changedDirectories(before, after);
        if (dirs.isEmpty()) {
            return;
        }

        FileStatusManager fileStatusManager = FileStatusManager.getInstance(project);
        LocalFileSystem fileSystem = LocalFileSystem.getInstance();
        for (String dir : dirs) {
            VirtualFile file = fileSystem.findFileByPath(dir);
            if (file != null) {
                fileStatusManager.fileStatusChanged(file);
            }
        }
    }

    /** Directories that joined or left either set, so their color may have changed. */
    static Set<String> changedDirectories(DirectoryIndex before, DirectoryIndex after) {
        Set<String> dirs = new HashSet<>();
        addSymmetricDifference(before.changedDirs(), after.changedDirs(), dirs);
        addSymmetricDifference(before.dirsWithOldFiles(), after.dirsWithOldFiles(), dirs);

        return dirs;
    }

    /**
     * A new file marks its parents as changed. Any other change also marks them as holding old files.
     * A move marks the parents of both its old and its new path.
     * Example: deleting {@code src/A/x.php} puts {@code src/A} and {@code src} in both sets.
     */
    static DirectoryIndex buildIndex(Collection<PathChange> changes, String basePath) {
        Set<String> changedDirs = new HashSet<>();
        Set<String> dirsWithOldFiles = new HashSet<>();
        for (PathChange change : changes) {
            addParents(change.path(), !change.newFile(), basePath, changedDirs, dirsWithOldFiles);
            if (change.movedFrom() != null) {
                addParents(change.movedFrom(), true, basePath, changedDirs, dirsWithOldFiles);
            }
        }

        return new DirectoryIndex(changedDirs, dirsWithOldFiles);
    }

    private Index indexFor(Map<String, Change> changes, String basePath) {
        Index current = index;
        if (current != null && current.changes() == changes) {
            return current;
        }

        current = new Index(changes, buildIndex(toPathChanges(changes), basePath), new ConcurrentHashMap<>());
        index = current;

        return current;
    }

    /** Untracked files enter the changes when the tool window shows them; they never count for directories. */
    private static List<PathChange> toPathChanges(Map<String, Change> changes) {
        List<PathChange> pathChanges = new ArrayList<>();
        for (Map.Entry<String, Change> entry : new HashMap<>(changes).entrySet()) {
            Change change = entry.getValue();
            FileStatus status = change.getFileStatus();
            if (status == FileStatus.UNKNOWN || status == FileStatus.IGNORED) {
                continue;
            }

            ContentRevision before = change.getBeforeRevision();
            String beforePath = before == null ? null : before.getFile().getPath();
            String movedFrom = beforePath == null || beforePath.equals(entry.getKey()) ? null : beforePath;
            pathChanges.add(new PathChange(entry.getKey(), movedFrom, change.getType() == Change.Type.NEW));
        }

        return pathChanges;
    }

    private static void addParents(String path, boolean oldFile, String basePath, Set<String> changedDirs, Set<String> dirsWithOldFiles) {
        String dir = parentOf(path);
        while (dir != null && dir.startsWith(basePath)) {
            changedDirs.add(dir);
            if (oldFile) {
                dirsWithOldFiles.add(dir);
            }
            dir = parentOf(dir);
        }
    }

    private static void addSymmetricDifference(Set<String> first, Set<String> second, Set<String> result) {
        for (String path : first) {
            if (!second.contains(path)) {
                result.add(path);
            }
        }
        for (String path : second) {
            if (!first.contains(path)) {
                result.add(path);
            }
        }
    }

    /** True when every tracked file below the directory is in the changes, so the directory did not exist before. */
    private boolean onlyNewFilesBelow(VirtualFile dir, Map<String, Change> changes) {
        ChangeListManager changeListManager = ChangeListManager.getInstance(project);
        boolean[] foundOldFile = {false};
        VfsUtilCore.visitChildrenRecursively(dir, new VirtualFileVisitor<Void>(VirtualFileVisitor.NO_FOLLOW_SYMLINKS) {
            @Override
            public @NotNull Result visitFileEx(@NotNull VirtualFile file) {
                if (foundOldFile[0]) {
                    return skipTo(dir);
                }

                if (changeListManager.isIgnoredFile(file)) {
                    return SKIP_CHILDREN;
                }

                if (!file.isDirectory() && !changes.containsKey(file.getPath()) && !changeListManager.isUnversioned(file)) {
                    foundOldFile[0] = true;

                    return skipTo(dir);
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
