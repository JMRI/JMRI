package jmri.jmrit.trainrecord.swing;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;

import jmri.Block;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.PermissionsTrainTracking;
import jmri.jmrit.trainrecord.TrainCorrections;
import jmri.jmrit.trainrecord.TrainRecordReasons;
import jmri.jmrit.trainrecord.TrainRecordsFile;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;

/**
 * The Train Positions window: every train record, where it is recorded, and
 * whether that has been confirmed, with the Blocks occupied that no train
 * explains. Trains restored from the end of the last session are confirmed
 * here, one at a time or all together. It is advice only: Dispatcher's
 * Active Trains start as usual.
 * <p>
 * Opening it, from Tools &gt; Train Tracking or as a Start Up action, starts
 * keeping the trains, and where they are, from one session to the next
 * ({@link TrainRecordsFile}).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class TrainPositionsFrame extends JmriJFrame {

    private final PositionsModel model = new PositionsModel();
    private final JTable table = new JTable(model);
    private final transient PropertyChangeListener changed = e -> refresh();
    private final transient List<TrainRecord> listenedTo = new ArrayList<>();

    /**
     * The menu item and Start Up action that open the window.
     */
    public static class Action extends AbstractAction {

        /**
         * Make the action.
         */
        public Action() {
            super(Bundle.getMessage("MenuItemTrainPositions"));
        }

        /**
         * Make the action with a name.
         *
         * @param name the name
         */
        public Action(String name) {
            super(name);
        }

        @Override
        public void actionPerformed(java.awt.event.ActionEvent e) {
            TrainRecordsFile.start();
            ThreadingUtil.runOnGUI(() -> {
                TrainPositionsFrame f = InstanceManager.getOptionalDefault(TrainPositionsFrame.class).orElse(null);
                if (f == null || !f.isDisplayable()) {
                    f = new TrainPositionsFrame();
                    InstanceManager.setDefault(TrainPositionsFrame.class, f);
                    f.initComponents();
                    f.pack();
                }
                f.setVisible(true);
                f.toFront();
            });
        }
    }

    /**
     * Make the window. Call {@link #initComponents()} to fill it.
     */
    public TrainPositionsFrame() {
        super(Bundle.getMessage("TrainPositionsTitle"), true, true);
    }

    /** {@inheritDoc} */
    @Override
    public void initComponents() {
        JPanel main = new JPanel(new BorderLayout(0, 8));
        main.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        main.add(new JLabel(Bundle.getMessage("TrainPositionsIntro")), BorderLayout.NORTH);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane pane = new JScrollPane(table);
        pane.setPreferredSize(new java.awt.Dimension(760, 200));
        main.add(pane, BorderLayout.CENTER);

        boolean mayCorrect = PermissionsTrainTracking.mayCorrect();
        JPanel rowButtons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        JButton confirm = button("TrainPositionsConfirm", mayCorrect);
        confirm.addActionListener(e -> {
            TrainRecord r = selected();
            if (r != null) {
                ThreadingUtil.runOnLayout(() -> TrainCorrections.confirm(r));
            }
        });
        JButton change = button("TrainPositionsChange", true);
        change.addActionListener(e -> {
            Block b = selectedBlock();
            if (b != null) {
                BlockDialog.open(b, true);
            }
        });
        JButton removed = button("TrainPositionsRemoved", mayCorrect);
        removed.addActionListener(e -> {
            TrainRecord r = selected();
            if (r != null && r.isPlaced()) {
                ThreadingUtil.runOnLayout(r::unplace);
            }
        });
        rowButtons.add(removed);
        rowButtons.add(change);
        rowButtons.add(confirm);
        JButton length = button("TrainPositionsSetLength", mayCorrect);
        length.addActionListener(e -> {
            LengthAndDetection.ask(this, selected());
            refresh();
        });
        rowButtons.add(length);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(rowButtons, BorderLayout.NORTH);
        JPanel closeButtons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        closeButtons.add(new JLabel(Bundle.getMessage("TrainPositionsAdvice")));
        JButton later = new JButton(Bundle.getMessage("TrainPositionsLater"));
        later.addActionListener(e -> dispose());
        JButton all = button("TrainPositionsConfirmAll", mayCorrect);
        all.addActionListener(e -> ThreadingUtil.runOnLayout(() -> {
            for (TrainRecord r : manager().getRecords()) {
                if (isRestored(r)) {
                    TrainCorrections.confirm(r);
                }
            }
        }));
        closeButtons.add(later);
        closeButtons.add(all);
        bottom.add(closeButtons, BorderLayout.SOUTH);
        main.add(bottom, BorderLayout.SOUTH);

        getContentPane().add(main);
        addHelpMenu("package.jmri.jmrit.trainrecord.TrainTracking", true);
        manager().addPropertyChangeListener(changed);
        refresh();
    }

    private static JButton button(String key, boolean enabled) {
        JButton b = new JButton(Bundle.getMessage(key));
        b.setToolTipText(Bundle.getMessage(key + "Hint"));
        b.setEnabled(enabled);
        return b;
    }

    private static TrainRecordManager manager() {
        return InstanceManager.getDefault(TrainRecordManager.class);
    }

    /**
     * @param r a record
     * @return true if it was placed by restoring, and not confirmed since
     */
    static boolean isRestored(TrainRecord r) {
        TrainRecord.Reason reason = r.getConfidenceReason();
        return r.isPlaced() && reason != null && reason.getRule() == TrainRecord.Reason.Rule.RESTORED;
    }

    @CheckForNull
    private TrainRecord selected() {
        int row = table.getSelectedRow();
        return row < 0 ? null : model.rows.get(row).record;
    }

    @CheckForNull
    private Block selectedBlock() {
        int row = table.getSelectedRow();
        return row < 0 ? null : model.rows.get(row).block;
    }

    private void refresh() {
        ThreadingUtil.runOnGUIEventually(() -> {
            for (TrainRecord r : listenedTo) {
                r.removePropertyChangeListener(changed);
            }
            listenedTo.clear();
            List<Row> rows = new ArrayList<>();
            for (TrainRecord r : manager().getRecords()) {
                r.addPropertyChangeListener(changed);
                listenedTo.add(r);
                List<Block> blocks = r.getBlocks();
                rows.add(new Row(r, blocks.isEmpty() ? null : blocks.get(0)));
            }
            for (Block b : manager().getUnexplained()) {
                rows.add(new Row(null, b));
            }
            model.rows = rows;
            model.fireTableDataChanged();
        });
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        manager().removePropertyChangeListener(changed);
        for (TrainRecord r : listenedTo) {
            r.removePropertyChangeListener(changed);
        }
        listenedTo.clear();
        super.dispose();
    }

    private static final class Row {

        private final TrainRecord record;
        private final Block block;

        Row(TrainRecord record, Block block) {
            this.record = record;
            this.block = block;
        }
    }

    private static final class PositionsModel extends AbstractTableModel {

        private List<Row> rows = new ArrayList<>();

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 5;
        }

        @Override
        public String getColumnName(int column) {
            switch (column) {
                case 0:
                    return Bundle.getMessage("TrainPositionsTrain");
                case 1:
                    return Bundle.getMessage("TrainPositionsBlocks");
                case 2:
                    return Bundle.getMessage("TrainPositionsState");
                case 3:
                    return Bundle.getMessage("TrainPositionsLength");
                default:
                    return Bundle.getMessage("TrainPositionsDetection");
            }
        }

        @Override
        public Object getValueAt(int row, int column) {
            Row r = rows.get(row);
            switch (column) {
                case 0:
                    return r.record == null ? Bundle.getMessage("TrainPositionsNoTrain") : r.record.getName();
                case 1:
                    if (r.record == null) {
                        return r.block.getDisplayName();
                    }
                    List<String> names = new ArrayList<>();
                    for (Block b : r.record.getBlocks()) {
                        names.add(b.getDisplayName());
                    }
                    return String.join(", ", names);
                case 2:
                    return state(r);
                case 3:
                    return r.record == null ? "" : LengthAndDetection.lengthText(r.record);
                default:
                    return r.record == null ? "" : LengthAndDetection.detectionText(r.record);
            }
        }

        private static String state(Row r) {
            if (r.record == null) {
                return Bundle.getMessage("TrainPositionsUnexplained");
            }
            if (!r.record.isPlaced()) {
                return Bundle.getMessage("TrainPositionsNotPlaced");
            }
            if (isRestored(r.record)) {
                for (Block b : r.record.getBlocks()) {
                    if (b.getSensor() != null && b.getState() == Block.OCCUPIED) {
                        return Bundle.getMessage("TrainPositionsRestored");
                    }
                }
                return Bundle.getMessage("TrainPositionsNotDetected");
            }
            return TrainRecordReasons.describe(r.record.getConfidence());
        }
    }
}
