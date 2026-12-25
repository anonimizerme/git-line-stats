package io.github.gitlinestats;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.vcs.log.CommitId;
import com.intellij.vcs.log.ui.table.VcsLogGraphTable;
import git4idea.commands.Git;
import git4idea.commands.GitCommand;
import git4idea.commands.GitCommandResult;
import git4idea.commands.GitLineHandler;

import javax.swing.SwingUtilities;
import java.util.*;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Shared by both columns and all log tabs of one project. All Git work is off the EDT. */
@Service(Service.Level.PROJECT)
public final class StatsService implements Disposable {
    private static final Logger LOG = Logger.getInstance(StatsService.class);
    private static final int CACHE_LIMIT = 20_000, QUEUE_LIMIT = 1024, BATCH_SIZE = 48;
    private static final long ERROR_RETRY_NANOS = TimeUnit.SECONDS.toNanos(60);
    private final Project project;
    private final Object lock = new Object();
    private final Map<CommitId, Entry> cache = new LinkedHashMap<>(128, 0.75f, true);
    private final LinkedHashSet<CommitId> pending = new LinkedHashSet<>();
    private final Set<CommitId> inFlight = new HashSet<>();
    private final Set<VcsLogGraphTable> tables = Collections.newSetFromMap(new WeakHashMap<>());
    private final AtomicBoolean repaintScheduled = new AtomicBoolean();
    private ScheduledFuture<?> task;
    private volatile boolean disposed;

    public StatsService(Project project) { this.project = project; }
    public static StatsService get(Project project) { return project.getService(StatsService.class); }

    public void register(VcsLogGraphTable table) {
        synchronized (lock) { if (!disposed) tables.add(table); }
    }

    public record Entry(GitStats.Counts counts, long failedAt) {
        static Entry success(GitStats.Counts c) { return new Entry(c, 0); }
        static Entry failure() { return new Entry(null, System.nanoTime()); }
        boolean retryDue() { return counts == null && System.nanoTime() - failedAt >= ERROR_RETRY_NANOS; }
    }

    /** null means requested/loading; an Entry without counts means unavailable. */
    public Entry request(CommitId id) {
        if (disposed || project.isDisposed()) return null;
        synchronized (lock) {
            if (disposed) return null;
            Entry hit = cache.get(id);
            if (hit != null && !hit.retryDue()) return hit;
            if (hit != null) cache.remove(id);
            if (!inFlight.contains(id) && !pending.contains(id)) {
                // Bound memory if a user scrolls very quickly. Old unseen requests can be queued again.
                if (pending.size() >= QUEUE_LIMIT) pending.remove(pending.iterator().next());
                pending.add(id);
            }
            scheduleLocked();
            return null;
        }
    }

    private void scheduleLocked() {
        if (!disposed && !pending.isEmpty() && task == null) {
            task = AppExecutorUtil.getAppScheduledExecutorService().schedule(this::runBatch, 35, TimeUnit.MILLISECONDS);
        }
    }

    private void runBatch() {
        List<CommitId> batch = new ArrayList<>(BATCH_SIZE);
        synchronized (lock) {
            if (disposed || pending.isEmpty()) { task = null; return; }
            VirtualFile root = pending.iterator().next().getRoot();
            var iterator = pending.iterator();
            while (iterator.hasNext() && batch.size() < BATCH_SIZE) {
                CommitId id = iterator.next();
                if (!root.equals(id.getRoot())) continue;
                batch.add(id);
                iterator.remove();
                inFlight.add(id);
            }
        }
        Map<String, GitStats.Counts> result = Map.of();
        try {
            if (!disposed && !project.isDisposed()) {
                var hashes = batch.stream().map(id -> id.getHash().asString()).toList();
                GitLineHandler handler = new GitLineHandler(project, batch.getFirst().getRoot(), GitCommand.LOG);
                handler.setSilent(true);
                handler.withLowPriority();
                handler.setEnableInteractiveCallbacks(false);
                handler.addCustomEnvironmentVariable("GIT_NO_LAZY_FETCH", "1");
                handler.addParameters(GitStats.arguments(hashes));
                GitCommandResult commandResult = Git.getInstance().runCommand(handler);
                if (commandResult.success()) result = GitStats.parse(commandResult.getOutput(), hashes);
                else LOG.debug("Git Line Stats: git log exited with " + commandResult.getExitCode());
            }
        } catch (ProcessCanceledException ignored) {
            // The project or the surrounding operation may have been cancelled.
        } catch (RuntimeException e) {
            LOG.debug("Git Line Stats: unable to read commit statistics", e);
        } finally {
            synchronized (lock) {
                inFlight.removeAll(batch);
                if (!disposed) {
                    for (CommitId id : batch) {
                        GitStats.Counts counts = result.get(id.getHash().asString());
                        cache.put(id, counts == null ? Entry.failure() : Entry.success(counts));
                    }
                    while (cache.size() > CACHE_LIMIT) cache.remove(cache.keySet().iterator().next());
                }
                task = null;
                scheduleLocked();
            }
            repaintTables();
        }
    }

    private void repaintTables() {
        if (disposed || !repaintScheduled.compareAndSet(false, true)) return;
        SwingUtilities.invokeLater(() -> {
            repaintScheduled.set(false);
            if (disposed || project.isDisposed()) return;
            List<VcsLogGraphTable> snapshot;
            synchronized (lock) { snapshot = new ArrayList<>(tables); }
            for (VcsLogGraphTable table : snapshot) if (table != null && table.isShowing()) table.repaint();
        });
    }

    @Override public void dispose() {
        synchronized (lock) {
            disposed = true;
            if (task != null) task.cancel(true);
            task = null;
            pending.clear(); inFlight.clear(); cache.clear(); tables.clear();
        }
    }
}
