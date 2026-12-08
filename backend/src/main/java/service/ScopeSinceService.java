package service;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import git4idea.commands.Git;
import git4idea.commands.GitCommand;
import git4idea.commands.GitLineHandler;
import git4idea.repo.GitRepository;
import git4idea.repo.GitRepositoryManager;
import model.MyModel;
import model.TargetBranchMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Narrows a tab to the changes since one of its commits, without changing the saved tab.
 * Example: a tab on {@code main} whose branch has commits A, B, C, narrowed to B, compares HEAD
 * with A, so only B, C and the uncommitted changes show. The choice is lost on restart.
 */
@Service(Service.Level.PROJECT)
public final class ScopeSinceService {

    private static final Logger LOG = Logger.getInstance(ScopeSinceService.class);

    /**
     * @param scopeName    name of the tab scope the choice was made for
     * @param repoKey      repository the commit belongs to, see {@link TargetBranchMap#repoKey}
     * @param commitHash   chosen commit
     * @param baseHash     first parent of the chosen commit, the new comparison base
     * @param shortHash    chosen commit, abbreviated for display
     * @param verifiedHead last HEAD known to contain the chosen commit, so the check runs only when HEAD moves
     */
    public record Since(String scopeName, String repoKey, String commitHash, String baseHash, String shortHash, @Nullable String verifiedHead) {
    }

    private final Project project;
    private final Map<MyModel, Since> sinceByModel = Collections.synchronizedMap(new WeakHashMap<>());

    public ScopeSinceService(@NotNull Project project) {
        this.project = project;
    }

    public @Nullable Since get(@NotNull MyModel model) {
        Since since = sinceByModel.get(model);

        return since != null && since.scopeName().equals(model.getName()) ? since : null;
    }

    public void set(@NotNull MyModel model, @Nullable Since since) {
        if (since == null) {
            sinceByModel.remove(model);

            return;
        }

        sinceByModel.put(model, since);
    }

    /**
     * Drops the choice when its commit is no longer in the history of HEAD, after a rebase or a checkout.
     * Runs git only when HEAD moved since the last check. Must run on a background thread.
     *
     * @return true when the choice was dropped
     */
    public boolean dropIfNotInHistory(@NotNull MyModel model) {
        Since since = get(model);
        if (since == null) {
            return false;
        }

        GitRepository repository = repository(since.repoKey());
        String head = repository == null ? null : repository.getCurrentRevision();
        if (head != null && head.equals(since.verifiedHead())) {
            return false;
        }

        if (head != null && isAncestor(repository, since.commitHash(), head)) {
            sinceByModel.replace(model, since, new Since(since.scopeName(), since.repoKey(), since.commitHash(), since.baseHash(), since.shortHash(), head));

            return false;
        }

        sinceByModel.remove(model, since);

        return true;
    }

    /** Target map used to collect the changes of the tab: the saved one, with the chosen base for its repository. */
    public @Nullable TargetBranchMap effectiveTargetBranchMap(@NotNull MyModel model) {
        TargetBranchMap saved = model.getTargetBranchMap();
        Since since = get(model);
        if (saved == null || since == null) {
            return saved;
        }

        Map<String, String> value = new HashMap<>(saved.value());
        value.put(since.repoKey(), since.baseHash());

        return new TargetBranchMap(value);
    }

    private @Nullable GitRepository repository(String repoKey) {
        for (GitRepository repository : GitRepositoryManager.getInstance(project).getRepositories()) {
            if (TargetBranchMap.repoKey(repository).equals(repoKey)) {
                return repository;
            }
        }

        return null;
    }

    private static boolean isAncestor(GitRepository repository, String commitHash, String head) {
        GitLineHandler handler = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.MERGE_BASE);
        handler.setSilent(true);
        handler.addParameters("--is-ancestor", commitHash, head);
        try {
            return Git.getInstance().runCommand(handler).success();
        } catch (RuntimeException e) {
            LOG.warn("Could not check that " + commitHash + " is an ancestor of " + head, e);

            return false;
        }
    }
}
