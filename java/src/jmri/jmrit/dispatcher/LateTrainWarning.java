package jmri.jmrit.dispatcher;

import java.beans.PropertyChangeListener;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Timebase;
import jmri.TrainRecord;
import jmri.jmrit.trainrecord.TrainTrackingWarnings;
import jmri.util.ThreadingUtil;

/**
 * Times each trip of an Active Train by the fast clock, if it has been given
 * a time to reach its destination in, and adds a warning to train tracking's
 * ({@link TrainTrackingWarnings}) if it isn't there by then. The warning ends
 * when the trip is done or the train is terminated.
 * <p>
 * The minutes the clock ticks while it is running are counted, not the time
 * it shows, so time while it is stopped doesn't count, and setting it makes
 * a minute's difference at most. As a trip can start part way through a
 * minute, one more tick is waited for: the warning can be up to a minute
 * late, but not early.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class LateTrainWarning {

    private final ActiveTrain train;
    private final PropertyChangeListener minuteListener = e -> minutePassed();
    private final PropertyChangeListener waitingListener = e -> waitingChanged();
    private int minutes = 0;
    private int given = 0; // the minutes this trip was given
    private int ticksLeft = 0;
    private Timebase clock = null; // while a trip is timed
    private TrainTrackingWarnings.Warning warning = null; // while a trip is late

    LateTrainWarning(@Nonnull ActiveTrain train) {
        this.train = train;
    }

    /**
     * @param minutes how long each trip may take, from the next one on, in
     *                fast clock minutes; 0 for no warning
     */
    synchronized void setMinutes(int minutes) {
        this.minutes = Math.max(0, minutes);
    }

    synchronized int getMinutes() {
        return minutes;
    }

    /** The train sets off on a trip, its last one being over. */
    synchronized void tripStarted() {
        tripOver();
        if (minutes == 0 || train.isTerminating()) {
            return;
        }
        clock = InstanceManager.getNullableDefault(Timebase.class);
        if (clock != null) {
            given = minutes;
            ticksLeft = minutes + 1;
            clock.addMinuteChangeListener(minuteListener);
        }
    }

    /** The trip is done, or the train is terminated. */
    synchronized void tripOver() {
        stopTiming();
        if (warning != null) {
            TrainTrackingWarnings.Warning over = warning;
            warning = null;
            train.removePropertyChangeListener(ActiveTrain.PROPERTY_WAITING_FOR, waitingListener);
            // queued, as adding it was, so that it is removed after it is added
            ThreadingUtil.runOnLayoutEventually(() -> warnings().removeLate(over));
        }
    }

    private void stopTiming() {
        if (clock != null) {
            clock.removeMinuteChangeListener(minuteListener);
            clock = null;
        }
    }

    private synchronized void minutePassed() {
        if (clock == null || !clock.getRun() || --ticksLeft > 0) {
            return;
        }
        stopTiming(); // warned once a trip
        TrainRecord record = train.getTrainRecord();
        Block start = train.getStartBlock();
        if (start == null) {
            return; // not a train Dispatcher made
        }
        TrainTrackingWarnings.Warning late = TrainTrackingWarnings.Warning.late(train.getTrainName(), record, start,
                given, train::getWaitingFor);
        warning = late;
        train.addPropertyChangeListener(ActiveTrain.PROPERTY_WAITING_FOR, waitingListener);
        ThreadingUtil.runOnLayoutEventually(() -> warnings().addLate(late));
    }

    private void waitingChanged() {
        ThreadingUtil.runOnLayoutEventually(() -> warnings().lateChanged());
    }

    private static TrainTrackingWarnings warnings() {
        return InstanceManager.getDefault(TrainTrackingWarnings.class);
    }
}
