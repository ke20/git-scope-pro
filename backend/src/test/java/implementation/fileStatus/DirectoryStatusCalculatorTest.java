package implementation.fileStatus;

import implementation.fileStatus.DirectoryStatusCalculator.DirectoryIndex;
import implementation.fileStatus.DirectoryStatusCalculator.PathChange;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class DirectoryStatusCalculatorTest {

    private static final String BASE = "/repo";

    @Test
    public void newFileMarksItsParentsAsChangedOnly() {
        DirectoryIndex index = DirectoryStatusCalculator.buildIndex(List.of(new PathChange("/repo/src/New/A.php", null, true)), BASE);

        assertEquals(Set.of("/repo", "/repo/src", "/repo/src/New"), index.changedDirs());
        assertEquals(Set.of(), index.dirsWithOldFiles());
    }

    @Test
    public void modifiedFileMarksItsParentsAsHoldingOldFiles() {
        DirectoryIndex index = DirectoryStatusCalculator.buildIndex(List.of(new PathChange("/repo/src/A.php", null, false)), BASE);

        assertEquals(Set.of("/repo", "/repo/src"), index.changedDirs());
        assertEquals(Set.of("/repo", "/repo/src"), index.dirsWithOldFiles());
    }

    @Test
    public void moveMarksTheParentsOfBothPaths() {
        DirectoryIndex index = DirectoryStatusCalculator.buildIndex(List.of(new PathChange("/repo/b/X.php", "/repo/a/X.php", false)), BASE);

        assertEquals(Set.of("/repo", "/repo/a", "/repo/b"), index.changedDirs());
        assertEquals(Set.of("/repo", "/repo/a", "/repo/b"), index.dirsWithOldFiles());
    }

    @Test
    public void localEditRefreshesOnlyTheDirectoriesWhoseStatusMayChange() {
        DirectoryIndex before = DirectoryStatusCalculator.buildIndex(List.of(new PathChange("/repo/src/New/A.php", null, true)), BASE);
        DirectoryIndex after = DirectoryStatusCalculator.buildIndex(List.of(
            new PathChange("/repo/src/New/A.php", null, true),
            new PathChange("/repo/src/Foo/Bar.php", null, false)
        ), BASE);

        assertEquals(Set.of("/repo", "/repo/src", "/repo/src/Foo"), DirectoryStatusCalculator.changedDirectories(before, after));
    }

    @Test
    public void sameChangesRefreshNothing() {
        List<PathChange> changes = List.of(new PathChange("/repo/src/A.php", null, false));

        assertEquals(Set.of(), DirectoryStatusCalculator.changedDirectories(
            DirectoryStatusCalculator.buildIndex(changes, BASE),
            DirectoryStatusCalculator.buildIndex(changes, BASE)
        ));
    }
}
