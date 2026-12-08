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

    @Test
    public void newDirectoryStaysAddedNextToAnIgnoredFile() {
        Set<String> candidates = Set.of("/repo/src/Review");
        List<String> trackedFiles = List.of("/repo/src/Review/Review.php");

        assertEquals(candidates, DirectoryStatusCalculator.addedDirectories(candidates, trackedFiles, Set.of("/repo/src/Review/Review.php")));
    }

    @Test
    public void trackedOldFileMakesTheDirectoryAndItsCandidateParentsModified() {
        Set<String> candidates = Set.of("/repo/lib", "/repo/lib/New", "/repo/lib/Other");
        List<String> trackedFiles = List.of("/repo/lib/New/A.php", "/repo/lib/New/Old.php", "/repo/lib/Other/B.php");
        Set<String> changedPaths = Set.of("/repo/lib/New/A.php", "/repo/lib/Other/B.php");

        assertEquals(Set.of("/repo/lib/Other"), DirectoryStatusCalculator.addedDirectories(candidates, trackedFiles, changedPaths));
    }

    @Test
    public void onlyTopMostCandidatesAreListed() {
        assertEquals(Set.of("/repo/src/Review"), DirectoryStatusCalculator.topMost(Set.of("/repo/src/Review", "/repo/src/Review/Sub")));
    }

    @Test
    public void oldFileInANonCandidateSubdirectoryMakesTheCandidateModified() {
        Set<String> candidates = Set.of("/repo/tests", "/repo/tests/Review");
        List<String> trackedFiles = List.of("/repo/tests/Catalog/BookTest.php", "/repo/tests/Review/ReviewTest.php");

        assertEquals(Set.of("/repo/tests/Review"), DirectoryStatusCalculator.addedDirectories(candidates, trackedFiles, Set.of("/repo/tests/Review/ReviewTest.php")));
    }
}
