package jmri.jmrit.trainrecord.swing;

import java.awt.BorderLayout;
import java.util.Objects;

import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.trainrecord.TrainTrackingWarnings;
import jmri.profile.ProfileManager;
import jmri.swing.NamedBeanComboBox;
import jmri.swing.PreferencesPanel;
import jmri.util.swing.JmriJOptionPane;
import jmri.util.swing.WrapLayout;

import org.openide.util.lookup.ServiceProvider;

/**
 * The Train Tracking tab of Preferences.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = PreferencesPanel.class)
public class TrainTrackingPreferencesPanel extends JPanel implements PreferencesPanel {

    /** The width the text above a value wraps at, in pixels. */
    private static final int TEXT_WIDTH = 450;

    private final NamedBeanComboBox<Sensor> alarmSensor =
            new NamedBeanComboBox<>(InstanceManager.getDefault(SensorManager.class));
    private String alarmSensorName; // kept even if no such Sensor is loaded yet
    private Sensor alarmSensorShown; // null for none, or if it isn't loaded
    private final JSpinner stoppingTime = new JSpinner(new SpinnerNumberModel(
            TrainTrackingPreferences.DEFAULT_STOPPING_TIME, TrainTrackingPreferences.MIN_STOPPING_TIME,
            TrainTrackingPreferences.MAX_STOPPING_TIME, 1));
    private final JSpinner arrivalAllowance = new JSpinner(new SpinnerNumberModel(
            TrainTrackingPreferences.DEFAULT_ARRIVAL_ALLOWANCE, TrainTrackingPreferences.MIN_ARRIVAL_ALLOWANCE,
            TrainTrackingPreferences.MAX_ARRIVAL_ALLOWANCE, 0.1));
    private final JCheckBox manualTrainsHoldTrack = new JCheckBox(Bundle.getMessage("PreferencesManualTrainsHoldTrack"));

    private final JCheckBox recordSessions = new JCheckBox(Bundle.getMessage("PreferencesRecordSessions"));

    /** Make the tab, showing the preferences as they are. */
    public TrainTrackingPreferencesPanel() {
        super(new BorderLayout());
        arrivalAllowance.setEditor(new JSpinner.NumberEditor(arrivalAllowance, "0.0#"));
        recordSessions.setToolTipText(Bundle.getMessage("PreferencesRecordSessionsToolTip"));
        JPanel record = new JPanel(new WrapLayout(WrapLayout.LEFT));
        record.add(recordSessions);

        JPanel settings = new JPanel();
        settings.setLayout(new BoxLayout(settings, BoxLayout.PAGE_AXIS));
        settings.add(setting(Bundle.getMessage("PreferencesTimeToStop"), stoppingTime,
                Bundle.getMessage("PreferencesSeconds"), Bundle.getMessage("PreferencesStoppingTimeToolTip")));
        settings.add(setting(Bundle.getMessage("PreferencesTimeToNextBlock"), arrivalAllowance,
                Bundle.getMessage("PreferencesTimesAsLong"), Bundle.getMessage("PreferencesArrivalAllowanceToolTip")));
        alarmSensor.setAllowNull(true);
        settings.add(setting(Bundle.getMessage("PreferencesAlarmSensor"), alarmSensor,
                Bundle.getMessage("PreferencesAlarmSensorHint"), Bundle.getMessage("PreferencesAlarmSensorToolTip")));
        settings.add(record);
        add(settings, BorderLayout.NORTH); // at the top, not spread down the window

        alarmSensorName = preferences().getAlarmSensor();
        showAlarmSensor();
        alarmSensor.addActionListener(e -> alarmSensorChosen());
        stoppingTime.setValue(preferences().getStoppingTime());
        recordSessions.setSelected(preferences().isRecordSessions());
        arrivalAllowance.setValue(preferences().getArrivalAllowance());
        manualTrainsHoldTrack.setSelected(preferences().isManualTrainsHoldTrack());
        manualTrainsHoldTrack.setToolTipText(Bundle.getMessage("PreferencesManualTrainsHoldTrackToolTip"));
        JPanel manual = new JPanel(new WrapLayout(WrapLayout.LEFT));
        manual.add(manualTrainsHoldTrack);
        add(manual);
    }

    /**
     * A line saying what a value is for, above the value and its units. The
     * line wraps, so that a translation can be as long as it needs to be.
     */
    static JPanel setting(String text, JComponent value, String units, String toolTip) {
        JLabel label = new JLabel("<html><body width='" + TEXT_WIDTH + "'>" + text + "</body></html>"); // NOI18N
        label.setLabelFor(value);
        label.setToolTipText(toolTip);
        value.setToolTipText(toolTip);

        JPanel above = new JPanel(new WrapLayout(WrapLayout.LEFT));
        above.add(label);
        JPanel below = new JPanel(new WrapLayout(WrapLayout.LEFT));
        below.add(value);
        below.add(new JLabel(units));
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(above, BorderLayout.NORTH);
        panel.add(below, BorderLayout.CENTER);
        return panel;
    }

    private static TrainTrackingPreferences preferences() {
        return InstanceManager.getDefault(TrainTrackingPreferences.class);
    }

    /** Show the alarm Sensor in the box, if it is loaded. */
    private void showAlarmSensor() {
        alarmSensorShown = alarmSensorName.isEmpty() ? null
                : InstanceManager.getDefault(SensorManager.class).getSensor(alarmSensorName);
        alarmSensor.setSelectedItem(alarmSensorShown);
    }

    /**
     * A Sensor, or none, was chosen, or the box has listed its Sensors again
     * as some were added or removed: refuse a Block's detector.
     */
    private void alarmSensorChosen() {
        Sensor chosen = alarmSensor.getSelectedItem();
        if (Objects.equals(chosen, alarmSensorShown)) {
            if (chosen == null && !alarmSensorName.isEmpty()
                    && InstanceManager.getDefault(SensorManager.class).getSensor(alarmSensorName) != null) {
                showAlarmSensor(); // it has been loaded since
            }
            return;
        }
        Block block = chosen == null ? null : TrainTrackingWarnings.getBlockDetectedBy(chosen);
        if (chosen == null || block == null) {
            alarmSensorShown = chosen;
            alarmSensorName = chosen == null ? "" : chosen.getSystemName();
            return;
        }
        alarmSensor.setSelectedItem(alarmSensorShown);
        JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("PreferencesAlarmSensorIsDetector",
                chosen.getDisplayName(), block.getDisplayName()), getPreferencesItemText(), JmriJOptionPane.ERROR_MESSAGE);
    }

    /**
     * @return the system name of the alarm Sensor chosen; empty for none
     */
    String getAlarmSensor() {
        return alarmSensorName;
    }

    /**
     * @return the stopping time shown, in seconds
     */
    int getStoppingTime() {
        return (Integer) stoppingTime.getValue();
    }

    /**
     * @param seconds the stopping time to show
     */
    void setStoppingTime(int seconds) {
        stoppingTime.setValue(seconds);
    }

    /**
     * @return the arrival allowance shown
     */
    double getArrivalAllowance() {
        return ((Number) arrivalAllowance.getValue()).doubleValue();
    }

    /**
     * @param allowance the arrival allowance to show
     */
    void setArrivalAllowance(double allowance) {
        arrivalAllowance.setValue(allowance);
    }

    /**
     * @return true if manual trains holding track as they go is ticked
     */
    boolean isManualTrainsHoldTrack() {
        return manualTrainsHoldTrack.isSelected();
    }

    /**
     * @param hold true to tick manual trains holding track as they go
     */
    void setManualTrainsHoldTrack(boolean hold) {
        manualTrainsHoldTrack.setSelected(hold);
    }

    /**
     * @return true if recording every session is shown chosen
     */
    boolean isRecordSessions() {
        return recordSessions.isSelected();
    }

    /**
     * @param record true to show recording every session chosen
     */
    void setRecordSessions(boolean record) {
        recordSessions.setSelected(record);
    }

    /** {@inheritDoc} */
    @Override
    public String getPreferencesItem() {
        return "TRAINTRACKING"; // NOI18N
    }

    /** {@inheritDoc} */
    @Override
    public String getPreferencesItemText() {
        return Bundle.getMessage("MenuTrainTracking");
    }

    /** {@inheritDoc} */
    @Override
    public String getTabbedPreferencesTitle() {
        return getPreferencesItemText();
    }

    /** {@inheritDoc} */
    @Override
    public String getLabelKey() {
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public JComponent getPreferencesComponent() {
        return this;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isPersistant() {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public String getPreferencesTooltip() {
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public void savePreferences() {
        TrainTrackingPreferences p = preferences();
        p.setAlarmSensor(getAlarmSensor());
        p.setStoppingTime(getStoppingTime());
        p.setArrivalAllowance(getArrivalAllowance());
        p.setManualTrainsHoldTrack(isManualTrainsHoldTrack());
        p.setRecordSessions(isRecordSessions());
        p.savePreferences(ProfileManager.getDefault().getActiveProfile());
    }

    /** {@inheritDoc} */
    @Override
    public boolean isDirty() {
        TrainTrackingPreferences p = preferences();
        return !getAlarmSensor().equals(p.getAlarmSensor())
                || getStoppingTime() != p.getStoppingTime()
                || Double.compare(getArrivalAllowance(), p.getArrivalAllowance()) != 0
                || isManualTrainsHoldTrack() != p.isManualTrainsHoldTrack()
                || isRecordSessions() != p.isRecordSessions();
    }

    /** {@inheritDoc} */
    @Override
    public boolean isRestartRequired() {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isPreferencesValid() {
        return true; // the spinners allow only valid values
    }
}
