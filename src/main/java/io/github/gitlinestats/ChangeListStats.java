package io.github.gitlinestats;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ChangeListChange;
import com.intellij.openapi.vcs.changes.ChangeListDecorator;
import com.intellij.openapi.vcs.changes.ChangesUtil;
import com.intellij.openapi.vcs.changes.LocalChangeList;
import com.intellij.openapi.vcs.changes.ui.ChangesListView;
import com.intellij.openapi.vcs.impl.PartialChangesUtil;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.util.Alarm;
import com.intellij.util.ui.update.MergingUpdateQueue;
import com.intellij.util.ui.update.Update;
import com.intellij.vcsUtil.VcsFileUtil;
import git4idea.GitUtil;
import git4idea.commands.Git;
import git4idea.commands.GitCommand;
import git4idea.commands.GitLineHandler;
import git4idea.repo.GitRepositoryManager;

import javax.swing.tree.DefaultTreeModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class ChangeListStats implements ChangeListDecorator, Disposable {
    private static final Logger LOG = Logger.getInstance(ChangeListStats.class);
    private static final SimpleTextAttributes ADDED = new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, LineStatsColumn.GREEN);
    private static final SimpleTextAttributes DELETED = new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, LineStatsColumn.RED);
    private final MergingUpdateQueue queue = new MergingUpdateQueue("Git Line Stats", 200, true,
            null, this, null, Alarm.ThreadToUse.POOLED_THREAD);

    // WebStorm replaces the tree model on refresh. Repaints of the same model share one request.
    private final Map<DefaultTreeModel, Map<String, GitStats.Counts>> cache = new WeakHashMap<>();

    @Override public void decorateChangeList(LocalChangeList list, ColoredTreeCellRenderer renderer,
                                             boolean selected, boolean expanded, boolean focused) {
        if (!(renderer.getTree() instanceof ChangesListView tree) || list.getChanges().isEmpty()) return;
        var model = tree.getModel();
        var totals = cache.computeIfAbsent(model, ignored -> new HashMap<>());
        String id = list.getId();
        if (!totals.containsKey(id)) {
            totals.put(id, null);
            Project project = tree.getProject();
            queue.queue(Update.create(List.of(tree, id), () -> {
                if (project.isDisposed()) return;
                GitStats.Counts counts = count(project, list);
                if (counts == null) return;
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (tree.getModel() != model) return;
                    totals.put(id, counts);
                    for (var node : tree.getRoot().iterateNodeChildren()) {
                        if (node.getUserObject() == list) model.nodeChanged(node);
                    }
                }, project.getDisposed());
            }));
        }
        var counts = totals.get(id);
        if (counts == null) return;
        renderer.append("  +" + counts.added(), ADDED);
        renderer.append(" −" + counts.deleted(), DELETED);
    }

    private static GitStats.Counts count(Project project, LocalChangeList list) {
        try {
            var total = GitStats.Counts.ZERO;
            var files = new ArrayList<Change>();
            for (Change change : list.getChanges()) {
                if (change instanceof ChangeListChange) {
                    var partial = ApplicationManager.getApplication().runReadAction(
                            (Computable<GitStats.Counts>) () -> splitFileCounts(project, list, change));
                    if (partial != null) {
                        total = total.plus(partial.added(), partial.deleted(), 0);
                        continue;
                    }
                }
                files.add(change);
            }
            if (files.isEmpty()) return total;
            var roots = GitUtil.sortFilePathsByGitRootIgnoringMissing(project, ChangesUtil.getPaths(files));
            if (roots.isEmpty()) return null;
            for (var entry : roots.entrySet()) {
                var root = entry.getKey();
                var repo = GitRepositoryManager.getInstance(project).getRepositoryForRoot(root);
                if (repo == null) return null;
                for (var paths : VcsFileUtil.chunkPaths(root, entry.getValue())) {
                    var handler = new GitLineHandler(project, root, GitCommand.DIFF);
                    handler.setSilent(true);
                    handler.withLowPriority();
                    handler.setEnableInteractiveCallbacks(false);
                    handler.addCustomEnvironmentVariable("GIT_OPTIONAL_LOCKS", "0");
                    handler.addCustomEnvironmentVariable("GIT_NO_LAZY_FETCH", "1");
                    handler.addCustomEnvironmentVariable("GIT_LITERAL_PATHSPECS", "1");
                    handler.addParameters(GitStats.diffArguments(repo.isFresh()));
                    handler.addParameters(paths);
                    var result = Git.getInstance().runCommand(handler);
                    if (!result.success()) {
                        LOG.debug("Git Line Stats: git diff exited with " + result.getExitCode());
                        return null;
                    }
                    for (String line : result.getOutput()) total = total.addNumstat(line);
                }
            }
            return total;
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.debug("Git Line Stats: unable to read local changes", e);
            return null;
        }
    }

    // Git only knows whole files. For hunks moved between lists use the IDE's assignment.
    private static GitStats.Counts splitFileCounts(Project project, LocalChangeList list, Change change) {
        var tracker = PartialChangesUtil.getPartialTracker(project, change);
        if (tracker == null || tracker.getAffectedChangeListsIds().size() < 2) return null;
        var ranges = tracker.getRanges();
        if (ranges == null) return null;
        var total = GitStats.Counts.ZERO;
        for (var range : ranges) {
            if (list.getId().equals(range.getChangelistId())) {
                total = total.plus(range.getLine2() - range.getLine1(), range.getVcsLine2() - range.getVcsLine1(), 0);
            }
        }
        return total;
    }

    @Override public void dispose() {}
}
