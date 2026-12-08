package implementation.fileStatus;

import com.intellij.icons.AllIcons;
import com.intellij.ide.projectView.PresentationData;
import com.intellij.ide.projectView.ProjectViewNode;
import com.intellij.ide.projectView.ViewSettings;
import com.intellij.ide.util.treeView.AbstractTreeNode;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.FileStatus;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.JBColor;
import com.intellij.ui.SimpleTextAttributes;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Ghost node for a directory or file of the scope that is no longer on disk, shown red and struck through. */
final class DeletedPathNode extends ProjectViewNode<String> {

    /**
     * Red in both light and dark themes. The color must be set here: with no color, the tree replaces the
     * attributes with the file status color and the strikethrough is lost.
     */
    private static final SimpleTextAttributes DELETED_ATTRIBUTES =
        new SimpleTextAttributes(SimpleTextAttributes.STYLE_STRIKEOUT, new JBColor(0xC7222D, 0xF75464));

    private final boolean directory;

    DeletedPathNode(@NotNull Project project, @NotNull String path, @NotNull ViewSettings settings, boolean directory) {
        super(project, path, settings);
        this.directory = directory;
    }

    static @NotNull List<AbstractTreeNode<?>> childrenOf(@NotNull Project project, @NotNull String parentPath, @NotNull ViewSettings settings) {
        DeletedPathsService service = project.getService(DeletedPathsService.class);
        List<AbstractTreeNode<?>> nodes = new ArrayList<>();
        for (String path : service.getDeletedChildren(parentPath)) {
            nodes.add(new DeletedPathNode(project, path, settings, service.isDeletedDirectory(path)));
        }

        return nodes;
    }

    @Override
    public @NotNull Collection<? extends AbstractTreeNode<?>> getChildren() {
        Project project = getProject();
        if (!directory || project == null || project.isDisposed()) {
            return List.of();
        }

        return childrenOf(project, getValue(), getSettings());
    }

    @Override
    public boolean contains(@NotNull VirtualFile file) {
        return false;
    }

    @Override
    public boolean isAlwaysLeaf() {
        return !directory;
    }

    @Override
    public boolean canNavigate() {
        return false;
    }

    @Override
    public @NotNull FileStatus getFileStatus() {
        return FileStatus.DELETED;
    }

    /** Same weights as the platform directory and file nodes, so ghosts sort among them. */
    @Override
    public int getTypeSortWeight(boolean sortByType) {
        return directory ? 3 : 20;
    }

    @Override
    protected void update(@NotNull PresentationData presentation) {
        String path = getValue();
        String name = path.substring(path.lastIndexOf('/') + 1);
        presentation.setPresentableText(name);
        presentation.addText(name, DELETED_ATTRIBUTES);
        presentation.setIcon(directory ? AllIcons.Nodes.Folder : FileTypeManager.getInstance().getFileTypeByFileName(name).getIcon());
        presentation.setTooltip("Deleted in the current Git Scope");
    }
}
