package jmri.jmrit.trainrecord.swing;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;

import jmri.Block;
import jmri.InstanceManager;
import jmri.jmrit.trainrecord.TrainTrackingAdvice;
import jmri.jmrit.trainrecord.TrainTrackingAdvice.Advice;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;

/**
 * The Advice window: advice on the layout's set-up from patterns train
 * tracking has seen again and again. Opened from Tools &gt; Train Tracking
 * &gt; Advice. Advice can be turned off in Preferences &gt; Messages.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class AdviceFrame extends JmriJFrame {

    private final AdviceModel model = new AdviceModel();
    private final JTable table = new JTable(model);
    private final JLabel off = new JLabel(Bundle.getMessage("AdviceOff"));
    private final transient PropertyChangeListener changed = e -> refresh();

    /**
     * The menu item that opens the window.
     */
    public static class Action extends AbstractAction {

        /**
         * Make the menu item.
         */
        public Action() {
            super(Bundle.getMessage("MenuItemAdvice"));
        }

        @Override
        public void actionPerformed(java.awt.event.ActionEvent e) {
            AdviceFrame f = InstanceManager.getOptionalDefault(AdviceFrame.class).orElse(null);
            if (f == null || !f.isDisplayable()) {
                f = new AdviceFrame();
                InstanceManager.setDefault(AdviceFrame.class, f);
                f.initComponents();
                f.pack();
            }
            f.setVisible(true);
            f.toFront();
        }
    }

    /**
     * Make the window. Call {@link #initComponents()} to fill it.
     */
    public AdviceFrame() {
        super(Bundle.getMessage("AdviceTitle"), true, true);
    }

    /** {@inheritDoc} */
    @Override
    public void initComponents() {
        JPanel main = new JPanel();
        main.setLayout(new BoxLayout(main, BoxLayout.Y_AXIS));
        main.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        main.add(new JLabel(Bundle.getMessage("AdviceIntro")));
        main.add(off);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane pane = new JScrollPane(table);
        pane.setPreferredSize(new java.awt.Dimension(640, 200));
        main.add(pane);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        JButton show = new JButton(Bundle.getMessage("WarningShowMe"));
        show.setToolTipText(Bundle.getMessage("WarningShowMeHint"));
        show.addActionListener(e -> {
            Advice a = selected();
            Block b = a == null ? null : a.getBlock();
            if (b != null) {
                BlockDialog.open(b, true);
            }
        });
        JButton dismiss = new JButton(Bundle.getMessage("AdviceDismiss"));
        dismiss.setToolTipText(Bundle.getMessage("AdviceDismissHint"));
        dismiss.addActionListener(e -> {
            Advice a = selected();
            if (a != null) {
                ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainTrackingAdvice.class).dismiss(a));
            }
        });
        buttons.add(dismiss);
        buttons.add(show);
        main.add(buttons);
        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(main, BorderLayout.CENTER);
        addHelpMenu("package.jmri.jmrit.trainrecord.TrainTracking", true);

        InstanceManager.getDefault(TrainTrackingAdvice.class)
                .addPropertyChangeListener(TrainTrackingAdvice.PROPERTY_ADVICE, changed);
        refresh();
    }

    private Advice selected() {
        int row = table.getSelectedRow();
        return row < 0 ? null : model.advice.get(row);
    }

    private void refresh() {
        ThreadingUtil.runOnGUIEventually(() -> {
            boolean shown = TrainTrackingAdvice.isShown();
            off.setVisible(!shown);
            model.advice = shown ? InstanceManager.getDefault(TrainTrackingAdvice.class).getAdvice() : List.of();
            model.fireTableDataChanged();
        });
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        InstanceManager.getDefault(TrainTrackingAdvice.class)
                .removePropertyChangeListener(TrainTrackingAdvice.PROPERTY_ADVICE, changed);
        super.dispose();
    }

    private static final class AdviceModel extends AbstractTableModel {

        private List<Advice> advice = new ArrayList<>();

        @Override
        public int getRowCount() {
            return advice.size();
        }

        @Override
        public int getColumnCount() {
            return 1;
        }

        @Override
        public String getColumnName(int column) {
            return Bundle.getMessage("AdviceColumn");
        }

        @Override
        public Object getValueAt(int row, int column) {
            return advice.get(row).getText();
        }
    }
}
