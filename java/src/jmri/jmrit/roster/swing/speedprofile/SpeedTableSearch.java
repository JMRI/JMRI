package jmri.jmrit.roster.swing.speedprofile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import javax.annotation.Nonnull;

/**
 * Works out a decoder's speed table, CV67 to CV94, from the speeds a loco is
 * measured to run at, so that each step gives a target speed.
 * <p>
 * A measurement takes the loco the length of a Block, so there are few of them
 * and each is used for the whole table:
 * <ol>
 * <li>the loco is measured with a straight-line table ({@link #getValues()}
 * to start with), which says how fast it runs at each table value;</li>
 * <li>{@link #first} reads off the value for each target;</li>
 * <li>the loco is measured again, and {@link #refine} corrects each step
 * outside tolerance, by the secant method from its last two speeds.</li>
 * </ol>
 * Each entry is always at least one more than the entry before. Steps above
 * the first at the highest target can't be faster, and just rise by one each.
 * <p>
 * Steps are numbered 1 to 28, as the entries are; index 0 of an array isn't
 * used. This knows nothing of throttles, sensors or programmers.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class SpeedTableSearch {

    /** The entries of the table. */
    static final int STEPS = 28;
    /** The highest value of an entry. */
    static final int MAX = 255;
    /** How far from its target a speed may be, as a fraction of it. */
    static final double TOLERANCE = 0.02;
    /** Two values closer than this say too little of how the speed changes with the value. */
    private static final double FAR_ENOUGH = 8.0;

    /**
     * What each step should do.
     */
    @FunctionalInterface
    interface Target {

        /**
         * @param position a place in the table: 1 for its first entry, 28 for
         *                 its last, or between entries
         * @return the speed wanted there, in mm/s
         */
        double getSpeed(double position);
    }

    /** One measurement of a step: the table value in force, and the speed it gave. */
    private static final class Reading {
        final double value;
        final double speed;

        Reading(double value, double speed) {
            this.value = value;
            this.speed = speed;
        }
    }

    private final int[] measured;
    private final double[] positions;
    private final Target target;
    private final int top;
    private int[] values = straight();
    // how fast the loco runs at each table value, from the first measurements: values and speeds, both rising
    private final List<Reading> curve = new ArrayList<>();
    private final Reading[] before = new Reading[STEPS + 1];
    private final Reading[] best = new Reading[STEPS + 1];

    /**
     * @param measured  the steps that are measured, rising
     * @param positions by step, the place in the table of the throttle setting
     *                  it is measured at: the step itself, or close to it
     * @param target    the speeds wanted
     */
    SpeedTableSearch(@Nonnull int[] measured, @Nonnull double[] positions, @Nonnull Target target) {
        this.measured = measured.clone();
        this.positions = positions.clone();
        this.target = target;
        double highest = target.getSpeed(STEPS);
        int t = STEPS;
        while (t > 1 && target.getSpeed(t - 1) >= highest * 0.999) {
            t--;
        }
        top = t;
    }

    private static int[] straight() {
        int[] v = new int[STEPS + 1];
        for (int i = 1; i <= STEPS; i++) {
            v[i] = Math.round(i * (float) MAX / STEPS);
        }
        return v;
    }

    /**
     * @return the table as it should be written now, by step; index 0 isn't
     *         used
     */
    @Nonnull
    int[] getValues() {
        return values.clone();
    }

    /**
     * @return the first step at the highest speed wanted: those after it can't
     *         be matched
     */
    int getTop() {
        return top;
    }

    /**
     * @return the steps that are measured and can be matched, rising
     */
    @Nonnull
    List<Integer> getMatched() {
        List<Integer> list = new ArrayList<>();
        for (int n : measured) {
            if (n <= top) {
                list.add(n);
            }
        }
        return list;
    }

    /**
     * @param step a step
     * @return the speed wanted at the throttle setting it is measured at, mm/s
     */
    double getTarget(int step) {
        return target.getSpeed(positions[step]);
    }

    /**
     * @param step        a step
     * @param speed       its speed, mm/s
     * @param uncertainty how far out that measurement may be, mm/s
     * @return true if it isn't as near its target as can be asked
     */
    boolean isOutside(int step, double speed, double uncertainty) {
        double wanted = getTarget(step);
        return Math.abs(speed - wanted) > Math.max(wanted * TOLERANCE, uncertainty);
    }

    /** The table value in force at the setting a step is measured at: between entries the decoder interpolates. */
    private double valueInForce(int step) {
        double p = Math.max(1.0, Math.min(STEPS, positions[step]));
        int low = Math.min(STEPS - 1, (int) p);
        return values[low] + (p - low) * (values[low + 1] - values[low]);
    }

    /**
     * Work out the table from the speeds measured with the straight-line one.
     *
     * @param speeds by step, mm/s; 0 where the loco didn't move. Only the
     *               steps measured are used.
     */
    void first(@Nonnull double[] speeds) {
        curve.clear();
        curve.add(new Reading(0, 0));
        for (int n : measured) {
            Reading r = new Reading(valueInForce(n), speeds[n]);
            before[n] = r;
            if (r.speed <= 0.0) {
                curve.clear(); // it moves only at a higher value
                curve.add(new Reading(r.value, 0));
            } else if (r.speed > curve.get(curve.size() - 1).speed) {
                curve.add(r);
            } // else no faster than at a lower value: that measurement says nothing
        }
        double[] wanted = new double[STEPS + 1];
        for (int n = 1; n <= top; n++) {
            wanted[n] = valueFor(target.getSpeed(n));
        }
        setValues(wanted);
    }

    /**
     * Correct each measured step whose speed is outside tolerance.
     *
     * @param speeds        by step, mm/s, with the table as it is
     * @param uncertainties by step, how far out each may be, mm/s
     * @param steps         the steps just measured
     * @return the steps corrected
     */
    @Nonnull
    List<Integer> refine(@Nonnull double[] speeds, @Nonnull double[] uncertainties, @Nonnull List<Integer> steps) {
        double[] change = new double[STEPS + 1];
        List<Integer> corrected = new ArrayList<>();
        for (int n : steps) {
            Reading now = new Reading(valueInForce(n), speeds[n]);
            if (isOutside(n, now.speed, uncertainties[n])) {
                change[n] = next(n, now) - now.value;
                corrected.add(n);
            }
            if (best[n] == null || Math.abs(error(n, now)) < Math.abs(error(n, best[n]))) {
                best[n] = now;
            }
            before[n] = now;
        }
        double[] wanted = new double[STEPS + 1];
        TreeSet<Integer> nodes = new TreeSet<>(getMatched());
        for (int n = 1; n <= top; n++) {
            // an entry that isn't measured moves with those either side of it
            Integer low = nodes.floor(n);
            Integer high = nodes.ceiling(n);
            double by;
            if (low == null || high == null || low.equals(high)) {
                Integer only = low == null ? high : low;
                by = only == null ? 0 : change[only];
            } else {
                by = change[low] + (change[high] - change[low]) * (n - low) / (high - low);
            }
            wanted[n] = values[n] + by;
        }
        int[] was = values;
        setValues(wanted);
        corrected.removeIf(n -> values[n] == was[n]);
        return corrected;
    }

    private double error(int step, Reading r) {
        return r.speed - getTarget(step);
    }

    /** The value to try next for a step, by the secant method. */
    private double next(int step, Reading now) {
        double wanted = getTarget(step);
        Reading b = best[step];
        if (b != null && Math.abs(error(step, now)) > Math.abs(error(step, b))) {
            if (error(step, now) * error(step, b) < 0) {
                // one too fast and one too slow: the target is between them
                return b.value + (now.value - b.value) * (wanted - b.speed) / (now.speed - b.speed);
            }
            return b.value;
        }
        double slope = slopeAt(now.value);
        Reading last = before[step];
        if (last != null && Math.abs(now.value - last.value) >= FAR_ENOUGH) {
            double secant = (now.speed - last.speed) / (now.value - last.value);
            // an error in either speed must not send it far off
            slope = Math.max(slope / 2, Math.min(slope * 2, secant));
        }
        return now.value + (wanted - now.speed) / slope;
    }

    /** The value that gives a speed, by the first measurements; more than 255 if the loco can't run so fast. */
    private double valueFor(double speed) {
        for (int i = 1; i < curve.size(); i++) {
            Reading low = curve.get(i - 1);
            Reading high = curve.get(i);
            if (speed <= high.speed) {
                return low.value + (high.value - low.value) * (speed - low.speed) / (high.speed - low.speed);
            }
        }
        return MAX + 1.0;
    }

    /** How much faster the loco runs for each one more of the value, about a value. */
    private double slopeAt(double value) {
        Reading last = curve.get(curve.size() - 1);
        for (int i = 1; i < curve.size(); i++) {
            Reading low = curve.get(i - 1);
            Reading high = curve.get(i);
            if (value <= high.value) {
                return (high.speed - low.speed) / (high.value - low.value);
            }
        }
        return Math.max(last.speed, 1.0) / Math.max(last.value, 1.0);
    }

    /** Take the values up to the top step as near as can be, each at least one above the one before. */
    private void setValues(double[] wanted) {
        int[] v = new int[STEPS + 1];
        for (int n = 1; n <= STEPS; n++) {
            long asked = n <= top ? Math.round(wanted[n]) : v[n - 1] + 1;
            v[n] = (int) Math.max(v[n - 1] + 1, Math.min(MAX - (STEPS - n), asked));
        }
        values = v;
    }

    /**
     * The reverse trim that brings the speeds in reverse nearest those forward.
     *
     * @param forward speeds forward, mm/s
     * @param reverse speeds in reverse at the same settings, with a trim of 128
     * @return CV95, 1 to 255; 128 is none
     */
    static int reverseTrim(@Nonnull double[] forward, @Nonnull double[] reverse) {
        double fr = 0;
        double rr = 0;
        for (int i = 0; i < forward.length; i++) {
            fr += forward[i] * reverse[i];
            rr += reverse[i] * reverse[i];
        }
        return rr <= 0 ? 128 : (int) Math.max(1, Math.min(MAX, Math.round(128 * fr / rr)));
    }

    /**
     * The CVs that give a table. An ESU decoder's first and last entries are
     * fixed at 1 and 255, and it stretches the table between CV2 and CV5.
     *
     * @param values the table, by step
     * @param esu    true for an ESU decoder
     * @return each CV and its value, in the order to write them
     */
    @Nonnull
    static Map<String, Integer> toCvs(@Nonnull int[] values, boolean esu) {
        Map<String, Integer> cvs = new LinkedHashMap<>();
        if (esu) {
            cvs.put("2", values[1]);
            cvs.put("5", values[STEPS]);
        }
        for (int n = 1; n <= STEPS; n++) {
            if (!esu) {
                cvs.put(Integer.toString(66 + n), values[n]);
            } else if (n > 1 && n < STEPS) {
                cvs.put(Integer.toString(66 + n), (int) Math.round(1 + 254.0 * (values[n] - values[1])
                        / (values[STEPS] - values[1])));
            }
        }
        return cvs;
    }
}
