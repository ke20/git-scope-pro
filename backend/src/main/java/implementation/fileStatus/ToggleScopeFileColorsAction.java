package implementation.fileStatus;

import com.intellij.ide.projectView.ProjectView;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import org.jetbrains.annotations.NotNull;
import service.ViewService;
import settings.GitScopeSettings;

/** Shows or hides the Git Scope colors and deleted directories in the Project view, from its options menu. */
public final class ToggleScopeFileColorsAction extends ToggleAction implements DumbAware {

    @Override
    public boolean isSelected(@NotNull AnActionEvent e) {
        return GitScopeSettings.getInstance().isScopeFileColors();
    }

    @Override
    public void setSelected(@NotNull AnActionEvent e, boolean state) {
        GitScopeSettings.getInstance().setScopeFileColors(state);
        refreshOpenProjects();
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    /** Repaints file colors and rebuilds the Project view of every open project after the setting changed. */
    public static void refreshOpenProjects() {
        for (Project project : ProjectManager.getInstance().getOpenProjects()) {
            if (project.isDisposed()) {
                continue;
            }

            ViewService viewService = project.getService(ViewService.class);
            if (viewService != null && !viewService.isDisposed()) {
                viewService.refreshFileColors();
            }
            ProjectView.getInstance(project).refresh();
        }
    }
}
