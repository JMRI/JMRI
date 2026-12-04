package jmri.jmrit.beantable.sensor;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;

import jmri.InstanceManager;
import jmri.Manager;
import jmri.NamedBean;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Timebase;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;
import jmri.util.table.JTableToCsvAction;

/**
 * Lists each change of state of any Sensor as it happens: the time, the fast
 * clock time, the Sensor, its new state, and how long it was in its old one,
 * which shows a Sensor that bounces. The list can be filtered, frozen, copied
 * as text and saved as CSV. It keeps the latest {@value #MAX_ROWS} changes.
 * <p>
 * It only listens: it changes nothing.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SensorActivityFrame extends JmriJFrame {

    /** The most changes kept; older ones are dropped. */
    public static final int MAX_ROWS = 2000;

    private final ActivityModel model = new ActivityModel();
    private final JTable table = new JTable(model);
    private final JTextField findField = new JTextField(12);
    private final JCheckBox internal = new JCheckBox(Bundle.getMessage("SensorActivityInternal"), true);
    private final JToggleButton freeze = new JToggleButton(Bundle.getMessage("SensorActivityFreeze"));
    private final JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
    private final transient LinkedList<Change> changes = new LinkedList<>();
    private final transient Map<Sensor, Long> lastChange = new HashMap<>();
    private final transient List<Sensor> listened = new ArrayList<>();
    private final transient PropertyChangeListener sensorListener = this::sensorChanged;
    private final transient PropertyChangeListener managerListener = this::managerChanged;

    public SensorActivityFrame() {
        super(Bundle.getMessage("SensorActivityTitle"));
    }

    @Override
    public void initComponents() {
        addHelpMenu("package.jmri.jmrit.beantable.SensorTable#sensorActivity", true);
        getContentPane().setLayout(new BorderLayout());
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel(Bundle.getMessage("SensorActivityFind")));
        findField.setToolTipText(Bundle.getMessage("SensorActivityFindHint"));
        top.add(findField);
        internal.setToolTipText(Bundle.getMessage("SensorActivityInternalHint"));
        top.add(internal);
        getContentPane().add(top, BorderLayout.NORTH);
        getContentPane().add(new JScrollPane(table), BorderLayout.CENTER);

        // along the bottom, named and ordered as in the communications monitor windows
        JButton copy = new JButton(Bundle.getMessage("SensorActivityCopy"));
        copy.setToolTipText(Bundle.getMessage("SensorActivityCopyHint"));
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(text()), null));
        controls.add(copy);
        JButton clear = new JButton(Bundle.getMessage("SensorActivityClear"));
        clear.addActionListener(e -> clear());
        controls.add(clear);
        freeze.setToolTipText(Bundle.getMessage("SensorActivityFreezeHint"));
        controls.add(freeze);
        controls.add(new JButton(new JTableToCsvAction(Bundle.getMessage("SensorActivitySaveCsv"), table, model,
                "SensorActivity.csv", new int[]{})));
        getContentPane().add(controls, BorderLayout.SOUTH);

        internal.addActionListener(e -> showRows());
        findField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                showRows();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                showRows();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                showRows();
            }
        });
        freeze.addActionListener(e -> showRows());

        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        sm.addPropertyChangeListener(Manager.PROPERTY_BEANS, managerListener);
        sm.getNamedBeanSet().forEach(this::listen);
        showRows();
        pack();
    }

    private void listen(Sensor s) {
        s.addPropertyChangeListener(NamedBean.PROPERTY_KNOWN_STATE, sensorListener);
        listened.add(s);
    }

    private void managerChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof Sensor && !listened.contains(e.getNewValue())) {
            listen((Sensor) e.getNewValue());
        }
    }

    private void sensorChanged(PropertyChangeEvent e) {
        Sensor s = (Sensor) e.getSource();
        long now = System.currentTimeMillis();
        // only a clock already in use; asking for one would start one
        Timebase clock = InstanceManager.containsDefault(Timebase.class) ? InstanceManager.getDefault(Timebase.class) : null;
        String fast = clock == null ? "" : new SimpleDateFormat("HH:mm").format(clock.getTime());
        int state = e.getNewValue() instanceof Integer ? (Integer) e.getNewValue() : s.getKnownState();
        int old = e.getOldValue() instanceof Integer ? (Integer) e.getOldValue() : Sensor.UNKNOWN;
        ThreadingUtil.runOnGUIEventually(() -> {
            Long last = lastChange.put(s, now);
            changes.add(new Change(now, fast, s, state, old, last == null ? -1 : now - last));
            if (changes.size() > MAX_ROWS) {
                changes.removeFirst();
            }
            if (!freeze.isSelected()) {
                showRows();
            }
        });
    }

    /**
     * Show the changes again, filtered as chosen.
     */
    void showRows() {
        String find = findField.getText().trim().toLowerCase(Locale.ROOT);
        String internalPrefix = InstanceManager.getDefault(InternalSystemConnectionMemo.class).getSystemPrefix() + "S";
        List<Change> rows = new ArrayList<>();
        for (Change c : changes) {
            if (!internal.isSelected() && c.sensor.getSystemName().startsWith(internalPrefix)) {
                continue;
            }
            if (!find.isEmpty() && !c.name().toLowerCase(Locale.ROOT).contains(find)) {
                continue;
            }
            rows.add(c);
        }
        model.setRows(rows);
        if (!rows.isEmpty()) {
            table.scrollRectToVisible(table.getCellRect(rows.size() - 1, 0, true));
        }
    }

    /**
     * Forget the changes listed so far.
     */
    public void clear() {
        changes.clear();
        showRows();
    }

    /**
     * The changes shown as text, one a line, as Copy puts on the clipboard.
     *
     * @return the text
     */
    public String text() {
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < model.getRowCount(); r++) {
            for (int c = 0; c < model.getColumnCount(); c++) {
                Object v = model.getValueAt(r, c);
                if (v != null && !v.toString().isEmpty()) {
                    sb.append(c == 0 ? "" : "  ").append(v);
                }
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /**
     * @return the number of changes shown
     */
    public int getRowCount() {
        return model.getRowCount();
    }

    JTextField getFindField() {
        return findField;
    }

    JCheckBox getInternal() {
        return internal;
    }

    JToggleButton getFreeze() {
        return freeze;
    }

    JPanel getControls() {
        return controls;
    }

    @Override
    public void dispose() {
        InstanceManager.getDefault(SensorManager.class).removePropertyChangeListener(Manager.PROPERTY_BEANS,
                managerListener);
        listened.forEach(s -> s.removePropertyChangeListener(NamedBean.PROPERTY_KNOWN_STATE, sensorListener));
        listened.clear();
        super.dispose();
    }

    private static final class Change {

        final long time;
        final String fastClock;
        final Sensor sensor;
        final String name;
        final int state;
        final int old;
        final long previousFor;

        Change(long time, String fastClock, Sensor sensor, int state, int old, long previousFor) {
            this.time = time;
            this.fastClock = fastClock;
            this.sensor = sensor;
            this.name = sensor.getDisplayName();
            this.state = state;
            this.old = old;
            this.previousFor = previousFor;
        }

        String name() {
            return name;
        }
    }

    static final class ActivityModel extends AbstractTableModel {

        private static final String[] KEYS = {"SensorActivityColTime", "SensorActivityColFastClock",
            "SensorActivityColSensor", "SensorActivityColState", "SensorActivityColBefore"};

        private transient List<Change> rows = new ArrayList<>();

        void setRows(List<Change> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return KEYS.length;
        }

        @Override
        public String getColumnName(int col) {
            return Bundle.getMessage(KEYS[col]);
        }

        @Override
        public Object getValueAt(int row, int col) {
            Change c = rows.get(row);
            switch (col) {
                case 0:
                    return new SimpleDateFormat("HH:mm:ss.SSS").format(new Date(c.time));
                case 1:
                    return c.fastClock;
                case 2:
                    return c.name;
                case 3:
                    return c.sensor.describeState(c.state);
                case 4:
                    return c.previousFor < 0 ? "" : Bundle.getMessage("SensorActivityBefore",
                            c.sensor.describeState(c.old), String.format("%.1f", c.previousFor / 1000.0));
                default:
                    return "";
            }
        }
    }
}
