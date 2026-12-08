package implementation.fileStatus;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.PopupStep;
import com.intellij.openapi.ui.popup.util.BaseListPopupStep;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vcs.VcsException;
import git4idea.commands.Git;
import git4idea.commands.GitCommand;
import git4idea.commands.GitLineHandler;
import git4idea.repo.GitRepository;
import git4idea.repo.GitRepositoryManager;
import model.MyModel;
import model.TargetBranchMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import service.ScopeSinceService;
import service.ViewService;
import utils.ScopeRefRange;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Lets the user narrow the active Git Scope tab to the changes since one of the branch commits. */
public final class ScopeSinceAction extends AnAction implements DumbAware {

    private static final Logger LOG = Logger.getInstance(ScopeSinceAction.class);
    private static final int MAX_COMMITS = 100;
    private static final String SEPARATOR = "\u001f";

    private record Choice(String label, @Nullable ScopeSinceService.Since since) {
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        MyModel model = currentBranchTab(e.getProject());
        e.getPresentation().setEnabled(model != null);
        if (model == null) {
            e.getPresentation().setText("Git Scope Since…");

            return;
        }

        ScopeSinceService.Since since = e.getProject().getService(ScopeSinceService.class).get(model);
        e.getPresentation().setText(since == null ? "Git Scope Since: Whole Branch…" : "Git Scope Since: " + since.shortHash() + "…");
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        MyModel model = currentBranchTab(project);
        GitRepository repository = project == null ? null : projectRepository(project);
        if (model == null || repository == null) {
            return;
        }

        int repositoryCount = GitRepositoryManager.getInstance(project).getRepositories().size();
        String savedRef = model.getTargetBranchMap().resolve(repository, repositoryCount);
        if (savedRef == null) {
            return;
        }

        String branchRef = ScopeRefRange.stripRange(savedRef);
        List<Choice> choices = ProgressManager.getInstance().runProcessWithProgressSynchronously(
            () -> loadChoices(model, repository, branchRef),
            "Loading Branch Commits",
            true,
            project
        );

        ScopeSinceService sinceService = project.getService(ScopeSinceService.class);
        ScopeSinceService.Since current = sinceService.get(model);
        String currentCommit = current == null ? null : current.commitHash();
        BaseListPopupStep<Choice> step = new BaseListPopupStep<>("Show Changes Since", choices) {
            @Override
            public @NotNull String getTextFor(Choice choice) {
                return choice.label();
            }

            @Override
            public Icon getIconFor(Choice choice) {
                return Objects.equals(commitOf(choice), currentCommit) ? AllIcons.Actions.Checked : AllIcons.Empty;
            }

            @Override
            public @Nullable PopupStep<?> onChosen(Choice choice, boolean finalChoice) {
                return doFinalStep(() -> apply(project, model, choice.since()));
            }
        };
        step.setDefaultOptionIndex(Math.max(0, choices.stream().map(ScopeSinceAction::commitOf).toList().indexOf(currentCommit)));

        JBPopupFactory.getInstance().createListPopup(step).showInBestPositionFor(e.getDataContext());
    }

    private static @Nullable String commitOf(Choice choice) {
        return choice.since() == null ? null : choice.since().commitHash();
    }

    private static void apply(Project project, MyModel model, @Nullable ScopeSinceService.Since since) {
        ViewService viewService = project.getService(ViewService.class);
        if (viewService == null || viewService.isDisposed()) {
            return;
        }

        project.getService(ScopeSinceService.class).set(model, since);
        viewService.refreshTabName(model);
        viewService.incrementUpdate();
        viewService.collectChanges(model, true);
    }

    /** "Whole branch" first, then the commits of the branch, newest first, as {@code git log} lists them. */
    private static List<Choice> loadChoices(MyModel model, GitRepository repository, String branchRef) {
        List<Choice> choices = new ArrayList<>();
        choices.add(new Choice("Whole Branch (" + branchRef + ")", null));

        GitLineHandler handler = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.LOG);
        handler.setSilent(true);
        handler.addParameters("--first-parent", "-n", String.valueOf(MAX_COMMITS),
            "--format=%H" + SEPARATOR + "%P" + SEPARATOR + "%h" + SEPARATOR + "%s", branchRef + "..HEAD");
        try {
            for (String line : Git.getInstance().runCommand(handler).getOutputOrThrow().split("\n")) {
                String[] parts = line.split(SEPARATOR, 4);
                if (parts.length < 4 || parts[1].isBlank()) {
                    continue;
                }

                String parentHash = parts[1].split(" ")[0];
                String label = parts[2] + "  " + StringUtil.shortenTextWithEllipsis(parts[3], 70, 0);
                choices.add(new Choice(label, new ScopeSinceService.Since(model.getName(), TargetBranchMap.repoKey(repository), parts[0], parentHash, parts[2], null)));
            }
        } catch (VcsException ex) {
            LOG.warn("Could not list the commits of " + branchRef + "..HEAD", ex);
        }

        return choices;
    }

    /** Active tab when it compares against a ref; the HEAD tab has no branch commits to choose from. */
    private static @Nullable MyModel currentBranchTab(@Nullable Project project) {
        if (project == null || project.isDisposed()) {
            return null;
        }

        ViewService viewService = project.getService(ViewService.class);
        if (viewService == null || viewService.isDisposed()) {
            return null;
        }

        MyModel model = viewService.getCurrent();
        if (model == null || model.isHeadTab() || model.getTargetBranchMap() == null || model.getName() == null) {
            return null;
        }

        return model;
    }

    /** Repository at the project root, or the only repository of the project. */
    private static @Nullable GitRepository projectRepository(Project project) {
        List<GitRepository> repositories = GitRepositoryManager.getInstance(project).getRepositories();
        for (GitRepository repository : repositories) {
            if (repository.getRoot().getPath().equals(project.getBasePath())) {
                return repository;
            }
        }

        return repositories.size() == 1 ? repositories.getFirst() : null;
    }
}
