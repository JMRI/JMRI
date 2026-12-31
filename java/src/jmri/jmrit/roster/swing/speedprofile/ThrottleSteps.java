package jmri.jmrit.roster.swing.speedprofile;

/**
 * Which throttle setting gives each entry of a decoder's speed table, in a
 * throttle's own speed step mode.
 * <p>
 * With 28 steps each step is an entry. With 128 (126 usable) the decoder
 * interpolates between the entries, and the entries lie between steps, so the
 * nearest step is used and where it is in the table is given.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class ThrottleSteps {

    /** The usable steps of 128 step mode. */
    static final int STEPS_128 = 126;

    private final int numSteps;
    private final float increment;

    /**
     * @param numSteps  the throttle's usable steps, 28 or 126
     * @param increment the setting of its first step
     */
    ThrottleSteps(int numSteps, float increment) {
        if (!isSupported(numSteps)) {
            throw new IllegalArgumentException(numSteps + " speed steps");
        }
        this.numSteps = numSteps;
        this.increment = increment;
    }

    /**
     * @param numSteps a throttle's usable steps
     * @return true if a speed table can be matched with it
     */
    static boolean isSupported(int numSteps) {
        return numSteps == SpeedTableSearch.STEPS || numSteps == STEPS_128;
    }

    /** The throttle step nearest a table entry. */
    private int step(int entry) {
        return numSteps == STEPS_128 ? (int) Math.round(toStep128(entry)) : entry;
    }

    /**
     * @param entry a table entry, 1 to 28
     * @return the throttle setting to measure it at
     */
    float getSetting(int entry) {
        return step(entry) * increment;
    }

    /**
     * @return by table entry, where in the table the setting it is measured at
     *         is; index 0 isn't used
     */
    double[] getPositions() {
        double[] p = new double[SpeedTableSearch.STEPS + 1];
        for (int n = 1; n <= SpeedTableSearch.STEPS; n++) {
            p[n] = numSteps == STEPS_128 ? 1 + (step(n) - 1) * 27.0 / 125.0 : n;
        }
        return p;
    }

    /**
     * The step of 128 step mode at a place in the speed table: entry 1 is step
     * 1, and entry 28 is step 126.
     *
     * @param position the place, 1 to 28
     * @return the step, which may be between two
     */
    static double toStep128(double position) {
        return 1 + (position - 1) * 125.0 / 27.0;
    }
}
