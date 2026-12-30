package jmri.jmrit.trainrecord.swing;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nonnull;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import jmri.InstanceManager;
import jmri.InvokeOnGuiThread;
import jmri.NamedBean;
import jmri.TrainRecord;
import jmri.jmrit.trainrecord.TrainTrackingChecks;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.util.JmriJFrame;
import jmri.util.swing.WindowUtil;

/**
 * Lists the set-up problems that make following trains less sure, as
 * {@link TrainTrackingChecks} finds them: one row for each, naming the train,
 * Block or sensor it is about and saying what is wrong in the user's terms.
 * The checks run when the window opens and again on Check Again; they only
 * read, and nothing is changed.
 * <p>
 * Findings the user hides are kept hidden between sessions, until what they
 * say changes; Show Hidden lists them again, greyed, to be shown again.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
public class SetUpChecksFrame extends JmriJFrame {

    private final FindingsModel model = new FindingsModel();
    private final JTable table = new JTable(model);
    private final JLabel summary = new JLabel();
    private final JCheckBox showHidden = new JCheckBox(Bundle.getMessage("SetUpChecksShowHidden", 0));
    private final JButton hide = new JButton(Bundle.getMessage("SetUpChecksHide"));
    private final JButton unhide = new JButton(Bundle.getMessage("SetUpChecksUnhide"));
    private HiddenFindings hidden;

    /**
     * The menu item that opens the window.
     */
    public static class Action extends AbstractAction {

        /**
         * Make the menu item.
         */
        public Action() {
            super(Bundle.getMessage("MenuItemSetUpChecks"));
        }

        @Override
        public void actionPerformed(java.awt.event.ActionEvent e) {
            SetUpChecksFrame f = InstanceManager.getOptionalDefault(SetUpChecksFrame.class).orElse(null);
            if (f == null || !f.isDisplayable()) {
                f = new SetUpChecksFrame();
                InstanceManager.setDefault(SetUpChecksFrame.class, f);
                f.initComponents();
                f.pack();
            } else {
                f.check();
            }
            f.setVisible(true);
            f.toFront();
        }
    }

    /**
     * @return the text of the Train Tracking menu, which holds the menu item
     *         for this window
     */
    @Nonnull
    public static String menuText() {
        return Bundle.getMessage("MenuTrainTracking");
    }

    /**
     * Make the window. Call {@link #initComponents()} to fill it.
     */
    public SetUpChecksFrame() {
        super(Bundle.getMessage("SetUpChecksTitle"));
    }

    @Override
    @InvokeOnGuiThread
    public void initComponents() {
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(150);
        table.getColumnModel().getColumn(1).setPreferredWidth(650);
        table.getColumnModel().getColumn(0).setCellRenderer(new HiddenGreyRenderer());
        table.getColumnModel().getColumn(1).setCellRenderer(new WholeTextRenderer());
        JButton again = new JButton(Bundle.getMessage("SetUpChecksAgain"));
        again.addActionListener(e -> check());
        hide.setToolTipText(Bundle.getMessage("SetUpChecksHideToolTip"));
        hide.addActionListener(e -> setSelectedHidden(true));
        unhide.addActionListener(e -> setSelectedHidden(false));
        showHidden.addActionListener(e -> check());
        table.getSelectionModel().addListSelectionListener(e -> enableButtons());
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(summary);
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bottom.add(showHidden);
        bottom.add(hide);
        bottom.add(unhide);
        bottom.add(again);
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        p.add(top, BorderLayout.NORTH);
        p.add(new JScrollPane(table), BorderLayout.CENTER);
        p.add(bottom, BorderLayout.SOUTH);
        getContentPane().add(p);
        check();
    }

    /**
     * Run the checks again and show what they find.
     */
    @InvokeOnGuiThread
    public void check() {
        if (hidden == null) {
            hidden = new HiddenFindings();
        }
        List<Finding> listed = new ArrayList<>();
        Set<Finding> hiddenListed = new HashSet<>();
        int shown = 0;
        int hiddenCount = 0;
        for (Finding f : TrainTrackingChecks.run()) {
            if (hidden.isHidden(f)) {
                hiddenCount++;
                if (showHidden.isSelected()) {
                    listed.add(f);
                    hiddenListed.add(f);
                }
            } else {
                shown++;
                listed.add(f);
            }
        }
        model.setFindings(listed, hiddenListed);
        String text = shown == 0
                ? Bundle.getMessage("SetUpChecksNone")
                : Bundle.getMessage("SetUpChecksFound", shown);
        if (hiddenCount > 0) {
            text = text + " " + Bundle.getMessage("SetUpChecksHiddenCount", hiddenCount);
        }
        summary.setText(text);
        showHidden.setText(Bundle.getMessage("SetUpChecksShowHidden", hiddenCount));
        enableButtons();
        WindowUtil.keepRowsWhole(this, showHidden.getParent()); // the count and Unhide may have widened it
    }

    /**
     * Hide the selected findings, or show them again, and list what is left.
     *
     * @param hide true to hide them, false to show them again
     */
    @InvokeOnGuiThread
    void setSelectedHidden(boolean hide) {
        List<Finding> selected = new ArrayList<>();
        for (int row : table.getSelectedRows()) {
            selected.add(model.getFinding(table.convertRowIndexToModel(row)));
        }
        hidden.setHidden(selected, hide);
        check();
    }

    private void enableButtons() {
        boolean anyShown = false;
        boolean anyHidden = false;
        for (int row : table.getSelectedRows()) {
            if (model.isHidden(table.convertRowIndexToModel(row))) {
                anyHidden = true;
            } else {
                anyShown = true;
            }
        }
        hide.setEnabled(anyShown);
        unhide.setEnabled(anyHidden);
        unhide.setVisible(showHidden.isSelected());
    }

    /**
     * @return the Show Hidden check box, for tests
     */
    JCheckBox getShowHidden() {
        return showHidden;
    }

    /**
     * @return the table of findings, for tests
     */
    JTable getTable() {
        return table;
    }

    /**
     * @return the line above the table, for tests
     */
    String getSummary() {
        return summary.getText();
    }

    @Override
    public void dispose() {
        InstanceManager.getOptionalDefault(SetUpChecksFrame.class).ifPresent(f -> {
            if (f == this) {
                InstanceManager.deregister(this, SetUpChecksFrame.class);
            }
        });
        super.dispose();
    }

    /**
     * Greys a hidden finding's row, when hidden findings are listed.
     */
    private class HiddenGreyRenderer extends DefaultTableCellRenderer {

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
            if (model.isHidden(t.convertRowIndexToModel(row))) {
                c.setFont(c.getFont().deriveFont(Font.ITALIC));
                if (!isSelected) {
                    c.setForeground(Color.GRAY);
                }
            } else if (!isSelected) {
                c.setForeground(t.getForeground());
            }
            return c;
        }
    }

    /**
     * Shows the whole of a long finding as the cell's tool tip.
     */
    private final class WholeTextRenderer extends HiddenGreyRenderer {

        @Override
        protected void setValue(Object value) {
            super.setValue(value);
            setToolTipText(value == null ? null : value.toString());
        }
    }

    private static final class FindingsModel extends AbstractTableModel {

        private List<Finding> findings = new ArrayList<>();
        private Set<Finding> hiddenFindings = new HashSet<>();

        void setFindings(@Nonnull List<Finding> findings, @Nonnull Set<Finding> hiddenFindings) {
            this.findings = new ArrayList<>(findings);
            this.hiddenFindings = new HashSet<>(hiddenFindings);
            fireTableDataChanged();
        }

        Finding getFinding(int row) {
            return findings.get(row);
        }

        boolean isHidden(int row) {
            return hiddenFindings.contains(findings.get(row));
        }

        @Override
        public int getRowCount() {
            return findings.size();
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public String getColumnName(int col) {
            return Bundle.getMessage(col == 0 ? "SetUpChecksColumnFor" : "SetUpChecksColumnFinding");
        }

        @Override
        public Object getValueAt(int row, int col) {
            Finding f = findings.get(row);
            if (col == 1) {
                return f.getMessage();
            }
            // a finding is about a train record or a named bean
            Object s = f.getSubject();
            return s instanceof TrainRecord ? ((TrainRecord) s).getName()
                    : s instanceof NamedBean ? ((NamedBean) s).getDisplayName() : s.toString();
        }
    }
}
