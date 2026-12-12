package jmri.jmrit.trainrecord.swing;

import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;

import jmri.InstanceManager;
import jmri.implementation.TrainTrackingPreferences;
import jmri.profile.ProfileManager;
import jmri.swing.PreferencesPanel;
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

    private final JSpinner stoppingTime = new JSpinner(new SpinnerNumberModel(
            TrainTrackingPreferences.DEFAULT_STOPPING_TIME, TrainTrackingPreferences.MIN_STOPPING_TIME,
            TrainTrackingPreferences.MAX_STOPPING_TIME, 1));
    private final JSpinner arrivalAllowance = new JSpinner(new SpinnerNumberModel(
            TrainTrackingPreferences.DEFAULT_ARRIVAL_ALLOWANCE, TrainTrackingPreferences.MIN_ARRIVAL_ALLOWANCE,
            TrainTrackingPreferences.MAX_ARRIVAL_ALLOWANCE, 0.1));

    private final JCheckBox recordSessions = new JCheckBox(Bundle.getMessage("PreferencesRecordSessions"));

    /** Make the tab, showing the preferences as they are. */
    public TrainTrackingPreferencesPanel() {
        setLayout(new BoxLayout(this, BoxLayout.PAGE_AXIS));
        JPanel row = new JPanel(new WrapLayout(WrapLayout.LEFT));
        JLabel label = new JLabel(Bundle.getMessage("PreferencesStoppingTime"));
        label.setLabelFor(stoppingTime);
        row.add(label);
        row.add(stoppingTime);
        row.add(new JLabel(Bundle.getMessage("PreferencesSeconds")));
        String tip = Bundle.getMessage("PreferencesStoppingTimeToolTip");
        label.setToolTipText(tip);
        stoppingTime.setToolTipText(tip);
        add(row);

        arrivalAllowance.setEditor(new JSpinner.NumberEditor(arrivalAllowance, "0.0#"));
        JPanel row2 = new JPanel(new WrapLayout(WrapLayout.LEFT));
        JLabel label2 = new JLabel(Bundle.getMessage("PreferencesArrivalAllowance"));
        label2.setLabelFor(arrivalAllowance);
        row2.add(label2);
        row2.add(arrivalAllowance);
        row2.add(new JLabel(Bundle.getMessage("PreferencesArrivalAllowanceAfter")));
        String tip2 = Bundle.getMessage("PreferencesArrivalAllowanceToolTip");
        label2.setToolTipText(tip2);
        arrivalAllowance.setToolTipText(tip2);
        add(row2);

        recordSessions.setToolTipText(Bundle.getMessage("PreferencesRecordSessionsToolTip"));
        JPanel row3 = new JPanel(new WrapLayout(WrapLayout.LEFT));
        row3.add(recordSessions);
        add(row3);

        stoppingTime.setValue(preferences().getStoppingTime());
        recordSessions.setSelected(preferences().isRecordSessions());
        arrivalAllowance.setValue(preferences().getArrivalAllowance());
    }

    private static TrainTrackingPreferences preferences() {
        return InstanceManager.getDefault(TrainTrackingPreferences.class);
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
        p.setStoppingTime(getStoppingTime());
        p.setArrivalAllowance(getArrivalAllowance());
        p.setRecordSessions(isRecordSessions());
        p.savePreferences(ProfileManager.getDefault().getActiveProfile());
    }

    /** {@inheritDoc} */
    @Override
    public boolean isDirty() {
        TrainTrackingPreferences p = preferences();
        return getStoppingTime() != p.getStoppingTime()
                || Double.compare(getArrivalAllowance(), p.getArrivalAllowance()) != 0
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
        return true; // the spinner allows only valid times
    }
}
