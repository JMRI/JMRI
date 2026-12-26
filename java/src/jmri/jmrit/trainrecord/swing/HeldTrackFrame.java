package jmri.jmrit.trainrecord.swing;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;

import jmri.Block;
import jmri.BlockHolders;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;

/**
 * The Held Track window: every Block whose track is held, and what holds it:
 * a manual train, a train about to enter it, Dispatcher's allocated Sections,
 * a Warrant, an Entry/Exit route. It reads what {@link BlockHolders} says of
 * each Block, once a second while it is open.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class HeldTrackFrame extends JmriJFrame {

    /** How often the list is read again while the window is open, ms. */
    static final int REFRESH_MS = 1000;

    private final HeldModel model = new HeldModel();
    private final JTable table = new JTable(model);
    private final JLabel none = new JLabel(Bundle.getMessage("HeldTrackNone"));
    private final Timer timer = new Timer(REFRESH_MS, e -> refresh());

    /**
     * The menu item that opens the window.
     */
    public static class Action extends AbstractAction {

        /**
         * Make the action.
         */
        public Action() {
            super(Bundle.getMessage("MenuItemHeldTrack"));
        }

        @Override
        public void actionPerformed(java.awt.event.ActionEvent e) {
            ThreadingUtil.runOnGUI(() -> {
                HeldTrackFrame f = InstanceManager.getOptionalDefault(HeldTrackFrame.class).orElse(null);
                if (f == null || !f.isDisplayable()) {
                    f = new HeldTrackFrame();
                    InstanceManager.setDefault(HeldTrackFrame.class, f);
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
    public HeldTrackFrame() {
        super(Bundle.getMessage("HeldTrackTitle"), true, true);
    }

    /** {@inheritDoc} */
    @Override
    public void initComponents() {
        JPanel main = new JPanel(new BorderLayout(0, 8));
        main.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        main.add(new JLabel(Bundle.getMessage("HeldTrackIntro")), BorderLayout.NORTH);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(160);
        table.getColumnModel().getColumn(1).setPreferredWidth(400);
        JScrollPane pane = new JScrollPane(table);
        pane.setPreferredSize(new java.awt.Dimension(560, 200));
        main.add(pane, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(none, BorderLayout.WEST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        JButton open = new JButton(Bundle.getMessage("HeldTrackOpenBlock"));
        open.setToolTipText(Bundle.getMessage("HeldTrackOpenBlockHint"));
        open.setEnabled(false);
        open.addActionListener(e -> {
            Block b = model.blockAt(table.getSelectedRow());
            if (b != null) {
                BlockDialog.open(b, true);
            }
        });
        table.getSelectionModel().addListSelectionListener(e -> open.setEnabled(table.getSelectedRow() >= 0));
        buttons.add(open);
        bottom.add(buttons, BorderLayout.EAST);
        main.add(bottom, BorderLayout.SOUTH);

        getContentPane().add(main);
        addHelpMenu("package.jmri.jmrit.trainrecord.TrainTracking", true);
        refresh();
        timer.start();
    }

    /**
     * Every Block whose track is held now, with what holds it, in the order of
     * the Blocks' names.
     *
     * @return a row for each such Block
     */
    @Nonnull
    static List<Row> held() {
        List<Row> rows = new ArrayList<>();
        BlockHolders holders = InstanceManager.getDefault(BlockHolders.class);
        for (Block b : InstanceManager.getDefault(BlockManager.class).getNamedBeanSet()) {
            Set<String> by = new LinkedHashSet<>(); // each holder once, as two sources can name the same
            for (BlockHolders.Holding h : holders.getHoldings(b)) {
                by.add(h.getDescription());
            }
            if (!by.isEmpty()) {
                rows.add(new Row(b, String.join("; ", by)));
            }
        }
        rows.sort(Comparator.comparing(r -> r.block.getDisplayName(), String.CASE_INSENSITIVE_ORDER));
        return rows;
    }

    private void refresh() {
        Block selected = model.blockAt(table.getSelectedRow());
        model.setRows(held()); // on the layout thread (Swing thread), the timer's
        none.setVisible(model.getRowCount() == 0);
        for (int i = 0; i < model.getRowCount(); i++) {
            if (model.blockAt(i) == selected) {
                table.setRowSelectionInterval(i, i);
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        timer.stop();
        super.dispose();
    }

    /** A Block and what holds its track. */
    static final class Row {

        final Block block;
        final String heldBy;

        Row(@Nonnull Block block, @Nonnull String heldBy) {
            this.block = block;
            this.heldBy = heldBy;
        }
    }

    private static final class HeldModel extends AbstractTableModel {

        private transient List<Row> rows = new ArrayList<>();

        void setRows(@Nonnull List<Row> now) {
            boolean same = now.size() == rows.size();
            for (int i = 0; same && i < now.size(); i++) {
                same = now.get(i).block == rows.get(i).block && now.get(i).heldBy.equals(rows.get(i).heldBy);
            }
            if (!same) {
                rows = now;
                fireTableDataChanged();
            }
        }

        @CheckForNull
        Block blockAt(int row) {
            return row >= 0 && row < rows.size() ? rows.get(row).block : null;
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public String getColumnName(int column) {
            return Bundle.getMessage(column == 0 ? "HeldTrackColumnBlock" : "HeldTrackColumnHeldBy");
        }

        @Override
        public Object getValueAt(int row, int column) {
            Row r = rows.get(row);
            return column == 0 ? r.block.getDisplayName() : r.heldBy;
        }
    }
}
