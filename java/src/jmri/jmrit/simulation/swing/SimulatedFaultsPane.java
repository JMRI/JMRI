package jmri.jmrit.simulation.swing;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.SpinnerNumberModel;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.InvokeOnGuiThread;
import jmri.NamedBean.DisplayOptions;
import jmri.Path;
import jmri.jmrit.simulation.SimulatedFaults;
import jmri.jmrit.simulation.SimulatedLayout;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.swing.NamedBeanComboBox;
import jmri.util.swing.JmriPanel;
import jmri.util.swing.JmriJOptionPane;

/**
 * Sets the faults of the simulated layout ({@link SimulatedFaults}), so that
 * how JMRI copes with what goes wrong on a real layout can be tried with
 * simulated trains: a Block whose real length differs from JMRI's, detector
 * drop-outs, phantom occupancy, swapped sensors, a stall point, and a placed
 * train stalling, parting or being put back on the track. Lists the faults
 * set, which can be cleared together.
 * <p>
 * Each fault is set when its button is pressed; a fault that can't be set
 * then (some only before any train is placed, some only once one is) says
 * why, and nothing is set.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class SimulatedFaultsPane extends JmriPanel {

    /** The longest length the window takes, mm: 100 m. */
    private static final double LONGEST_MM = 100000.0;

    private final transient LengthUnits units;
    private final DefaultListModel<String> faultsModel = new DefaultListModel<>();
    private final JList<String> faults = new JList<>(faultsModel);

    // a Block's real length
    private final NamedBeanComboBox<Block> lengthBlock = blockComboBox();
    private final JSpinner realLength;
    // a drop-out
    private final NamedBeanComboBox<Block> dropOutBlock = blockComboBox();
    private final JComboBox<Neighbour> dropOutFrom = new JComboBox<>();
    private final JSpinner dropOutStart;
    private final JSpinner dropOutEnd;
    // drop-outs at random
    private final JSpinner randomPercent = new JSpinner(new SpinnerNumberModel(10.0, 0.0, 100.0, 1.0));
    private final JSpinner randomLength;
    private final JSpinner randomSeed = new JSpinner(new SpinnerNumberModel(1, 0, Integer.MAX_VALUE, 1));
    // phantom occupancy
    private final NamedBeanComboBox<Block> phantomBlock = blockComboBox();
    // swapped sensors
    private final NamedBeanComboBox<Block> swapA = blockComboBox();
    private final NamedBeanComboBox<Block> swapB = blockComboBox();
    // a stall point
    private final NamedBeanComboBox<Block> stallBlock = blockComboBox();
    private final JComboBox<Neighbour> stallFrom = new JComboBox<>();
    private final JSpinner stallAt;
    // a placed train
    private final JComboBox<TrainChoice> train = new JComboBox<>();
    private final JSpinner partAt;

    /**
     * Make the pane, with lengths in the units chosen for Block lengths.
     * Call {@link #initComponents()} to fill it.
     */
    @InvokeOnGuiThread
    public SimulatedFaultsPane() {
        this(LengthUnits.fromPreferences());
    }

    /**
     * @param units the units lengths are shown and entered in
     */
    @InvokeOnGuiThread
    SimulatedFaultsPane(@Nonnull LengthUnits units) {
        this.units = units;
        double defaultLength = units.isMetric() ? 300.0 : units.toMm(12.0);
        double defaultStretch = units.isMetric() ? 50.0 : units.toMm(2.0);
        realLength = units.spinner(defaultLength, 1.0, LONGEST_MM);
        dropOutStart = units.spinner(0.0, 0.0, LONGEST_MM);
        dropOutEnd = units.spinner(defaultStretch, 1.0, LONGEST_MM);
        randomLength = units.spinner(defaultStretch, 1.0, LONGEST_MM);
        stallAt = units.spinner(0.0, 0.0, LONGEST_MM);
        partAt = units.spinner(defaultStretch, 1.0, LONGEST_MM);
    }

    @Override
    @InvokeOnGuiThread
    public void initComponents() {
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab(Bundle.getMessage("FaultsTabRealLength"), realLengthPanel());
        tabs.addTab(Bundle.getMessage("FaultsTabDropOuts"), dropOutsPanel());
        tabs.addTab(Bundle.getMessage("FaultsTabPhantom"), phantomPanel());
        tabs.addTab(Bundle.getMessage("FaultsTabSwap"), swapPanel());
        tabs.addTab(Bundle.getMessage("FaultsTabStallPoint"), stallPointPanel());
        tabs.addTab(Bundle.getMessage("FaultsTabTrain"), trainPanel());

        faults.setName("FaultsSet"); // NOI18N
        faults.setVisibleRowCount(6);
        JPanel set = new JPanel(new BorderLayout());
        set.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("FaultsSetTitle")));
        set.add(new JScrollPane(faults), BorderLayout.CENTER);
        JButton clear = new JButton(Bundle.getMessage("FaultsClearAll"));
        clear.setName("FaultsClearAll"); // NOI18N
        clear.setToolTipText(Bundle.getMessage("FaultsClearAllTip"));
        clear.addActionListener(e -> clearAll());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(clear);
        set.add(buttons, BorderLayout.SOUTH);

        setLayout(new BorderLayout());
        setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        add(tabs, BorderLayout.NORTH);
        add(set, BorderLayout.CENTER);

        dropOutBlock.addActionListener(e -> fillNeighbours(dropOutBlock, dropOutFrom));
        stallBlock.addActionListener(e -> fillNeighbours(stallBlock, stallFrom));
        fillNeighbours(dropOutBlock, dropOutFrom);
        fillNeighbours(stallBlock, stallFrom);
        train.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                fillTrains(); // the trains placed now
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                // nothing to do
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {
                // nothing to do
            }
        });
        refresh();
    }

    // ---------------------------------------------------------------------
    // The tabs

    private JPanel realLengthPanel() {
        Form f = new Form();
        f.note(Bundle.getMessage("FaultsRealLengthNote"));
        f.row(Bundle.getMessage("FaultsBlock"), named(lengthBlock, "FaultsRealLengthBlock"));
        f.row(Bundle.getMessage("FaultsRealLength", units.getName()), named(realLength, "FaultsRealLength"));
        f.button(Bundle.getMessage("FaultsSet"), "FaultsSetRealLength", this::setRealLength);
        return f.panel;
    }

    private JPanel dropOutsPanel() {
        Form f = new Form();
        f.note(Bundle.getMessage("FaultsDropOutNote"));
        f.row(Bundle.getMessage("FaultsBlock"), named(dropOutBlock, "FaultsDropOutBlock"));
        f.row(Bundle.getMessage("FaultsMeasuredFrom"), named(dropOutFrom, "FaultsDropOutFrom"));
        f.row(Bundle.getMessage("FaultsStretchStart", units.getName()), named(dropOutStart, "FaultsDropOutStart"));
        f.row(Bundle.getMessage("FaultsStretchEnd", units.getName()), named(dropOutEnd, "FaultsDropOutEnd"));
        f.button(Bundle.getMessage("FaultsAdd"), "FaultsAddDropOut", this::addDropOut);
        f.note(Bundle.getMessage("FaultsRandomNote"));
        f.row(Bundle.getMessage("FaultsRandomPercent"), named(randomPercent, "FaultsRandomPercent"));
        f.row(Bundle.getMessage("FaultsRandomLength", units.getName()), named(randomLength, "FaultsRandomLength"));
        f.row(Bundle.getMessage("FaultsRandomSeed"), named(randomSeed, "FaultsRandomSeed"));
        f.button(Bundle.getMessage("FaultsSet"), "FaultsSetRandom", this::setRandomDropOuts);
        return f.panel;
    }

    private JPanel phantomPanel() {
        Form f = new Form();
        f.note(Bundle.getMessage("FaultsPhantomNote"));
        f.row(Bundle.getMessage("FaultsBlock"), named(phantomBlock, "FaultsPhantomBlock"));
        f.button(Bundle.getMessage("FaultsSet"), "FaultsSetPhantom", this::setPhantom);
        f.button(Bundle.getMessage("FaultsClear"), "FaultsClearPhantom", this::clearPhantom);
        return f.panel;
    }

    private JPanel swapPanel() {
        Form f = new Form();
        f.note(Bundle.getMessage("FaultsSwapNote"));
        f.row(Bundle.getMessage("FaultsBlock"), named(swapA, "FaultsSwapA"));
        f.row(Bundle.getMessage("FaultsSwapWith"), named(swapB, "FaultsSwapB"));
        f.button(Bundle.getMessage("FaultsSwap"), "FaultsSwapSensors", this::swapSensors);
        return f.panel;
    }

    private JPanel stallPointPanel() {
        Form f = new Form();
        f.note(Bundle.getMessage("FaultsStallPointNote"));
        f.row(Bundle.getMessage("FaultsBlock"), named(stallBlock, "FaultsStallBlock"));
        f.row(Bundle.getMessage("FaultsMeasuredFrom"), named(stallFrom, "FaultsStallFrom"));
        f.row(Bundle.getMessage("FaultsStallAt", units.getName()), named(stallAt, "FaultsStallAt"));
        f.button(Bundle.getMessage("FaultsAdd"), "FaultsAddStallPoint", this::addStallPoint);
        return f.panel;
    }

    private JPanel trainPanel() {
        Form f = new Form();
        f.note(Bundle.getMessage("FaultsTrainNote"));
        f.row(Bundle.getMessage("FaultsTrain"), named(train, "FaultsTrain"));
        f.button(Bundle.getMessage("FaultsStall"), "FaultsStallTrain", this::stallTrain);
        f.button(Bundle.getMessage("FaultsClearStall"), "FaultsClearStall", this::clearStall);
        f.button(Bundle.getMessage("FaultsRerail"), "FaultsRerail", this::rerail);
        f.row(Bundle.getMessage("FaultsPartAt", units.getName()), named(partAt, "FaultsPartAt"));
        f.button(Bundle.getMessage("FaultsPart"), "FaultsPartTrain", this::partTrain);
        return f.panel;
    }

    // ---------------------------------------------------------------------
    // Setting the faults

    private SimulatedFaults faultsOf() {
        return SimulatedLayout.getDefault().getFaults();
    }

    @InvokeOnGuiThread
    void setRealLength() {
        Block b = lengthBlock.getSelectedItem();
        if (b != null) {
            apply(() -> faultsOf().setTrueLength(b, mm(realLength)));
        }
    }

    @InvokeOnGuiThread
    void addDropOut() {
        Block b = dropOutBlock.getSelectedItem();
        double start = mm(dropOutStart);
        double end = mm(dropOutEnd);
        if (b == null) {
            return;
        }
        if (end <= start) {
            tell(Bundle.getMessage("FaultsStretchBackwards"));
            return;
        }
        apply(() -> faultsOf().dropOut(b, from(dropOutFrom), start, end));
    }

    @InvokeOnGuiThread
    void setRandomDropOuts() {
        double chance = ((Number) randomPercent.getValue()).doubleValue() / 100.0;
        long seed = ((Number) randomSeed.getValue()).longValue();
        apply(() -> faultsOf().dropOutAtRandom(seed, chance, mm(randomLength)));
    }

    @InvokeOnGuiThread
    void setPhantom() {
        Block b = phantomBlock.getSelectedItem();
        if (b != null) {
            apply(() -> faultsOf().phantom(b));
        }
    }

    @InvokeOnGuiThread
    void clearPhantom() {
        Block b = phantomBlock.getSelectedItem();
        if (b != null) {
            apply(() -> faultsOf().clearPhantom(b));
        }
    }

    @InvokeOnGuiThread
    void swapSensors() {
        Block a = swapA.getSelectedItem();
        Block b = swapB.getSelectedItem();
        if (a == null || b == null) {
            return;
        }
        if (a == b) {
            tell(Bundle.getMessage("FaultsSwapSameBlock"));
            return;
        }
        apply(() -> faultsOf().swapSensors(a, b));
    }

    @InvokeOnGuiThread
    void addStallPoint() {
        Block b = stallBlock.getSelectedItem();
        if (b != null) {
            apply(() -> faultsOf().stallAt(b, from(stallFrom), mm(stallAt)));
        }
    }

    @InvokeOnGuiThread
    void stallTrain() {
        VirtualTrain t = selectedTrain();
        if (t != null) {
            apply(() -> faultsOf().stall(t));
        }
    }

    @InvokeOnGuiThread
    void clearStall() {
        VirtualTrain t = selectedTrain();
        if (t != null) {
            apply(() -> faultsOf().clearStall(t));
        }
    }

    @InvokeOnGuiThread
    void rerail() {
        VirtualTrain t = selectedTrain();
        if (t != null) {
            apply(() -> faultsOf().rerail(t));
        }
    }

    @InvokeOnGuiThread
    void partTrain() {
        VirtualTrain t = selectedTrain();
        if (t != null) {
            apply(() -> faultsOf().breakaway(t, mm(partAt)));
        }
    }

    @InvokeOnGuiThread
    void clearAll() {
        apply(() -> faultsOf().clearAll());
    }

    /**
     * Set a fault, or tell the user why it can't be set; then show the faults
     * set.
     *
     * @param setting what sets it
     */
    private void apply(Runnable setting) {
        try {
            setting.run();
        } catch (IllegalStateException | IllegalArgumentException e) {
            tell(e.getMessage()); // the simulator's own reason, written for users
        }
        refresh();
    }

    /**
     * Tell the user why a fault was not set.
     *
     * @param message the reason
     */
    void tell(String message) {
        JmriJOptionPane.showMessageDialog(this, message, Bundle.getMessage("FaultsNotSet"),
                JmriJOptionPane.WARNING_MESSAGE);
    }

    /**
     * Show the faults set now, and the trains placed now.
     */
    @InvokeOnGuiThread
    public void refresh() {
        faultsModel.clear();
        for (String s : SimulatedLayout.getDefault().getTruth().getFaults()) {
            faultsModel.addElement(s);
        }
        fillTrains();
    }

    // ---------------------------------------------------------------------
    // Helpers

    private double mm(JSpinner spinner) {
        return units.toMm(((Number) spinner.getValue()).doubleValue());
    }

    @CheckForNull
    private static Block from(JComboBox<Neighbour> box) {
        Neighbour n = box.getItemAt(box.getSelectedIndex());
        return n == null ? null : n.block;
    }

    @CheckForNull
    private VirtualTrain selectedTrain() {
        TrainChoice c = train.getItemAt(train.getSelectedIndex());
        return c == null ? null : c.train;
    }

    private void fillNeighbours(NamedBeanComboBox<Block> blockBox, JComboBox<Neighbour> fromBox) {
        fromBox.removeAllItems();
        Block block = blockBox.getSelectedItem();
        if (block != null) {
            List<Block> found = new ArrayList<>();
            for (Path p : block.getPaths()) {
                Block b = p.getBlock();
                if (b != null && b != block && !found.contains(b)) {
                    found.add(b);
                    fromBox.addItem(new Neighbour(b));
                }
            }
        }
        fromBox.addItem(new Neighbour(null));
    }

    private void fillTrains() {
        VirtualTrain was = selectedTrain();
        train.removeAllItems();
        for (VirtualTrain t : SimulatedLayout.getDefault().getTrains()) {
            TrainChoice c = new TrainChoice(t);
            train.addItem(c);
            if (t == was) {
                train.setSelectedItem(c);
            }
        }
    }

    private static NamedBeanComboBox<Block> blockComboBox() {
        NamedBeanComboBox<Block> box = new NamedBeanComboBox<>(InstanceManager.getDefault(BlockManager.class), null,
                DisplayOptions.DISPLAYNAME);
        box.setAllowNull(true);
        return box;
    }

    private static JComponent named(JComponent c, String name) {
        c.setName(name);
        return c;
    }

    /** A neighbour Block a place is measured from, or the end of the track. */
    private static final class Neighbour {

        @CheckForNull
        final Block block;

        Neighbour(@CheckForNull Block block) {
            this.block = block;
        }

        @Override
        public String toString() {
            return block == null ? Bundle.getMessage("PlaceEndOfTrack") : block.getDisplayName();
        }
    }

    /** A placed train, shown by its name. */
    private static final class TrainChoice {

        final VirtualTrain train;

        TrainChoice(@Nonnull VirtualTrain train) {
            this.train = Objects.requireNonNull(train);
        }

        @Override
        public String toString() {
            return train.getName();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof TrainChoice && ((TrainChoice) o).train == train;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(train);
        }
    }

    /** A column of labelled fields and buttons. */
    private static final class Form {

        final JPanel panel = new JPanel(new GridBagLayout());
        private int row = 0;

        void note(String text) {
            GridBagConstraints c = constraints();
            c.gridwidth = 2;
            c.anchor = GridBagConstraints.LINE_START;
            panel.add(new JLabel(text), c);
        }

        void row(String labelText, JComponent field) {
            GridBagConstraints c = constraints();
            c.anchor = GridBagConstraints.LINE_END;
            JLabel label = new JLabel(labelText);
            label.setLabelFor(field);
            panel.add(label, c);
            c.gridx = 1;
            c.anchor = GridBagConstraints.LINE_START;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.weightx = 1.0;
            panel.add(field, c);
        }

        void button(String text, String name, Runnable action) {
            GridBagConstraints c = constraints();
            c.gridx = 1;
            c.anchor = GridBagConstraints.LINE_START;
            JButton b = new JButton(text);
            b.setName(name);
            b.addActionListener(e -> action.run());
            panel.add(b, c);
        }

        private GridBagConstraints constraints() {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = row++;
            c.insets = new Insets(2, 4, 2, 4);
            return c;
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getTitle() {
        return Bundle.getMessage("FaultsTitle");
    }

    /**
     * One window: the faults are those of the one simulated layout.
     *
     * @return false
     */
    @Override
    public boolean isMultipleInstances() {
        return false;
    }
}
