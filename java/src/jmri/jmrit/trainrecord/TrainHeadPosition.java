package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.ThreadSafe;

import jmri.BasicRosterEntry;
import jmri.Block;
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
    // how late each Block behind the leading end is known to be empty, seconds; the latest Blocks only
    private volatile Map<Block, Double> emptyLateness = Collections.emptyMap();
    private static final int LATENESS_KEPT = 12;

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
        emptyLateness = lateness();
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
        emptyLateness = lateness();
        if (fixListener != null && now != null
                && (before == null || before.block != now.block || before.reportedNanos != now.reportedNanos)) {
            fixListener.run();
        }
    }

    /**
     * For each Block the train is in behind its leading end, how late JMRI
     * will know it has emptied, where that is known. Blocks the train has
     * since left are kept for a while: whoever acts on a Block going empty
     * may ask just after the record has left it.
     */
    @InvokeOnLayoutThread
    private Map<Block, Double> lateness() {
        Map<Block, Double> now = new LinkedHashMap<>(emptyLateness);
        List<Block> blocks = new ArrayList<>(record.getBlocks()); // front first
        if (record.getLeadingEnd() == TrainRecord.End.REAR) {
            Collections.reverse(blocks); // running rear first, its front's Block empties first
        }
        for (int i = 0; i + 1 < blocks.size(); i++) {
            Block behind = blocks.get(i + 1);
            Double late = measurements.getEmptyLateness(behind, blocks.get(i));
            now.remove(behind);
            if (late != null) {
                now.put(behind, late);
            }
        }
        for (Iterator<Block> it = now.keySet().iterator(); now.size() > LATENESS_KEPT;) {
            it.next();
            it.remove();
        }
        return Collections.unmodifiableMap(now);
    }

    /**
     * How much later JMRI knows a Block has gone empty behind the train than
     * the train's last detected wheels left it: its detector's own delay and
     * its Sensor's debounce together, where train tracking has been given the
     * detector's delay or has measured it (see
     * {@link TrainTrackingMeasurements#getEmptyLateness}). May be called on
     * any thread.
     *
     * @param block a Block the train is in behind its leading end, or was
     *              until lately
     * @return the lateness in seconds; null if it isn't known
     * @since 5.19.4
     */
    @CheckForNull
    public Double getEmptyLateness(@Nonnull Block block) {
        return emptyLateness.get(block);
    }

    /**
     * Estimate how far the train has run in the last while, from the speed
     * commands for its lead loco, its decoder's momentum and the speed it has
     * been measured to run at. Unlike the estimate of where it is, this
     * doesn't start from its leading end entering its Block, which may have
     * been later. May be called on any thread.
     *
     * @param seconds how long, up to the present moment
     * @return the distance in millimetres; null if there is no estimate, or
     *         the train's speed that long ago isn't known
     * @since 5.19.4
     */
    @CheckForNull
    public Double getRunInLast(double seconds) {
        TrainPositionEstimator.DetectedInputs from = inputs;
        if (from == null) {
            return null;
        }
        long now = System.nanoTime();
        return from.runMm(now - (long) (seconds * 1.0e9), now);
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
     * Estimate where the first detected wheel is in its Block by when it
     * entered the Block before and the speed the train has been measured to
     * run at: a check on when it was seen to enter the Block, which
     * {@link #estimate} goes by and which may have been late, as where a
     * detector misses a train's first wheels. May be called on any thread.
     *
     * @param nowNanos the moment, on the {@link System#nanoTime()} scale
     * @return the estimate, its range what the speed measured may be out by;
     *         null if it can't be told, as where the train's speed hasn't
     *         been measured, the length of the Block before isn't known, or
     *         the train has stood still since it entered that; or if by it
     *         the wheel may not have reached the Block yet
     * @since 5.19.4
     */
    @CheckForNull
    public TrainPositionEstimate estimateFromBlockBefore(long nowNanos) {
        TrainPositionEstimator.DetectedInputs i = inputs;
        return i == null ? null : i.estimateFromBlockBefore(nowNanos);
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
        emptyLateness = Collections.emptyMap();
    }
}
