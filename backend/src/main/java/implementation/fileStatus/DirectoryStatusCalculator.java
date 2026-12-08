package implementation.fileStatus;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.FileStatus;
import com.intellij.openapi.vcs.FileStatusManager;
import com.intellij.openapi.vcs.VcsException;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import git4idea.commands.Git;
import git4idea.commands.GitCommand;
import git4idea.commands.GitLineHandler;
import git4idea.repo.GitRepository;
import git4idea.repo.GitRepositoryManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Derives the status of a directory from the changes of the files below it.
 * ADDED when every file git tracks below it is new in the scope, MODIFIED when it contains any change.
 * Files that git does not track (unversioned or ignored, such as {@code .DS_Store}) do not count.
 */
public final class DirectoryStatusCalculator {

    private static final Logger LOG = Logger.getInstance(DirectoryStatusCalculator.class);

    /** A tracked file of the scope: its path, its old path when it moved, and whether it is new. */
    record PathChange(@NotNull String path, @Nullable String movedFrom, boolean newFile) {
    }

    /** Directories with a change below them, and among them those that held files before the scope. */
    record DirectoryIndex(Set<String> changedDirs, Set<String> dirsWithOldFiles) {
        static final DirectoryIndex EMPTY = new DirectoryIndex(Set.of(), Set.of());

        /** Directories where every change is a new file: candidates for ADDED. */
        Set<String> onlyNewDirs() {
            Set<String> dirs = new HashSet<>(changedDirs);
            dirs.removeAll(dirsWithOldFiles);

            return dirs;
        }
    }

    private record Index(Map<String, Change> changes, DirectoryIndex dirs) {
    }

    private volatile Index index;

    @Nullable FileStatus getStatus(@NotNull VirtualFile dir, @NotNull Map<String, Change> changes, @NotNull Set<String> addedDirs, @NotNull String basePath) {
        DirectoryIndex dirs = indexFor(changes, basePath);
        String path = dir.getPath();
        if (!dirs.changedDirs().contains(path)) {
            return null;
        }

        return addedDirs.contains(path) ? FileStatus.ADDED : FileStatus.MODIFIED;
    }

    /**
     * Directories that did not exist before the scope: every file git tracks below them is new in the changes.
     * Runs one {@code git ls-files} per repository on the candidate directories. Must run on a background thread.
     */
    public static @NotNull Set<String> addedDirectories(@NotNull Project project, @Nullable Map<String, Change> changes) {
        String basePath = project.getBasePath();
        if (basePath == null || changes == null || changes.isEmpty()) {
            return Set.of();
        }

        Set<String> candidates = buildIndex(toPathChanges(changes), basePath).onlyNewDirs();
        if (candidates.isEmpty()) {
            return Set.of();
        }

        List<String> trackedFiles = new ArrayList<>();
        for (GitRepository repository : GitRepositoryManager.getInstance(project).getRepositories()) {
            trackedFiles.addAll(trackedFilesBelow(repository, topMost(candidates)));
        }

        return addedDirectories(candidates, trackedFiles, changes.keySet());
    }

    /** Candidates minus the directories that hold a tracked file which is not in the changes, i.e. an old file. */
    static Set<String> addedDirectories(Set<String> candidates, Collection<String> trackedFiles, Set<String> changedPaths) {
        Set<String> added = new HashSet<>(candidates);
        Set<String> dirsWithOldFile = new HashSet<>();
        for (String file : trackedFiles) {
            if (changedPaths.contains(file)) {
                continue;
            }

            /* Every parent holds this old file, even above a parent that is not a candidate.
               Example: tests/Catalog/BookTest.php makes tests MODIFIED, although tests/Catalog is no candidate. */
            String dir = parentOf(file);
            while (dir != null && dirsWithOldFile.add(dir)) {
                added.remove(dir);
                dir = parentOf(dir);
            }
        }

        return added;
    }

    /**
     * Asks the platform to recompute only the directories whose status may differ between two snapshots.
     * Local edits change the map without a full file status refresh, so without this a directory keeps its old color.
     */
    public static void refreshChangedDirectories(@NotNull Project project,
                                                 @Nullable Map<String, Change> previous, @NotNull Set<String> previousAdded,
                                                 @Nullable Map<String, Change> current, @NotNull Set<String> currentAdded) {
        String basePath = project.getBasePath();
        if (basePath == null || (previous == current && previousAdded.equals(currentAdded))) {
            return;
        }

        DirectoryIndex before = previous == null ? DirectoryIndex.EMPTY : buildIndex(toPathChanges(previous), basePath);
        DirectoryIndex after = current == null ? DirectoryIndex.EMPTY : buildIndex(toPathChanges(current), basePath);
        Set<String> dirs = changedDirectories(before, after);
        addSymmetricDifference(previousAdded, currentAdded, dirs);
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

    /** Candidates whose parent is not a candidate: listing their files covers all the others. */
    static Set<String> topMost(Set<String> candidates) {
        Set<String> top = new HashSet<>();
        for (String dir : candidates) {
            if (!candidates.contains(parentOf(dir))) {
                top.add(dir);
            }
        }

        return top;
    }

    private DirectoryIndex indexFor(Map<String, Change> changes, String basePath) {
        Index current = index;
        if (current != null && current.changes() == changes) {
            return current.dirs();
        }

        current = new Index(changes, buildIndex(toPathChanges(changes), basePath));
        index = current;

        return current.dirs();
    }

    /** Absolute paths of the files git tracks below the given directories of this repository. */
    private static List<String> trackedFilesBelow(GitRepository repository, Set<String> dirs) {
        String root = repository.getRoot().getPath();
        List<String> relativeDirs = new ArrayList<>();
        for (String dir : dirs) {
            if (dir.startsWith(root + "/")) {
                relativeDirs.add(dir.substring(root.length() + 1));
            }
        }
        if (relativeDirs.isEmpty()) {
            return List.of();
        }

        GitLineHandler handler = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.LS_FILES);
        handler.setSilent(true);
        handler.endOptions();
        handler.addParameters(relativeDirs);
        try {
            List<String> files = new ArrayList<>();
            for (String line : Git.getInstance().runCommand(handler).getOutputOrThrow().split("\n")) {
                if (!line.isBlank()) {
                    files.add(root + "/" + line);
                }
            }

            return files;
        } catch (VcsException e) {
            LOG.warn("Could not list the tracked files of " + relativeDirs + " in " + root, e);

            return List.of();
        }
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

    private static @Nullable String parentOf(String path) {
        int slash = path.lastIndexOf('/');

        return slash > 0 ? path.substring(0, slash) : null;
    }
}
