package service;

import com.intellij.openapi.components.Service;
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

    /**
     * @param scopeName name of the tab scope the choice was made for; a new target on the tab drops the choice
     * @param repoKey   repository the commit belongs to, see {@link TargetBranchMap#repoKey}
     * @param baseHash  first parent of the chosen commit, the new comparison base
     */
    public record Since(String scopeName, String repoKey, String baseHash, String shortHash) {
    }

    private final Map<MyModel, Since> sinceByModel = Collections.synchronizedMap(new WeakHashMap<>());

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
}
