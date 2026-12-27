package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeListener;
import java.util.Objects;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.ThreadSafe;

import jmri.BasicRosterEntry;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.TrainRecord;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.ThreadingUtil;

/**
 * Where a train's first detected wheel is, at its leading end, as
 * {@link TrainPositionEstimator} estimates it for the train's record, for
 * code that runs a train from a thread of its own, as Dispatcher does.
 * <p>
 * A train record is read on the layout thread. This follows one record
 * there, keeping what an estimate is made from each time the record's trail,
 * commands or locos change, or train tracking measures something more, so
 * that an estimate for the present moment can be asked for on any thread
 * without waiting for the layout thread.
 * <p>
 * The distance is how far the first detected wheel has gone into the Block
 * the leading end last entered, from the moment that Block's sensor first
 * reported: the part of the train a Block's detector sees, without the
 * train's overhang, which is what the layout's own detection measures from.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
@ThreadSafe
public final class TrainHeadPosition {

    private final TrainRecord record;
    private final Runnable fixListener;
    private final TrainTrackingMeasurements measurements;
    private final PropertyChangeListener listener = e -> refresh();
    private final jmri.BlockPower power = InstanceManager.getDefault(jmri.BlockPower.class);
    private final PropertyChangeListener powerListener = e -> ThreadingUtil.runOnLayoutEventually(this::refresh);
    private volatile TrainPositionEstimator.DetectedInputs inputs = null;

    // the lead loco the momentum was read for: its roster file is read once
    private BasicRosterEntry momentumFor = null;
    private TrainPositionEstimator.Momentum momentum = TrainPositionEstimator.Momentum.NONE;

    /**
     * Follow a record until {@link #dispose()}.
     *
     * @param record      the record
     * @param fixListener run on the layout thread each time the record's
     *                    leading end is seen to enter a Block, once the
     *                    estimate is from that fix; or null
     */
    @InvokeOnLayoutThread
    public TrainHeadPosition(@Nonnull TrainRecord record, @CheckForNull Runnable fixListener) {
        this.record = Objects.requireNonNull(record, "record");
        this.fixListener = fixListener;
        measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        inputs = gather();
        record.addPropertyChangeListener(listener);
        measurements.addPropertyChangeListener(listener);
        power.addPropertyChangeListener(jmri.BlockPower.PROPERTY_POWER, powerListener);
    }

    @InvokeOnLayoutThread
    private TrainPositionEstimator.DetectedInputs gather() {
        BasicRosterEntry lead = record.getFirstRosterEntry();
        if (lead != momentumFor) {
            momentumFor = lead;
            momentum = (lead instanceof RosterEntry)
                    ? TrainPositionEstimator.Momentum.fromRoster((RosterEntry) lead)
                    : TrainPositionEstimator.Momentum.NONE;
        }
        return TrainPositionEstimator.detectedInputs(record, momentum);
    }

    @InvokeOnLayoutThread
    private void refresh() {
        TrainPositionEstimator.DetectedInputs before = inputs;
        TrainPositionEstimator.DetectedInputs now = gather();
        inputs = now;
        if (fixListener != null && now != null
                && (before == null || before.block != now.block || before.reportedNanos != now.reportedNanos)) {
            fixListener.run();
        }
    }

    /**
     * Estimate where the first detected wheel is. May be called on any
     * thread.
     *
     * @param nowNanos the moment, on the {@link System#nanoTime()} scale
     * @return the estimate, or null if there is none (see
     *         {@link TrainPositionEstimator})
     */
    @CheckForNull
    public TrainPositionEstimate estimate(long nowNanos) {
        TrainPositionEstimator.DetectedInputs i = inputs;
        return i == null ? null : i.estimate(nowNanos);
    }

    /**
     * How fast the train has been measured to run against its lead loco's
     * speed profile, as the estimate takes it. May be called on any thread.
     *
     * @return its speed as a fraction of the speed its profile gives; 1 when
     *         it isn't known (see {@link TrainPositionEstimator#speedRatio})
     */
    public double getSpeedRatio() {
        TrainPositionEstimator.DetectedInputs i = inputs;
        return i == null ? 1 : i.speedRatio;
    }

    /**
     * Whether the train's speed against its lead loco's speed profile has
     * been measured. May be called on any thread.
     *
     * @return true if {@link #getSpeedRatio()} is the speed measured; false
     *         if it is 1 for want of a measurement, when the estimate is
     *         only as good as the speed profile is for this train today
     */
    public boolean isSpeedMeasured() {
        TrainPositionEstimator.DetectedInputs i = inputs;
        return i != null && i.speedMeasured;
    }

    /**
     * Stop following the record. There is no estimate afterwards.
     */
    @InvokeOnLayoutThread
    public void dispose() {
        record.removePropertyChangeListener(listener);
        measurements.removePropertyChangeListener(listener);
        power.removePropertyChangeListener(jmri.BlockPower.PROPERTY_POWER, powerListener);
        inputs = null;
    }
}
