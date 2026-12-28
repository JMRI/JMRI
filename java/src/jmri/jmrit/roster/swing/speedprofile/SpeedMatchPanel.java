package jmri.jmrit.roster.swing.speedprofile;

import java.awt.Component;
import java.awt.FlowLayout;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;

import jmri.InstanceManager;
import jmri.jmrit.logix.WarrantPreferences;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.roster.swing.RosterEntryComboBox;
import jmri.jmrix.bachrus.speedmatcher.StartingMomentum;
import jmri.util.swing.JmriJOptionPane;

/**
 * The speed profile tool's Match area: what to match a loco to, and the Match
 * and Stop buttons.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
class SpeedMatchPanel extends JPanel {

    /** The longest warm-up, in seconds. */
    static final int MAX_WARM_UP = 3600;

    /**
     * What is asked of the user, so that a test can answer.
     */
    interface Questions {

        /**
         * @param message why the match can't be made
         */
        void refuse(@Nonnull String message);

        /**
         * @param message what the user should know first
         * @return true to go on
         */
        boolean goOn(@Nonnull String message);

        /**
         * @param loco the loco whose momentum isn't known
         * @return its momentum, or null not to go on
         */
        @CheckForNull
        StartingMomentum askMomentum(@Nonnull String loco);
    }

    final JRadioButton toScale = new JRadioButton(Bundle.getMessage("MatchToScale"), true);
    final JRadioButton toLoco = new JRadioButton(Bundle.getMessage("MatchToLoco"));
    final JTextField maxSpeed = new JTextField("60", 4);
    final JRadioButton mph = new JRadioButton(Bundle.getMessage("MatchMph"), true);
    final JRadioButton kmh = new JRadioButton(Bundle.getMessage("MatchKmh"));
    final RosterEntryComboBox master = new RosterEntryComboBox();
    final JCheckBox trimReverse = new JCheckBox(Bundle.getMessage("MatchTrimReverse"), true);
    final JTextField warmUp = new JTextField("240", 4);
    final JButton matchButton = new JButton(Bundle.getMessage("ButtonMatch"));
    final JButton stopButton = new JButton(Bundle.getMessage("ButtonMatchStop"));
    Questions questions = new Dialogs();

    /** Asks in dialogs. */
    private class Dialogs implements Questions {

        @Override
        public void refuse(String message) {
            JmriJOptionPane.showMessageDialog(SpeedMatchPanel.this, message, Bundle.getMessage("TitleMatch"),
                    JmriJOptionPane.WARNING_MESSAGE);
        }

        @Override
        public boolean goOn(String message) {
            return JmriJOptionPane.showConfirmDialog(SpeedMatchPanel.this, message, Bundle.getMessage("TitleMatch"),
                    JmriJOptionPane.OK_CANCEL_OPTION, JmriJOptionPane.WARNING_MESSAGE) == JmriJOptionPane.OK_OPTION;
        }

        @Override
        public StartingMomentum askMomentum(String loco) {
            SpinnerNumberModel cv3 = new SpinnerNumberModel(0, 0, 255, 1);
            SpinnerNumberModel cv4 = new SpinnerNumberModel(0, 0, 255, 1);
            JPanel values = new JPanel(new FlowLayout());
            values.add(new JLabel(Bundle.getMessage("MatchCv3")));
            values.add(new JSpinner(cv3));
            values.add(new JLabel(Bundle.getMessage("MatchCv4")));
            values.add(new JSpinner(cv4));
            return JmriJOptionPane.showConfirmDialog(SpeedMatchPanel.this,
                    new Object[]{Bundle.getMessage("MatchMomentumUnknown", loco), values},
                    Bundle.getMessage("TitleMatch"), JmriJOptionPane.OK_CANCEL_OPTION,
                    JmriJOptionPane.QUESTION_MESSAGE) != JmriJOptionPane.OK_OPTION ? null
                            : new StartingMomentum(cv3.getNumber().intValue(), cv4.getNumber().intValue());
        }
    }

    /** Make the area; the buttons do nothing until the window listens to them. */
    SpeedMatchPanel() {
        setLayout(new BoxLayout(this, BoxLayout.PAGE_AXIS));
        setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleMatch")));
        group(toScale, toLoco);
        group(mph, kmh);
        toScale.setToolTipText(Bundle.getMessage("MatchToScaleToolTip"));
        toLoco.setToolTipText(Bundle.getMessage("MatchToLocoToolTip"));
        maxSpeed.setToolTipText(Bundle.getMessage("MatchMaxSpeedToolTip"));
        trimReverse.setToolTipText(Bundle.getMessage("MatchTrimReverseToolTip"));
        warmUp.setToolTipText(Bundle.getMessage("MatchWarmUpToolTip"));
        matchButton.setToolTipText(Bundle.getMessage("ButtonMatchToolTip"));
        add(row(toScale, new JLabel(Bundle.getMessage("MatchMaxSpeed")), maxSpeed, mph, kmh));
        add(row(toLoco, master));
        add(row(trimReverse, new JLabel(Bundle.getMessage("MatchWarmUpLabel")), warmUp));
        add(row(matchButton, stopButton));
        // each is told of its own change, one before the other has changed too
        toScale.addItemListener(e -> enableFields(matchButton.isEnabled()));
        toLoco.addItemListener(e -> enableFields(matchButton.isEnabled()));
        setRunning(false);
    }

    private static void group(JRadioButton... buttons) {
        ButtonGroup g = new ButtonGroup();
        for (JRadioButton b : buttons) {
            g.add(b);
        }
    }

    private static JPanel row(Component... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        for (Component c : parts) {
            p.add(c);
        }
        return p;
    }

    /**
     * @param running true while the tool is running the loco, so that a match
     *                can be stopped and not started
     */
    final void setRunning(boolean running) {
        matchButton.setEnabled(!running);
        stopButton.setEnabled(running);
        enableFields(!running);
    }

    private void enableFields(boolean enable) {
        toScale.setEnabled(enable);
        toLoco.setEnabled(enable);
        trimReverse.setEnabled(enable);
        warmUp.setEnabled(enable);
        maxSpeed.setEnabled(enable && toScale.isSelected());
        mph.setEnabled(enable && toScale.isSelected());
        kmh.setEnabled(enable && toScale.isSelected());
        master.setEnabled(enable && toLoco.isSelected());
    }

    /**
     * Check that a loco can be matched as chosen, and ask what isn't known.
     * Nothing has been written yet.
     *
     * @param entry the loco's roster entry, or null if none is chosen
     * @return what to match, or null not to, when the user has been told why
     */
    @CheckForNull
    SpeedMatch.Options prepare(@CheckForNull RosterEntry entry) {
        if (entry == null) {
            questions.refuse(Bundle.getMessage("ErrorNoRosterSelected"));
            return null;
        }
        SpeedTableSearch.Target target = toLoco.isSelected() ? locoTarget(entry) : scaleTarget();
        if (target == null) {
            return null;
        }
        int seconds = wholeNumber(warmUp.getText());
        if (seconds < 0 || seconds > MAX_WARM_UP) {
            questions.refuse(Bundle.getMessage("ErrorRepeatCount", Bundle.getMessage("MatchWarmUpLabel"), 0, MAX_WARM_UP));
            return null;
        }
        SpeedMatchDecoder decoder = new SpeedMatchDecoder(entry);
        switch (decoder.hasTable()) {
            case NO:
                questions.refuse(Bundle.getMessage("MatchNoTable", entry.getDecoderFamily(), entry.getDecoderModel()));
                return null;
            case UNKNOWN:
                if (!questions.goOn(Bundle.getMessage("MatchTableUnknown", entry.getId()))) {
                    return null;
                }
                break;
            default:
                break;
        }
        if (decoder.isTableOff() && !questions.goOn(Bundle.getMessage("MatchTableOff", entry.getId()))) {
            return null;
        }
        StartingMomentum momentum = decoder.getMomentum();
        if (momentum == null) {
            momentum = questions.askMomentum(entry.getId());
        }
        return momentum == null ? null
                : new SpeedMatch.Options(target, momentum, decoder.isEsu(), trimReverse.isSelected(), seconds);
    }

    private static int wholeNumber(String text) {
        try {
            return text.trim().isEmpty() ? 0 : Integer.parseInt(text.trim());
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /** Step n of 128 at n scale mph or km/h, up to the highest. */
    @CheckForNull
    private SpeedTableSearch.Target scaleTarget() {
        float highest = SpeedProfilePanel.parseSeconds(maxSpeed.getText()); // a plain number of 0 or more
        if (!(highest >= 1.0f)) {
            questions.refuse(Bundle.getMessage("MatchErrorMaxSpeed"));
            return null;
        }
        double toMms = 1.0 / WarrantPreferences.getDefault().getLayoutScale()
                / (mph.isSelected() ? RosterSpeedProfile.MMS_TO_MPH : RosterSpeedProfile.MMS_TO_KPH);
        return position -> Math.min(ThrottleSteps.toStep128(position), highest) * toMms;
    }

    /** The speeds of another loco's speed profile. */
    @CheckForNull
    private SpeedTableSearch.Target locoTarget(RosterEntry entry) {
        RosterEntry[] chosen = master.getSelectedRosterEntries();
        if (chosen.length == 0) {
            questions.refuse(Bundle.getMessage("MatchNoLoco"));
            return null;
        }
        if (chosen[0] == entry) {
            questions.refuse(Bundle.getMessage("MatchSameLoco"));
            return null;
        }
        RosterSpeedProfile profile = chosen[0].getSpeedProfile();
        if (profile == null || !profile.hasForwardSpeeds()) {
            questions.refuse(Bundle.getMessage("MatchLocoNoProfile", chosen[0].getId()));
            return null;
        }
        // read now, so that nothing done to it meanwhile matters, and never slower at a higher step
        double[] speeds = new double[ThrottleSteps.STEPS_128 + 1];
        for (int i = 1; i <= ThrottleSteps.STEPS_128; i++) {
            speeds[i] = Math.max(speeds[i - 1], profile.getForwardSpeed(i / (float) ThrottleSteps.STEPS_128));
        }
        return position -> {
            double step = ThrottleSteps.toStep128(position);
            int low = Math.max(1, Math.min(ThrottleSteps.STEPS_128 - 1, (int) step));
            return speeds[low] + (step - low) * (speeds[low + 1] - speeds[low]);
        };
    }

    /**
     * How much the delay of a sensor varies: as train tracking has measured
     * it, if it has often enough, or else 20 ms.
     *
     * @param sensor the sensor
     * @return the time in seconds
     */
    static double getSpreadSeconds(@Nonnull jmri.Sensor sensor) {
        if (InstanceManager.containsDefault(jmri.jmrit.trainrecord.TrainTrackingMeasurements.class)) {
            double sum = 0;
            int count = 0;
            for (jmri.jmrit.trainrecord.TrainTrackingMeasurements.Boundary b : InstanceManager
                    .getDefault(jmri.jmrit.trainrecord.TrainTrackingMeasurements.class).getBoundaries()) {
                if (b.getCount() >= 5 && b.getSpread() > 0
                        && (b.getAhead().getSensor() == sensor || b.getBehind().getSensor() == sensor)) {
                    sum += b.getSpread() / Math.sqrt(2); // it is of two detectors
                    count++;
                }
            }
            if (count > 0) {
                return sum / count;
            }
        }
        return 0.020;
    }
}
