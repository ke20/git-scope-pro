package implementation.fileStatus;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class DeletedPathsServiceTest {

    private static final String BASE = "/repo";

    @Test
    public void deletedDirectoryHangsBelowItsClosestExistingParent() {
        DeletedPathsService.Index index = DeletedPathsService.buildIndex(
            List.of("/repo/src/Old/A.php", "/repo/src/Old/Sub/B.php"),
            BASE,
            Set.of("/repo", "/repo/src")::contains
        );

        assertEquals(Set.of("/repo/src/Old", "/repo/src/Old/Sub"), index.deletedDirs());
        assertEquals(Map.of(
            "/repo/src", Set.of("/repo/src/Old"),
            "/repo/src/Old", Set.of("/repo/src/Old/A.php", "/repo/src/Old/Sub"),
            "/repo/src/Old/Sub", Set.of("/repo/src/Old/Sub/B.php")
        ), index.childrenByParent());
    }

    @Test
    public void fileDeletedFromExistingDirectoryAddsNoGhost() {
        DeletedPathsService.Index index = DeletedPathsService.buildIndex(
            List.of("/repo/src/A.php"),
            BASE,
            Set.of("/repo", "/repo/src")::contains
        );

        assertSame(DeletedPathsService.Index.EMPTY, index);
    }

    @Test
    public void directoryOutsideTheProjectIsIgnored() {
        DeletedPathsService.Index index = DeletedPathsService.buildIndex(
            List.of("/other/Old/A.php"),
            BASE,
            path -> false
        );

        assertSame(DeletedPathsService.Index.EMPTY, index);
    }
}
