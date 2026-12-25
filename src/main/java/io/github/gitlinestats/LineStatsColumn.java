package io.github.gitlinestats;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.ProjectLevelVcsManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.JBUI;
import com.intellij.vcs.log.CommitId;
import com.intellij.vcs.log.VcsLogProvider;
import com.intellij.vcs.log.ui.table.GraphTableModel;
import com.intellij.vcs.log.ui.table.VcsLogGraphTable;
import com.intellij.vcs.log.ui.table.column.VcsLogCustomColumn;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.util.Collection;

public abstract class LineStatsColumn implements VcsLogCustomColumn<LineStatsColumn.Cell> {
    static final Color GREEN = new JBColor(new Color(0x16794A), new Color(0x79CC85));
    static final Color RED = new JBColor(new Color(0xB42D37), new Color(0xF08080));
    private static final Cell LOADING = new Cell("…", "Loading Git line statistics", false);
    private static final Cell EMPTY = new Cell("", null, false);
    private static final Cell UNAVAILABLE = new Cell("—", "Git statistics unavailable. Scroll back or reopen the log to retry.", false);
    private final boolean added;

    LineStatsColumn(boolean added) { this.added = added; }
    @Override public String getId() { return added ? "GitLineStats.Added" : "GitLineStats.Deleted"; }
    @Override public String getLocalizedName() { return added ? "Lines added (+)" : "Lines deleted (-)"; }
    @Override public boolean isDynamic() { return true; }
    @Override public boolean isResizable() { return true; }
    @Override public boolean isEnabledByDefault() { return true; }

    // Raw collection is intentional: it overrides the Kotlin declaration regardless of wildcard generation.
    @SuppressWarnings("rawtypes")
    @Override public boolean isAvailable(Project project, Collection roots) {
        var manager = ProjectLevelVcsManager.getInstance(project);
        for (Object root : roots) {
            if (root instanceof VirtualFile file) {
                var vcs = manager.getVcsFor(file);
                if (vcs != null && "Git".equals(vcs.getName())) return true;
            }
        }
        return false;
    }

    record Cell(String text, String tooltip, boolean number) {
        @Override public String toString() { return text; }
    }

    @Override public Cell getValue(GraphTableModel model, int row) {
        if (row < 0 || row >= model.getRowCount()) return EMPTY;
        Integer index = model.getId(row);
        if (index == null) return EMPTY;
        var data = model.getLogData();
        if (data.getProject().isDisposed()) return EMPTY;
        CommitId id = data.getCommitId(index);
        if (id == null || !GitStats.isHash(id.getHash().asString())) return EMPTY;
        VcsLogProvider provider = data.getLogProviders().get(id.getRoot());
        if (provider == null || !"Git".equals(provider.getSupportedVcs().getName())) return EMPTY;
        StatsService.Entry entry = StatsService.get(data.getProject()).request(id);
        if (entry == null) return LOADING;
        if (entry.counts() == null) return UNAVAILABLE;
        GitStats.Counts c = entry.counts();
        String tip = "+" + c.added() + " / -" + c.deleted() + " lines; " + c.binaries() + " binary file(s) excluded. Merge: first parent.";
        long value = added ? c.added() : c.deleted();
        return new Cell((added ? "+" : "−") + value, tip, value != 0);
    }

    @Override public Cell getStubValue(GraphTableModel model) { return EMPTY; }

    @Override public TableCellRenderer createTableCellRenderer(VcsLogGraphTable table) {
        StatsService.get(table.getLogData().getProject()).register(table);
        return new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value,
                    boolean selected, boolean focus, int row, int column) {
                Cell cell = value instanceof Cell c ? c : EMPTY;
                super.getTableCellRendererComponent(t, cell.text(), selected, focus, row, column);
                setHorizontalAlignment(SwingConstants.RIGHT);
                setBorder(JBUI.Borders.empty(0, 5));
                setToolTipText(cell.tooltip());
                if (row >= 0 && row < t.getRowCount() && t instanceof VcsLogGraphTable graph) {
                    graph.applyHighlighters(this, row, column, focus, selected);
                }
                if (!selected) setForeground(cell.number() ? (added ? GREEN : RED) : JBColor.GRAY);
                return this;
            }
        };
    }
}
