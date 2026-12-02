package jmri.jmrit.roster.swing;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;

import jmri.InstanceManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterRunningTime;
import jmri.util.JmriJFrame;

/**
 * Shows how long each loco in the roster has run and when it is due for
 * service, lets the user set each loco's service interval, and record that a
 * loco has been serviced.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ServiceDueFrame extends JmriJFrame {

    static final int NAME = 0;
    static final int HOURS_RUN = 1;
    static final int INTERVAL = 2;
    static final int SINCE_SERVICE = 3;
    static final int DUE = 4;

    final ServiceTableModel model = new ServiceTableModel();
    final JTable table = new JTable(model);

    public ServiceDueFrame() {
        super(Bundle.getMessage("TitleServiceDue"));
        getContentPane().setLayout(new BorderLayout());
        table.setAutoCreateRowSorter(true);
        getContentPane().add(new JScrollPane(table), BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout());
        if (!InstanceManager.getDefault(RosterRunningTime.class).isStarted()) {
            buttons.add(new JLabel(Bundle.getMessage("ServiceNotRecording")));
        }
        JButton serviced = new JButton(Bundle.getMessage("ButtonMarkServiced"));
        serviced.setToolTipText(Bundle.getMessage("ToolTipMarkServiced"));
        serviced.addActionListener(e -> markSelectedServiced());
        buttons.add(serviced);
        JButton save = new JButton(Bundle.getMessage("ButtonSaveServiceRecords"));
        save.addActionListener(e -> saveRoster());
        buttons.add(save);
        getContentPane().add(buttons, BorderLayout.SOUTH);
        addHelpMenu("package.jmri.jmrit.roster.swing.ServiceDue", true);
        pack();
    }

    void markSelectedServiced() {
        RosterRunningTime rt = InstanceManager.getDefault(RosterRunningTime.class);
        for (int viewRow : table.getSelectedRows()) {
            RosterEntry re = model.entries.get(table.convertRowIndexToModel(viewRow));
            rt.serviced(re);
            changed.add(re);
        }
        model.fireTableDataChanged();
    }

    private final List<RosterEntry> changed = new ArrayList<>();

    void saveRoster() {
        for (RosterEntry re : changed) {
            re.updateFile();
        }
        changed.clear();
        Roster.getDefault().writeRoster();
    }

    class ServiceTableModel extends AbstractTableModel {

        final List<RosterEntry> entries = new ArrayList<>(Roster.getDefault().getAllEntries());

        @Override
        public int getRowCount() {
            return entries.size();
        }

        @Override
        public int getColumnCount() {
            return 5;
        }

        @Override
        public String getColumnName(int col) {
            switch (col) {
                case NAME:
                    return Bundle.getMessage("ColumnServiceLoco");
                case HOURS_RUN:
                    return Bundle.getMessage("ColumnHoursRun");
                case INTERVAL:
                    return Bundle.getMessage("ColumnServiceInterval");
                case SINCE_SERVICE:
                    return Bundle.getMessage("ColumnSinceService");
                default:
                    return Bundle.getMessage("ColumnServiceDue");
            }
        }

        @Override
        public Class<?> getColumnClass(int col) {
            switch (col) {
                case INTERVAL:
                    return Long.class;
                case DUE:
                    return Boolean.class;
                default:
                    return String.class;
            }
        }

        @Override
        public boolean isCellEditable(int row, int col) {
            return col == INTERVAL;
        }

        @Override
        public Object getValueAt(int row, int col) {
            RosterEntry re = entries.get(row);
            switch (col) {
                case NAME:
                    return re.getId();
                case HOURS_RUN:
                    return RosterRunningTime.hours(RosterRunningTime.getRunningSeconds(re));
                case INTERVAL:
                    return RosterRunningTime.getServiceIntervalHours(re);
                case SINCE_SERVICE:
                    return RosterRunningTime.hours(
                            RosterRunningTime.getRunningSeconds(re) - RosterRunningTime.getServicedAtSeconds(re));
                default:
                    return RosterRunningTime.isDueForService(re);
            }
        }

        @Override
        public void setValueAt(Object value, int row, int col) {
            if (col != INTERVAL || !(value instanceof Number)) {
                return;
            }
            RosterEntry re = entries.get(row);
            RosterRunningTime.setServiceIntervalHours(re, ((Number) value).longValue());
            changed.add(re);
            fireTableRowsUpdated(row, row);
        }
    }

}
