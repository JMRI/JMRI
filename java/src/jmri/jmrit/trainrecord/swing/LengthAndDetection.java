package jmri.jmrit.trainrecord.swing;

import java.awt.Component;
import java.awt.FlowLayout;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.BoxLayout;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;

import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Detection;
import jmri.TrainRecord.LengthSource;
import jmri.UserPreferencesManager;
import jmri.implementation.SignalSpeedMap;
import jmri.util.ThreadingUtil;
import jmri.util.swing.JmriJOptionPane;

/**
 * Asks how long a train is and how it is detected, for the Train Positions
 * window, and gives them to its record: for a train Dispatcher doesn't run,
 * which has them from nowhere else.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class LengthAndDetection {

    /** The units a length can be entered in, last chosen first offered. */
    enum Unit {
        MM("LengthUnitMm"),
        INCHES("LengthUnitInches"),
        SCALE_METRES("LengthUnitScaleMetres"),
        SCALE_FEET("LengthUnitScaleFeet");

        private final String key;

        Unit(String key) {
            this.key = key;
        }

        /**
         * @return how many millimetres on the model one of these is
         */
        double inMm() {
            switch (this) {
                case INCHES:
                    return 25.4;
                case SCALE_METRES:
                    return 1000 / scale();
                case SCALE_FEET:
                    return 304.8 / scale();
                case MM:
                default:
                    return 1;
            }
        }

        private static double scale() {
            float scale = InstanceManager.getDefault(SignalSpeedMap.class).getLayoutScale();
            return scale > 0 ? scale : 87.1;
        }

        @Override
        public String toString() {
            return Bundle.getMessage(key);
        }
    }

    private static final String UNIT_PROPERTY = "lengthUnit"; // NOI18N

    private LengthAndDetection() {
    }

    /** @return the unit lengths are shown and entered in */
    @Nonnull
    static Unit unit() {
        Object kept = InstanceManager.getDefault(UserPreferencesManager.class)
                .getProperty(LengthAndDetection.class.getName(), UNIT_PROPERTY);
        for (Unit u : Unit.values()) {
            if (kept != null && u.name().equals(kept.toString())) {
                return u;
            }
        }
        return Unit.MM;
    }

    private static void keepUnit(@Nonnull Unit unit) {
        InstanceManager.getDefault(UserPreferencesManager.class)
                .setProperty(LengthAndDetection.class.getName(), UNIT_PROPERTY, unit.name());
    }

    /**
     * @param mm   a length in millimetres
     * @param unit the unit to show it in
     * @return the length alone, to at most one decimal place for millimetres
     *         and two for others
     */
    @Nonnull
    static String number(double mm, @Nonnull Unit unit) {
        NumberFormat f = NumberFormat.getNumberInstance();
        f.setGroupingUsed(false);
        f.setMaximumFractionDigits(unit == Unit.MM ? 1 : 2);
        return f.format(mm / unit.inMm());
    }

    /**
     * @param text a length as entered
     * @param unit its unit
     * @return it in millimetres, or null if it isn't a length more than 0
     */
    @CheckForNull
    static Double toMm(@Nonnull String text, @Nonnull Unit unit) {
        String s = text.trim();
        ParsePosition at = new ParsePosition(0);
        Number n = NumberFormat.getNumberInstance().parse(s, at);
        if (n == null || at.getIndex() != s.length() || !(n.doubleValue() > 0) || Double.isInfinite(n.doubleValue())) {
            return null;
        }
        return n.doubleValue() * unit.inMm();
    }

    /**
     * What the Train Positions window says of a train's length.
     *
     * @param r the train's record
     * @return its length, with where it is from unless it was entered; "" if
     *         not known
     */
    @Nonnull
    static String lengthText(@Nonnull TrainRecord r) {
        Double entered = r.getLength(LengthSource.ENTERED);
        Double mm = entered != null ? entered : r.getHoldingLength();
        if (mm == null) {
            return "";
        }
        Unit unit = unit();
        String length = Bundle.getMessage("TrainPositionsLengthIn", number(mm, unit), unit);
        if (entered != null) {
            return length;
        }
        for (LengthSource s : LengthSource.values()) {
            if (mm.equals(r.getLength(s))) {
                return Bundle.getMessage("TrainPositionsLengthFrom", length,
                        Bundle.getMessage("TrainPositionsLength" + s.name()));
            }
        }
        return length;
    }

    /**
     * What the Train Positions window says of how a train is detected.
     *
     * @param r the train's record
     * @return its Train Detection; "" if nothing has said it
     */
    @Nonnull
    static String detectionText(@Nonnull TrainRecord r) {
        if (!r.isDetectionSet()) {
            return "";
        }
        String detection = Bundle.getMessage("TrainPositionsDetection" + r.getDetection().name());
        return r.isDetectionEntered() ? detection : Bundle.getMessage("TrainPositionsLengthFrom", detection,
                Bundle.getMessage("TrainPositionsLengthROSTER_DEFAULT"));
    }

    /**
     * Ask for a train's length and Train Detection, and give them to its
     * record.
     *
     * @param parent the window it is asked from
     * @param train  the train's record, or null to do nothing
     */
    static void ask(@CheckForNull Component parent, @CheckForNull TrainRecord train) {
        if (train == null || train.isDisposed()) {
            return;
        }
        Double entered = train.getLength(LengthSource.ENTERED);
        JTextField length = new JTextField(entered == null ? "" : number(entered, unit()), 8);
        length.setName("length"); // NOI18N
        JComboBox<Unit> units = new JComboBox<>(Unit.values());
        units.setName("units"); // NOI18N
        units.setSelectedItem(unit());
        Unit[] shown = {unit()};
        String[] exact = {length.getText()};
        units.addActionListener(e -> {
            Unit to = (Unit) Objects.requireNonNull(units.getSelectedItem(), "unit");
            Double mm = length.getText().equals(exact[0]) && entered != null ? entered : toMm(length.getText(), shown[0]);
            if (mm != null) {
                boolean same = length.getText().equals(exact[0]);
                length.setText(number(mm, to)); // the same length, in the unit chosen
                if (same) {
                    exact[0] = length.getText();
                }
            }
            shown[0] = to;
        });

        List<Detection> choices = new ArrayList<>(List.of(Detection.ENTIRE_TRAIN, Detection.HEAD_ONLY,
                Detection.HEAD_AND_TAIL));
        boolean custom = train.isDetectionEntered() && train.getDetection() == Detection.CUSTOM;
        if (custom) {
            choices.add(Detection.CUSTOM);
        }
        JComboBox<String> detection = new JComboBox<>();
        detection.setName("detection"); // NOI18N
        detection.addItem(Bundle.getMessage("TrainLengthNotSet"));
        choices.forEach(d -> detection.addItem(Bundle.getMessage("TrainPositionsDetection" + d.name())));
        detection.setSelectedIndex(train.isDetectionEntered() ? choices.indexOf(train.getDetection()) + 1 : 0);

        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.PAGE_AXIS));
        panel.add(row(new JLabel(Bundle.getMessage("TrainLengthIntro", train.getName()))));
        panel.add(row(new JLabel(Bundle.getMessage("TrainLengthLength")), length, units));
        panel.add(row(new JLabel(Bundle.getMessage("TrainLengthDetection")), detection));
        panel.add(row(new JLabel(Bundle.getMessage("TrainLengthNote"))));

        while (JmriJOptionPane.showConfirmDialog(parent, panel, Bundle.getMessage("TrainLengthTitle"),
                JmriJOptionPane.OK_CANCEL_OPTION, JmriJOptionPane.PLAIN_MESSAGE) == JmriJOptionPane.OK_OPTION) {
            String text = length.getText().trim();
            Double mm = null;
            if (!text.isEmpty()) {
                mm = text.equals(exact[0]) ? entered : toMm(text, shown[0]);
                if (mm == null) {
                    JmriJOptionPane.showMessageDialog(parent, Bundle.getMessage("TrainLengthBad", text),
                            Bundle.getMessage("TrainLengthTitle"), JmriJOptionPane.WARNING_MESSAGE);
                    continue;
                }
            }
            keepUnit(shown[0]);
            int i = detection.getSelectedIndex();
            give(train, mm, i <= 0 ? null : choices.get(i - 1));
            return;
        }
    }

    private static void give(@Nonnull TrainRecord train, @CheckForNull Double mm, @CheckForNull Detection detection) {
        ThreadingUtil.runOnLayout(() -> {
            if (train.isDisposed()) {
                return;
            }
            train.setLength(LengthSource.ENTERED, mm);
            if (detection == null) {
                if (train.isDetectionEntered()) {
                    train.clearDetection();
                }
            } else if (detection != Detection.CUSTOM) { // its own markers are left as they are
                train.setDetection(detection);
            }
        });
    }

    private static JPanel row(Component... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEADING));
        for (Component c : parts) {
            p.add(c);
        }
        return p;
    }
}
