package jmri.jmrit.trainrecord.swing;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.beans.PropertyChangeListener;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import javax.annotation.CheckForNull;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.AbstractTableModel;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.jmrit.trainrecord.DetectorDelays;
import jmri.jmrit.trainrecord.TrainTrackingDetectors;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements.Measurement;
import jmri.util.IntlUtilities;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;

/**
 * The Measurements window: for each Block, and each way through it (the
 * Blocks it was entered from and left for), how many times a train's
 * leading end has crossed it this session, how fast, and how that compares
 * with the trains' speed profiles; and how often its detector dropped out
 * under a train; for each boundary, how much later the Block behind went
 * empty than the train's passing explains; and for each train, how its
 * arrivals compared with its speed profile's predictions; and for each
 * detector, how late it reports a train arriving and its Block empty as far
 * as that has been measured, with a place to enter its own delays in
 * reporting them. With no layout
 * hardware it says that the trains measured are simulated. Opened from
 * Tools &gt; Train Tracking &gt; Measurements.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class MeasurementsFrame extends JmriJFrame {

    private final MeasurementsModel model = new MeasurementsModel();
    private final JTable table = new JTable(model);
    private final BoundariesModel boundariesModel = new BoundariesModel();
    private final ArrivalsModel arrivalsModel = new ArrivalsModel();
    private final DetectorsModel detectorsModel = new DetectorsModel();
    private final JTable detectorsTable = new JTable(detectorsModel);
    private final JTextField allArriving = new JTextField(5);
    private final JTextField allEmpty = new JTextField(5);
    private final transient PropertyChangeListener changed = e -> refresh();
    /** The longest delay taken, in seconds: a longer one is a slip, such as one in milliseconds. */
    static final double LONGEST_DELAY = 30;

    /**
     * The menu item that opens the window.
     */
    public static class Action extends AbstractAction {

        /**
         * Make the menu item.
         */
        public Action() {
            super(Bundle.getMessage("MenuItemMeasurements"));
        }

        @Override
        public void actionPerformed(java.awt.event.ActionEvent e) {
            MeasurementsFrame f = InstanceManager.getOptionalDefault(MeasurementsFrame.class).orElse(null);
            if (f == null || !f.isDisplayable()) {
                f = new MeasurementsFrame();
                InstanceManager.setDefault(MeasurementsFrame.class, f);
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
    public MeasurementsFrame() {
        super(Bundle.getMessage("MeasurementsTitle"), true, true);
    }

    /** {@inheritDoc} */
    @Override
    public void initComponents() {
        JPanel main = new JPanel(new BorderLayout(0, 6));
        main.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        main.add(new JLabel(Bundle.getMessage(TrainTrackingDetectors.isSimulated()
                ? "MeasurementsIntroSimulated" : "MeasurementsIntro")), BorderLayout.NORTH);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab(Bundle.getMessage("MeasurementsTabBlocks"), scrolled(table));
        tabs.addTab(Bundle.getMessage("MeasurementsTabBoundaries"), scrolled(new JTable(boundariesModel)));
        tabs.addTab(Bundle.getMessage("MeasurementsTabTrains"), scrolled(new JTable(arrivalsModel)));
        tabs.addTab(Bundle.getMessage("MeasurementsTabDetectors"), detectorsTab());
        main.add(tabs, BorderLayout.CENTER);
        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(main, BorderLayout.CENTER);
        addHelpMenu("package.jmri.jmrit.trainrecord.TrainTracking", true);

        InstanceManager.getDefault(TrainTrackingMeasurements.class)
                .addPropertyChangeListener(TrainTrackingMeasurements.PROPERTY_MEASUREMENT, changed);
        refresh();
    }

    private JPanel detectorsTab() {
        JPanel tab = new JPanel(new BorderLayout(0, 4));
        tab.add(new JLabel(Bundle.getMessage("MeasurementsDetectorsIntro")), BorderLayout.NORTH);
        detectorsTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE); // NOI18N
        tab.add(scrolled(detectorsTable), BorderLayout.CENTER);
        JPanel all = new JPanel(new FlowLayout(FlowLayout.LEFT));
        all.add(new JLabel(Bundle.getMessage("MeasurementsAllArriving")));
        allArriving.setName("allArriving"); // NOI18N
        allArriving.setToolTipText(Bundle.getMessage("MeasurementsAllToolTip"));
        all.add(allArriving);
        all.add(new JLabel(Bundle.getMessage("MeasurementsAllEmpty")));
        allEmpty.setName("allEmpty"); // NOI18N
        allEmpty.setToolTipText(Bundle.getMessage("MeasurementsAllToolTip"));
        all.add(allEmpty);
        JButton set = new JButton(Bundle.getMessage("MeasurementsSetAll"));
        set.setToolTipText(Bundle.getMessage("MeasurementsAllToolTip"));
        set.addActionListener(e -> setAll());
        all.add(set);
        tab.add(all, BorderLayout.SOUTH);
        return tab;
    }

    /**
     * Give every detector the delays entered below the table. A box left
     * empty leaves that delay as it is for each detector; one that isn't a
     * delay is shown again, selected, and nothing is changed.
     */
    private void setAll() {
        Double arriving = delay(allArriving);
        Double empty = delay(allEmpty);
        if ((arriving == null && !allArriving.getText().trim().isEmpty())
                || (empty == null && !allEmpty.getText().trim().isEmpty())) {
            JTextField bad = (arriving == null && !allArriving.getText().trim().isEmpty()) ? allArriving : allEmpty;
            bad.requestFocusInWindow();
            bad.selectAll();
            return;
        }
        if (detectorsTable.isEditing()) {
            detectorsTable.getCellEditor().cancelCellEditing();
        }
        TrainTrackingMeasurements m = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        for (Block b : detectors()) {
            if (arriving != null) {
                m.setDetectorDelay(b, arriving);
            }
            if (empty != null) {
                m.setDetectorEmptyDelay(b, empty);
            }
        }
    }

    /**
     * @param field a box a delay is entered in
     * @return the delay in seconds, or null if the box is empty or doesn't
     *         hold a delay
     */
    @CheckForNull
    private static Double delay(JTextField field) {
        return delay(field.getText());
    }

    /**
     * @param text a delay as entered, in the user's own number format
     * @return the delay in seconds, or null if the text is empty or isn't a
     *         number from 0 to {@link #LONGEST_DELAY}
     */
    @CheckForNull
    static Double delay(@CheckForNull String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        try {
            double seconds = IntlUtilities.doubleValue(text);
            return seconds >= 0 && seconds <= LONGEST_DELAY ? seconds : null;
        } catch (ParseException e) {
            return null;
        }
    }

    /**
     * @return every Block with a detector, by name
     */
    private static List<Block> detectors() {
        List<Block> blocks = new ArrayList<>();
        for (Block b : InstanceManager.getDefault(BlockManager.class).getNamedBeanSet()) {
            if (TrainTrackingDetectors.isDetector(b)) {
                blocks.add(b);
            }
        }
        blocks.sort(Comparator.comparing(Block::getDisplayName));
        return blocks;
    }

    private static JScrollPane scrolled(JTable t) {
        t.setAutoCreateRowSorter(true);
        JScrollPane pane = new JScrollPane(t);
        pane.setPreferredSize(new java.awt.Dimension(640, 240));
        return pane;
    }

    private void refresh() {
        ThreadingUtil.runOnGUIEventually(() -> {
            TrainTrackingMeasurements m = InstanceManager.getDefault(TrainTrackingMeasurements.class);
            List<Row> rows = new ArrayList<>();
            List<Block> measured = new ArrayList<>();
            for (Measurement x : m.getMeasurements()) {
                rows.add(new Row(x.getBlock(), x));
                measured.add(x.getBlock());
            }
            for (Block b : m.getDropOutBlocks()) {
                if (!measured.contains(b)) {
                    rows.add(new Row(b, null));
                }
            }
            model.rows = rows;
            model.measurements = m;
            model.fireTableDataChanged();
            boundariesModel.rows = m.getBoundaries();
            boundariesModel.fireTableDataChanged();
            arrivalsModel.rows = m.getArrivals();
            arrivalsModel.fireTableDataChanged();
            if (!detectorsTable.isEditing()) {
                // a delay being entered isn't thrown away because a train crossed a Block meanwhile
                detectorsModel.show(m);
            }
        });
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        InstanceManager.getDefault(TrainTrackingMeasurements.class)
                .removePropertyChangeListener(TrainTrackingMeasurements.PROPERTY_MEASUREMENT, changed);
        super.dispose();
    }

    /**
     * The speed compared with the profile, in words.
     *
     * @param m a measurement
     * @return such as "96% (4 of 5)", or "" if no crossing could be compared
     */
    public static String againstProfile(Measurement m) {
        if (m.getCompared() == 0) {
            return "";
        }
        return Bundle.getMessage("MeasurementsAgainstProfileValue", Math.round(m.getAgainstProfile() * 100),
                m.getCompared(), m.getCrossings());
    }

    /**
     * The detector offset, in words.
     *
     * @param m a measurement
     * @return such as "+0.25 s", or "" if crossings at different speeds
     *         haven't been measured
     */
    public static String detectorOffset(Measurement m) {
        if (!m.isFitted()) {
            return "";
        }
        return seconds(m.getDetectorOffset());
    }

    /**
     * A time in seconds, signed, in words.
     *
     * @param seconds the time
     * @return such as "+0.25 s"
     */
    static String seconds(double seconds) {
        return Bundle.getMessage("MeasurementsSeconds",
                String.format(java.util.Locale.getDefault(), "%+.2f", seconds));
    }

    private static final class Row {

        private final Block block;
        private final Measurement measurement;

        Row(Block block, Measurement measurement) {
            this.block = block;
            this.measurement = measurement;
        }
    }

    static final class MeasurementsModel extends AbstractTableModel {

        static final int BLOCK = 0;
        static final int FROM = 1;
        static final int TO = 2;
        static final int CROSSINGS = 3;
        static final int SPEED = 4;
        static final int PROFILE = 5;
        static final int DROPOUTS = 6;
        static final int OFFSET = 7;
        static final int WITHOUT_OFFSET = 8;

        private List<Row> rows = new ArrayList<>();
        private TrainTrackingMeasurements measurements = null;

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 9;
        }

        @Override
        public String getColumnName(int column) {
            switch (column) {
                case BLOCK:
                    return Bundle.getMessage("BeanNameBlock");
                case FROM:
                    return Bundle.getMessage("MeasurementsFrom");
                case TO:
                    return Bundle.getMessage("MeasurementsTo");
                case CROSSINGS:
                    return Bundle.getMessage("MeasurementsCrossings");
                case SPEED:
                    return Bundle.getMessage("MeasurementsSpeed");
                case PROFILE:
                    return Bundle.getMessage("MeasurementsAgainstProfile");
                case OFFSET:
                    return Bundle.getMessage("MeasurementsDetectorOffset");
                case WITHOUT_OFFSET:
                    return Bundle.getMessage("MeasurementsAgainstProfileWithoutOffset");
                case DROPOUTS:
                default:
                    return Bundle.getMessage("MeasurementsDropOuts");
            }
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == CROSSINGS || column == SPEED || column == DROPOUTS ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int row, int column) {
            Measurement m = rows.get(row).measurement;
            Block b = rows.get(row).block;
            switch (column) {
                case BLOCK:
                    return b.getDisplayName();
                case FROM:
                    return m == null ? "" : m.getFrom().getDisplayName();
                case TO:
                    return m == null ? "" : m.getTo().getDisplayName();
                case CROSSINGS:
                    return m == null ? 0 : m.getCrossings();
                case SPEED:
                    return m == null ? null : (int) Math.round(m.getAverageSpeed());
                case PROFILE:
                    return m == null ? "" : againstProfile(m);
                case OFFSET:
                    return m == null ? "" : detectorOffset(m);
                case WITHOUT_OFFSET:
                    return m == null || !m.isFitted() ? ""
                            : Bundle.getMessage("MeasurementsPercent",
                                    Math.round(m.getAgainstProfileWithoutOffset() * 100));
                case DROPOUTS:
                default:
                    return measurements == null ? 0 : measurements.getDropOuts(b);
            }
        }
    }

    static final class BoundariesModel extends AbstractTableModel {

        static final int BEHIND = 0;
        static final int AHEAD = 1;
        static final int COUNT = 2;
        static final int DELAY = 3;
        static final int SPREAD = 4;

        private List<TrainTrackingMeasurements.Boundary> rows = new ArrayList<>();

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
                case BEHIND:
                    return Bundle.getMessage("MeasurementsBehind");
                case AHEAD:
                    return Bundle.getMessage("MeasurementsAhead");
                case COUNT:
                    return Bundle.getMessage("MeasurementsTimes");
                case DELAY:
                    return Bundle.getMessage("MeasurementsEmptyDelay");
                case SPREAD:
                default:
                    return Bundle.getMessage("MeasurementsSpread");
            }
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == COUNT ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int row, int column) {
            TrainTrackingMeasurements.Boundary b = rows.get(row);
            switch (column) {
                case BEHIND:
                    return b.getBehind().getDisplayName();
                case AHEAD:
                    return b.getAhead().getDisplayName();
                case COUNT:
                    return b.getCount();
                case DELAY:
                    return seconds(b.getEmptyDelay());
                case SPREAD:
                default:
                    return b.getCount() < 2 ? "" : Bundle.getMessage("MeasurementsSeconds",
                            String.format(java.util.Locale.getDefault(), "%.2f", b.getSpread()));
            }
        }
    }

    static final class ArrivalsModel extends AbstractTableModel {

        static final int TRAIN = 0;
        static final int COUNT = 1;
        static final int LATE = 2;
        static final int SPREAD = 3;

        private List<TrainTrackingMeasurements.Arrivals> rows = new ArrayList<>();

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 4;
        }

        @Override
        public String getColumnName(int column) {
            switch (column) {
                case TRAIN:
                    return Bundle.getMessage("MeasurementsTrain");
                case COUNT:
                    return Bundle.getMessage("MeasurementsCrossings");
                case LATE:
                    return Bundle.getMessage("MeasurementsLate");
                case SPREAD:
                default:
                    return Bundle.getMessage("MeasurementsSpread");
            }
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == COUNT ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int row, int column) {
            TrainTrackingMeasurements.Arrivals a = rows.get(row);
            switch (column) {
                case TRAIN:
                    return a.getRecord().getName();
                case COUNT:
                    return a.getCount();
                case LATE:
                    return Bundle.getMessage("MeasurementsPercent",
                            String.format(java.util.Locale.getDefault(), "%+d", Math.round(a.getLate() * 100)));
                case SPREAD:
                default:
                    return a.getCount() < 2 ? "" : Bundle.getMessage("MeasurementsPercent",
                            Math.round(a.getSpread() * 100));
            }
        }
    }

    /**
     * Each detector: how late it reports a train arriving, as measured, and
     * its own delays in reporting a train arriving and its Block empty, as
     * given, which can be entered here.
     */
    static final class DetectorsModel extends AbstractTableModel {

        static final int BLOCK = 0;
        static final int ARRIVING = 1;
        static final int ARRIVING_GIVEN = 2;
        static final int EMPTY = 3;
        static final int EMPTY_GIVEN = 4;

        private List<Block> rows = new ArrayList<>();
        private transient TrainTrackingMeasurements measurements = null;
        private transient DetectorDelays delays = null;
        private Map<Block, Double> arriving = Collections.emptyMap();
        private Map<Block, Double> empty = Collections.emptyMap();

        /** Show the detectors, and what is given and measured of them, as they are now. */
        void show(TrainTrackingMeasurements m) {
            rows = detectors();
            measurements = m;
            delays = m.getDetectorDelays();
            arriving = m.getGivenDetectorDelays();
            empty = m.getGivenDetectorEmptyDelays();
            fireTableDataChanged();
        }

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
                case BLOCK:
                    return Bundle.getMessage("MeasurementsDetectorBlock");
                case ARRIVING:
                    return Bundle.getMessage("MeasurementsDetectorArriving");
                case ARRIVING_GIVEN:
                    return Bundle.getMessage("MeasurementsDetectorArrivingGiven");
                case EMPTY:
                    return Bundle.getMessage("MeasurementsDetectorEmpty");
                case EMPTY_GIVEN:
                default:
                    return Bundle.getMessage("MeasurementsDetectorEmptyGiven");
            }
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return String.class;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == ARRIVING_GIVEN || column == EMPTY_GIVEN;
        }

        @Override
        public Object getValueAt(int row, int column) {
            Block b = rows.get(row);
            switch (column) {
                case BLOCK:
                    return b.getDisplayName();
                case ARRIVING:
                    return measured(b);
                case ARRIVING_GIVEN:
                    return given(arriving.get(b));
                case EMPTY:
                    return measuredEmpty(b);
                case EMPTY_GIVEN:
                default:
                    return given(empty.get(b));
            }
        }

        /**
         * Take a delay entered in the table: a number of seconds gives it,
         * an empty cell forgets it, and anything else changes nothing.
         */
        @Override
        public void setValueAt(Object value, int row, int column) {
            TrainTrackingMeasurements m = measurements;
            if (m == null || row >= rows.size() || !isCellEditable(row, column)) {
                return;
            }
            Block b = rows.get(row);
            String text = value == null ? "" : value.toString().trim();
            Double seconds = delay(text);
            if (seconds == null && !text.isEmpty()) {
                return;
            }
            if (column == ARRIVING_GIVEN) {
                if (seconds == null) {
                    m.clearDetectorDelay(b);
                } else {
                    m.setDetectorDelay(b, seconds);
                }
            } else if (seconds == null) {
                m.clearDetectorEmptyDelay(b);
            } else {
                m.setDetectorEmptyDelay(b, seconds);
            }
        }

        private String measured(Block b) {
            DetectorDelays d = delays;
            if (d == null || arriving.containsKey(b)) {
                return ""; // where its own delay has been given, that is all there is to show
            }
            return measured(d.getUsableDelay(b), d.isKnownOutright(b));
        }

        private String measuredEmpty(Block b) {
            TrainTrackingMeasurements m = measurements;
            return m == null ? "" : measured(m.getMeasuredDetectorEmptyDelay(b), m.isMeasuredEmptyDelayOutright(b));
        }

        private static String measured(@CheckForNull Double delay, boolean outright) {
            if (delay == null) {
                return "";
            }
            String seconds = Bundle.getMessage("MeasurementsSeconds",
                    String.format(java.util.Locale.getDefault(), "%.2f", delay));
            return outright ? seconds : Bundle.getMessage("MeasurementsAtLeast", seconds);
        }

        /** A delay as it was entered, to the millisecond. */
        private static String given(@CheckForNull Double seconds) {
            return seconds == null ? "" : IntlUtilities.valueOf(seconds);
        }
    }
}
