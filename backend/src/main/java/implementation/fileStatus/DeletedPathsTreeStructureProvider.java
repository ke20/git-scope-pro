package implementation.fileStatus;

import com.intellij.ide.projectView.TreeStructureProvider;
import com.intellij.ide.projectView.ViewSettings;
import com.intellij.ide.projectView.impl.nodes.PsiDirectoryNode;
import com.intellij.ide.util.treeView.AbstractTreeNode;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import settings.GitScopeSettings;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Adds the directories deleted in the current scope to the Project view, below their closest existing parent. */
public final class DeletedPathsTreeStructureProvider implements TreeStructureProvider, DumbAware {

    @Override
    public @NotNull Collection<AbstractTreeNode<?>> modify(@NotNull AbstractTreeNode<?> parent, @NotNull Collection<AbstractTreeNode<?>> children, @Nullable ViewSettings settings) {
        if (!(parent instanceof PsiDirectoryNode directoryNode) || !GitScopeSettings.getInstance().isScopeFileColors()) {
            return children;
        }

        Project project = directoryNode.getProject();
        VirtualFile directory = directoryNode.getVirtualFile();
        if (project == null || project.isDisposed() || directory == null) {
            return children;
        }

        List<AbstractTreeNode<?>> ghosts = DeletedPathNode.childrenOf(project, directory.getPath(), settings != null ? settings : ViewSettings.DEFAULT);
        if (ghosts.isEmpty()) {
            return children;
        }

        List<AbstractTreeNode<?>> result = new ArrayList<>(children);
        result.addAll(ghosts);

        return result;
    }
}
