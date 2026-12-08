package implementation.fileStatus;

import com.intellij.ide.projectView.ProjectView;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vfs.LocalFileSystem;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Keeps the directories of the current scope that no longer exist on disk, so the Project view can
 * show them as ghost nodes.
 * Example: deleting {@code src/Old/A.php} and {@code src/Old/Sub/B.php} gives the ghost {@code src/Old}
 * under {@code src}, with {@code A.php} and {@code Sub} below it.
 */
@Service(Service.Level.PROJECT)
public final class DeletedPathsService {

    record Index(Map<String, Set<String>> childrenByParent, Set<String> deletedDirs) {
        static final Index EMPTY = new Index(Map.of(), Set.of());
    }

    private final Project project;
    private volatile Index index = Index.EMPTY;

    public DeletedPathsService(@NotNull Project project) {
        this.project = project;
    }

    /** Rebuilds the index from the changes of the active scope and refreshes the Project view when it differs. */
    public void update(@Nullable Map<String, Change> changes) {
        String basePath = project.getBasePath();
        Index updated = changes == null || basePath == null ? Index.EMPTY : buildIndex(changes, basePath);
        if (updated.equals(index)) {
            return;
        }

        index = updated;
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!project.isDisposed()) {
                ProjectView.getInstance(project).refresh();
            }
        });
    }

    /** Deleted directories and files to show below the given path, sorted by path. */
    @NotNull Set<String> getDeletedChildren(@NotNull String parentPath) {
        return index.childrenByParent().getOrDefault(parentPath, Collections.emptySet());
    }

    boolean isDeletedDirectory(@NotNull String path) {
        return index.deletedDirs().contains(path);
    }

    private static Index buildIndex(Map<String, Change> changes, String basePath) {
        Set<String> goneFiles = new HashSet<>();
        for (Change change : new HashMap<>(changes).values()) {
            String goneFile = goneFilePath(change);
            if (goneFile != null) {
                goneFiles.add(goneFile);
            }
        }

        LocalFileSystem fileSystem = LocalFileSystem.getInstance();

        return buildIndex(goneFiles, basePath, dir -> fileSystem.findFileByPath(dir) != null);
    }

    static Index buildIndex(Collection<String> goneFiles, String basePath, Predicate<String> exists) {
        Set<String> deletedDirs = new HashSet<>();
        for (String goneFile : goneFiles) {
            String dir = parentOf(goneFile);
            while (dir != null && dir.startsWith(basePath + "/") && !deletedDirs.contains(dir) && !exists.test(dir)) {
                deletedDirs.add(dir);
                dir = parentOf(dir);
            }
        }

        if (deletedDirs.isEmpty()) {
            return Index.EMPTY;
        }

        /* A deleted directory hangs below its parent, existing or not. A gone file only shows when its
           directory is deleted too: a file deleted from an existing directory stays out of the tree. */
        Map<String, Set<String>> childrenByParent = new HashMap<>();
        for (String dir : deletedDirs) {
            childrenByParent.computeIfAbsent(parentOf(dir), p -> new TreeSet<>()).add(dir);
        }
        for (String file : goneFiles) {
            String parent = parentOf(file);
            if (deletedDirs.contains(parent)) {
                childrenByParent.computeIfAbsent(parent, p -> new TreeSet<>()).add(file);
            }
        }

        return new Index(childrenByParent, deletedDirs);
    }

    /** Path of the file before the change when it is no longer there: a deletion, or the source of a move. */
    private static @Nullable String goneFilePath(Change change) {
        ContentRevision before = change.getBeforeRevision();
        if (before == null) {
            return null;
        }

        ContentRevision after = change.getAfterRevision();
        String beforePath = before.getFile().getPath();
        if (after != null && after.getFile().getPath().equals(beforePath)) {
            return null;
        }

        return beforePath;
    }

    static @Nullable String parentOf(String path) {
        int slash = path.lastIndexOf('/');

        return slash > 0 ? path.substring(0, slash) : null;
    }
}
