package jmri.jmrit.roster;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

/**
 * Work out a loco's braking from the speed profile tool's braking test.
 * <p>
 * In each run the loco is at a steady speed v when it is told to stop, as it
 * enters the measured Block, and the time t until it reaches the far end of
 * the Block, a length L on, is measured. The loco is taken to keep its speed
 * for a delay before it starts to slow (the overrun time: the command reaching
 * the decoder, and the decoder starting to act), then to slow at a steady
 * deceleration a, so
 * <pre>
 * L = v t - a (t - delay)^2 / 2
 * </pre>
 * The delay and the deceleration are found from runs at two or more speeds,
 * as those that fit all the runs best; from runs at one speed only the
 * deceleration is found, for a delay given. A run is used only if the loco
 * reached the far end still moving.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class BrakingFit {

    /**
     * One run of the braking test.
     */
    public static final class Run {

        /** The steady speed when told to stop, mm/s. */
        public final float speedMms;
        /** The distance from where it was told to stop to the far end of the Block, mm. */
        public final float lengthMm;
        /** The time from being told to stop to reaching the far end, s. */
        public final float timeSec;

        /**
         * @param speedMms the steady speed when told to stop, mm/s
         * @param lengthMm the distance from where it was told to stop to the
         *                 far end of the Block, mm
         * @param timeSec  the time from being told to stop to reaching the
         *                 far end, s
         */
        public Run(float speedMms, float lengthMm, float timeSec) {
            this.speedMms = speedMms;
            this.lengthMm = lengthMm;
            this.timeSec = timeSec;
        }
    }

    /** The deceleration, mm/s/s. */
    public final float decelerationMms2;
    /** The delay before the loco starts to slow, s. */
    public final float delaySec;
    /** True if the delay was found from the runs, false if it was given. */
    public final boolean delayFitted;
    /** The root mean square difference between the distances measured and the fit, mm. */
    public final float rmsErrorMm;
    /** The number of runs used. */
    public final int runsUsed;
    /**
     * The deceleration found at each speed run at, mm/s/s by speed in mm/s,
     * with the same delay; empty if the runs were at one speed. A decoder
     * with variable momentum slows at different rates at different speeds.
     */
    public final SortedMap<Float, Float> bySpeed;

    private BrakingFit(float decelerationMms2, float delaySec, boolean delayFitted, float rmsErrorMm, int runsUsed) {
        this(decelerationMms2, delaySec, delayFitted, rmsErrorMm, runsUsed, new TreeMap<>());
    }

    private BrakingFit(float decelerationMms2, float delaySec, boolean delayFitted, float rmsErrorMm, int runsUsed,
            SortedMap<Float, Float> bySpeed) {
        this.decelerationMms2 = decelerationMms2;
        this.delaySec = delaySec;
        this.delayFitted = delayFitted;
        this.rmsErrorMm = rmsErrorMm;
        this.runsUsed = runsUsed;
        this.bySpeed = Collections.unmodifiableSortedMap(bySpeed);
    }

    // speeds closer than this are taken to be the same, mm/s
    private static final float SAME_SPEED = 1.0f;
    // the delay is searched in steps of this, s
    private static final float DELAY_STEP = 0.001f;

    /**
     * Fit the runs.
     *
     * @param runs     the runs
     * @param delaySec the delay to use if the runs are all at one speed, s
     * @return the fit, or null if no run can be used, or the runs give no
     *         deceleration
     */
    @CheckForNull
    public static BrakingFit fit(@Nonnull List<Run> runs, float delaySec) {
        List<Run> used = new ArrayList<>();
        for (Run r : runs) {
            if (r.speedMms > 0.0f && r.lengthMm > 0.0f && r.timeSec > 0.0f
                    && r.speedMms * r.timeSec > r.lengthMm) {
                used.add(r);
            }
        }
        if (used.isEmpty()) {
            return null;
        }
        float minSpeed = Collections.min(used, (a, b) -> Float.compare(a.speedMms, b.speedMms)).speedMms;
        float maxSpeed = Collections.max(used, (a, b) -> Float.compare(a.speedMms, b.speedMms)).speedMms;
        float minTime = Collections.min(used, (a, b) -> Float.compare(a.timeSec, b.timeSec)).timeSec;
        if (maxSpeed - minSpeed < SAME_SPEED) {
            float delay = Math.max(0.0f, Math.min(delaySec, minTime - DELAY_STEP));
            return fitFor(used, delay, false);
        }
        BrakingFit best = null;
        for (float delay = 0.0f; delay < minTime; delay += DELAY_STEP) {
            BrakingFit f = fitFor(used, delay, true);
            if (f != null && (best == null || f.rmsErrorMm < best.rmsErrorMm)) {
                best = f;
            }
        }
        if (best == null) {
            return null;
        }
        return new BrakingFit(best.decelerationMms2, best.delaySec, true, best.rmsErrorMm, best.runsUsed,
                bySpeed(used, best.delaySec));
    }

    /**
     * The deceleration at each speed run at, with the delay found for all.
     */
    private static SortedMap<Float, Float> bySpeed(List<Run> runs, float delay) {
        List<Run> sorted = new ArrayList<>(runs);
        sorted.sort((a, b) -> Float.compare(a.speedMms, b.speedMms));
        SortedMap<Float, Float> result = new TreeMap<>();
        int i = 0;
        while (i < sorted.size()) {
            List<Run> group = new ArrayList<>();
            float first = sorted.get(i).speedMms;
            while (i < sorted.size() && sorted.get(i).speedMms - first < SAME_SPEED) {
                group.add(sorted.get(i++));
            }
            BrakingFit f = fitFor(group, delay, true);
            if (f != null) {
                float speed = 0.0f;
                for (Run r : group) {
                    speed += r.speedMms;
                }
                result.put(speed / group.size(), f.decelerationMms2);
            }
        }
        return result.size() > 1 ? result : new TreeMap<>();
    }

    /**
     * The best deceleration for a delay: least squares in distance.
     */
    @CheckForNull
    private static BrakingFit fitFor(List<Run> runs, float delay, boolean delayFitted) {
        double sxy = 0.0;
        double sxx = 0.0;
        for (Run r : runs) {
            double x = (r.timeSec - delay) * (r.timeSec - delay) / 2.0;
            double y = (double) r.speedMms * r.timeSec - r.lengthMm;
            sxy += x * y;
            sxx += x * x;
        }
        if (sxx <= 0.0 || sxy <= 0.0) {
            return null;
        }
        double a = sxy / sxx;
        double sum = 0.0;
        for (Run r : runs) {
            double x = (r.timeSec - delay) * (r.timeSec - delay) / 2.0;
            double e = (double) r.speedMms * r.timeSec - r.lengthMm - a * x;
            sum += e * e;
        }
        return new BrakingFit((float) a, delay, delayFitted, (float) Math.sqrt(sum / runs.size()), runs.size());
    }

    /**
     * How far the loco runs after being told to stop from a speed.
     *
     * @param speedMms the speed, mm/s
     * @return the distance, mm
     */
    public float stoppingDistanceMm(float speedMms) {
        return speedMms * delaySec + speedMms * speedMms / (2.0f * decelerationMms2);
    }

}
