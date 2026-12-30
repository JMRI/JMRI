package jmri.jmrit.dispatcher;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.DoubleSupplier;
import java.util.function.ToDoubleFunction;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.*;
import jmri.implementation.SignalSpeedMap;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.dispatcher.ActiveTrain.TrainDetection;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.trainrecord.TrainHeadPosition;
import jmri.jmrit.trainrecord.TrainPositionEstimate;
import jmri.util.swing.JmriJOptionPane;

/**
 * This class holds information and options for an ActiveTrain when it is
 * running in AUTOMATIC mode. It is an extension to Active Train for automatic
 * running.
 * <p>
 * This class implements logic that follows a train around a layout. Train
 * follows signals, provided the next Section is allocated to it, and its
 * ActiveTrain's status is RUNNING.
 * <p>
 * This class is linked via its parent ActiveTrain object.
 * <p>
 * This file is part of JMRI.
 * <p>
 * JMRI is open source software; you can redistribute it and/or modify it under
 * the terms of version 2 of the GNU General Public License as published by the
 * Free Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * The AutoEngineer sub class is based in part on code by Pete Cressman
 * contained in Warrants.java
 *
 * @author Dave Duchamp Copyright (C) 2010-2011
 */
public class AutoActiveTrain implements ThrottleListener {

    /**
     * Create an AutoActiveTrain.
     *
     * @param at the train to automate
     */
    public AutoActiveTrain(ActiveTrain at) {
        _activeTrain = at;
        at.setAutoActiveTrain(this);
        _autoTrainAction = new AutoTrainAction(this);
        _lbManager = InstanceManager.getDefault(jmri.jmrit.display.layoutEditor.LayoutBlockManager.class);
        // listen for additions in our allocated section table
        at.addPropertyChangeListener("sectionallocated",this::handleAnotherSectionAllocatedChange);
        // and for a Section taken from it
        at.addPropertyChangeListener(ActiveTrain.PROPERTY_SECTION_DEALLOCATED, this::handleSectionDeallocated);
    }

    /* Speed aspects as defined by Douglas A. Kerr - "Rail Signal Aspects and Indications"
     * http://dougkerr.net/Pumpkin/articles/Rail_signal_aspects.pdf (from Pete Cressman)
     */
    //    public static final int SPEED_MASK = 0x07;     // least significant 3 bits
    public static final int STOP_SPEED = 0x01;     // No Speed
    public static final int RESTRICTED_SPEED = 0x02;    // Train able to stop within 1/2 visual range (10mph)
    public static final int SLOW_SPEED = 0x03;     // Typically 15 mph  (25% of NORMAL)
    public static final int MEDIUM_SPEED = 0x04;     // Typically 30 mph (40% of NORMAL)
    public static final int LIMITED_SPEED = 0x05;     // Typically 40-45 mph  (65% of NORMAL)
    public static final int NORMAL_SPEED = 0x06;     // Varies with road and location
    public static final int MAXIMUM_SPEED = 0x07;     // "full" throttle

    private final Float[] _speedRatio = {-1.0F, 0.0F, 0.25F, 0.35F, 0.50F, 0.65F, 0.8F, 1.15F};

    /* The ramp rates below are in addition to what the decoder itself does
     */
    public static final int RAMP_NONE = 0x00;  // No ramping - set speed immediately
    public static final int RAMP_FAST = 0x01;     // Fast ramping
    public static final int RAMP_MEDIUM = 0x02;  // Medium ramping
    public static final int RAMP_MED_SLOW = 0x03;  // Medium/slow ramping
    public static final int RAMP_SLOW = 0x04;  // Slow ramping
    public static final int RAMP_SPEEDPROFILE = 0x05; // use speed profile and section distance
    public static final int RAMP_PHYSICS = 0x06; // physics-based acceleration

    /* Stop tasks codes
     */
    public static final int NO_TASK = 0x00;     // No task at stop
    public static final int END_REVERSAL = 0x01;     // Handle reversing direction at end for back and forth running
    public static final int BEGINNING_RESET = 0x02;     // Handle reseting beginning for back and forth running
    public static final int END_TRAIN = 0x04;     // Ending Transit.

    // operational instance variables
    private static final NamedBean.DisplayOptions USERSYS = NamedBean.DisplayOptions.USERNAME_SYSTEMNAME;
    private ActiveTrain _activeTrain = null;
    private AutoTrainAction _autoTrainAction = null;
    private DccThrottle _throttle = null;
    private AutoEngineer _autoEngineer = null;
    private int _address = -1;
    private DccLocoAddress _dccAddress;
    private int _savedStatus = ActiveTrain.RUNNING;
    private int _currentRampRate = RAMP_NONE; // current Ramp Rate
    private boolean _pausingActive = false;   // true if train pausing thread is active
    private int _taskAfterPause = NO_TASK;    // what is to be done where the train ran on to as it paused
    private DispatcherFrame _dispatcher;

    // persistent instance variables (saved with train info)
    private int _rampRate = RAMP_NONE; // default Ramp Rate
    private float _speedFactor = 1.0f; // default speed factor
    private float _maxSpeed = 1.0f;    // default maximum train speed
    // Maximum speed in scale km/h (0.0f = disabled; use throttle % cap)
    private float _maxSpeedScaleKmh = 0.0f;
    private float _minReliableOperatingSpeed = 0.0f;
    private boolean _runInReverse = false;    // true if the locomotive should run through Transit in reverse
    private boolean _soundDecoder = false;    // true if locomotive has a sound decoder
    private long _MaxTrainLength = 600; // default train length mm.
    private float _stopBySpeedProfileAdjust = 1.0f;
    private boolean _stopBySpeedProfile = false;
    // Distance-based stopping (HEAD/TAIL reference) — runtime memory
    private float _stopByDistanceMm = 0.0f;          // 0.0f => feature disabled
    private boolean _stopByDistanceRefTail = false;  // false => HEAD; true => TAIL

    /** Returns the configured distance to stop into the block (mm); 0.0f means disabled.
     * @return _stopByDistanceRefTail */
    public boolean isStopByDistanceRefTail() {
        return _stopByDistanceRefTail;
    }
    public float getStopByDistanceMm() {
        return _stopByDistanceMm;
    }

    /** Sets whether the stop reference is TAIL (true) or HEAD (false). */
    public void setStopByDistanceRefTail(boolean tail) { _stopByDistanceRefTail = tail; }

    /** Sets the configured distance to stop into the block (mm). */
    public void setStopByDistanceMm(float mm) { _stopByDistanceMm = (mm > 0.0f) ? mm : 0.0f; }

    /** Returns true if the stop reference is TAIL (add train length); false for HEAD. */
    private boolean _useSpeedProfileRequested = true;
    private int _functionLight = 0;
    private int _functionBell = 1;
    private int _functionHorn = 2;

    // accessor functions
    public ActiveTrain getActiveTrain() {
        return _activeTrain;
    }

    public DccLocoAddress getDccAddress() {
        return _dccAddress;
    }

    public AutoEngineer getAutoEngineer() {
        return _autoEngineer;
    }

    public AutoTrainAction getAutoTrainAction() {
        return _autoTrainAction;
    }

    public RosterEntry getRosterEntry() {
        return re;
    }

    public boolean getForward() {
        return _autoEngineer.getIsForward();
    }

    public void setForward(boolean set) {
        _autoEngineer.setIsForward(set);
    }

    /**
     * Manually set the train throttle Function value.
     * Value passed through to the Throttle.
     * @param functionNum the function number.
     * @param isSet true is on, false is off.
     */
    public void setFunction(int functionNum, boolean isSet) {
        _autoEngineer.setFunction(functionNum, isSet);
    }

    public synchronized float getTargetSpeed() {
        return _autoEngineer.getTargetSpeed();
    }

    public synchronized void setTargetSpeedByPass(float speed) {
        runAt(-1.0f, speed);
    }

    public synchronized void setTargetSpeedByPass(float distance, float speed) {
        if (distance < 0.0f) {
            runAt(speed);
        } else {
            runAt(distance, speed);
        }
    }

    public synchronized void setSpeedImmediate(float speed) {
        _autoEngineer.setSpeedImmediate(speed);
        if (speed > 0.0f) {
            // an approach to a stop ahead goes on from the new speed
            approachStopAhead(-1.0f, null, null, "speed set");
        } else {
            forgetStopAhead();
        }
    }

    public synchronized void setTargetSpeed(float speed) {
        log.debug("{}: setTargetSpeed(speed={}): stopped={}, targetWas={}, delayedMode=?",
                _activeTrain.getTrainName(), speed, _autoEngineer.isStopped(), getTargetSpeed());
        if (_autoEngineer.isStopped() && getTargetSpeed() == 0.0f && speed > 0.0f) {
            boolean hold = _autoTrainAction.isDelayedStart(-1.0f, speed);
            log.debug("{}: delayedStart check (no-distance): hold={}", _activeTrain.getTrainName(), hold);
            if (hold) {
                return;
            }
        }
        noteStartFromStand(speed);
        runAt(speed);
    }

    public synchronized void setTargetSpeed(float distance, float speed) {
        log.debug("{}: setTargetSpeed(distance={}, speed={}): stopped={}, targetWas={}",
                _activeTrain.getTrainName(), distance, speed, _autoEngineer.isStopped(), getTargetSpeed());
        if (_autoEngineer.isStopped() && getTargetSpeed() == 0.0f && speed > 0.0f) {
            if (_autoTrainAction.isDelayedStart(distance, speed))
                return;
        }
        noteStartFromStand(speed);
        runAt(distance, speed);
    }

    /**
     * Have the engineer run the train at a speed, as its signals, its
     * allocations or an action ask. A train approaching a stop ahead keeps to
     * the speed as a limit, and goes on approaching.
     *
     * @param speed the speed, as the engineer takes it
     */
    private synchronized void runAt(float speed) {
        if (!heldByApproach(speed)) {
            _autoEngineer.setTargetSpeed(speed);
        }
    }

    private synchronized void runAt(float distance, float speed) {
        if (!heldByApproach(speed)) {
            _autoEngineer.setTargetSpeed(distance, speed);
        }
    }

    /**
     * @param speed the speed the train is told to run at
     * @return true if the train is approaching a stop ahead, which keeps to
     *         the speed as a limit; false to set the speed
     */
    private boolean heldByApproach(float speed) {
        if (speed > 0.0f) {
            return approachStopAhead(speed, null, null, "told to run");
        }
        forgetStopAhead();
        return false;
    }

    /**
     * Set the train's speed at once, for a Transit action. A stop is always
     * made. A speed above zero is not set where it would undo a stop: while
     * Dispatcher has told the train to stop, for track it has not been given,
     * a signal or the end of its trip, or its operator has stopped it, or it
     * is pausing or not running automatically. On its way to a stop at a
     * stopping sensor, or as a Block empties, it may be slowed further.
     * <p>
     * This and the two methods after it are called while the train's actions
     * are locked, so they don't lock this train too: a thread setting the
     * train's speed for Dispatcher locks the train first, then its actions
     * (for a start delay), and each could be left waiting for the other. The
     * engineer decides and sets the speed in one step.
     *
     * @param speed the speed asked for, 0.0 to 1.0, or below 0 for an
     *              emergency stop; the speed factor and the train's limits
     *              are then applied to it
     * @return true if it was set, or is what the train will start at when its
     *         start delay is up
     */
    protected boolean setSpeedForAction(float speed) {
        AutoEngineer engineer = _autoEngineer;
        if (engineer == null || !mayRunForAction(speed)) {
            return false;
        }
        if (speed > 0.0f && _autoTrainAction.changeDelayedStart(-1.0f, speed)) {
            return true;
        }
        noteStartFromStand(speed);
        return engineer.setSpeedForAction(speed, isStopStillToCome());
    }

    /**
     * Ramp the train to a speed, for a Transit action, where
     * {@link #setSpeedForAction} would set it.
     *
     * @param speed the speed asked for, 0.0 to 1.0
     * @return true if it was set, or is what the train will start at when its
     *         start delay is up
     */
    protected boolean rampToSpeedForAction(float speed) {
        AutoEngineer engineer = _autoEngineer;
        if (engineer == null || !mayRunForAction(speed)
                || !engineer.maySetSpeedForAction(speed, isStopStillToCome())) {
            return false;
        }
        if (speed > 0.0f && engineer.isStopped() && engineer.getTargetSpeed() == 0.0f
                && _autoTrainAction.isDelayedStart(-1.0f, speed)) {
            return true;
        }
        noteStartFromStand(speed);
        return engineer.rampForAction(-1.0f, speed, isStopStillToCome());
    }

    /**
     * Start the train as its start delay ends. It isn't started if Dispatcher
     * has told it to stop meanwhile, as when the signal ahead has gone back to
     * stop, or its operator has stopped it: it waits until Dispatcher next
     * gives it a speed.
     *
     * @param distance the distance to reach the speed in, or below 0 for none
     * @param speed    the speed to start at
     * @return true if it was started
     */
    protected boolean startAfterDelay(float distance, float speed) {
        AutoEngineer engineer = _autoEngineer;
        if (engineer != null && mayRunForAction(speed)) {
            noteStartFromStand(speed);
            if (engineer.rampForAction(distance, speed, false)) {
                return true;
            }
        }
        log.debug("{}: start delay is up, but the train is to stand", _activeTrain.getTrainName());
        return false;
    }

    /*
     * Whether a speed may be set on this train as things are, leaving aside
     * what Dispatcher last told it to do: a stop always, and a speed above
     * zero while it is started and running automatically, and neither pausing
     * nor stopped by its operator or as lost.
     */
    private boolean mayRunForAction(float speed) {
        return speed <= 0.0f || canSpeedBeSetOrChecked();
    }

    /*
     * Whether the train is on its way to a stop that is made when its stopping
     * sensor goes active or a Block empties, whatever its speed until then.
     */
    private boolean isStopStillToCome() {
        return (_stoppingBySensor || _stoppingByBlockOccupancy) && !_stoppingUsingSpeedProfile;
    }

    /*
     * Tell the train to run: cancel any stop it is making, and note that
     * Dispatcher's word to it is now to run. The caller sets its speed.
     */
    private synchronized void tellToRun() {
        cancelStopInCurrentSection();
        noteToldToRun(true);
    }

    private void noteToldToRun(boolean run) {
        AutoEngineer engineer = _autoEngineer;
        if (engineer != null) {
            engineer.setToldToRun(run);
        }
    }

    /*
     * A train that moves off from a stand has its head somewhere in its current
     * Block, often at the far end, where it stopped for a signal; a stop planned
     * from the start of that Block would run past it. Noted here until the head
     * enters another Block.
     */
    private void noteStartFromStand(float speed) {
        if (speed > 0.0f && _autoEngineer.isStopped() && _currentBlock != null) {
            _stoodIn = _currentBlock;
            lookAgainMovingOff();
        }
    }

    /**
     * The distance to stop over by speed profile, in the current Section, from
     * where the head is ({@link #furthestIntoBlock()}). As the head enters a Block,
     * it is the share asked for of the length from there to the end of the
     * Section. Decided further along the Block, the stop is made no further on
     * than that, and over no more than the same share of what is left. A train
     * whose detected head is behind has the rest of it ahead of that, unseen.
     *
     * @param share the share of the length to stop in
     * @return the distance, mm; 0 or less to stop at once
     */
    private float lengthToStopIn(float share) {
        float into = furthestIntoBlock();
        float fromBlockStart = _currentAllocatedSection.getLengthRemaining(_currentBlock);
        return Math.min(fromBlockStart * share - into, (fromBlockStart - into) * share)
                - _activeTrain.getUnseenAheadMm();
    }

    /**
     * How far the head may be into its Block, for a stop that is planned now:
     * where that isn't known, at the far end of it. The stop is then made in the
     * Blocks beyond, if it has any left, and at once if not.
     *
     * @return the distance, mm
     */
    private float furthestIntoBlock() {
        Float into = headIntoBlock();
        return into == null ? _currentBlock.getLengthMm() : into;
    }

    /**
     * How far the head is into its Block, for a stop that is planned now. Most
     * stops are decided as the head enters a Block, and planned from the start
     * of it. One decided later, such as for a signal that goes to stop with the
     * train part way along the Block before it, has to be made in what is left:
     * planned from the start of the Block, the train would run on past the
     * place by as much as it had gone.
     * <p>
     * A train that reckons its position has its head where that puts it. Any
     * other is taken to be as far on as train tracking says it can be, unless
     * it has moved off from a stand in this Block.
     *
     * @return the distance, mm; null if it isn't known
     */
    @CheckForNull
    private Float headIntoBlock() {
        Block b = _currentBlock;
        if (b == null || !_currentAllocatedSection.getSection().containsBlock(b)) {
            return 0.0f; // the head is only now coming into the Section
        }
        if (_reckonInBlock) {
            HeadReckoner r = _headReckoner;
            // the reckoner takes no account of how far a train held on its way ran on as it stopped
            boolean known = trackedIntoCurrentBlock() != null || (!_goesOnToStop
                    && r != null && _throttle != null && r.isReckoningIn(b, _throttle.getIsForward()));
            return known ? (Float) reckonedIntoCurrentBlock() : null;
        }
        if (b == _stoodIn) {
            return null;
        }
        if (_headEntering) {
            return 0.0f;
        }
        if (_trackedHead == null) {
            // train tracking follows a train from the first Block it is seen to enter; one held on its way
            // may be anywhere in its Block
            return _goesOnToStop ? null : (Float) 0.0f;
        }
        Float furthest = trackedIntoCurrentBlock(TrainPositionEstimate::getMaxMm);
        return furthest == null ? null : (Float) Math.max(0.0f, furthest);
    }

    // true while the head's entry into a Block is being dealt with: it is at the start of the Block
    private volatile boolean _headEntering = false;

    // the Block the train has stood in since its head entered it, or null
    private volatile Block _stoodIn = null;

    public int getSavedStatus() {
        return _savedStatus;
    }

    public void setSavedStatus(int status) {
        _savedStatus = status;
    }

    public synchronized void setCurrentRampRate(int rate) {
        _currentRampRate = rate;
    }

    public int getRampRate() {
        return _rampRate;
    }

    public void setRampRate(int rate) {
        _rampRate = rate;
        _currentRampRate = rate;
    }

    public float getSpeedFactor() {
        return _speedFactor;
    }

    public void setSpeedFactor(float factor) {
        _speedFactor = factor;
    }

    public float getMaxSpeed() {
        return _maxSpeed;
    }

    public void setMaxSpeed(float speed) {
        _maxSpeed = speed;
        if (_autoEngineer != null ) {
            _autoEngineer.setSpeedLimits(_minReliableOperatingSpeed, _maxSpeed, _speedFactor);
            if (!_stoppingUsingSpeedProfile) {
                // a train going faster slows to it now; one slowing to a stop over a distance goes on with that
                _autoEngineer.slowToMaximum();
            }
        }
    }

    public float getMaxSpeedScaleKmh() { return _maxSpeedScaleKmh; }
    public void setMaxSpeedScaleKmh(float kmh) { _maxSpeedScaleKmh = kmh; }

    /**
     * gets the lowest speed as a percentage of throttle that the loco reliably operates.
     * @return percentage throttle
     */
    public float getMinReliableOperatingSpeed() {
        return _minReliableOperatingSpeed;
    }

    /**
     * Sets the lowest speed as a percentage of throttle that the loco reliably operates.
     * @param speed percentage of throttle.
     */
    public void setMinReliableOperatingSpeed(float speed) {
        _minReliableOperatingSpeed = speed;
        if (_autoEngineer != null ) {
            _autoEngineer.setSpeedLimits(_minReliableOperatingSpeed, _maxSpeed, _speedFactor);
        }
    }

    /**
     * Warn once per running direction when a configured scale speed cap cannot
     * be resolved from the roster speed profile, so the throttle % cap will be
     * used instead. This happens when the loco has no speed profile, or has a
     * one-direction profile that does not cover the direction of travel.
     * <p>
     * Package-private so tests can drive the warning paths directly.
     *
     * @param caller  runtime path attempting to apply the cap, for diagnostics
     * @param forward true if the train is running forward
     */
    void warnScaleCapNotApplicable(String caller, boolean forward) {
        if (_maxSpeedScaleKmh <= 0.0f) {
            return;
        }
        RosterEntry entry = (re != null) ? re : _activeTrain.getRosterEntry();
        RosterSpeedProfile sp = (entry != null) ? entry.getSpeedProfile() : null;
        if (sp != null && sp.getProfileSize() > 0) {
            boolean dirHasProfile = forward ? sp.hasForwardSpeeds() : sp.hasReverseSpeeds();
            if (dirHasProfile) {
                return; // the scale cap can be resolved; no fallback
            }
        }
        String direction = forward ? "forward" : "reverse";
        if (!_scaleCapFallbackWarned.add(direction)) {
            return; // already warned for this direction
        }
        String trainName = _activeTrain.getTrainName();
        if (entry == null) {
            log.warn("Train {}: scale speed cap {} km/h cannot be applied when running {} (called from {}): no roster entry with a speed profile is associated with the train; using throttle % cap {} instead",
                    trainName, _maxSpeedScaleKmh, direction, caller, _maxSpeed);
            return;
        }
        String rosterId = entry.getId();
        if (sp == null || sp.getProfileSize() < 1) {
            log.warn("Train {}: scale speed cap {} km/h cannot be applied when running {} (called from {}): roster entry {} has no speed profile; using throttle % cap {} instead",
                    trainName, _maxSpeedScaleKmh, direction, caller, rosterId, _maxSpeed);
        } else {
            String profileDesc;
            if (sp.hasForwardSpeeds() && !sp.hasReverseSpeeds()) {
                profileDesc = "has a forward-only speed profile that does not cover this direction";
            } else if (sp.hasReverseSpeeds() && !sp.hasForwardSpeeds()) {
                profileDesc = "has a reverse-only speed profile that does not cover this direction";
            } else {
                profileDesc = "has a speed profile without data for this direction";
            }
            log.warn("Train {}: scale speed cap {} km/h cannot be applied when running {} (called from {}): roster entry {} {}; using throttle % cap {} instead",
                    trainName, _maxSpeedScaleKmh, direction, caller, rosterId, profileDesc, _maxSpeed);
        }
    }

    public boolean getRunInReverse() {
        return _runInReverse;
    }

    public void setRunInReverse(boolean set) {
        _runInReverse = set;
    }

    public boolean getSoundDecoder() {
        return _soundDecoder;
    }

    public void setSoundDecoder(boolean set) {
        _soundDecoder = set;
    }

    /**
     *
     * @return train length in MM.
     */
    public long getMaxTrainLengthMM() {
        return _MaxTrainLength;
    }

    /**
     * Set Train length in Scale Meters
     * @param length length of train in meterd
     * @param scaleFactor as supplied by scale object
     */
    public void setMaxTrainLength(double length, double scaleFactor) {
        _MaxTrainLength =  (long) (length * 1000.0 * scaleFactor);
        log.trace("setMaxTrainLength[{}]",_MaxTrainLength);
    }

    public void setUseSpeedProfile(boolean tf) {
        _useSpeedProfileRequested = tf;
    }

    public boolean getUseSpeedProfile() {
        return _useSpeedProfileRequested;
    }

    /**
     * How long to keep speed before telling a train to slow with its decoder's
     * momentum, so that it slows to a speed at a distance.
     *
     * @param speedMms       its speed, mm/s
     * @param targetMms      the speed to slow to, mm/s
     * @param decelerationMms2 how fast the decoder slows it, mm/s/s
     * @param delaySec       the delay before the decoder starts to slow it, s
     * @param distanceMm     the distance, mm
     * @return the time to keep speed, ms; 0 or less to tell it now
     */
    static long brakePointMs(float speedMms, float targetMms, float decelerationMms2, float delaySec,
            float distanceMm) {
        if (speedMms <= targetMms || speedMms <= 0.0f || decelerationMms2 <= 0.0f) {
            return 0;
        }
        float brakingMm = speedMms * delaySec
                + (speedMms * speedMms - targetMms * targetMms) / (2.0f * decelerationMms2);
        return (long) ((distanceMm - brakingMm) / speedMms * 1000.0f);
    }

    /**
     * Stop by distance with the decoder's own momentum: keep speed until the
     * distance the train takes to stop, from its speed profile's braking test,
     * then tell it to slow, and let the decoder slow it. Off by default, when
     * the speed profile's planner slows the train step by step. Used only if
     * the train's speed profile has a measured braking for the direction.
     *
     * @param on true to brake with the decoder's momentum
     */
    public void setMomentumBraking(boolean on) {
        _momentumBraking = on;
    }

    public boolean getMomentumBraking() {
        return _momentumBraking;
    }

    private boolean _momentumBraking = false;

    /**
     * Reckon how far the head is into its Block from the train's speed, so
     * that a train stopped part way along a Block starts from there when it
     * next stops by distance. Off by default, when the head is taken to be at
     * the start of its Block. Used only with a speed profile for the
     * direction of travel.
     * <p>
     * Where train tracking has an estimate for the train's record, the
     * reckoning is train tracking's ({@link TrainHeadPosition}): it counts
     * from when the Block's sensor first reported, not from when Dispatcher
     * came to deal with it, follows the decoder's momentum, and runs the
     * train at the speed it has been measured to run. Each fix while the
     * train is stopping by distance then plans the rest of the stop from
     * there, over the distance a train at the profile's speeds covers while
     * this train covers what is left.
     *
     * @param on true to reckon
     */
    public void setReckonInBlock(boolean on) {
        _reckonInBlock = on;
    }

    public boolean getReckonInBlock() {
        return _reckonInBlock;
    }

    private boolean _reckonInBlock = false;
    private HeadReckoner _headReckoner = null;
    // train tracking's reckoning, once the train has a record; made and ended on the layout thread
    private volatile TrainHeadPosition _trackedHead = null;
    private boolean _trackedHeadAsked = false;
    private volatile boolean _trackedHeadEnded = false;

    /**
     * Approach each stop by distance at a caution speed, then at a crawl, so
     * that the train's last fixes before the stop are taken at low speed: a
     * fix is reported late by its detector's delay, and the train has run on
     * at its speed for that time. Off by default, when a stop by distance is
     * one even slowing from the speed the train has as its head enters the
     * Section it stops in. Used only with Reckon Position in Block and a
     * speed profile for the direction of travel, and not by a train that
     * brakes with its decoder's momentum.
     * <p>
     * The caution speed is Dispatcher's Stopping Speed; the crawl is the
     * train's minimum reliable operating speed, or the lowest step of its
     * speed profile where that isn't set. Where each is reached is placed by
     * the fixes expected on the way ({@link StopApproach}): the head entering
     * a Block, or the tail leaving one, in any Section allocated to the
     * train. The train starts to slow as soon as it must, in whatever Section
     * its head then is, and each fix on the way plans the rest from where it
     * puts the head. Until then it runs at the speed it is told to, or, where
     * it would have to slow from that at once, as when it starts from a stand
     * near its stop, at the highest speed it can keep for a while. A speed it
     * is told to run at meanwhile is a limit the approach keeps to. The train
     * isn't stopped for a place in a Section its head hasn't been seen in: it
     * holds its crawl until it is. Only a train told to run is taken through
     * an approach: none is started by one.
     *
     * @param on true to approach stops in this way
     * @since 5.19.4
     */
    public void setApproachStops(boolean on) {
        _approachStops = on;
        AutoEngineer engineer = _autoEngineer;
        if (engineer != null) {
            engineer.followDecoder(on);
        }
    }

    /**
     * @return true if the train is set to approach its stops by distance at
     *         caution, then at a crawl
     * @since 5.19.4
     */
    public boolean getApproachStops() {
        return _approachStops;
    }

    private boolean _approachStops = false;
    // true while the stop by distance being worked to is in a Section ahead of the head: the train
    // approaches it, and isn't stopping yet
    private boolean _stopPlaceAhead = false;
    // true while the approach to a stop ahead has the train's speed: running below the speed it is told, or slowing
    private boolean _approachHasSpeed = false;
    // the speed the approach has the train run at until it must slow, where that is below the speed it is told; else 0
    private float _approachRunsAt = 0.0f;
    // changed whenever the wait for the train to begin slowing for a stop ahead is started or dropped
    private int _approachWait = 0;
    // the speed the train was told to run at when its approach was last planned
    private float _approachTold = 0.0f;

    /**
     * Allow for the start delay kept in the train's speed profile: after a
     * start from rest, hold the first speed step until the delay has passed,
     * and reckon no distance until then. Off by default, when the train is
     * taken to move as soon as it is told to.
     *
     * @param on true to allow for the start delay
     */
    public void setAllowStartDelay(boolean on) {
        _allowStartDelay = on;
    }

    public boolean getAllowStartDelay() {
        return _allowStartDelay;
    }

    private boolean _allowStartDelay = false;

    /**
     * Functions to turn off when the train is set running, such as a sound
     * decoder's brake or drive hold functions, which stop the loco moving if
     * left on.
     *
     * @param functions function numbers, such as "9, 10"; empty for none
     */
    public void setFunctionsOffAtStart(String functions) {
        _functionsOffAtStart = parseFunctions(functions);
    }

    public List<Integer> getFunctionsOffAtStart() {
        return new ArrayList<>(_functionsOffAtStart);
    }

    private List<Integer> _functionsOffAtStart = new ArrayList<>();

    /**
     * Read function numbers.
     *
     * @param text numbers 0 to 68, separated by commas or spaces, each
     *             optionally with an F in front, such as "F9, 10"
     * @return the numbers; empty if the text is empty or not such a list
     */
    static List<Integer> parseFunctions(String text) {
        List<Integer> result = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) {
            return result;
        }
        for (String part : text.trim().split("[,;\\s]+")) {
            String n = part.startsWith("F") || part.startsWith("f") ? part.substring(1) : part;
            try {
                int f = Integer.parseInt(n);
                if (f < 0 || f > 68) {
                    return new ArrayList<>();
                }
                if (!result.contains(f)) {
                    result.add(f);
                }
            } catch (NumberFormatException e) {
                return new ArrayList<>();
            }
        }
        return result;
    }

    /**
     * Turn off the functions to be off when the train is set running.
     */
    private void turnFunctionsOffAtStart() {
        DccThrottle t = _throttle;
        if (t == null) {
            return;
        }
        for (int f : _functionsOffAtStart) {
            t.setFunction(f, false);
        }
    }

    /**
     * Set whether the functions the loco's roster entry gives the Brake role
     * are turned on each time the train is sent speed 0 (or an emergency
     * stop), and off again when it is next sent a speed: for decoders that
     * coast on at speed 0 until braked. Takes effect when the train gets its
     * throttle.
     *
     * @param on true to work the brake functions with each stop
     * @since 5.19.3
     */
    public void setBrakeFunctionAtStops(boolean on) {
        _brakeFunctionAtStops = on;
    }

    /**
     * Get whether the loco's brake functions are worked with each stop.
     *
     * @return true if they are
     * @since 5.19.3
     */
    public boolean getBrakeFunctionAtStops() {
        return _brakeFunctionAtStops;
    }

    private boolean _brakeFunctionAtStops = false;
    // the brake functions being worked, and the listener that works them; null when none
    private List<Integer> _brakeFunctions = null;
    private java.beans.PropertyChangeListener _brakeFunctionListener = null;
    // whether the brake functions were last turned on (TRUE), off (FALSE) or not yet touched (null)
    private Boolean _brakeFunctionsOn = null;
    private final Object _brakeFunctionLock = new Object();

    /**
     * Start working the loco's brake functions with the speeds sent to the
     * throttle, where the train asks for it and the roster entry gives a
     * function the Brake role. Nothing is sent until the first speed is: a
     * train waiting to start is left as it is.
     *
     * @param t the train's throttle
     */
    private void followSpeedWithBrakeFunctions(DccThrottle t) {
        if (!_brakeFunctionAtStops || _brakeFunctionListener != null) {
            return;
        }
        List<Integer> functions = (re == null) ? new ArrayList<>()
                : re.getFunctionsWithRole(jmri.jmrit.roster.FunctionRole.BRAKE);
        if (functions.isEmpty()) {
            log.warn("{}: Apply Brake Function at Each Stop is on, but the roster entry gives no function the Brake role;"
                    + " no function will be worked", _activeTrain.getTrainName());
            return;
        }
        synchronized (_brakeFunctionLock) {
            _brakeFunctions = functions;
            _brakeFunctionsOn = null;
        }
        _brakeFunctionListener = e -> {
            if (Throttle.SPEEDSETTING.equals(e.getPropertyName()) && e.getNewValue() instanceof Float) {
                workBrakeFunctions(t, ((Float) e.getNewValue()) <= 0.0f);
            }
        };
        t.addPropertyChangeListener(_brakeFunctionListener);
    }

    /**
     * Turn the loco's brake functions on or off, if they are not already so.
     *
     * @param t  the train's throttle
     * @param on true to brake
     */
    private void workBrakeFunctions(DccThrottle t, boolean on) {
        List<Integer> functions;
        // not this train's own lock: speeds are sent by threads holding the engineer's
        synchronized (_brakeFunctionLock) {
            functions = _brakeFunctions;
            if (functions == null || Boolean.valueOf(on).equals(_brakeFunctionsOn)) {
                return;
            }
            _brakeFunctionsOn = on;
            for (int f : functions) {
                t.setFunction(f, on);
            }
        }
        log.debug("{}: brake function{} {} turned {}", _activeTrain.getTrainName(), functions.size() == 1 ? "" : "s",
                functions, on ? "on with the stop" : "off for the start");
    }

    /**
     * Stop working the brake functions.
     *
     * @param release true to turn them off first, as when the operator takes
     *                the stopped loco over; false to leave them as they are,
     *                which for a train ended as it stops is on
     */
    private void stopFollowingSpeedWithBrakeFunctions(boolean release) {
        DccThrottle t = _throttle;
        if (_brakeFunctionListener != null && t != null) {
            t.removePropertyChangeListener(_brakeFunctionListener);
            if (release) {
                workBrakeFunctions(t, false);
            }
        }
        synchronized (_brakeFunctionLock) {
            _brakeFunctionListener = null;
            _brakeFunctions = null;
            _brakeFunctionsOn = null;
        }
    }

    // until when, by System.nanoTime(), the train is taken to be still waiting to move
    private volatile long _startDelayUntilNanos = 0;

    /**
     * The start delay to allow for now, if the option is on: from the speed
     * profile, for the direction of travel.
     *
     * @return milliseconds; 0 if none
     */
    int startDelayMs() {
        if (!_allowStartDelay || re == null || re.getSpeedProfile() == null || _throttle == null) {
            return 0;
        }
        return Math.round(re.getSpeedProfile().getStartDelay(_throttle.getIsForward()));
    }

    /**
     * @return true while the train is taken to be waiting to move after a
     *         start from rest
     */
    boolean inStartDelay() {
        return _startDelayUntilNanos != 0 && System.nanoTime() - _startDelayUntilNanos < 0;
    }

    /**
     * The head has entered a Block: reckon from its start, if reckoning.
     */
    private void reckonFromBlockStart(Block b) {
        // train tracking's estimate checks the tail fixes of a train that isn't reckoning too
        followTrainTracking();
        if (!_reckonInBlock || !_headEntering || re == null || re.getSpeedProfile() == null || _throttle == null) {
            return;
        }
        followTrainTracking();
        if (_headReckoner == null) {
            RosterSpeedProfile profile = re.getSpeedProfile();
            DccThrottle throttle = _throttle;
            _headReckoner = new HeadReckoner(() -> {
                boolean forward = throttle.getIsForward();
                boolean known = forward ? profile.hasForwardSpeeds() : profile.hasReverseSpeeds();
                if (!known || inStartDelay()) {
                    return 0.0;
                }
                return profile.getSpeed(throttle.getSpeedSetting(), forward);
            }, System::nanoTime);
            _headReckoner.start();
        }
        _headReckoner.headEntered(b, _throttle.getIsForward());
    }

    /**
     * Have train tracking follow the train's record, if it has one by now.
     */
    private synchronized void followTrainTracking() {
        TrainRecord record = _activeTrain.getTrainRecord();
        if (_trackedHeadAsked || record == null) {
            return;
        }
        _trackedHeadAsked = true;
        jmri.util.ThreadingUtil.runOnLayoutEventually(() -> {
            TrainHeadPosition tracked = new TrainHeadPosition(record, this::trackedFixArrived);
            _trackedHead = tracked;
            if (_trackedHeadEnded) {
                // the train ended meanwhile
                _trackedHead = null;
                tracked.dispose();
            }
        });
    }

    /**
     * How far train tracking puts the head into the Block Dispatcher has it
     * in.
     * <p>
     * A ghost Block's sensor is set by Dispatcher as soon as the head enters
     * the Block before it, so the head is taken into the ghost Block a whole
     * Block early, and when its sensor went active is no fix. The head is
     * then as far into the Block before as train tracking has it gone since:
     * that far short of the ghost Block, given as a distance below 0.
     *
     * @return the distance, mm; null if not reckoning, or train tracking has
     *         no estimate for the Block, or for the Block before a ghost
     *         Block
     */
    @CheckForNull
    private Float trackedIntoCurrentBlock() {
        return _reckonInBlock ? trackedIntoCurrentBlock(TrainPositionEstimate::getBestMm) : null;
    }

    /**
     * How far train tracking puts the head into the Block Dispatcher has it
     * in, as {@link #trackedIntoCurrentBlock()}, whether the train reckons its
     * position or not.
     *
     * @param figure the figure of its estimate to go by
     * @return the distance, mm; null if train tracking has none
     */
    @CheckForNull
    private Float trackedIntoCurrentBlock(ToDoubleFunction<TrainPositionEstimate> figure) {
        TrainHeadPosition tracked = _trackedHead;
        Block b = _currentBlock;
        if (tracked == null || b == null) {
            return null;
        }
        TrainPositionEstimate estimate = tracked.estimate(System.nanoTime());
        if (estimate == null) {
            return null;
        }
        if (b == _lostInWhileStopping) {
            // seen again, and taken to have just entered it
            return null;
        }
        if (!b.getIsGhost()) {
            return estimate.getBlock() == b ? (float) figure.applyAsDouble(estimate) : null;
        }
        // train tracking still has the head in the Block it was last seen to enter: the Block before,
        // if the two join. Past that Block's length it has nothing more to go by.
        Block before = estimate.getBlock();
        Block cameFrom = GhostHold.blockBefore(b);
        if (before == b || (cameFrom != null && before != cameFrom)) {
            // past the ghost Block already, or in a Block it wasn't entered from: nothing to go by
            return null;
        }
        boolean joined = false;
        for (Path p : b.getPaths()) {
            joined |= p.getBlock() == before;
        }
        if (!joined || before.getLengthMm() <= 0.0f || estimate.isLimitedByBlock()) {
            return null;
        }
        return (float) figure.applyAsDouble(estimate) - before.getLengthMm();
    }

    /**
     * @param as an Allocated Section
     * @return where train tracking puts the head, from the start of the
     *         Section, mm, below 0 before the Section; null if it has no
     *         figure, or how far the Block Dispatcher has the head in is
     *         from the Section isn't known
     */
    @CheckForNull
    private Float trackedHeadMm(AllocatedSection as) {
        Float tracked = trackedIntoCurrentBlock();
        Block b = _currentBlock;
        if (tracked == null || b == null) {
            return null;
        }
        Float blockStartMm = startFromSectionStart(as, b);
        return blockStartMm == null ? null : blockStartMm + tracked;
    }

    /**
     * Find how far the start of a Block is from the start of the Section a
     * stop by distance is in.
     *
     * @param stopping the Allocated Section the train stops in
     * @param b        a Block of that Section, or of an allocated Section
     *                 before it
     * @return the distance, mm, below 0 for a Block before the Section;
     *         null for a Block that isn't in the allocated Sections up to
     *         that one, or where a Block on the way has no length, and for
     *         any Block before the Section unless the train approaches its
     *         stops from the Sections before
     */
    @CheckForNull
    private Float startFromSectionStart(AllocatedSection stopping, Block b) {
        if (stopping.getSection().containsBlock(b)) {
            return Math.max(0.0f, stopping.getActualLength() - stopping.getLengthRemaining(b));
        }
        if (!approachesStops()) {
            return null;
        }
        Float farEndMm = farEndFromSectionStart(b, stopping, _activeTrain.getAllocatedSectionList());
        return (farEndMm == null || b.getLengthMm() <= 0.0f) ? null : farEndMm - b.getLengthMm();
    }

    /**
     * Train tracking has a new fix: the head entering a Block. It comes on
     * the layout thread, before or after Dispatcher deals with the same Block
     * on the train's own thread. A train stopping by distance plans the rest
     * of its stop from it, if Dispatcher has the head in that Block already;
     * if not, Dispatcher's own fix will find it.
     */
    private void trackedFixArrived() {
        AllocatedSection stopping = _distanceStopSection;
        if (stopping == null || !(_stoppingUsingSpeedProfile || _stopPlaceAhead)) {
            return;
        }
        Float headMm = trackedHeadMm(stopping);
        if (headMm != null) {
            replanFromHead(stopping, headMm, "train tracking's fix");
        }
    }

    /**
     * While a train isn't reckoning, say in the debug log where train
     * tracking has its head as it plans a stop from the start of the Block,
     * so that the two can be compared on a layout before Reckon Position in
     * Block is turned on for the train.
     */
    private void logTrainTrackingsFigure() {
        TrainRecord record = _activeTrain.getTrainRecord();
        Block b = _currentBlock;
        if (_reckonInBlock || record == null || b == null || !log.isDebugEnabled()) {
            return;
        }
        long now = System.nanoTime();
        String train = _activeTrain.getTrainName();
        jmri.util.ThreadingUtil.runOnLayoutEventually(() -> {
            TrainHeadPosition tracked = new TrainHeadPosition(record, null);
            TrainPositionEstimate estimate = tracked.estimate(now);
            tracked.dispose();
            if (estimate == null || estimate.getBlock() != b) {
                log.debug("{}: stop planned from the start of Block {}; train tracking has no estimate there",
                        train, b.getDisplayName(USERSYS));
            } else {
                log.debug("{}: stop planned from the start of Block {}; train tracking has the head {}mm into it",
                        train, b.getDisplayName(USERSYS), Math.round(estimate.getBestMm()));
            }
        });
    }

    /**
     * The distance to plan a stop over: what a train at its speed profile's
     * speeds covers while this train, at the speed train tracking has
     * measured it to run, covers the distance still to go.
     *
     * @param remainingMm the distance still to go, mm
     * @return the distance to plan over, mm
     */
    private float atMeasuredSpeed(float remainingMm) {
        TrainHeadPosition tracked = _trackedHead;
        if (!_reckonInBlock || tracked == null) {
            return remainingMm;
        }
        return (float) (remainingMm / tracked.getSpeedRatio());
    }

    /**
     * @return how far the head is reckoned to be into its Block, mm: train
     *         tracking's figure where it has one; 0 if not reckoning
     */
    private float reckonedIntoCurrentBlock() {
        float unseen = unseenIntoCurrentBlock();
        Float tracked = trackedIntoCurrentBlock();
        if (tracked != null && unseen <= 0.0f) {
            return tracked;
        }
        HeadReckoner r = _headReckoner;
        float mm = unseen + ((r == null || _throttle == null) ? 0.0f
                : r.mmInto(_currentBlock, _throttle.getIsForward()));
        return tracked == null ? mm : Math.max(tracked, mm);
    }

    public void setStopBySpeedProfile(boolean tf) {
        _stopBySpeedProfile = tf;
    }

    public void setStopBySpeedProfileAdjust(float adjust) {
        _stopBySpeedProfileAdjust = adjust;
    }

    public boolean getStopBySpeedProfile() {
        return _stopBySpeedProfile;
    }

    public float getStopBySpeedProfileAdjust() {
        return _stopBySpeedProfileAdjust;
    }

    /**
     * Check whether this train can be stopped short of the far end of a
     * Section: by the Section's stopping sensor for the direction it is
     * entered in, by its speed profile, or because the train fits in it.
     * <p>
     * A Section whose length is not known is taken to be one the train can
     * stop in, as is any Section when the train's length is not known.
     *
     * @param section   the Section
     * @param direction the direction the train runs through it,
     *                  {@link Section#FORWARD} or {@link Section#REVERSE}
     * @return false if the train would have to be stopped at once on entering
     *         the Section, so that it may run on past its far end
     */
    public boolean canStopIn(Section section, int direction) {
        Sensor stopSensor = (direction == Section.REVERSE)
                ? section.getReverseStoppingSensor() : section.getForwardStoppingSensor();
        if (stopSensor != null && _activeTrain.getUseStopSensor()) {
            return true;
        }
        if (getUseSpeedProfile() && getStopBySpeedProfile()) {
            return true;
        }
        long sectionLength = section.getActualLength();
        long trainLength = getMaxTrainLengthMM();
        return sectionLength <= 0 || trainLength <= 0 || sectionLength >= trainLength;
    }
    /**
     * Set the F-Number for the light
     * @param value F-Number
     */
    public void setFunctionLight(int value) {
        _functionLight = value;
    }
    /**
     * Returns the F-Number for the light.
     * @return F-Number
     */
    public int getFunctionLight() {
        return _functionLight;
    }
    /**
     * Set the F-Number for the Bell
     * @param value F-Number
     */
    public void setFunctionBell(int value) {
        _functionBell = value;
    }
    /**
     * Returns the F-Number for the Bell.
     * @return F-Number
     */
    public int getFunctionBell() {
        return _functionBell;
    }
    /**
     * Set the F-Number for the Horn
     * @param value F-Number
     */
    public void setFunctionHorn(int value) {
        _functionHorn = value;
    }
    /**
     * Returns the F-Number for the Horn.
     * @return F-Number
     */
    public int getFunctionHorn() {
        return _functionHorn;
    }

    /**
     * Get current Signal DisplayName.
     * @return empty String if no signal, otherwise Display Name.
     */
    public String getCurrentSignal() {
        if (_activeTrain.getSignalType() == DispatcherFrame.SIGNALHEAD)
            return  (_controllingSignal == null  ) ? "" : _controllingSignal.getDisplayName() ;
        else
            return (_controllingSignalMast == null  ) ? "" : _controllingSignalMast.getDisplayName();
    }

    /**
     * Get current Signal UserName.
     * @return empty String if no signal, otherwise UserName.
     */
    public String getCurrentSignalUserName() {
        if (_activeTrain.getSignalType() == DispatcherFrame.SIGNALHEAD)
            return  ( _controllingSignal == null || _controllingSignal.getUserName() == null) ? "" : _controllingSignal.getUserName();
        else
            return ( _controllingSignalMast == null || _controllingSignalMast.getUserName() == null) ? "" : _controllingSignalMast.getUserName();
    }

    private RosterEntry re = null;
    // Directions already warned about an unresolvable scale speed cap, to avoid log spam.
    private final Set<String> _scaleCapFallbackWarned = ConcurrentHashMap.newKeySet();
    boolean useSpeedProfile = false;

    /**
     * Initialize new Auto Active Train or get a new throttle after WORKING Sets
     * up the DCC address and initiates creation of a throttle to run the train.
     *
     * @return true if initialized; false otherwise
     */
    public boolean initialize() {
        //clear all flags
        _pausingActive = false;
        _stoppingBySensor = false;
        _stoppingByBlockOccupancy = false;
        _stoppingUsingSpeedProfile = false;
        // get the dispatcher
        _dispatcher = InstanceManager.getDefault(DispatcherFrame.class);

        // Sync "Use stop sensor" from ActiveTrain/TrainInfo (default true if absent)
        // When Override stop sensor is checked in the UI, ActiveTrain/TrainInfo will have useStopSensor == false.
        this._useStopSensor = _activeTrain.getUseStopSensor();

        // DEBUG
        log.debug("{}: useStopSensor at init - ActiveTrain={}, AutoActiveTrain={}",
                _activeTrain.getTrainName(), _activeTrain.getUseStopSensor(), this._useStopSensor);

        // get decoder address
        try {
            _address = Integer.parseInt(_activeTrain.getDccAddress());
        } catch (NumberFormatException ex) {
            log.warn("invalid dcc address '{}' for {}", _activeTrain.getDccAddress(), _activeTrain.getTrainName());
            return false;
        }
        if ((_address < 1) || (_address > 9999)) {
            log.warn("invalid dcc address '{}' for {}", _activeTrain.getDccAddress(), _activeTrain.getTrainName());
            return false;
        }
        // request a throttle for automatic operation, throttle returned via callback below
        useSpeedProfile = false;
        boolean ok;
        _dccAddress = new DccLocoAddress(
                _address,!InstanceManager.throttleManagerInstance().canBeShortAddress(_address));
        if (_activeTrain.getTrainSource() == ActiveTrain.ROSTER) {
            if (_activeTrain.getRosterEntry() != null) {
                re = _activeTrain.getRosterEntry();
                ok = InstanceManager.throttleManagerInstance().requestThrottle(re, this, false);
                if (_useSpeedProfileRequested) {
                    if (re.getSpeedProfile() != null && re.getSpeedProfile().getProfileSize() > 0) {
                        useSpeedProfile = true;
                    }
                }
                log.debug("{}: requested roster entry '{}', address={}, use speed profile requested={} usespeedprofile set={}",
                        _activeTrain.getTrainName(), re.getId(), _address, _useSpeedProfileRequested, useSpeedProfile);
            } else {
                ok = InstanceManager.throttleManagerInstance().requestThrottle(_dccAddress, this, false);
                log.debug("{}: requested throttle address={}, roster entry not found", _activeTrain.getTrainName(), _address);
            }
        } else {
            ok = InstanceManager.throttleManagerInstance().requestThrottle(_dccAddress, this, false);
            log.debug("{}: requested throttle address={}", _activeTrain.getTrainName(), _address);
        }
        if (!ok) {
            log.warn("Throttle for locomotive address {} could not be setup.", _address);
            _activeTrain.setMode(ActiveTrain.DISPATCHED);
            return false;
        }
        return true;
    }

    // whether this train has had its momentum warning: once, however often it gets a throttle
    private boolean _warnedOfMomentumOverrun = false;
    // how long the decoder's momentum takes to stop the loco from full speed, read as the train starts; 0 for none
    private volatile float _decelerationSeconds = 0.0f;

    /**
     * Warn, the first time the train gets its throttle, of each Section where
     * its decoder's momentum may carry it past the end of a trip
     * ({@link MomentumOverrunCheck}). The momentum is read from the loco's
     * roster file, as train tracking reads it.
     */
    private void warnOfMomentumOverrun() {
        if (_warnedOfMomentumOverrun || re == null) {
            return;
        }
        _warnedOfMomentumOverrun = true;
        double seconds = jmri.jmrit.trainrecord.TrainPositionEstimator.Momentum.fromRoster(re).getDecelerationSeconds();
        _decelerationSeconds = (float) seconds;
        for (String warning : MomentumOverrunCheck.check(_activeTrain, this, seconds)) {
            log.warn(warning);
        }
    }

    // Throttle feedback method - Initiates running AutoEngineer with the new throttle
    @Override
    public void notifyThrottleFound(DccThrottle t) {
        _throttle = t;
        if (_throttle == null) {
            JmriJOptionPane.showMessageDialog(null, java.text.MessageFormat.format(Bundle.getMessage(
                    "Error28"), new Object[]{_activeTrain.getTrainName()}), Bundle.getMessage("MessageTitle"),
                    JmriJOptionPane.INFORMATION_MESSAGE);
            log.warn("null throttle returned for train '{}' during automatic initialization.", _activeTrain.getTrainName());
            _activeTrain.setMode(ActiveTrain.DISPATCHED);
            return;
        }
        log.debug("{}: New AutoEngineer, address={}, length (mm)={}, factor={}, useSpeedProfile={}",
                _activeTrain.getTrainName(),
                _throttle.getLocoAddress(),
                getMaxTrainLengthMM(), _speedFactor, useSpeedProfile);
        // get off this thread ASAP, some throttles does not completely initialize
        // until this thread finishes
        jmri.util.ThreadingUtil.runOnLayoutDelayed(() -> {
            if (_activeTrain.isTerminating()) {
                // terminated since the throttle was asked for: started now, nothing would stop it
                log.debug("{}: terminated before it had its throttle", _activeTrain.getTrainName());
                _throttle = null;
                InstanceManager.throttleManagerInstance().releaseThrottle(t, this);
                return;
            }
            warnOfMomentumOverrun();
            if (_autoEngineer != null) {
                log.error("Second Trottle for same loco[{}] - ignoring", _address);
                // at least make sure its going the right way...
                setEngineDirection();
            } else {
                _autoEngineer = new AutoEngineer(t, re);
                _activeTrain.setMode(ActiveTrain.AUTOMATIC);
                // set initial direction
                setEngineDirection();
                _autoEngineer.setRamping(_currentRampRate, _dispatcher.getFullRampTime(),
                        _dispatcher.getMinThrottleInterval(), _currentRampRate);
                _autoEngineer.setSpeedLimits(_minReliableOperatingSpeed, _maxSpeed, _speedFactor);
            }
            turnFunctionsOffAtStart();
            followSpeedWithBrakeFunctions(t);
            if (_resumingAutomatic) {
                _resumingAutomatic = false;
                if (!findWhereGivenBack()) {
                    log.warn("{}: given back to run automatically, but it isn't in Block {}. Move it there, then press"
                            + " Resume in the Auto Trains window.", _activeTrain.getTrainName(),
                            _currentBlock.getDisplayName(USERSYS));
                    setSavedStatus(ActiveTrain.RUNNING);
                    _activeTrain.setStatus(ActiveTrain.STOPPED);
                    return;
                }
                if (_taskWhenGivenBack != NO_TASK) {
                    _activeTrain.setStatus(ActiveTrain.RUNNING);
                    setSpeedBySignal(); // does that, where the train stands
                    return;
                }
                _activeTrain.setStatus(ActiveTrain.RUNNING);
                setupNewCurrentSignal(null, true);
                // at the speed for where it is now. The one saved as it was handed over may be for track, or
                // past a signal, that it may not go on to.
                setSpeedBySignal();
            } else if (_dispatcher.getAutoAllocate()) {
                // starting for the first time with automatic allocation of
                // Sections
                // the last of 2 threads must call setSpeedBySignal
                // if the other thread is incomplete _currentAllocated Section
                // will be null
                if (_currentAllocatedSection != null) {
                    setSpeedBySignal();
                }
            } else if (_currentAllocatedSection != null) {
                log.debug("{}: has its throttle, and had Sections allocated by hand before",
                        _activeTrain.getTrainName());
                setSpeedBySignal();
            }
            _autoTrainAction.throttleReady();
        }, 500);
    }

    protected DccThrottle getThrottle() {
        return _throttle;
    }

    @Override
    public void notifyFailedThrottleRequest(jmri.LocoAddress address, String reason) {
        log.error("Throttle request failed for {} because {}", address, reason);
    }

    /**
     * No steal or share decisions made locally
     * <p>
     * {@inheritDoc}
     */
    @Override
    public void notifyDecisionRequired(jmri.LocoAddress address, DecisionType question) {
    }

    // more operational variables
    // private final ArrayList<AllocatedSection> _allocatedSectionList = new ArrayList<>();
    private jmri.jmrit.display.layoutEditor.LayoutBlockManager _lbManager = null;
    private AllocatedSection _lastAllocatedSection = null;

    protected Section getLastAllocatedSection() {
        Section as = _activeTrain.getLastAllocatedSection();
        return as;
    }

    private boolean _initialized = false;
    private Section _nextSection = null;                      // train has not reached this Section yet
    private volatile AllocatedSection _currentAllocatedSection = null;    // head of the train is in this Section
    private volatile AllocatedSection _previousAllocatedSection = null;   // previous Section - part of train could still be in this section
    private volatile SignalHead _controllingSignal = null;
    private volatile SignalMast _controllingSignalMast = null;
    private SignalHead _controllingSignalPrev = null;
    private SignalMast _controllingSignalMastPrev = null;
    private PropertyChangeListener _conSignalListener = null;
    private PropertyChangeListener _conSignalMastListener = null;
    private Block _conSignalProtectedBlock = null;
    private volatile Block _currentBlock = null;
    private Block _nextBlock = null;
    private volatile Block _previousBlock = null;
    private boolean _stoppingBySensor = false;
    private Sensor _stopSensor = null;
    private PropertyChangeListener _stopSensorListener = null;
    private Turnout _turnoutStateNeeded = null;
    private PropertyChangeListener _turnoutStateListener = null;
    private boolean _stoppingByBlockOccupancy = false;    // if true, stop when _stoppingBlock goes UNOCCUPIED
    private float _tailOnGhostMm = 0.0f;   // stopping by Block occupancy behind a ghost Block: its length, still to clear
    private Block _ghostBehind = null;     // that ghost Block
    private Block _ghostStoodClearOf = null; // the ghost Block a stop being made takes the train clear of; null if none
    private boolean _stoppingUsingSpeedProfile = false;     // if true, using the speed profile against the roster entry to bring the loco to a stop in a specific distance
    // guards a stop that waits for _stopSensor, in case the sensor fails; null if none
    private volatile StopBackstop _backstop = null;
    // a stop by distance being made: the Section it is in, where the head stops, from the
    // start of the Section, and whether the train then waits for its stopping sensor
    private AllocatedSection _distanceStopSection = null;
    private float _distanceStopMm = 0.0f;
    private boolean _distanceStopToMinimum = false;
    private volatile Block _stoppingBlock = null;
    private boolean _resumingAutomatic = false;  // if true, resuming automatic mode after WORKING session
    private boolean _needSetSpeed = false;  // if true, train will set speed according to signal instead of stopping
    private boolean waitingOnAllocation = false; //if true the train was stopped due to next section not allocated
    // keeps track of and restores previous speed
    private float _savedSpeed = 0.0f;
    private boolean _savedForward = true;

    public void set_useStopSensor(boolean _useStopSensor) {
        this._useStopSensor = _useStopSensor;
    }

    private boolean _useStopSensor = true;                    //used by DispatcherSystem to override use of stop sensor

    // --- Physics runtime state ---
    private float _additionalWeightTonnes = 0.0f;      // extra consist mass in metric tonnes (t)
    private float _rollingResistanceCoeff = 0.002f;    // dimensionless c_rr; default ~0.002

    public void setAdditionalTrainWeightMetricTonnes(float tonnes) {
        _additionalWeightTonnes = Math.max(0.0f, tonnes);
    }
    public float getAdditionalTrainWeightMetricTonnes() { return _additionalWeightTonnes; }

    public void setRollingResistanceCoeff(float value) {
        _rollingResistanceCoeff = Math.max(0.0f, value);
    }
    public float getRollingResistanceCoeff() { return _rollingResistanceCoeff; }

    // Driver’s applied power/regulator during acceleration (0.0..1.0); default 1.0
    private float _driverPowerPercent = 1.0f;
    public void setDriverPowerPercent(float value) {
        if (value < 0.0f) {
            value = 0.0f;
        }
        if (value > 1.0f) {
            value = 1.0f;
        }
        _driverPowerPercent = value;
    }
    public float getDriverPowerPercent() { return _driverPowerPercent; }

    protected void saveSpeedAndDirection() {
        _savedSpeed = _autoEngineer.getTargetSpeed();
        _savedForward = _autoEngineer.getIsForward();
        _heldOnItsWay = isStopping() || !_autoEngineer.isStopped();
    }

    // true from when the train is stopped by its operator, or to be driven by hand, while on its way to
    // somewhere, until it is told to run again or is making its stop
    private boolean _heldOnItsWay = false;
    // true while the stop of a train that was held on its way to it is planned: it stands short of it as yet
    private boolean _goesOnToStop = false;

    /**
     * Whether the train is held: stopped by its operator in the Auto Trains
     * window, as track power went off or because it was lost, or driven by hand
     * from that window. Until it is let go, the stop it was making is not made
     * and its speed is not set.
     *
     * @return true if it is
     */
    private boolean isHeld() {
        return _activeTrain.getStatus() == ActiveTrain.STOPPED || _activeTrain.getMode() == ActiveTrain.MANUAL;
    }

    protected void restoreSavedSpeedAndDirection() {
        runAt(_savedSpeed);
        _autoEngineer.setIsForward(_savedForward);
    }

    protected boolean getSavedDirection() {
        return _savedForward;
    }

    /**
     * How much further on than it is reckoned a train's head may be when the
     * Block ahead shows occupied, as a fraction of the distance reckoned: a
     * loco may run faster than its speed profile says.
     */
    static final float TOO_SOON_FRACTION = 0.3f;

    /**
     * How much further on than it is reckoned a train's head may be when the
     * Block ahead shows occupied, in millimetres, on top of
     * {@link #TOO_SOON_FRACTION}: the detector that reported its head
     * entering its Block reported late, and the train had run on.
     */
    static final float TOO_SOON_MM = 150.0f;

    // the Block ahead that showed occupied before the train could have reached it; null if none
    private volatile Block _heldForBlockAhead = null;
    // true if the train was stopped for it, and goes on when it clears
    private volatile boolean _stoppedForBlockAhead = false;
    // the Block ahead the operator has had the train taken to be in
    private volatile Block _takenToBeIn = null;
    // true if the next Section showed occupied and was left for handleBlockStateChange to make the current one
    private volatile boolean _nextSectionLeftForBlockAhead = false;

    /**
     * Whether a train's head can't have reached the end of its Block.
     *
     * @param reckonedMm how far into the Block its head is reckoned to be
     * @param lengthMm   the length of its way through the Block
     * @return true if it can't, even running {@link #TOO_SOON_FRACTION}
     *         faster than reckoned and {@link #TOO_SOON_MM} further on; false
     *         if it may have, or the length isn't known
     */
    static boolean isTooSoon(float reckonedMm, float lengthMm) {
        return lengthMm > 0.0f && reckonedMm * (1.0f + TOO_SOON_FRACTION) + TOO_SOON_MM < lengthMm;
    }

    /**
     * Whether the train's next Section showing occupied is left for
     * {@link #handleBlockStateChange(AllocatedSection, Block, int)} to make
     * its current Section: with Dispatcher's option Stop for a Block Ahead
     * Occupied Too Soon, where it is the Block ahead of the train that shows
     * occupied. That Block's change is handled next, and decides whether it
     * is this train. Not once the train's head has been taken into the
     * Section: its Block's change was then handled first.
     *
     * @param as the next Section, as allocated
     * @return true if it is left
     */
    private boolean isLeftForBlockAhead(AllocatedSection as) {
        Block ahead = _nextBlock;
        Block current = _currentBlock;
        return isStopForBlockAheadTooSoonOn() && ahead != null && ahead.getState() == Block.OCCUPIED
                && as.getSection().containsBlock(ahead)
                && (current == null || !as.getSection().containsBlock(current));
    }

    // Dispatcher's option Stop for a Block Ahead Occupied Too Soon; off for a train with no Dispatcher
    private boolean isStopForBlockAheadTooSoonOn() {
        DispatcherFrame dispatcher = _dispatcher;
        return dispatcher != null && dispatcher.getStopForBlockAheadTooSoon();
    }

    /**
     * The Block ahead shows occupied. With Dispatcher's option Stop for a
     * Block Ahead Occupied Too Soon, if the train's head, reckoned from the
     * start of its Block, can't have reached that Block, it is something
     * else: another train, or a false detection. The train is stopped at
     * once, as Strict Occupancy Checking stops one, and stays where
     * Dispatcher has it. It goes on when the Block clears
     * ({@link #blockAheadCleared(Block)}), or when the operator resumes it
     * ({@link #resumedByOperator()}). A ghost or dark Block that Dispatcher
     * holds occupied for a train is never something else.
     *
     * @param ahead the Block ahead
     * @return true if the occupancy is not to be taken as the train's head
     *         arriving
     */
    private boolean stoppedForBlockAheadTooSoon(Block ahead) {
        if (ahead == _takenToBeIn) {
            _takenToBeIn = null;
            return false;
        }
        if (GhostHold.isHeld(ahead)) {
            // a ghost or dark Block: it is Dispatcher that shows it occupied, for the train coming up to it
            return false;
        }
        Block current = _currentBlock;
        HeadReckoner reckoner = _headReckoner;
        DccThrottle throttle = _throttle;
        if (!isStopForBlockAheadTooSoonOn() || current == null || reckoner == null || throttle == null
                || _autoEngineer == null || !reckoner.isReckoningIn(current, throttle.getIsForward())) {
            return false; // not asked for, or where its head is in its Block isn't known
        }
        float reckoned = reckoner.mmInto(current, throttle.getIsForward());
        Float tracked = trackedIntoCurrentBlock();
        if (tracked != null) {
            reckoned = Math.max(reckoned, tracked);
        }
        Block before = _previousBlock;
        float length = before == null ? current.getLengthMm() : current.getRouteLengthMm(before, ahead);
        if (!isTooSoon(reckoned, length)) {
            log.debug("{}: Block {} ahead shows occupied with the train reckoned {} mm into Block {}, {} mm long: its head",
                    _activeTrain.getTrainName(), ahead.getDisplayName(USERSYS), reckoned,
                    current.getDisplayName(USERSYS), length);
            return false;
        }
        _heldForBlockAhead = ahead;
        int status = _activeTrain.getStatus();
        if (status == ActiveTrain.RUNNING || status == ActiveTrain.WAITING || status == ActiveTrain.WORKING) {
            log.warn("{}: stopped. Block {} ahead shows occupied with the train reckoned {} mm into Block {}, {} mm long:"
                    + " it is not this train, or that length or the loco's speed profile is far out."
                    + " The train goes on if Block {} clears. If it is this train that is in it,"
                    + " resume it in the Auto Trains window and answer Yes",
                    _activeTrain.getTrainName(), ahead.getDisplayName(USERSYS), Math.round(reckoned),
                    current.getDisplayName(USERSYS), Math.round(length), ahead.getDisplayName(USERSYS));
            _stoppedForBlockAhead = true;
            saveSpeedAndDirection();
            setSavedStatus(status);
            _activeTrain.setStatus(ActiveTrain.STOPPED);
            setSpeedImmediate(-1); // emergency stop
        } else {
            log.warn("{}: Block {} ahead shows occupied with the train reckoned {} mm into Block {}, {} mm long:"
                    + " not taken as this train entering it",
                    _activeTrain.getTrainName(), ahead.getDisplayName(USERSYS), Math.round(reckoned),
                    current.getDisplayName(USERSYS), Math.round(length));
        }
        return true;
    }

    /**
     * The Block ahead that showed occupied too soon is clear again. A train
     * stopped for it goes on, as the Resume button in the Auto Trains window
     * has it, unless it has been resumed, or put to something else, since.
     *
     * @param ahead the Block
     */
    private void blockAheadCleared(Block ahead) {
        boolean stopped = _stoppedForBlockAhead;
        _heldForBlockAhead = null;
        _stoppedForBlockAhead = false;
        if (!stopped || _autoEngineer == null || _activeTrain.getStatus() != ActiveTrain.STOPPED) {
            return;
        }
        log.info("{}: Block {} ahead is clear again: the train goes on", _activeTrain.getTrainName(),
                ahead.getDisplayName(USERSYS));
        _autoEngineer.setHalt(false);
        int status = getSavedStatus();
        _activeTrain.setStatus(status == ActiveTrain.STOPPED ? ActiveTrain.WAITING : status);
        if (_activeTrain.getStatus() == ActiveTrain.RUNNING || _activeTrain.getStatus() == ActiveTrain.WAITING) {
            setSpeedBySignal();
        }
    }

    /**
     * Get the Block ahead of the train that showed occupied before the train
     * could have reached it, and still does. The Auto Trains window asks the
     * operator about it before the train is resumed.
     *
     * @return the Block, or null if there is none
     * @since 5.19.4
     */
    @CheckForNull
    protected Block getBlockAheadOccupiedTooSoon() {
        Block ahead = _heldForBlockAhead;
        return ahead != null && ahead == _nextBlock && ahead.getState() == Block.OCCUPIED ? ahead : null;
    }

    /**
     * The operator has resumed the train in the Auto Trains window. If a
     * Block ahead showed occupied too soon and still does, the operator has
     * been asked, and has judged that it is this train that is in it: the
     * train is taken to have entered it.
     *
     * @since 5.19.4
     */
    protected void resumedByOperator() {
        Block ahead = getBlockAheadOccupiedTooSoon();
        _heldForBlockAhead = null;
        _stoppedForBlockAhead = false;
        if (ahead == null) {
            return;
        }
        for (AllocatedSection as : _activeTrain.getAllocatedSectionList()) {
            if (as.getSection().containsBlock(ahead)) {
                log.info("{}: resumed with Block {} ahead still occupied: taken to be in it", _activeTrain.getTrainName(),
                        ahead.getDisplayName(USERSYS));
                _takenToBeIn = ahead;
                as.addToActiveBlockList(ahead);
                _activeTrain.queueBlockStateChange(as.new RespondToBlockStateChange(ahead, Block.OCCUPIED, as));
                return;
            }
        }
    }

    /**
     * Stop the train because track power has gone off, as the Stop button in
     * the Auto Trains window does: its speed and status are saved, its speed
     * is set to 0 at once and its status is set to STOPPED. Called on the
     * layout thread (Swing thread).
     *
     * @return true if the train was stopped; false if it had no engineer, was
     *         not running automatically, or was already stopped or done
     */
    protected boolean holdForPowerOff() {
        int status = _activeTrain.getStatus();
        if (_autoEngineer == null || _activeTrain.getMode() != ActiveTrain.AUTOMATIC
                || (status != ActiveTrain.RUNNING && status != ActiveTrain.WAITING
                        && status != ActiveTrain.WORKING)) {
            return false;
        }
        saveSpeedAndDirection();
        _autoEngineer.setHalt(true);
        setSavedStatus(status);
        _activeTrain.setStatus(ActiveTrain.STOPPED);
        return true;
    }

    /**
     * Set a train stopped by {@link #holdForPowerOff()} running again, as the
     * Resume button in the Auto Trains window does, once track power is back.
     * It is left stopped, with a warning, if its current Block is no longer
     * occupied (where the layout has occupancy detection) or a Block ahead of
     * it is occupied: the operator then resumes it from the Auto Trains window.
     * Called on the layout thread (Swing thread).
     *
     * @return true if the train was set running again
     */
    protected boolean resumeAfterPowerOff() {
        if (_autoEngineer == null || _activeTrain.getStatus() != ActiveTrain.STOPPED) {
            return false;
        }
        Block current = getCurrentBlock();
        if (_dispatcher.getHasOccupancyDetection() && current != null
                && current.getState() != Block.OCCUPIED) {
            log.warn("{}: not resumed after track power came back: Block {} is no longer occupied",
                    _activeTrain.getTrainName(), current.getDisplayName(USERSYS));
            return false;
        }
        Block ahead = isBlockAhead();
        if (ahead != null) {
            log.warn("{}: not resumed after track power came back: Block {} ahead is occupied",
                    _activeTrain.getTrainName(), ahead.getDisplayName(USERSYS));
            return false;
        }
        _autoEngineer.setHalt(false);
        int status = getSavedStatus();
        _activeTrain.setStatus(status == ActiveTrain.STOPPED ? ActiveTrain.WAITING : status);
        if (_activeTrain.getStatus() == ActiveTrain.RUNNING || _activeTrain.getStatus() == ActiveTrain.WAITING) {
            setSpeedBySignal();
        }
        return true;
    }

    // keeps track of number of horn execution threads that are active
    // horns being sounded; guarded by itself
    private final Object _hornLock = new Object();
    private int _activeHornThreads = 0;

    protected void decrementHornExecution() {
        synchronized (_hornLock) {
            _activeHornThreads--;
            _hornLock.notifyAll();
        }
    }

    protected void incrementHornExecution() {
        synchronized (_hornLock) {
            _activeHornThreads++;
        }
    }

    /**
     * Wait for horns being sounded to be turned off. Called once their actions
     * have been interrupted, so each finishes by turning its horn off.
     */
    private void waitForHornsOff() {
        synchronized (_hornLock) {
            while (_activeHornThreads > 0) {
                try {
                    _hornLock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    //
    // Notification methods
    //
    /**
     * Handle notification of changes in section state.
     *
     * @param as the allocated that changed
     */
    protected void handleSectionStateChange(AllocatedSection as) {
        if (!_activeTrain.isInAllocatedList(as)) {
            addAllocatedSection(as);
        }
    }

    /**
     * Handle notification of allocation added to the ActiveTrain allocatedsections table.
     * Subtly different from change in a sections status.
     *
     * @param evt the allocation that changed
     */
    private void handleAnotherSectionAllocatedChange( PropertyChangeEvent evt) {
        if (waitingOnAllocation || _activeTrain.getSignalType() == DispatcherFrame.SECTIONSALLOCATED) {
            waitingOnAllocation = false;
            setSpeedBySignal();
        }
        // where the train must stop if no more is allocated to it may have moved on
        approachStopAhead(-1.0f, null, null, "Section allocated");
    }

    /**
     * A Section is no longer allocated to the train. Where it is the next one
     * and the train is running, as when a script releases it, or an Entry/Exit
     * route that a train of Dispatcher's was to run on through is cancelled,
     * the train must not go on into it: it can be given to another at once.
     * <p>
     * Dealt with later, on the layout thread (Swing thread), as the thread that
     * released it may be waited for by one that has this train's lock.
     *
     * @param evt the change, its old value the Allocated Section
     */
    private void handleSectionDeallocated(PropertyChangeEvent evt) {
        AllocatedSection as = (AllocatedSection) evt.getOldValue();
        // one it has entered is behind it, though it may come to that again on its next time round
        if (as.getSection() == _nextSection && !as.getEntered() && !_activeTrain.isTerminating()
                && _activeTrain.getStatus() != ActiveTrain.DONE) {
            jmri.util.ThreadingUtil.runOnLayoutEventually(this::stopIfNextSectionTaken);
        }
    }

    /**
     * Stop a running train at once if its next Section isn't allocated to it
     * any more. It is somewhere along its Section by now, so there may be
     * little room left: a stop planned over the length of the Section would run
     * on past the end. One that is stopping in its Section already goes on to
     * that stop. The train goes on when it is allocated its next Section.
     */
    private synchronized void stopIfNextSectionTaken() {
        if (_nextSection == null || _currentAllocatedSection == null || checkAllocationsAhead()
                || !canSpeedBeSetOrChecked()) {
            return;
        }
        waitingOnAllocation = true;
        if (_autoEngineer.isStopped() || isStopping()) {
            return;
        }
        log.info("{}: Section {} ahead is no longer allocated to it: stopped in {}", _activeTrain.getTrainName(),
                _nextSection.getDisplayName(USERSYS), _currentAllocatedSection.getSection().getDisplayName(USERSYS));
        setStopNow();
        startWaitForTrainToStop(NO_TASK);
    }

    /**
     * Handle notification of changes in section occupancy.
     *
     * @param as the section that changed
     */
    protected void handleSectionOccupancyChange(AllocatedSection as) {
        if (!_activeTrain.isInAllocatedList(as)) {
            log.debug("Unexpected occupancy change notification - Section {}", as.getSection().getDisplayName(USERSYS));
            return;
        }
        if (as.getSection().getOccupancy() == Section.OCCUPIED) {
            noteIfTrainMayBeIn(as);
            enteredUnseen(as);
            // Section changed to OCCUPIED - process if expected next Section
            if (as.getSection() == _nextSection) {
                if (isLeftForBlockAhead(as)) {
                    // it may not be this train: handleBlockStateChange makes it the current Section if it is
                    _nextSectionLeftForBlockAhead = true;
                } else {
                    setNewCurrentSection(as);
                }
            }
        } else if (as.getSection().getOccupancy() == Section.UNOCCUPIED) {
            if (as == _currentAllocatedSection && backOutOf(as)) {
                // once its going occupied has been dealt with, which can still be stopping the train
                _activeTrain.queueBlockStateChange(() -> {
                    if (waitingOnAllocation) {
                        waitingOnAllocation = false;
                        setSpeedBySignal();
                    }
                });
                return;
            }
            if (as == _currentAllocatedSection) {
                // the head is in this Section and has not been seen in the next one, so the train has
                // not left it: its detection has dropped out. Keep the Section's actions, a Load Train
                // when the train stops there among them; they go when the train is seen in the next
                // Section (setNewCurrentSection).
                log.debug("{}: Section {} shows unoccupied with the head in it; its actions are kept",
                        _activeTrain.getTrainName(), as.getSection().getDisplayName(USERSYS));
                return;
            }
            leftUnseen(as);
            removeTransitSectionOf(as);
            if (!as.hasHadHead() && !hasGoneThrough(as)) {
                // it is ahead of the train: a false detection there has gone, and the train has neither entered it nor
                // left it
                as.reset();
                if (waitingOnAllocation && as.getSection() == _nextSection) {
                    // the train was waiting for it
                    waitingOnAllocation = false;
                    // not here: this is called with the Section locked, and setting the speed locks the train, then the
                    // Section
                    _activeTrain.queueBlockStateChange(this::setSpeedBySignal);
                }
            }
        }
    }

    private void removeTransitSectionOf(AllocatedSection as) {
        jmri.TransitSection ts = as.getTransitSection();
        if (ts != null) {
            _autoTrainAction.removeTransitSection(ts);
        }
    }

    protected void handleBlockStateChange(AllocatedSection as, Block b) {
        handleBlockStateChange(as, b, b.getState());
    }

    /**
     * Handle a change of state of a Block in one of the train's Allocated
     * Sections. Called for each change, in the order they happened.
     *
     * @param as    the Allocated Section holding the Block
     * @param b     the Block
     * @param state the state the Block changed to, which may no longer be its
     *              current state
     */
    protected void handleBlockStateChange(AllocatedSection as, Block b, int state) {
        _headEntering = state == Block.OCCUPIED;
        try {
            blockStateChanged(as, b, state);
        } finally {
            _headEntering = false;
        }
    }

    @SuppressFBWarnings(value = "IS2_INCONSISTENT_SYNC",
            justification = "OK to not sync here, no conflict expected")
    private void blockStateChanged(AllocatedSection as, Block b, int state) {
        //Block oldPreviousBlock = _previousBlock;
        if (state == Block.OCCUPIED && isDrivenBack(as)) {
            log.debug("{}: driven back into Block {}", _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
            return;
        }
        if (state == Block.OCCUPIED) {
            noteShown(b, state);
            if (isSeenAgainAfterLoss(b)) {
                return;
            }
            // Block changed to OCCUPIED - train has entered this block
            log.debug("{}: handleBlockStateChange to OCCUPIED section {}, block {}, length {}", _activeTrain.getTrainName(),
                    as.getSection().getDisplayName(USERSYS),
                    b.getDisplayName(USERSYS), getBlockLength(b));
            if (b != _nextBlock && isBehindHead(as, b)) {
                // this is more of the train coming into a Block behind, or seen again after a detector lost it for a
                // moment. There is no next Block in the last one of the route, and any Block would be taken as entered.
                log.debug("{}: Block {} is behind the head, in {}: not entered", _activeTrain.getTrainName(),
                        b.getDisplayName(USERSYS), _currentBlock.getDisplayName(USERSYS));
                return;
            }
            if (b != _nextBlock && _nextBlock != null && _currentBlock != null
                    && GhostHold.isHeld(_nextBlock) && _nextBlock.getState() == Block.OCCUPIED
                    && b == blockAfterGhost(_nextBlock)) {
                // the ghost Block ahead was held for this train, so showed occupied already: it went through it
                log.debug("{}: went through ghost Block {}, held for it, into {}", _activeTrain.getTrainName(),
                        _nextBlock.getDisplayName(USERSYS), b.getDisplayName(USERSYS));
                wentThroughNextBlock(b);
            } else if (b != _nextBlock) {
                AllocatedSection ahead = occupiedAheadUnseen();
                if (ahead != null && b == getNextBlock(_nextBlock, ahead)) {
                    // the Block ahead showed occupied already, and the train has gone through it into the one after
                    warnOccupiedAheadUnseen(b);
                    wentThroughNextBlock(b);
                } else if (ahead == null && b == blockAfterMissedOne() && isHeadThatFar(b)) {
                    // the Block ahead has not seen the train go through it into this one
                    wentThroughMissedBlock(as, b);
                }
            }
            if (b == _nextBlock && stoppedForBlockAheadTooSoon(b)) {
                return; // not this train's head: it stays where it is
            }
            if (b == _nextBlock || _nextBlock == null) {
                if (_nextSectionLeftForBlockAhead) {
                    // left by handleSectionOccupancyChange until the train's head was taken to be in the Block
                    _nextSectionLeftForBlockAhead = false;
                    setNewCurrentSection(as);
                }
                _activeTrain.setCurrentBlock(_currentBlock, b);
                _currentBlock = b;
                _turnedRoundIn = null;
                _stoodIn = null;
                _lostInWhileStopping = null;
                _lossDealtWith = null;
                _lostWhileStanding = null;
                reckonFromBlockStart(b);
                noteIfEnteredUnseen(b);
                if (_backstop != null) {
                    tellBackstop(as, b);
                }
                headFixForStopByDistance(as, b);
                note(_headHasBeenIn, as, b);
                // defer setting the next/previous blocks until we know if its required and in what fashion
                // for stopping blocks that action happens after the train has stopped.
                // first check for entering the end point
                if (!_activeTrain.isTransitReversed() && as.getSequence() == _activeTrain.getEndBlockSectionSequenceNumber()) {
                    // are we going to reverse at end
                    if ( _activeTrain.getReverseAtEnd() ) {
                        removeCurrentSignal();
                        _activeTrain.holdAllocation(true); //dont go anywhere until stopped.
                        stopAtRouteEnd(END_REVERSAL, as, b);
                    }
                    // are we going continuously without delay for round and round
                    else if ( _activeTrain.getResetWhenDone()
                            && _activeTrain.getDelayedRestart() == ActiveTrain.NODELAY
                            && !_activeTrain.isTransitReversed()) {
                        _activeTrain.setRestart(_activeTrain.getDelayedRestart(),_activeTrain.getRestartDelay(),
                                _activeTrain.getRestartSensor(),_activeTrain.getResetRestartSensor());
                        _activeTrain.setTransitReversed(false);
                        _activeTrain.resetAllAllocatedSections();
                        _placeGiven = null; // driven by hand on into its next time round: that can't be undone
                        _previousBlock = null;
                        _nextBlock = getNextBlock(_currentBlock, _currentAllocatedSection);
                        _activeTrain.setNextBlock(_currentBlock, _nextBlock);
                        setEngineDirection();
                        if ((_nextSection != null) && !_activeTrain.isInAllocatedList(_nextSection)) {
                            // we need to get a next section
                            _dispatcher.queueScanOfAllocationRequests();
                            // and then set the signal
                        }
                        // can be mid block
                        setupNewCurrentSignal(null, true);
                        setSpeedBySignal();
                    }
                    // are we restarting later
                    else if ( _activeTrain.getResetWhenDone()) {
                        // We enter this code for each block in the section.
                        // If we stop in the farthest block eg Block 3 in a 3 Block Section
                        // nothing special is required when starting.
                        // If we stop in Block 1 of a 3 block section, and enter this code
                        // when starting off again, so its just an advance of the _nextBlock.
                        // we can tell which situation it is by looking
                        // whether the _nextSection is allocated to us ahead of the train.
                        if (!isNextSectionAllocatedAhead()) {
                            removeCurrentSignal();
                            stopAtRouteEnd(BEGINNING_RESET, as, b);
                        } else {
                            _previousBlock = _currentBlock;
                            _nextBlock = getNextBlock(b, as);
                            _activeTrain.setNextBlock(_currentBlock, _nextBlock);
                        }
                    }
                    // else we are ending here
                    else {
                        log.debug("{}: Trip end, stop in Current Section, Block= {}", _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
                        removeCurrentSignal();
                        _previousBlock = _currentBlock;
                        _nextBlock = getNextBlock(b, as);
                        _activeTrain.setNextBlock(_currentBlock, _nextBlock);
                        stopInCurrentSection(END_TRAIN, StopContext.DESTINATION);
                    }
                }
                // are we entering the start point
                else if (_activeTrain.isTransitReversed() && as.getSequence() == _activeTrain.getStartBlockSectionSequenceNumber()) {
                    // are we coming back from a reverse and running continiuosly
                    if ( _activeTrain.getResetWhenDone() && _activeTrain.isTransitReversed() ) {
                        removeCurrentSignal();
                        _activeTrain.holdAllocation(true);
                        stopAtRouteEnd(BEGINNING_RESET, as, b);
                    }
                    // else we are ending here
                    else {
                        log.debug("{}: Trip end, stop in Current Section, Block= {}", _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
                        removeCurrentSignal();
                        _previousBlock = _currentBlock;
                        _nextBlock = getNextBlock(b, as);
                        _activeTrain.setNextBlock(_currentBlock, _nextBlock);
                        stopInCurrentSection(END_TRAIN, StopContext.DESTINATION);
                    }
                } else {
                    // if we are not in first and not in last get the next block
                    //_previousBlock = oldPreviousBlock;
                    _nextBlock = getNextBlock(b, as);
                    if (_nextBlock != null) {
                        // this is a normal block/block change
                        // set the blocks as normal
                        _previousBlock = _currentBlock;
                        _nextBlock = getNextBlock(b, as);
                        _activeTrain.setNextBlock(_currentBlock, _nextBlock);
                        setupNewCurrentSignal(as, false);
                    } else {
                        // assume we have reached last block in this transit, for safety sake.
                        log.warn("{}: No next Block from Block= {} Section= {}", _activeTrain.getTrainName(),
                                b.getDisplayName(USERSYS), as.getSection().getDisplayName(USERSYS));
                        removeCurrentSignal();
                        stopInCurrentSection(NO_TASK);
                    }
                    _activeTrain.setNextBlock(_currentBlock, _nextBlock);
                }
                if (isStopping()) {
                    // a train stopping beyond a ghost Block ahead runs into it: hold it, as for a train running on
                    checkForGhost();
                }
                approachStopAhead(-1.0f, null, null, "head entered a Block");
            } else if (b != _currentBlock) {
                // check to see if block is ahead of next block.
                if (_autoEngineer != null && _dispatcher.getUseStrictTrainTracking() && isBlockAhead() != null) {
                    log.error("{}:Block [{}] ahead has been entered illegally or next block [{}] never entered.",
                            _activeTrain.getActiveTrainName(),b.getDisplayName(),_nextBlock.getDisplayName());
                    saveSpeedAndDirection();
                    _heldOnItsWay = false; // where it is isn't known
                    setSavedStatus(_activeTrain.getStatus());
                    _activeTrain.setStatus(ActiveTrain.STOPPED);
                    setSpeedImmediate(-1); // Estop
                }
                log.trace("{}: block going occupied {} is not ahead of_nextBlock - ignored.",
                        _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
                return;
            }
        } else if (state == Block.UNOCCUPIED) {
            noteShown(b, state);
            if (waitsToBeSeenAgain(as, b)) {
                return;
            }
            log.debug("{}: handleBlockStateChange to UNOCCUPIED - Section {}, Block {}, speed {}", _activeTrain.getTrainName(),
                    as.getSection().getDisplayName(USERSYS), b.getDisplayName(USERSYS),
                    _autoEngineer == null ? "" : getTargetSpeed());
            if (b == _heldForBlockAhead) {
                blockAheadCleared(b);
                return; // the train was never in it: nothing of it has left
            }
            tailFixForStopByDistance(as, b);
            boolean stoppingByBlock = _stoppingByBlockOccupancy && !isHeld(); // held, it stops when it is let go
            boolean stoppingBlockCleared = stoppingByBlock && (b == _stoppingBlock);
            if (stoppingBlockCleared
                    && !isTailClearOfBlock(_activeTrain.getTrainDetection(), b, _activeTrain.getAllocatedSectionList())) {
                // Head and Tail: the locomotive has left the stopping block, the tail is still behind it
                log.debug("{}: stopping block [{}] unoccupied but tail not yet through it, keep going",
                        _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
                stoppingBlockCleared = false;
            } else if (!stoppingBlockCleared && stoppingByBlock && _stoppingBlock != null
                    && _activeTrain.getTrainDetection() == TrainDetection.TRAINDETECTION_HEADANDTAIL
                    && _stoppingBlock.getState() == Block.UNOCCUPIED
                    && !hasOccupiedBlockBehind(_stoppingBlock, _activeTrain.getAllocatedSectionList())) {
                // Head and Tail: the last occupied block behind the stopping block has cleared while
                // the stopping block is unoccupied - the tail has lost detection. Stop now, short, rather
                // than wait for a stopping block event that will not come.
                log.warn("{}: tail lost detection before reaching stopping block [{}], stopping now",
                        _activeTrain.getTrainName(), _stoppingBlock.getDisplayName(USERSYS));
                stoppingBlockCleared = true;
            }
            if (stoppingBlockCleared) {
                log.trace("{}: setStopNow by block occupancy from Block unoccupied, Block= {}", _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
                _stoppingByBlockOccupancy = false;
                _stoppingBlock = null;
                stopBackstop();
                if (_needSetSpeed) {
                    _needSetSpeed = false;
                    setSpeedBySignal();
                } else if (!stopClearOfGhost()) {
                    setStopNow();
                }
            } else {
                AllocatedSection standsOnIn = b == _currentBlock ? standsOnFrom(as) : null;
                if (standsOnIn != null) {
                    goneOnFrom(as, standsOnIn);
                }
                if (b == _currentBlock && _previousBlock != null && _previousBlock.getState() == Block.OCCUPIED
                        && _activeTrain.getBlockList().contains(_previousBlock)) {
                    // the train's head is in the Block behind: the one that emptied was only still showing
                    // occupied, its detector slow to clear, when the train was reckoned to be in it, as when
                    // it reversed and its head was found by walking the occupied Blocks
                    log.debug("{}: Block {} emptied with the train standing; its head is in {}",
                            _activeTrain.getTrainName(), b.getDisplayName(USERSYS), _previousBlock.getDisplayName(USERSYS));
                    _nextBlock = b;
                    _currentBlock = _previousBlock;
                    _previousBlock = null;
                    _activeTrain.setNextBlock(_currentBlock, _nextBlock);
                } else if (_autoEngineer != null && b == _currentBlock && _nextBlock == null) {
                    log.warn("{}:current block has gone inactive, disappeared leaving block[{}]",
                            _activeTrain.getActiveTrainName(),b.getDisplayName());
                    saveSpeedAndDirection();
                    _heldOnItsWay = false;
                    setSpeedImmediate(-1); //Estop
                    setSavedStatus(_activeTrain.getStatus());
                    _activeTrain.setStatus(ActiveTrain.STOPPED);
                } else if (b == _currentBlock) {
                    AllocatedSection ahead = occupiedAheadUnseen();
                    if (ahead != null) {
                        goneOnInto(ahead);
                    } else {
                        goneThroughMissedBlock();
                    }
                }
                // driven by hand, it isn't lost: its driver can see where it is
                if (_autoEngineer != null && _dispatcher.getUseStrictTrainTracking() && isTrainLost()) {
                    log.error("{}:Train has no occupied section, disappeared leaving block[{}]",
                            _activeTrain.getActiveTrainName(),b.getDisplayName());
                    saveSpeedAndDirection();
                    _heldOnItsWay = false;
                    setSpeedImmediate(-1); //Estop
                    setSavedStatus(_activeTrain.getStatus());
                    _activeTrain.setStatus(ActiveTrain.STOPPED);
                }
                if (!isStopping() && _dispatcher.getUseOccupiedTrackSpeed()) {
                    setSpeedBySignal();
                }
            }
        }
        _autoTrainAction.handleBlockStateChange(as, b, state);
    }

    /** How late JMRI must be to deal with a Block's change for it to count, ms. It always takes some ms. */
    static final int LATE_IGNORED_MS = 50;
    /** The most that is allowed for, ms. */
    static final int LATE_MOST_MS = 2000;
    // the Block whose change is being dealt with, and when it was due, on the System.nanoTime() scale
    private volatile Block _changeOf = null;
    private volatile long _changeDueNanos = 0;

    /**
     * Deal with a Block's change that may have waited: JMRI may be busy, and
     * the train runs on meanwhile.
     *
     * @param as       the Allocated Section holding the Block
     * @param b        the Block
     * @param state    the state it changed to
     * @param dueNanos when it would have come if JMRI had not been behind, on
     *                 the {@link System#nanoTime()} scale
     */
    void handleBlockStateChange(AllocatedSection as, Block b, int state, long dueNanos) {
        _changeDueNanos = dueNanos;
        _changeOf = b;
        try {
            handleBlockStateChange(as, b, state);
        } finally {
            _changeOf = null;
        }
    }

    /**
     * How far the train has run on, at the speed its speed profile gives for
     * what it is told now, since the change being dealt with was due.
     *
     * @param b the Block to ask about
     * @return the distance, mm; 0 if it isn't that Block's change that is
     *         being dealt with, JMRI wasn't late, or the speed isn't known
     */
    private float ranOnWhileJmriWasLate(Block b) {
        if (b != _changeOf || re == null || re.getSpeedProfile() == null || _throttle == null) {
            return 0.0f;
        }
        long lateMs = (System.nanoTime() - _changeDueNanos) / 1_000_000L;
        if (lateMs < LATE_IGNORED_MS) {
            return 0.0f;
        }
        float mm = re.getSpeedProfile().getSpeed(_throttle.getSpeedSetting(), _throttle.getIsForward())
                * Math.min(lateMs, LATE_MOST_MS) / 1000.0f;
        log.debug("{}: change of Block {} dealt with {} ms late: the train has run on {}mm", _activeTrain.getTrainName(),
                b.getDisplayName(USERSYS), lateMs, mm);
        return mm;
    }

    /**
     * With Strict Occupancy Checking off, a Block ahead of the next one that
     * goes occupied, as from a false detection, is passed over. If it still
     * shows occupied when the train comes to it, the train is not seen to go
     * into it: without {@link #goneOnInto} it would be taken to be in the Block
     * before for good, and would run on through the rest of its route and past
     * the end of it. The same goes for a Block that showed occupied when the
     * train was started.
     * <p>
     * Only a train that is running and not stopping is followed so: one that is
     * stopping in its Section, or standing at a signal, must not be set going.
     *
     * @return the train's allocated Section holding the next Block, if that
     *         Block shows occupied without the train having been seen to enter
     *         it; otherwise null
     */
    @CheckForNull
    private AllocatedSection occupiedAheadUnseen() {
        Block next = _nextBlock;
        if (!isFollowedUnseen() || next.getState() != Block.OCCUPIED) {
            return null;
        }
        AllocatedSection ahead = getSectionAhead(next);
        // where its own report is still waiting to be handled, that will do
        return (ahead == null || ahead.isInActiveBlockList(next)) ? null : ahead;
    }

    /**
     * @return true if the train is one to follow into a Block it wasn't seen
     *         to enter: it has a next Block, runs and isn't stopping, and
     *         Strict Occupancy Checking is off
     */
    private boolean isFollowedUnseen() {
        return !_dispatcher.getUseStrictTrainTracking() && _nextBlock != null && _currentBlock != null && !isStopping()
                && canSpeedBeSetOrChecked() && getTargetSpeed() > 0.0f;
    }

    /**
     * @param next the next Block
     * @return the train's allocated Section holding it: the Section the
     *         train's Block is in, or the one after it; null if there is none
     */
    @CheckForNull
    private AllocatedSection getSectionAhead(Block next) {
        // Not reckoned from the current Section: that moves on as a Section goes occupied, before the train is seen
        // in the Block
        java.util.List<AllocatedSection> allocated = _activeTrain.getAllocatedSectionList();
        AllocatedSection from = null;
        // the Section the train is leaving can have been released before the change of its Block is handled: the next
        // one, showing occupied, counts as entered. They are released in order, so the first one left will do
        boolean released = allocated.stream().noneMatch(as -> as.getSection().containsBlock(_currentBlock));
        for (AllocatedSection as : allocated) {
            if (from == null && as.getSection().containsBlock(_currentBlock)) {
                from = as;
            }
            if ((released || (from != null && (as == from || as.getSection() == from.getNextSection())))
                    && as.getSection().containsBlock(next)) {
                return as;
            }
        }
        return null;
    }

    /**
     * With Strict Occupancy Checking off, a train that a Block doesn't see, as
     * where its detector has failed, is followed into the Block after it. It
     * was taken to be in the Block before for good, and ran on through its
     * destination and past the end of its route.
     *
     * @return the Block after the next one, if the next one shows empty and
     *         both are allocated to the train; otherwise null
     */
    @CheckForNull
    private Block blockAfterMissedOne() {
        Block next = _nextBlock;
        if (!isFollowedUnseen() || next.getState() == Block.OCCUPIED) {
            return null;
        }
        AllocatedSection ahead = getSectionAhead(next);
        Block after = (ahead == null || ahead.isInActiveBlockList(next)) ? null : getNextBlock(next, ahead);
        return (after == null || getSectionAfter(ahead, after) == null) ? null : after;
    }

    /**
     * @param ahead the allocated Section holding the next Block
     * @param after the Block after that one
     * @return the train's allocated Section holding the Block after: the same
     *         one, or the next; null if it isn't allocated to the train
     */
    @CheckForNull
    private AllocatedSection getSectionAfter(AllocatedSection ahead, Block after) {
        if (ahead.getSection().containsBlock(after)) {
            return ahead;
        }
        for (AllocatedSection as : _activeTrain.getAllocatedSectionList()) {
            if (as.getSection() == ahead.getNextSection() && as.getSection().containsBlock(after)) {
                return as;
            }
        }
        return null;
    }

    /**
     * Whether the train's head may have come as far as the Block after the
     * next one. If not, something else is in that Block, or it is a false
     * detection.
     *
     * @param after the Block after the next one, which has gone occupied
     * @return true if the train has left its own Block, and so is in the one
     *         that doesn't see it or beyond, or if train tracking has its head
     *         as far on as that
     */
    private boolean isHeadThatFar(Block after) {
        if (_currentBlock.getState() != Block.OCCUPIED) {
            return true;
        }
        TrainHeadPosition tracked = _trackedHead;
        TrainPositionEstimate estimate = tracked == null ? null : tracked.estimate(System.nanoTime());
        if (estimate == null) {
            return false;
        }
        float mm = _currentBlock.getLengthMm() + _nextBlock.getLengthMm();
        return estimate.getBlock() == after || (estimate.getBlock() == _currentBlock && _currentBlock.getLengthMm() > 0.0f
                && _nextBlock.getLengthMm() > 0.0f && estimate.getMaxMm() >= mm);
    }

    /**
     * The train has gone through the next Block, which didn't see it, into the
     * one after it.
     *
     * @param as the allocated Section holding the Block after
     * @param b  the Block after
     */
    private void wentThroughMissedBlock(AllocatedSection as, Block b) {
        AllocatedSection missed = getSectionAhead(_nextBlock);
        log.warn("{}: Block {} did not show occupied as the train went through it, from Block {} to Block {}."
                + " Check its detector.", _activeTrain.getTrainName(), _nextBlock.getDisplayName(USERSYS),
                _currentBlock.getDisplayName(USERSYS), b.getDisplayName(USERSYS));
        if (missed != null && missed != as) {
            if (!missed.getSection().containsBlock(_currentBlock)) {
                missed.setWentThroughUnseen();
            }
            // each does nothing unless it is the Section after the current one
            setNewCurrentSection(missed);
            setNewCurrentSection(as);
        }
        wentThroughNextBlock(b);
    }

    /**
     * The Block the train was in has emptied. If the one after the next shows
     * occupied already, the train has gone through the next, which didn't see
     * it.
     */
    private void goneThroughMissedBlock() {
        Block after = blockAfterMissedOne();
        AllocatedSection as = (after == null || after.getState() != Block.OCCUPIED) ? null
                : getSectionAfter(getSectionAhead(_nextBlock), after);
        if (as == null || as.isInActiveBlockList(after)) {
            return; // its own report is still waiting to be handled
        }
        wentThroughMissedBlock(as, after);
        _enteringUnseen = true;
        try {
            handleBlockStateChange(as, after, Block.OCCUPIED);
        } finally {
            _enteringUnseen = false;
        }
    }

    /**
     * The train has gone through the next Block, not seen to enter it, into the
     * one after it.
     *
     * @param b the Block after the next one, which has gone occupied
     */
    private void wentThroughNextBlock(Block b) {
        _activeTrain.setCurrentBlock(_currentBlock, _nextBlock);
        _previousBlock = _currentBlock;
        _currentBlock = _nextBlock;
        _nextBlock = b;
    }

    // set while the train is taken into a Block it wasn't seen to enter
    private boolean _enteringUnseen = false;
    // the Block the train was last taken into without being seen to enter it, or null
    private Block _enteredUnseen = null;

    /**
     * The Block the train was in has emptied, so take it to have gone on into
     * the next one, which showed occupied already. See
     * {@link #occupiedAheadUnseen()}.
     *
     * @param ahead the train's allocated Section holding the next Block
     */
    private void goneOnInto(AllocatedSection ahead) {
        Block into = _nextBlock;
        warnOccupiedAheadUnseen(into);
        // does nothing unless this is the Section after the current one
        setNewCurrentSection(ahead);
        _enteringUnseen = true;
        try {
            handleBlockStateChange(ahead, into, Block.OCCUPIED);
        } finally {
            _enteringUnseen = false;
        }
    }

    /**
     * A train that turned back standing in three Sections or more is taken to
     * be in the first Block of the second, and has no next Block, until it is
     * seen to enter a Block that was clear. It can leave that Section first,
     * where the next is long enough to hold it: it is in that one then, not
     * lost. Only a train that is running and not stopping is followed so, as
     * in {@link #occupiedAheadUnseen()}.
     *
     * @param left the train's allocated Section holding the Block that emptied
     * @return the Section after it, if it is allocated to the train, and shows
     *         occupied where the train comes into it; otherwise null
     */
    @CheckForNull
    private AllocatedSection standsOnFrom(AllocatedSection left) {
        if (_nextBlock != null || (_previousBlock != null && _previousBlock.getState() == Block.OCCUPIED)
                || left.getSection().getOccupancy() == Section.OCCUPIED
                || isStopping() || !canSpeedBeSetOrChecked() || getTargetSpeed() <= 0.0f) {
            return null;
        }
        AllocatedSection after = getAllocatedSectionForSection(left.getNextSection());
        // the current Section can have moved on already, as the Section emptied
        return after != null && (left.getSection() == _nextSection || after == _currentAllocatedSection)
                && firstBlockOnItsWay(after).getState() == Block.OCCUPIED ? after : null;
    }

    private void goneOnFrom(AllocatedSection left, AllocatedSection after) {
        log.debug("{}: has left Section {}, and is in {}, which it stood in already", _activeTrain.getTrainName(),
                left.getSection().getDisplayName(USERSYS), after.getSection().getDisplayName(USERSYS));
        setNewCurrentSection(left);
        setNewCurrentSection(after);
        _nextBlock = firstBlockOnItsWay(after);
        _enteringUnseen = true;
        try {
            handleBlockStateChange(after, _nextBlock, Block.OCCUPIED);
        } finally {
            _enteringUnseen = false;
        }
    }

    private static Block firstBlockOnItsWay(AllocatedSection as) {
        List<Block> blocks = as.getSection().getBlockList();
        return blocks.get(as.getDirection() == Section.REVERSE ? blocks.size() - 1 : 0);
    }

    private void warnOccupiedAheadUnseen(Block now) {
        log.warn("{}: Block {} showed occupied before the train came to it, from Block {}. The train is taken to be in "
                + "Block {} now.", _activeTrain.getTrainName(), _nextBlock.getDisplayName(USERSYS),
                _currentBlock.getDisplayName(USERSYS), now.getDisplayName(USERSYS));
    }

    /**
     * The head has entered a Block. Where it wasn't seen to, it is some way in
     * by now, as if it had stood in it: a stop to be made in it is made at once,
     * or, where the train reckons its position or stops by distance, from its
     * length into the Block.
     *
     * @param b the Block
     */
    private void noteIfEnteredUnseen(Block b) {
        _enteredUnseen = _enteringUnseen ? b : null;
        if (_enteringUnseen) {
            _stoodIn = b;
        }
    }

    /**
     * @return how far the head had gone into its Block, mm, when it was found to
     *         be in it, where it wasn't seen to enter it: at most the train's
     *         length, as the Block before had just emptied, or the whole Block
     *         if the length isn't known; 0 for a Block it was seen to enter
     */
    private float unseenIntoCurrentBlock() {
        if (_enteredUnseen == null || _enteredUnseen != _currentBlock) {
            return 0.0f;
        }
        float block = getBlockLength(_currentBlock);
        float train = getMaxTrainLengthMM();
        return train > 0.0f ? Math.min(train, block) : block;
    }

    /**
     * support methods
     */
    protected void setEngineDirection() {
        boolean oldFwd = getForward();
        if (_runInReverse) {
            setForward(_activeTrain.isTransitReversed());
        } else {
            setForward(!_activeTrain.isTransitReversed());
        }
        log.debug("[{}]flipping direction was [{}] now [{}]",_activeTrain.getActiveTrainName() ,oldFwd, getForward());
    }

    protected void setEngineDirection(boolean isFwd) {
        boolean oldFwd = getForward();
        setForward(isFwd);
        log.debug("[{}]Force Flipped direction was [{}] now [{}]",_activeTrain.getActiveTrainName() ,oldFwd, getForward());
    }

    protected AllocatedSection getCurrentAllocatedSection() {
        return _currentAllocatedSection;
    }

    protected Block getCurrentBlock() {
        return _currentBlock;
    }

    protected Block getNextBlock() {
        return _nextBlock;
    }

    /*
     * Reverse lookup for allocated section.
     */
    protected AllocatedSection getAllocatedSectionForSection(Section s) {
        for (AllocatedSection allocatedSection : _activeTrain.getAllocatedSectionList()) {
            if (allocatedSection.getSection() == s)
                return allocatedSection;
        }
        return null;
    }

   /*
    * Check for train still has an occupied section.
    */
   protected boolean isTrainLost() {
       if (_lostWhileStopping != null) {
           // for less than half a second yet
           return false;
       }
       // No Occupied sections at all.
       for (AllocatedSection allocatedSection : _activeTrain.getAllocatedSectionList()) {
           if (allocatedSection.getSection().getOccupancy() == Section.OCCUPIED)
               return false;
       }
       return !mayBeSeenAgain();
   }

   /*
    * Check for a block being ahead of _currentBlock
    * returns null if no block..
    */
   protected Block isBlockAhead() {
       // No Occupied sections at all.
       boolean foundSearchFromBlock = false;
       for (AllocatedSection allocatedSection : _activeTrain.getAllocatedSectionList()) {
           Section sec = allocatedSection.getSection();
           log.debug("Section[{}]", sec.getDisplayName());
           if (allocatedSection.getDirection() == Section.FORWARD) {
               for (int ixB = 0; ixB < sec.getNumBlocks(); ixB++) {
                   if ( sec.getBlockBySequenceNumber(ixB) == _nextBlock) {
                       foundSearchFromBlock = true;
                   } else
                   if ( foundSearchFromBlock
                           && sec.getBlockBySequenceNumber(ixB) != null
                           && sec.getBlockBySequenceNumber(ixB).getState() ==  Block.OCCUPIED) {
                       return sec.getBlockBySequenceNumber(ixB);
                   }
               }
           } else {
               for (int ixB = sec.getNumBlocks() -1; ixB >= 0; ixB--) {
                   if ( sec.getBlockBySequenceNumber(ixB) == _nextBlock) {
                       foundSearchFromBlock = true;
                   } else if ( foundSearchFromBlock
                           && sec.getBlockBySequenceNumber(ixB) != null
                           && sec.getBlockBySequenceNumber(ixB).getState() ==  Block.OCCUPIED) {
                       return sec.getBlockBySequenceNumber(ixB);
                   }
               }
           }
       }
       return null;
   }

    protected void allocateAFresh() {
        //Reset initialized flag
        _initialized = false;
        // set direction
        _currentAllocatedSection=null;
        _currentBlock=null;
        setForward(!getRunInReverse());
    }

    private void addAllocatedSection(AllocatedSection as) {
        boolean first = !_initialized;
        addAllocatedSectionInternal(as);
        if (!first) {
            enterIfAlreadyIn(as);
        }
    }

    /**
     * A Section allocated while the train itself is in it, as when it ran on
     * past the end of the Section before, is not entered again: the train is
     * taken to have entered it, and each of its occupied Blocks in turn, as
     * it would have if the Section had been allocated before it got there.
     * Only where train tracking is sure the train alone is in it.
     *
     * @param as the Section just allocated
     */
    private void enterIfAlreadyIn(AllocatedSection as) {
        if (as.getSection() != _nextSection || as.getSection().getOccupancy() != Section.OCCUPIED) {
            return;
        }
        String how = _dispatcher.onlyThisTrain(_activeTrain, as.getSection());
        if (how == null) {
            return;
        }
        log.info("{}: already in Section {} when it was allocated ({}): taken to have entered it",
                _activeTrain.getTrainName(), as.getSection().getDisplayName(USERSYS), how);
        // not handleSectionOccupancyChange: the train's allocated list doesn't hold this Section yet, so that
        // would pass it by, and the train would keep the Section before as its current one
        setNewCurrentSection(as);
        List<Block> blocks = new ArrayList<>(as.getSection().getBlockList());
        if (as.getDirection() == Section.REVERSE) {
            Collections.reverse(blocks);
        }
        for (Block b : blocks) {
            if (b.getState() == Block.OCCUPIED && b == _nextBlock) {
                blockStateChanged(as, b, Block.OCCUPIED); // its head may be some way into it by now
            }
        }
    }

    private void addAllocatedSectionInternal(AllocatedSection as) {
        if (!_initialized) {
            // this is first allocated section, get things started
            _initialized = true;
            _nextSection = as.getSection();
            _activeTrain.setCurrentBlock(_currentBlock, null);
            _currentBlock = _activeTrain.getStartBlock();
            if (as.getSection().containsBlock(_currentBlock)) {
                // starting Block is in this allocated section - find next Block
                setNewCurrentSection(as);
                noteWhereHeadStands(as);
                _nextBlock = getNextBlock(_currentBlock, as);
            } else if (as.getSection().connectsToBlock(_currentBlock)) {
                // starting Block is connected to a Block in this allocated section
                EntryPoint ep = as.getSection().getEntryPointFromBlock(_currentBlock, as.getDirection());
                if (ep != null) {
                    _nextBlock = ep.getBlock();
                } else {
                    log.error("failure to get entry point to Transit from Block {}", _currentBlock.getDisplayName(USERSYS));
                }
            }
            _activeTrain.setNextBlock(_currentBlock, _nextBlock);
            if (_nextBlock != null) {
                // set up new current signal, as this a beginning we allow a signal not at end of block
                // to control the speed.
                setupNewCurrentSignal(as,true);
            }
        }
        // if train is stopping for lack of an allocation, set flag to restart it
        if (!_pausingActive && (_lastAllocatedSection == _currentAllocatedSection)
                && isStopping() && (_activeTrain.getStatus() == ActiveTrain.RUNNING)) {
            _needSetSpeed = true;
        }

        // request next allocation if appropriate--Dispatcher must decide whether to allocate it and when
        if ((!_dispatcher.getAutoAllocate()) && ((_lastAllocatedSection == null)
                || (_lastAllocatedSection.getNextSection() == as.getSection()))) {
            // if AutoAllocate, this is now done in DispatcherFrame.java for all trains
            _lastAllocatedSection = as;
            if (as.getNextSection() != null) {
                Section nSection = as.getNextSection();
                int nextSeq = as.getNextSectionSequence();
                int nextDir = _activeTrain.getAllocationDirectionFromSectionAndSeq(nSection, nextSeq);
                _dispatcher.requestAllocation(_activeTrain, nSection, nextDir, nextSeq, true, null);
            }
        }
    }

    private boolean isStopping() {
        // here add indicator for new stopping methods, if any are added
        return (_stoppingBySensor || _stoppingByBlockOccupancy || _stoppingUsingSpeedProfile);
    }

    private void removeCurrentSignal() {
        if (_conSignalListener != null) {
            _controllingSignal.removePropertyChangeListener(_conSignalListener);
            _conSignalListener = null;
        }
        _controllingSignalPrev = _controllingSignal;
        _controllingSignal = null;
        if (_conSignalMastListener != null) {
            _controllingSignalMast.removePropertyChangeListener(_conSignalMastListener);
            _conSignalMastListener = null;
        }
        _controllingSignalMastPrev = _controllingSignalMast;
        _controllingSignalMast = null;
        _needSetSpeed = false;
    }

    /**
     * checks for a controlling signal
     * @return true if there is one
     */
    protected boolean isCurrentSignal() {
        if (_activeTrain.getSignalType() == DispatcherFrame.SIGNALHEAD)
            return _controllingSignal != null;
        else
            // SignalMast
            return _controllingSignalMast != null;
    }

    /**
     *
     * @param as current section the train is in, can be null
     * @param forceSpeedChange if true, the speed will be set using the signal mast
     *        even if it is not on the immediate block boundary
     */
    protected synchronized void setupNewCurrentSignal(AllocatedSection as, boolean forceSpeedChange) {
        log.trace("setupNewCurrentSignal Called Section[{}] forceSpeedChange[{}]", as != null ? as.getSectionName() : "null",forceSpeedChange);
        removeCurrentSignal();
        if (as == null && _currentAllocatedSection == null) {
            // nothing we can do deferred till later
            return;
        }
        if (_activeTrain.getSignalType() == DispatcherFrame.SIGNALHEAD) {
            SignalHead sh = _lbManager.getFacingSignalHead(_currentBlock, _nextBlock);
            _signalHeadBehindTrain = sh != null && isBehindTrain(sh);
            if (sh != null) {
                Block before = _conSignalProtectedBlock;
                _controllingSignal = sh;
                _conSignalProtectedBlock = _nextBlock;
                if (sh != _controllingSignalPrev || before != _nextBlock) {
                    noteIfAnotherInProtectedBlock();
                }
                sh.addPropertyChangeListener(_conSignalListener = (PropertyChangeEvent e) -> {
                    if (e.getPropertyName().equals("Appearance") || e.getPropertyName().equals("Held")) {
                        // controlling signal has changed appearance, or has been held or released
                        setSpeedBySignal();
                    }
                });
                _activeTrain.setControlingSignal(_controllingSignal, _controllingSignalPrev);
                log.debug("new current signal = {}", sh.getDisplayName(USERSYS));
            } else {
                // Note: null signal head will result when exiting throat-to-throat blocks.
                log.warn("new current signal is null - sometimes OK");
            }
            setSpeedBySignal();
        } else if (_activeTrain.getSignalType() == DispatcherFrame.SIGNALMAST) {
            //SignalMast
            SignalMast sm = null;
            Block cB = _currentBlock;
            Block nB = _nextBlock;
            if (as == null) {
                as = _currentAllocatedSection;
            }
            // get signal mast at current block change, if there is no signal mast we will proceed with no change in speed
            // unless forceSpeedChange is true, such as beginning, resets of transit.
            // previous signal mast speed unless the mast is held.
            boolean weAreAtSpeedChangingMast=forceSpeedChange;
            if ( !forceSpeedChange  && nB != null ) {
                sm  = getFacingStopMast(cB, nB);
                if (sm != null) {weAreAtSpeedChangingMast=true;}
            }

            while (sm == null && nB != null) {
                sm = getFacingStopMast(cB, nB);
                if (sm == null) {
                    cB = nB;
                    nB = getNextBlock(nB, as);
                }
            }
            if (sm != null) {
                Block before = _conSignalProtectedBlock;
                _controllingSignalMast = sm;
                _conSignalProtectedBlock = nB;
                if (sm != _controllingSignalMastPrev || before != nB) {
                    noteIfAnotherInProtectedBlock();
                }
                sm.addPropertyChangeListener(_conSignalMastListener = (PropertyChangeEvent e) -> {
                    if (e.getPropertyName().equals("Aspect") || e.getPropertyName().equals("Held")) {
                        // controlling signal has changed appearance or a hold has been released
                        // even if its a hold we still have to use target speed etc else we override pauses and other stop events.
                        setSpeedBySignal();
                    }
                });
                _activeTrain.setControlingSignal(_controllingSignalMast, _controllingSignalMastPrev);
                log.debug("{}: new current signalmast {}({}) for section {}", _activeTrain.getTrainName(), sm.getDisplayName(USERSYS),
                        sm.getAspect(), as.getSection().getDisplayName(USERSYS));
                if ( weAreAtSpeedChangingMast ) {
                    setSpeedBySignal();
                } else {
                    checkForGhost();
                }
            } else {
                // There is a missing signal mast at a block boundary.
                // If the next block is allocated to this train we can continue.
                // If the train was stopped here we can try and restart it. Either way we use
                // setting setSpeedBySectionsAllocated as a way out of the dilemma.
                log.debug("{}: new current signalmast is null for section {} - sometimes OK", _activeTrain.getTrainName(),
                        as == null ? "Null" : as.getSection().getDisplayName(USERSYS));
                if (_nextBlock == null || ! _activeTrain.getBlockList().contains(_nextBlock) ||  (_autoEngineer != null && _autoEngineer.isStopped())) {
                    log.warn("{}: new current signalmast is null for section {} and next block is not this trains. Temporarily continuing by allocations", _activeTrain.getTrainName(),
                            as == null ? "Null" : as.getSection().getDisplayName(USERSYS));
                    setSpeedBySectionsAllocated();
                }
                checkForGhost();
            }
        } else {
            setSpeedBySignal();
        }
    }

    // true if the train has passed its controlling Signal Head already, on its way into its Block
    private boolean _signalHeadBehindTrain = false;

    /**
     * Whether a Signal Head stands at the way into the train's Block, so that a
     * train in the Block has passed it.
     * <p>
     * The Layout Editor gives a train leaving a turnout for one of its legs the
     * head at the turnout's throat. That is ahead of the train where the track
     * up to the turnout is in the turnout's Block. Where the Block is the
     * turnout alone, the head stands at the Block's boundary, and faces a train
     * coming in there. Crossovers and slips are the same.
     *
     * @param head the head facing a train from its Block to its next Block
     * @return true if the head also faces a train coming into its Block from
     *         one of the other Blocks it joins
     */
    private boolean isBehindTrain(@Nonnull SignalHead head) {
        Block in = _currentBlock;
        LayoutBlock layoutBlock = layoutBlockOf(in);
        if (layoutBlock == null) {
            return false;
        }
        for (Path p : in.getPaths()) {
            Block from = p.getBlock();
            LayoutBlock other = layoutBlockOf(from);
            // a boundary between two panels has no turnout at it
            if (from != _nextBlock && other != null
                    && other.getMaxConnectedPanel() == layoutBlock.getMaxConnectedPanel()
                    && _lbManager.getFacingSignalHead(from, in) == head) {
                return true;
            }
        }
        return false;
    }

    @CheckForNull
    private LayoutBlock layoutBlockOf(@CheckForNull Block b) {
        String name = b == null ? null : b.getUserName();
        return name == null ? null : _lbManager.getByUserName(name);
    }

    /**
     * Get the signal mast a train obeys as it goes from one Block to the next.
     * <p>
     * One whose type has no aspect to stop at, such as a junction indicator set
     * as a signal of its own, can't hold a train and is passed over: the train
     * goes by the next one on its way.
     *
     * @param from the Block the train is in
     * @param to   the Block after it
     * @return the mast, or null if there is none
     */
    @CheckForNull
    private SignalMast getFacingStopMast(Block from, Block to) {
        SignalMast mast = _lbManager.getFacingSignalMast(from, to);
        if (mast != null && mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.DANGER) == null) {
            log.debug("{}: {} has no stop aspect, so it isn't obeyed", _activeTrain.getTrainName(),
                    mast.getDisplayName(USERSYS));
            return null;
        }
        return mast;
    }

    /**
     * Check whether the next Section is allocated to this train ahead of it.
     * <p>
     * A train that runs round and round can have the Section it has just left
     * as its next Section for the new lap. That Section stays allocated
     * behind the train, entered, until its tail has left it and it has been
     * released, so it does not count.
     *
     * @return true if an allocation of the next Section has not yet been
     *         entered by the train
     */
    private boolean isNextSectionAllocatedAhead() {
        if (_nextSection == null) {
            return false;
        }
        for (AllocatedSection a : _activeTrain.getAllocatedSectionList()) {
            if (a.getSection() == _nextSection && !a.getEntered()) {
                return true;
            }
        }
        return false;
    }

    @CheckForNull
    private Block getNextBlock(Block b, AllocatedSection as) {
        // The Section after this one on the route, not _nextSection: that follows the train, and moves on only
        // when the Section change has been handled, which can be after a Block change in the new Section.
        Section next = as.getNextSection();
        if (next != null) {
            EntryPoint ep = as.getSection().getExitPointToSection(next, as.getDirection());
            if ((ep != null) && (ep.getBlock() == b))
                // this block is connected to a block in the next section
                return ep.getFromBlock();
        }
        // this allocated section has multiple blocks _or_ there is no next Section
        // look the block up rather than walk the Section, other threads may be walking it too
        java.util.List<Block> blocks = as.getSection().getBlockList();
        int ix = blocks.indexOf(b);
        if (ix < 0) {
            return null;
        }
        // the direction it is allocated in: the Section may have been released since the Block changed
        ix = (as.getDirection() == Section.REVERSE) ? ix - 1 : ix + 1;
        return (ix >= 0 && ix < blocks.size()) ? blocks.get(ix) : null;
    }

    /**
     * A Section goes occupied: note whether the train can have come into it, as
     * it is in the Section before that on its way. The head of a long train
     * that has turned round, and stands in several, is not followed through
     * them.
     *
     * @param as the allocated Section that has gone occupied
     */
    private void noteIfTrainMayBeIn(AllocatedSection as) {
        boolean mayBeIn = false;
        for (AllocatedSection before : _activeTrain.getAllocatedSectionList()) {
            mayBeIn |= before != as && before.getNextSection() == as.getSection()
                    && before.getSection().getOccupancy() == Section.OCCUPIED
                    && (before.hasHadHead() || before.trainMayBeIn());
        }
        as.setTrainMayBeIn(mayBeIn);
    }

    /**
     * A Section Dispatcher has not had the head of the train in empties. A false
     * detection just ahead of the train looks the same as the train coming in
     * until then: but the train leaves it into the Sections after it, and with
     * a false detection it is still behind.
     *
     * @param as the allocated Section that has emptied
     * @return true if the train has gone through it
     */
    private boolean hasGoneThrough(AllocatedSection as) {
        if (!as.trainMayBeIn()) {
            return false;
        }
        List<AllocatedSection> after = new ArrayList<>();
        AllocatedSection last = as;
        while (last != null) {
            Section next = last.getNextSection();
            last = null;
            for (AllocatedSection a : _activeTrain.getAllocatedSectionList()) {
                // on a circuit the way ends at the train's own tail, allocated before
                if (a.getSection() == next && a.getAllocationNumber() > as.getAllocationNumber() && !after.contains(a)) {
                    last = a;
                }
            }
            if (last != null) {
                if (last.getSection().getOccupancy() == Section.OCCUPIED) {
                    return true;
                }
                after.add(last); // perhaps under the middle of a Head and Tail train
            }
        }
        return false;
    }

    /**
     * A train coming back through Sections it still holds, after reversing,
     * finds them occupied already, by its own tail or by a ghost Block held
     * for it, so their going occupied is never seen. When the Section after
     * them goes occupied, the train has gone through them: make each in turn
     * the current Section first, so the train's current Section keeps up. Left
     * behind, it would be the one the train is told to stop in at the end.
     *
     * @param as the allocated Section that has gone occupied
     */
    private void enteredUnseen(AllocatedSection as) {
        if (_nextSection == null || as.getSection() == _nextSection) {
            return;
        }
        List<AllocatedSection> skipped = new ArrayList<>();
        AllocatedSection next = getAllocatedSectionForSection(_nextSection);
        while (next != null && next != as && !skipped.contains(next)
                && next.getSection().getOccupancy() == Section.OCCUPIED) {
            skipped.add(next);
            if (next.getNextSection() == as.getSection()) {
                if (skipped.size() > 1) {
                    _wentThrough = new WentThrough(_currentAllocatedSection, _previousAllocatedSection, skipped, as);
                }
                for (AllocatedSection s : skipped) {
                    log.debug("{}: Section {} was occupied already as the train came into it",
                            _activeTrain.getTrainName(), s.getSection().getDisplayName(USERSYS));
                    setNewCurrentSection(s);
                }
                return;
            }
            next = getAllocatedSectionForSection(next.getNextSection());
        }
    }

    /** The Sections a train was taken to have gone through at once, as the one after them went occupied. */
    private static final class WentThrough {

        private final AllocatedSection from;
        private final AllocatedSection beforeThat;
        private final List<AllocatedSection> skipped;
        private final AllocatedSection into;

        WentThrough(AllocatedSection from, AllocatedSection beforeThat, List<AllocatedSection> skipped,
                AllocatedSection into) {
            this.from = from;
            this.beforeThat = beforeThat;
            this.skipped = skipped;
            this.into = into;
        }
    }

    private WentThrough _wentThrough = null;

    /**
     * The Section that a train went into through several it stood in empties,
     * and it has left none of those: that was a false detection. The train is
     * taken to be where it was before.
     *
     * @param as the allocated Section that has emptied
     * @return true if the train is not in it
     */
    private boolean backOutOf(AllocatedSection as) {
        WentThrough w = _wentThrough;
        if (w == null || w.into != as || w.from == null || !_activeTrain.isInAllocatedList(w.from)
                || w.from.getSection().getOccupancy() != Section.OCCUPIED
                || w.skipped.stream().anyMatch(a -> a.getSection().getOccupancy() != Section.OCCUPIED)) {
            return false;
        }
        log.debug("{}: has not come into Section {}; it is where it was", _activeTrain.getTrainName(),
                as.getSection().getDisplayName(USERSYS));
        _wentThrough = null;
        w.skipped.forEach(this::removeTransitSectionOf);
        removeTransitSectionOf(as);
        _previousAllocatedSection = w.beforeThat;
        _currentAllocatedSection = w.from;
        _nextSection = w.skipped.get(0).getSection();
        as.reset();
        return true;
    }

    /**
     * The next Section of a train coming back through Sections it still holds
     * empties before it has come into one that was clear: it has gone through
     * it, into the one after. Only where the Section it is taken to be in has
     * been released behind it: on a circuit, a Section ahead that empties is
     * the one its tail has just left.
     *
     * @param as the allocated Section that has emptied
     */
    private void leftUnseen(AllocatedSection as) {
        if (as.getSection() != _nextSection || _currentAllocatedSection == null
                || _activeTrain.isInAllocatedList(_currentAllocatedSection)) {
            return;
        }
        AllocatedSection after = getAllocatedSectionForSection(as.getNextSection());
        if (after != null && after.getSection().getOccupancy() == Section.OCCUPIED) {
            log.debug("{}: has left Section {}, which was occupied already as it came into it",
                    _activeTrain.getTrainName(), as.getSection().getDisplayName(USERSYS));
            setNewCurrentSection(as);
            setNewCurrentSection(after);
        }
    }

    private void setNewCurrentSection(AllocatedSection as) {
        if (as.getSection() == _nextSection) {
            _previousAllocatedSection = _currentAllocatedSection;
            _currentAllocatedSection = as;
            as.setHasHadHead();
            _nextSection = as.getNextSection();
            watchStopSensorOf(as);
            if (_previousAllocatedSection != null
                    && _previousAllocatedSection.getSection().getOccupancy() == Section.UNOCCUPIED) {
                // the Section left showed unoccupied while the head was in it: its actions were kept
                // then, and the train has now left it
                removeTransitSectionOf(_previousAllocatedSection);
            }
            TransitSection ts = as.getTransitSection();
            if (ts != null) {
                _autoTrainAction.addTransitSection(ts);
            }
            // written the long way for readability
            boolean nextSectionExpected = true;
            if (ts != null &&
                    ts.isSafe() &&
                    _activeTrain.getAllocateMethod() == ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS) {
                nextSectionExpected = false;
            } else if (!_activeTrain.isAllocationReversed() &&
                    _activeTrain.getEndBlockSection() == _currentAllocatedSection.getSection()) {
                nextSectionExpected = false;
            } else if (_activeTrain.isAllocationReversed() &&
                    _activeTrain.getStartBlockSectionSequenceNumber() == _currentAllocatedSection.getSequence()) {
                nextSectionExpected = false;
            }
            log.debug("{}:Next Section Expected[{}]",_activeTrain.getActiveTrainName(),  nextSectionExpected);
            // NOw handled in SetSpeedBySignal()
            // check if new next Section exists but is not allocated to this train excepting above circumstances
            //if ( nextSectionExpected &&_nextSection != null && !_activeTrain.isInAllocatedList(_nextSection)) {
            //    // next section is not allocated to this train, must not enter it, even if signal is OK.
            //    log.warn("Stopping train [{}] in section [{}], as next section [{}] is not allocated",
            //            _activeTrain.getActiveTrainName(),_currentAllocatedSection.getSection().getDisplayName(USERSYS),_nextSection.getDisplayName(USERSYS));
            //    stopInCurrentSection(NO_TASK);
            //    _needSetSpeed = false;
            //}
            // see if we need to rescan as entering safe section.
            if (ts != null &&
                    ts.isSafe() &&
                    _activeTrain.getAllocateMethod() == ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS) {
                _dispatcher.queueScanOfAllocationRequests();
            }

        }
    }

    // Criteria for being able to set or get a speed.
    protected boolean canSpeedBeSetOrChecked() {
        if (_pausingActive || getAutoEngineer() == null ||
                ((_activeTrain.getStatus() != ActiveTrain.RUNNING) &&
                        (_activeTrain.getStatus() != ActiveTrain.WAITING)) ||
                !_activeTrain.getStarted() ||
                (_activeTrain.getMode() != ActiveTrain.AUTOMATIC)) {
            log.debug("{}:Train is not currently eligible for settingspeed or checking ghosts",_activeTrain.getActiveTrainName());
            return false;
        }
        return true;
    }

    // called by above or when resuming after stopped action
    protected synchronized void setSpeedBySignal() {
        log.trace("Set Speed by Signal");
        if (!canSpeedBeSetOrChecked()) {
            log.trace("[{}]:cannot set speed.",getActiveTrain().getActiveTrainName());
            return;
        }
        if (_taskWhenGivenBack != NO_TASK) {
            // given back where it ends its trip, or turns: it does so where it stands
            int task = _taskWhenGivenBack;
            _taskWhenGivenBack = NO_TASK;
            startWaitForTrainToStop(task);
            return;
        }

        // only bother to check signal if the next allocation is ours.
        // and the turnouts have been set
        if (checkAllocationsAhead() && checkTurn(getAllocatedSectionAhead())) {
            if (_activeTrain.getSignalType() == DispatcherFrame.SIGNALHEAD
                    && _controllingSignal != null) {
                setSpeedBySignalHead();
            } else if (_activeTrain.getSignalType() == DispatcherFrame.SIGNALMAST
                    && _controllingSignalMast != null) {
                setSpeedBySignalMast();
            } else {
                log.trace("{}:Set Speed by BlocksAllocated",_activeTrain.getActiveTrainName());
                setSpeedBySectionsAllocated();
            }
            checkForGhost();
        } else {
            // This might be the last section....
            if (_currentAllocatedSection != null && _currentAllocatedSection.getNextSection() == null) {
                stopInCurrentSection(END_TRAIN, StopContext.DESTINATION);
            } else {
                // This will stop it.
                stopInCurrentSection(NO_TASK);
                log.debug("{}:Set Stop",_activeTrain.getActiveTrainName());
                waitingOnAllocation = true;  // flag setSpeedBySignal required when another allocation made.
            }
        }
    }

    private void checkForGhost() {
        if (!canSpeedBeSetOrChecked()) {
            log.trace("[{}]:cannot check for ghost.",getActiveTrain().getActiveTrainName());
            return;
        }
        if ((!(getTargetSpeed() == 0.0f || isStopping()) || stopRunsInto(_nextBlock))
                && _nextBlock != null
                && _currentBlock != null
                && isUndetected(_nextBlock)) {
            if (isUndetected(_currentBlock)) {
                log.error("Stopping due to two consecutive no sensor blocks [{}], [{}]",
                        _currentBlock.getDisplayName(), _nextBlock.getDisplayName());
                saveSpeedAndDirection();
                setSpeedImmediate(-1); // Estop
                setSavedStatus(_activeTrain.getStatus());
                _activeTrain.setStatus(ActiveTrain.STOPPED);
            } else if (!GhostHold.isHeld(_nextBlock)) {
                new GhostHold(_nextBlock, _currentBlock, blockAfterGhost(_nextBlock),
                        holdUntilClear(_nextBlock), _activeTrain).start();
            }
        }
    }

    /**
     * Whether a train that is stopping goes on into a Block before it stops,
     * so that a ghost Block there must be held for it as for a train running
     * on: the Block is in the Section the train is stopping in by its speed
     * profile and, where it stops by distance, starts before the place it
     * stops at. Without the ghost Block held, the train runs into it unseen
     * and, once it has left the Block before, is taken to have disappeared
     * and is stopped at once. A train stopping at a stopping sensor is not
     * known to go on into it, as where the sensor is isn't known: a ghost
     * Block held for a train that stops short of it would stay occupied.
     *
     * @param next the Block ahead
     * @return true if the train goes on into it
     */
    private boolean stopRunsInto(@CheckForNull Block next) {
        AllocatedSection as = _currentAllocatedSection;
        if (next == null || as == null || !as.getSection().containsBlock(next) || !_stoppingUsingSpeedProfile) {
            return false;
        }
        if (_distanceStopSection == as) {
            return _distanceStopMm > as.getActualLength() - as.getLengthRemaining(next);
        }
        return true;
    }

    /**
     * Whether Dispatcher drives a Block's occupancy itself: a ghost Block,
     * through its internal sensor, or, with the Dark Blocks option, a Block
     * with no sensor at all.
     *
     * @param b a Block
     * @return true if b is a ghost Block, or a dark Block Dispatcher tracks
     */
    private boolean isUndetected(Block b) {
        if (b.getSensor() == null) {
            return _dispatcher.getUseDarkBlocks();
        }
        return b.getIsGhost();
    }

    /**
     * Whether a ghost Block is held until the train is clear of it. A ghost
     * Block of no length, a join between two turnouts as ghost Blocks were
     * designed for, is cleared when the Block before it empties, as before:
     * the train is past it then. A ghost Block with a length can still have
     * the end of the train on it then, so it is held. A dark Block is always
     * held.
     *
     * @param b a ghost Block, or a dark Block
     * @return true to hold it until the train is clear of it
     */
    private static boolean holdUntilClear(Block b) {
        return b.getSensor() == null || b.getLengthMm() > 0.0f;
    }

    /**
     * The Block a train goes into after a ghost Block, on its route.
     *
     * @param ghost the ghost Block
     * @return the Block after it, or null if not known yet
     */
    @CheckForNull
    private Block blockAfterGhost(Block ghost) {
        for (AllocatedSection as : _activeTrain.getAllocatedSectionList()) {
            if (as.getSection().getBlockList().contains(ghost)) {
                return getNextBlock(ghost, as);
            }
        }
        return null;
    }

    /**
     * The Section after the one the train is in, if it is allocated to it.
     * <p>
     * A long train that has turned round is not followed through the Sections
     * it stood in: its next Section can be one it has been through since, and
     * that was released behind it. Its Block tells then where it is.
     *
     * @return the Section, or null if it is not allocated
     */
    @CheckForNull
    private AllocatedSection getAllocatedSectionAhead() {
        AllocatedSection ahead = getAllocatedSectionForSection(_nextSection);
        if (ahead != null || _nextSection == null) {
            return ahead;
        }
        for (AllocatedSection as : _activeTrain.getAllocatedSectionList()) {
            if (as != _currentAllocatedSection && as.getNextSection() != null
                    && as.getSection().containsBlock(_currentBlock)) {
                return getAllocatedSectionForSection(as.getNextSection());
            }
        }
        return null;
    }

    /*
     * Check at least the next section is allocated
     */
    private boolean checkAllocationsAhead() {
        return getAllocatedSectionAhead() != null;
    }

    /**
     * The Section ahead is allocated to a train that is to stop as the Block
     * behind it empties. If that Block has just emptied, and the train has not
     * been told of it yet, it is given its speed again when it is, in place of
     * stopping, unless the stop has a task to run.
     */
    private void runOnWhenTailClears() {
        WaitForTrainToStop wait = _waitForTrainToStop;
        if (_stoppingByBlockOccupancy && _stoppingBlock != null && _stoppingBlock.getState() == Block.UNOCCUPIED
                && wait != null && wait._task == NO_TASK) {
            _needSetSpeed = true;
        }
    }

    private void setSpeedBySectionsAllocated() {
        if (!canSpeedBeSetOrChecked()) {
            log.trace("[{}]:cannot set speed.",getActiveTrain().getActiveTrainName());
            return;
        }
        runOnWhenTailClears();

        if (_stoppingByBlockOccupancy && !_heldOnItsWay
                && (_stoppingBlock != null && _stoppingBlock.getState() == Block.UNOCCUPIED))
            // we are awaiting a delayed stop
            return;
        int sectionsAhead = 0;
        for (AllocatedSection allocatedSection : _activeTrain.getAllocatedSectionList()) {
            if (!allocatedSection.getEntered()) {
                sectionsAhead++;
            }
        }
        float newSpeed = 0.0f;
        log.debug("[{}:SectionsAhead[{}]",_activeTrain.getActiveTrainName() ,sectionsAhead);
        switch (sectionsAhead) {
            case 0:
                newSpeed = 0.0f;
                break;
            case 1:
                newSpeed = InstanceManager.getDefault(SignalSpeedMap.class)
                .getSpeed("Medium");
                // .getSpeed(_dispatcher.getStoppingSpeedName());
                _activeTrain.setStatus(ActiveTrain.RUNNING);
                break;
            default:
                newSpeed = InstanceManager.getDefault(SignalSpeedMap.class)
                .getSpeed("Normal");
                // .getSpeed(_dispatcher.getStoppingSpeedName());
                _activeTrain.setStatus(ActiveTrain.RUNNING);
        }
        if (_dispatcher.getUseOccupiedTrackSpeed()) {
            newSpeed = getMinSpeedOfOccupiedBlocks(newSpeed);
        }
        // see if needs to slow for next block.
        if (newSpeed > 0 && _nextBlock != null) {
            float speed = getSpeedFromBlock(_nextBlock);
            if (speed < newSpeed) {
                // slow for next block
                newSpeed = speed;
            }
        }
        if (newSpeed > 0) {
            log.trace("setSpeedBySectionsAllocated isStopping[{}]",isStopping());
            tellToRun();
            setTargetSpeed(getThrottleSettingFromSpeed(newSpeed));
        } else {
            waitingOnAllocation = true;
            stopInCurrentSection(NO_TASK);
        }
    }

    // Check for speed of incoming blocks.
    // in and out speed in is throttle percent.
    private float getMinSpeedOfOccupiedBlocks(float speed) {
        if (!_dispatcher.getUseOccupiedTrackSpeed())
            return speed;
        // get slowest speed of any entered and still occupied
        // or entered but not released (HEADONLY / HEADANDTAIL
        float newSpeed = speed;
        for (AllocatedSection asE : _activeTrain.getAllocatedSectionList()) {
            if (asE.getEntered()) {
                for (Block b : asE.getSection().getBlockList()) {
                    if (b.getState() == Block.OCCUPIED
                            || _activeTrain.getTrainDetection() != TrainDetection.TRAINDETECTION_WHOLETRAIN ) {
                        if (getSpeedFromBlock(b) < newSpeed) {
                            newSpeed = getSpeedFromBlock(b);
                        }
                    }
                }
            }
        }
        log.trace("{}: getMinSpeedOfOccupiedBlocks Org Speed [{}] New [{}]",
                _activeTrain.getActiveTrainName(), speed, newSpeed);
        return newSpeed;
    }

    /**
     * Check that all turnouts in a section have finished setting
     * for passage. If not listens on first bad turnout
     * and rechecks when set.
     * @param as Allocated section whose turnouts need to be checked.
     * @return true if no errors else false
     */
    private boolean checkTurn(AllocatedSection as) {
        return checkTurn(as, _dispatcher.getAutoTurnoutsHelper());
    }

    /**
     * Check that all turnouts in a section have finished setting, as
     * {@link #checkTurn(AllocatedSection)}.
     *
     * @param as     Allocated section whose turnouts need to be checked.
     * @param helper the Dispatcher's turnout checker
     * @return true if no errors else false
     */
    // package access for testing
    synchronized boolean checkTurn(AllocatedSection as, AutoTurnouts helper) {
        stopWaitingForTurnout();
        if (as == null || as.getAutoTurnoutsResponse() == null) {
            return true;
        }
        while (true) {
            Turnout to = helper.checkStateAgainstList(as.getAutoTurnoutsResponse());
            if (to == null) {
                return true;
            }
            waitForTurnout(to);
            // it may have finished between the check and the listener being added,
            // and then would not be heard of again
            if (helper.checkStateAgainstList(as.getAutoTurnoutsResponse()) == to) {
                return false;
            }
            stopWaitingForTurnout();
        }
    }

    /**
     * Listen for a turnout the train is waiting for to change. The listener
     * knows its own turnout, so it doesn't depend on fields another thread
     * may have changed by the time it is called.
     *
     * @param to the turnout
     */
    private synchronized void waitForTurnout(Turnout to) {
        PropertyChangeListener listener = new PropertyChangeListener() {
            @Override
            public void propertyChange(PropertyChangeEvent e) {
                turnoutChanged(to, this);
            }
        };
        _turnoutStateNeeded = to;
        _turnoutStateListener = listener;
        to.addPropertyChangeListener("KnownState", listener);
    }

    /**
     * Stop listening for the turnout the train is waiting for, if any.
     */
    private synchronized void stopWaitingForTurnout() {
        if (_turnoutStateNeeded != null && _turnoutStateListener != null) {
            _turnoutStateNeeded.removePropertyChangeListener("KnownState", _turnoutStateListener);
        }
        _turnoutStateNeeded = null;
        _turnoutStateListener = null;
    }

    /**
     * A turnout the train waited for has changed. Only the listener still
     * waited on sets the speed again; one already replaced, or one left from
     * before the train was disposed, just stops listening.
     *
     * @param to       the turnout
     * @param listener the listener that heard the change
     */
    private synchronized void turnoutChanged(Turnout to, PropertyChangeListener listener) {
        if (listener != _turnoutStateListener) {
            to.removePropertyChangeListener("KnownState", listener);
            return;
        }
        stopWaitingForTurnout();
        setSpeedBySignal();
    }

    // package access for testing
    synchronized Turnout getTurnoutWaitedFor() {
        return _turnoutStateNeeded;
    }

    private void setSpeedBySignalMast() {
        // looked at once: as the train enters a Block, another thread changes which signal it goes by
        SignalMast mast = _controllingSignalMast;
        //Set speed using SignalMasts;
        if (mast == null) {
            // temporarily revert to by sections allocated
            setSpeedBySectionsAllocated();
            return;
        }
        String displayedAspect = mast.getAspect();
        if (log.isTraceEnabled()) {
            log.trace("{}: Controlling mast {} ({})", _activeTrain.getTrainName(), mast.getDisplayName(USERSYS), displayedAspect);
            if (_conSignalProtectedBlock == null) {
                log.trace("{}: Protected block is null", _activeTrain.getTrainName());
            } else {
                log.trace("{}: Protected block: {} state: {} speed: {}", _activeTrain.getTrainName(),
                        _conSignalProtectedBlock.getSensor().getDisplayName(USERSYS),
                        (_conSignalProtectedBlock.getSensor().getState() == Block.OCCUPIED ? "OCCUPIED" : "NOT OCCUPIED"),
                        _conSignalProtectedBlock.getBlockSpeed());
            }
        }

        if ((mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.DANGER).equals(displayedAspect))
                || !mast.getLit() || mast.getHeld()) {
            checkForSignalPassedOrStop(mast.getDisplayName(USERSYS), mast);
        } else if (mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.PERMISSIVE) != null
                && mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.PERMISSIVE).equals(displayedAspect)) {
            setTargetSpeedState(RESTRICTED_SPEED);
            _activeTrain.setStatus(ActiveTrain.RUNNING);
        } else {

            //if using signalmasts, set speed to lesser of aspect speed and signalmastlogic speed
            //  (minimum speed on the path to next signal, using turnout and block speeds)
            String aspectSpeedStr = (String) mast.getSignalSystem().getProperty(displayedAspect, "speed");
            log.trace("{}: Signal {} speed {} for aspect {}", _activeTrain.getTrainName(), mast.getDisplayName(USERSYS), aspectSpeedStr, displayedAspect);
            float speed = -1.0f;
            if (aspectSpeedStr != null) {
                try {
                    speed = Float.parseFloat(aspectSpeedStr);
                } catch (NumberFormatException nx) {
                    try {
                        speed = InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(aspectSpeedStr);
                        log.trace("{}: Signal {} speed from map for {} is {}", _activeTrain.getTrainName(), mast.getDisplayName(USERSYS), aspectSpeedStr, speed);
                    } catch (IllegalArgumentException ex) {
                        //Considered Normal if the speed does not appear in the map
                        log.trace("{}: Speed not found {}", _activeTrain.getTrainName(), aspectSpeedStr);
                    }
                }
            }
            int aspectSpeed = (int) speed; //save for debug message

            //get maximum speed for the route between current and next signalmasts
            float smLogicSpeed = -1.0f;
            String smDestinationName = "unknown";
            SignalMastLogic smLogic = InstanceManager.getDefault(SignalMastLogicManager.class).getSignalMastLogic(mast);
            if (smLogic != null) {
                SignalMast smDestination = smLogic.getActiveDestination();
                if (smDestination != null) {
                    smDestinationName = smDestination.getDisplayName(USERSYS);
                    smLogicSpeed = (int) smLogic.getMaximumSpeed(smDestination);
                }
            }

            //use the smaller of aspect speed or route speed
            if (smLogicSpeed > -1.0f && smLogicSpeed < speed) {
                speed = smLogicSpeed;
            }

            log.debug("{}: {}({}) {}({}), Dest: {}, path max: {}",
                    _activeTrain.getTrainName(),
                    mast.getDisplayName(USERSYS), displayedAspect, aspectSpeedStr, aspectSpeed,
                    smDestinationName, (int) smLogicSpeed);
            // Adjust for occupied blocks.
            if (_dispatcher.getUseOccupiedTrackSpeed()) {
                speed = getMinSpeedOfOccupiedBlocks(speed);
            }
            if (speed > -1.0f) {
                /* We should work on the basis that the speed required in the current block/section is governed by the signalmast
                 that we have passed and not the one we are approaching when we are accelerating.
                 However when we are decelerating we should be aiming to meet the speed required by the approaching signalmast
                 whether that is to slow down or come to a complete stand still.
                 */
                if (prevSpeed == -1 || speed < prevSpeed) {
                    log.debug("{}: Signal {} setting speed to {} for next", _activeTrain.getTrainName(),
                            mast.getDisplayName(USERSYS), speed);
                    setTargetSpeedValue(speed);
                } else {
                    log.debug("{}: Signal {} setting speed to {} for previous", _activeTrain.getTrainName(),
                            mast.getDisplayName(USERSYS), speed);
                    setTargetSpeedValue(prevSpeed);
                }
                prevSpeed = speed;
                _activeTrain.setStatus(ActiveTrain.RUNNING);

            } else {
                log.warn("{}: No specific speeds found so will use the default", _activeTrain.getTrainName());
                setTargetSpeedState(NORMAL_SPEED);
                _activeTrain.setStatus(ActiveTrain.RUNNING);
            }
        }
    }

    private void setSpeedBySignalHead() {
        // looked at once: as the train enters a Block, another thread changes which signal it goes by
        SignalHead signal = _controllingSignal;
        if (signal == null) {
            return; // its speed is set again once it has its next signal
        }
        // a held signal always stop
        if (signal.getAppearance() == SignalHead.HELD) {
            // Held - Stop
            stopInCurrentSection(NO_TASK, StopContext.SIGNAL);
            return;
        }
        if (signal.getHeld()) {
            // whatever it shows: only a head with logic goes to stop as it is held
            checkForSignalPassedOrStop(signal.getDisplayName(USERSYS), null);
            return;
        }

        if (useSpeedProfile) {
            // find speed from signal.
            // find speed from block
            // use least
            float blockSpeed = getSpeedFromBlock(_conSignalProtectedBlock);

            float signalSpeed;
            String signalSpeedName;
            String displayedAspect = signal.getAppearanceName();
            try {
                signalSpeedName =
                        InstanceManager.getDefault(SignalSpeedMap.class).getAppearanceSpeed(displayedAspect);
                signalSpeed = InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(signalSpeedName);
            } catch (Throwable ex) { // if _anything_ goes wrong, contain it
                signalSpeed = -1.0f;
                log.warn("{}: Block {} AppearanceSpeed {} not found in SignalSpeedMap",
                        _activeTrain.getTrainName(), _conSignalProtectedBlock.getDisplayName(USERSYS), displayedAspect);
            }
            float useSpeed;
            if (blockSpeed < signalSpeed) {
                useSpeed = blockSpeed;
            } else {
                useSpeed = signalSpeed;
            }

            log.trace("BlockSpeed[{}] SignalSpeed[{}]", blockSpeed, signalSpeed);
            if (useSpeed < 0.01f) {
                checkForSignalPassedOrStop(signal.getDisplayName(USERSYS), null);
            } else {
                setTargetSpeedByProfile(useSpeed,_stopBySpeedProfileAdjust,true);
            }
        } else {
            switch (signal.getAppearance()) {
                case SignalHead.DARK:
                case SignalHead.RED:
                case SignalHead.FLASHRED:
                    // May get here from signal changing before Block knows it is occupied, so must
                    //      check Block occupancy sensor, which must change before signal.
                    // check to to see if its allocated to us!!!
                    //      check Block occupancy sensor if it is in an allocated block, which must change before signal
                    // If the train has no _currentAllocatedSection it is in a first block outside transit.
                    checkForSignalPassedOrStop(signal.getDisplayName(USERSYS), null);
                    break;
                case SignalHead.YELLOW:
                case SignalHead.FLASHYELLOW:
                    setTargetSpeedState(SLOW_SPEED);
                    _activeTrain.setStatus(ActiveTrain.RUNNING);
                    break;
                case SignalHead.GREEN:
                case SignalHead.FLASHGREEN:
                    setTargetSpeedState(NORMAL_SPEED);
                    _activeTrain.setStatus(ActiveTrain.RUNNING);
                    break;
                case SignalHead.LUNAR:
                case SignalHead.FLASHLUNAR:
                    setTargetSpeedState(RESTRICTED_SPEED);
                    _activeTrain.setStatus(ActiveTrain.RUNNING);
                    break;
                default:
                    log.warn("Signal Head[{}] has invalid Appearence - using stop",signal.getAppearance());
                    stopInCurrentSection(NO_TASK, StopContext.SIGNAL);
            }

        }
    }

    /**
     * Check to see if a stop is really required, or if this is the
     * signal head that was just passed, in which case ignore as the signal goes red before a
     * new signal exists.
     *
     * @param displayName name of signal for debug messages.
     * @param mast        the Signal Mast stopped for, or null for a Signal Head
     */
    private void checkForSignalPassedOrStop(String displayName, @CheckForNull SignalMast mast) {
        // if current section is null we are in a pre transit block.
        if (_currentAllocatedSection != null) {
            if (mast == null && _signalHeadBehindTrain && _conSignalProtectedBlock != null
                    && _conSignalProtectedBlock.getState() != Block.OCCUPIED) {
                // it is at stop for the train itself, as its logic watches the Block the train is in
                log.debug("{}: signal [{}] is behind the train, in Block {}, so ignore.", _activeTrain.getTrainName(),
                        displayName, _currentBlock.getDisplayName(USERSYS));
                if (isStopping() || _autoEngineer.isStopped()) {
                    // it was waiting for its next Section or a turnout, and has them now
                    setSpeedBySectionsAllocated();
                }
                return;
            }
            Section next = (_nextSection != null && _activeTrain.isInAllocatedList(_nextSection)) ? _nextSection : null;
            if (!_anotherInProtectedBlock
                    && hasJustPassed(_conSignalProtectedBlock, _activeTrain.getAllocatedSectionList(), next)) {
                // Train has just passed this signal - ignore this signal
                log.debug("{}: _conSignalProtectedBlock [{}] for signal [{}] is the block just past so ignore.", _activeTrain.getTrainName(),
                        _conSignalProtectedBlock.getDisplayName(USERSYS), displayName);
            } else {
                log.debug("{}: stopping for signal [{}] ", _activeTrain.getTrainName(),
                        displayName);
                stopInCurrentSection(NO_TASK, mast);
            }
        }
    }

    // true while something other than this train is in the Block the controlling signal protects: it was there
    // before the signal became this train's, and has been since
    private volatile boolean _anotherInProtectedBlock = false;
    private Block _anotherInBlock = null;
    private final PropertyChangeListener _anotherLeftListener = (PropertyChangeEvent e) -> {
        if (Block.PROPERTY_STATE.equals(e.getPropertyName()) && !Integer.valueOf(Block.OCCUPIED).equals(e.getNewValue())) {
            _anotherInProtectedBlock = false;
        }
    };

    /**
     * The train has come to a new controlling signal: note whether the Block
     * the signal protects is occupied already, by something other than the
     * train. The signal showing stop is then for the train, not the signal
     * going to stop behind it as it passes.
     */
    private synchronized void noteIfAnotherInProtectedBlock() {
        stopWatchingProtectedBlock();
        Block b = _conSignalProtectedBlock;
        if (b == null) {
            return;
        }
        // first the listener, so that nothing leaving meanwhile is missed
        b.addPropertyChangeListener(_anotherLeftListener);
        _anotherInBlock = b;
        _anotherInProtectedBlock = isAnotherIn(b);
        if (b.getState() != Block.OCCUPIED) {
            _anotherInProtectedBlock = false;
        }
        if (_anotherInProtectedBlock) {
            log.info("{}: something else is in Block {}, beyond its next signal", _activeTrain.getTrainName(),
                    b.getDisplayName(USERSYS));
        }
    }

    private synchronized void stopWatchingProtectedBlock() {
        if (_anotherInBlock != null) {
            _anotherInBlock.removePropertyChangeListener(_anotherLeftListener);
            _anotherInBlock = null;
        }
        _anotherInProtectedBlock = false;
    }

    /**
     * @param b a Block ahead of the train
     * @return true if it is occupied, and not by this train: a ghost Block held
     *         for the train, one the train is going into, its change still to be
     *         handled, or one it is known to stand in already
     */
    private boolean isAnotherIn(@Nonnull Block b) {
        if (b.getState() != Block.OCCUPIED || GhostHold.isHeld(b)) {
            return false;
        }
        AllocatedSection as = allocatedSectionHolding(b);
        // in a Section not allocated to the train, it can't be the train's own
        return as == null || (!as.isInActiveBlockList(b)
                && _dispatcher.onlyThisTrain(_activeTrain, as.getSection()) == null);
    }

    /**
     * @return the Block beyond the train's signal, where the signal holds the
     *         train because something else was there first; otherwise null
     */
    @CheckForNull
    protected synchronized Block getBlockHeldByAnother() {
        return _anotherInProtectedBlock ? _conSignalProtectedBlock : null;
    }

    /**
     * The train's operator says that only the train is in the Block beyond its
     * signal: it ran on past the signal as it stopped, and its own front keeps
     * the Block occupied. Take it to have gone in, so that it can go on.
     *
     * @param b the Block, from {@link #getBlockHeldByAnother()}
     */
    protected void setInNextBlock(@Nonnull Block b) {
        AllocatedSection as;
        synchronized (this) {
            if (!_anotherInProtectedBlock || b != _conSignalProtectedBlock || b != _nextBlock) {
                return;
            }
            as = allocatedSectionHolding(b);
            stopWatchingProtectedBlock();
        }
        if (as != null) {
            takeAsEntered(as, b);
        }
    }

    @CheckForNull
    private AllocatedSection allocatedSectionHolding(@Nonnull Block b) {
        for (AllocatedSection as : _activeTrain.getAllocatedSectionList()) {
            if (as.getSection().containsBlock(b)) {
                return as;
            }
        }
        return null;
    }

    private void takeAsEntered(AllocatedSection as, Block b) {
        if (_activeTrain.isInAllocatedList(as)) {
            if (as.getSection() == _nextSection) {
                setNewCurrentSection(as);
            }
            _activeTrain.queueBlockStateChange(() -> {
                if (!_activeTrain.isTerminating()) {
                    handleBlockStateChange(as, b, Block.OCCUPIED);
                }
            });
        }
    }

    /**
     * Check whether a train has just passed the signal protecting a Block, so
     * that the signal showing stop behind the train is to be ignored.
     * <p>
     * The signal shows stop as soon as the train enters the Block. That can be
     * before the train's own handling of its entry has moved it on to the next
     * signal, so the entry may still be waiting to be handled, or being
     * handled, when the signal changes.
     *
     * @param protectedBlock    the Block the signal protects
     * @param allocatedSections the train's Allocated Sections
     * @param nextSection       the train's next Section, if it is allocated to
     *                          the train, or null
     * @return true if the Block is occupied, and a change to it is on its way
     *         to one of the train's Sections, waiting to be handled there or
     *         being handled, or it is in the next Section
     */
    static boolean hasJustPassed(Block protectedBlock, List<AllocatedSection> allocatedSections, Section nextSection) {
        if (protectedBlock == null || protectedBlock.getSensor() == null
                || protectedBlock.getSensor().getState() != Block.OCCUPIED) {
            return false;
        }
        for (AllocatedSection as : allocatedSections) {
            // in this order: told in between, the Section has it in its active Block list
            if (as.isYetToSeeOccupied(protectedBlock) || as.isInActiveBlockList(protectedBlock)) {
                return true;
            }
        }
        return nextSection != null && nextSection.containsBlock(protectedBlock);
    }

    protected float getSpeedFromBlock(Block block) {
        String blockSpeedName = block.getBlockSpeed();
        if (blockSpeedName.contains("Global")) {
            blockSpeedName = InstanceManager.getDefault(BlockManager.class).getDefaultSpeed();
        }
        float blockSpeed = -1.0f;
        if (!blockSpeedName.isEmpty()) {
            try {
                blockSpeed = Float.parseFloat(blockSpeedName);
            } catch (NumberFormatException nx) {
                try {
                    blockSpeed = InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(blockSpeedName);
                    log.debug("{} {}: block speed from map for {} is {}",
                            _activeTrain.getTrainName(), block.getDisplayName(USERSYS), blockSpeedName,
                            blockSpeed);
                } catch (Throwable ex) { // if _anything_ goes wrong, contain it
                    //Considered Normal if the speed does not appear in the map
                    log.warn("{}: Block {} Speed {} not found in SignalSpeedMap",
                            _activeTrain.getTrainName(), block.getDisplayName(USERSYS), blockSpeed);
                }
            }
        }
        return blockSpeed;
    }

    float prevSpeed = -1.0f;

    // called to cancel a stopping action that is in progress
    private synchronized void cancelStopInCurrentSection() {
        log.trace("[{}]:Cancel Stopping", _activeTrain.getTrainName());
        // Cancel any pending or in-progress stop-by-distance / profile-based stopping schedules.
        // If conditions improve (signal clears or allocations become available), we must be able to cancel
        // the stopping sequence and resume running.
        // the stop tasks are for this stop only, not for wherever the train next stops
        WaitForTrainToStop wait = _waitForTrainToStop;
        _waitForTrainToStop = null;
        if (wait != null && wait._task != NO_TASK) {
            log.warn("{}: stop cancelled before the train stopped, task[{}] not run",
                    _activeTrain.getTrainName(), wait._task);
        }
        if (re != null && re.getSpeedProfile() != null) {
            try {
                re.getSpeedProfile().cancelSpeedChange();
            } catch (RuntimeException ex) {
                log.warn("{}: cancelSpeedChange failed while cancelling stop", _activeTrain.getTrainName(), ex);
            }
        }

        _ghostStoodClearOf = null;
        cancelStoppingBySensor();
        _stoppingByBlockOccupancy = false;
        _stoppingBlock = null;
        _needSetSpeed = false; // it was for this stop
        _stoppingUsingSpeedProfile = false;
        _heldOnItsWay = false;
        forgetStopByDistance();
        if (_autoEngineer != null) {
            _autoEngineer.slowToStop(false);
        }
    }

    private enum StopContext {
        DESTINATION,
        SIGNAL,
        OTHER
    }

    private synchronized void stopInCurrentSection(int task) {
        stopInCurrentSection(task, StopContext.OTHER);
    }

    /**
     * Stop for a Signal Mast, or for a Signal Head if the mast is null.
     *
     * @param task the task to run once the train has stopped
     * @param mast the Signal Mast, or null
     */
    private synchronized void stopInCurrentSection(int task, @CheckForNull SignalMast mast) {
        if (mast == null) {
            stopInCurrentSection(task, StopContext.OTHER);
            return;
        }
        if (!_heldOnItsWay && nearerStopShortOfMast(mast)) {
            return;
        }
        _stopForMast = mast;
        try {
            stopInCurrentSection(task, StopContext.SIGNAL);
        } finally {
            _stopForMast = null;
        }
    }

    // the Signal Mast being stopped for, while the stop is planned
    private SignalMast _stopForMast = null;

    /**
     * A train already stopping by distance in the current Section, further on
     * than a Signal Mast it must now stop short of, stops short of the mast
     * instead.
     *
     * @param mast the Signal Mast
     * @return true if the stop was moved back
     */
    private boolean nearerStopShortOfMast(@Nonnull SignalMast mast) {
        if (!_stoppingUsingSpeedProfile || _currentAllocatedSection == null
                || _distanceStopSection != _currentAllocatedSection) {
            return false;
        }
        float shortOfMastMm = stopShortOfMastMm(mast, _currentAllocatedSection, _conSignalProtectedBlock);
        if (shortOfMastMm < 0.0f || shortOfMastMm >= _distanceStopMm) {
            return false;
        }
        log.debug("{}: already stopping {}mm into Section {}; now {}mm, short of Signal Mast {}",
                _activeTrain.getTrainName(), _distanceStopMm,
                _currentAllocatedSection.getSection().getDisplayName(USERSYS), shortOfMastMm,
                mast.getDisplayName(USERSYS));
        _distanceStopMm = shortOfMastMm;
        _distanceStopToMinimum = false;
        float headMm = furthestIntoBlock() + ((_currentBlock == null) ? 0.0f : Math.max(0.0f,
                _currentAllocatedSection.getActualLength() - _currentAllocatedSection.getLengthRemaining(_currentBlock)));
        replanFromHead(_currentAllocatedSection, headMm, "stopping for Signal Mast " + mast.getDisplayName(USERSYS));
        return true;
    }

    /**
     * Stop by distance, if the train has a speed profile for its direction of
     * travel and there is a distance to stop at. Where the train ends its
     * trip, that is its own stop distance if it has one; otherwise, and at
     * every other stop, it is the current Section's stop point for the
     * direction of travel. The distance is measured from the start of the
     * current Section, or from where the tail will be if the train's stop
     * distance refers to the tail; the part of it the train has covered, the
     * Section's Blocks behind the Block its head is in, is taken off. Each
     * fix on the way, the head entering a Block of the Section or, where the
     * tail is detected, the tail leaving a Block, corrects that.
     * <ul>
     * <li>With a stopping sensor in use, the train slows over the distance to
     * its minimum reliable operating speed, and keeps that speed until the
     * sensor goes active. A {@link StopBackstop} guards against the sensor
     * failing.</li>
     * <li>Without one, it slows to a stop at the distance.</li>
     * </ul>
     * Where the train is stopping for a Signal Mast that has a distance to
     * stop short of it ({@link SignalMastStopShort}), it stops that far short
     * of the mast instead, if that is nearer than the Section's stop point or
     * the Section has none, and no stopping sensor is used. The mast is taken
     * to be at the start of the Block it protects, or at the end of the
     * Section if that Block is beyond it.
     *
     * @param task        the task to run once the train has stopped
     * @param destination true if the train is ending its trip here
     * @return true if the stop is planned; false if the train cannot stop by
     *         distance, and stops in the usual way
     */
    private boolean planStopByDistance(int task, boolean destination) {
        if (re == null || re.getSpeedProfile() == null || _autoEngineer == null) {
            return false;
        }
        RosterSpeedProfile profile = re.getSpeedProfile();
        if (!(_autoEngineer.getIsForward() ? profile.hasForwardSpeeds() : profile.hasReverseSpeeds())) {
            return false;
        }
        Section section = _currentAllocatedSection.getSection();
        Sensor stopSensor = (section.getState() == Section.FORWARD)
                ? section.getForwardStoppingSensor()
                : section.getReverseStoppingSensor();
        // the override may have changed while running
        _useStopSensor = _activeTrain.getUseStopSensor();
        if (!_useStopSensor) {
            stopSensor = null;
        }

        float distanceMm;
        boolean fromTail = destination && _stopByDistanceMm > 0.0f && _stopByDistanceRefTail;
        if (destination && _stopByDistanceMm > 0.0f) {
            distanceMm = _stopByDistanceMm + (_stopByDistanceRefTail ? getMaxTrainLengthMM() : 0.0f);
        } else {
            distanceMm = section.getStopPointMm(section.getState() == Section.FORWARD ? Section.FORWARD : Section.REVERSE);
            float shortOfMastMm = (destination || _stopForMast == null) ? -1.0f : stopShortOfMastMm(_stopForMast, _currentAllocatedSection, _conSignalProtectedBlock);
            if (shortOfMastMm >= 0.0f && (distanceMm <= 0.0f || shortOfMastMm < distanceMm)) {
                log.debug("{}: stopping {}mm into Section {}, short of Signal Mast {}", _activeTrain.getTrainName(),
                        shortOfMastMm, section.getDisplayName(USERSYS), _stopForMast.getDisplayName(USERSYS));
                distanceMm = shortOfMastMm;
                stopSensor = null;
            } else if (distanceMm <= 0.0f) {
                distanceMm = stopBySpeedProfileAsDistanceMm(stopSensor);
                if (distanceMm <= 0.0f) {
                    return false;
                }
            }
        }
        float sectionLength = _currentAllocatedSection.getActualLength();
        if (sectionLength > 0.0f && distanceMm > sectionLength) {
            // do not plan to stop beyond the Section, into the next one or a train ahead
            log.warn("{}: stop-by-distance {}mm exceeds section length {}mm; clamping to section length.",
                    _activeTrain.getTrainName(), distanceMm, sectionLength);
            distanceMm = sectionLength;
        }
        // the Blocks of the Section behind the one the head is in, and how far it is into that
        float covered = (_currentBlock == null) ? 0.0f
                : Math.max(0.0f, sectionLength - _currentAllocatedSection.getLengthRemaining(_currentBlock));
        covered += furthestIntoBlock();
        logTrainTrackingsFigure();
        if (_currentBlock != null && !isUndetected(_currentBlock)) {
            // and at least as far as it has run on, where JMRI was late to deal with its entering that Block
            float ranOn = ranOnWhileJmriWasLate(_currentBlock);
            if (ranOn > 0.0f) {
                covered = Math.max(covered,
                        sectionLength - _currentAllocatedSection.getLengthRemaining(_currentBlock) + ranOn);
            }
        }
        float remainingMm = Math.max(0.0f, distanceMm - covered);
        log.debug("{}: stop by distance {}mm, {}mm still to go, then {}", _activeTrain.getTrainName(),
                distanceMm, remainingMm, stopSensor == null ? "stop" : "stop at sensor " + stopSensor.getDisplayName(USERSYS));

        cancelStopInCurrentSection();
        if (_goesOnToStop && (stopSensor == null ? remainingMm > 0.0f : !isReached(stopSensor))) {
            setDecreasedSpeedBeforeStop();
        }
        if (stopSensor != null) {
            _stoppingUsingSpeedProfile = true;
            rememberStopByDistance(distanceMm, true, fromTail);
            slowOverRestOfStop(remainingMm, true);
            armStopSensor(stopSensor, true);
        } else if (remainingMm <= 0.0f) {
            setStopNow();
        } else {
            _stoppingUsingSpeedProfile = true;
            rememberStopByDistance(distanceMm, false, fromTail);
            slowOverRestOfStop(remainingMm, false);
        }
        startWaitForTrainToStop(task);
        return true;
    }

    /**
     * Where a stop by speed profile to the end of the Section would stop the
     * train, as a distance from the start of the Section, so that with
     * Reckon Position in Block it is planned as a stop by distance: each fix
     * (the head entering a Block, the tail leaving one) then plans the rest of
     * the stop again from where the train is, as for a Section's stop point.
     * The place is the one the stop by speed profile slows to: the length
     * left from the start of the Block the head is in, times the Stop by
     * Speed Profile percentage, less the distance the train runs at its speed
     * in the Stop by Speed Profile Response Time and the speed profile's
     * overrun time, as a stop by speed profile allows for them.
     *
     * @param stopSensor the Section's stopping sensor the train uses, or null
     * @return the distance, mm; 0 or less where the train stops by speed
     *         profile as before: Reckon Position in Block off, not stopping by
     *         speed profile, a stopping sensor in use, or no lengths
     */
    private float stopBySpeedProfileAsDistanceMm(@CheckForNull Sensor stopSensor) {
        if (!_reckonInBlock || !useSpeedProfile || !_stopBySpeedProfile || stopSensor != null
                || _currentBlock == null) {
            return -1.0f;
        }
        float sectionLength = _currentAllocatedSection.getActualLength();
        float remaining = _currentAllocatedSection.getLengthRemaining(_currentBlock);
        if (sectionLength <= 0.0f || remaining <= 0.0f) {
            return -1.0f;
        }
        float distanceMm = sectionLength - remaining + remaining * _stopBySpeedProfileAdjust;
        DccThrottle throttle = _throttle;
        if (throttle != null && re != null && re.getSpeedProfile() != null) {
            RosterSpeedProfile profile = re.getSpeedProfile();
            boolean forward = throttle.getIsForward();
            float responseMs = _dispatcher.getStopResponseTime()
                    + (forward ? profile.getOverRunTimeForward() : profile.getOverRunTimeReverse());
            distanceMm -= profile.getSpeed(throttle.getSpeedSetting(), forward) * responseMs / 1000.0f;
        }
        log.debug("{}: stop by speed profile {}mm into Section {}, planned as a stop by distance",
                _activeTrain.getTrainName(), distanceMm, _currentAllocatedSection.getSection().getDisplayName(USERSYS));
        return distanceMm;
    }

    /**
     * Find where to stop short of a Signal Mast.
     *
     * @param mast           the Signal Mast
     * @param as             the Allocated Section the train stops in
     * @param protectedBlock the Block the mast protects; null, or a Block not
     *                       in the Section, if the mast is at its end or
     *                       beyond
     * @return the distance from the start of the Section, or -1 if the mast
     *         has no distance to stop short of it, or a Block of the Section
     *         has no length
     */
    static float stopShortOfMastMm(@Nonnull SignalMast mast, @Nonnull AllocatedSection as,
            @CheckForNull Block protectedBlock) {
        Float shortBy = SignalMastStopShort.get(mast);
        if (shortBy == null) {
            return -1.0f;
        }
        Section section = as.getSection();
        for (Block b : section.getBlockList()) {
            if (b.getLengthMm() <= 0.0f) {
                log.debug("Block {} has no length, so a train stops for Signal Mast {} as usual",
                        b.getDisplayName(USERSYS), mast.getDisplayName(USERSYS));
                return -1.0f;
            }
        }
        float sectionLength = as.getActualLength();
        float mastMm = (protectedBlock != null && section.containsBlock(protectedBlock))
                ? sectionLength - as.getLengthRemaining(protectedBlock)
                : sectionLength;
        return Math.max(0.0f, mastMm - shortBy);
    }

    private void rememberStopByDistance(float distanceMm, boolean toMinimum, boolean fromTail) {
        _distanceStopFromTail = fromTail;
        _distanceStopSection = _currentAllocatedSection;
        _distanceStopMm = distanceMm;
        _distanceStopToMinimum = toMinimum;
    }

    private void forgetStopByDistance() {
        _distanceStopFromTail = false;
        _distanceStopSection = null;
        _distanceStopMm = 0.0f;
        _distanceStopToMinimum = false;
        _stopPlaceAhead = false;
        _approachHasSpeed = false;
        _approachRunsAt = 0.0f;
        _approachWait++;
    }

    /**
     * The head has entered a Block of the Section the train is stopping in by
     * distance: plan the rest of the stop from the start of that Block.
     *
     * @param as the Allocated Section holding the Block
     * @param b  the Block
     */
    private void headFixForStopByDistance(AllocatedSection as, Block b) {
        if (as != _distanceStopSection || !_stoppingUsingSpeedProfile) {
            return;
        }
        float headMm = Math.max(0.0f, as.getActualLength() - as.getLengthRemaining(b)) + ranOnWhileJmriWasLate(b);
        if (isUndetected(b)) {
            // not a fix: Dispatcher set the Block occupied as the head entered the Block before it
            Float tracked = trackedHeadMm(as);
            if (tracked == null) {
                log.debug("{}: head taken into {} as it entered the Block before: not a fix", _activeTrain.getTrainName(),
                        b.getDisplayName(USERSYS));
                return;
            }
            headMm = tracked;
        }
        replanFromHead(as, headMm, "head entered " + b.getDisplayName(USERSYS));
    }

    /**
     * A Block of the train's has gone unoccupied while it is stopping by
     * distance. Where the train's tail is detected and no Block behind this
     * one is occupied, the tail has just left it, so the head is the train's
     * length beyond the far end of the Block: plan the rest of the stop from
     * there, if that is in the Block the head is in.
     *
     * @param as the Allocated Section holding the Block
     * @param b  the Block
     */
    private void tailFixForStopByDistance(AllocatedSection as, Block b) {
        AllocatedSection stopping = _distanceStopSection;
        if (stopping == null || !(_stoppingUsingSpeedProfile || _stopPlaceAhead) || _currentBlock == null
                || _activeTrain.getTrainDetection() == TrainDetection.TRAINDETECTION_HEADONLY) {
            return;
        }
        float trainMm = getMaxTrainLengthMM();
        List<AllocatedSection> sections = withSectionJustLeft(as, _activeTrain.getAllocatedSectionList());
        if (trainMm <= 0.0f || hasOccupiedBlockBehind(b, sections)) {
            return;
        }
        if (!isGoodTailFix(b, !note(_tailHasLeft, as, b), farEndFromSectionStart(b, stopping, sections), stopping)) {
            // its detector lost the train before, or showed it again since: the tail may have left long ago
            log.debug("{}: tail was seen to leave {} before: not used as a fix", _activeTrain.getTrainName(),
                    b.getDisplayName(USERSYS));
            return;
        }
        Float farEndMm = farEndFromSectionStart(b, stopping, sections);
        if (farEndMm == null) {
            return;
        }
        float ranOnMm = ranOnSinceTailLeft(b);
        float headMm = farEndMm + trainMm + ranOnMm;
        // the head must be in the Block the head detector says it is in
        Float blockStartMm = startFromSectionStart(stopping, _currentBlock);
        if (blockStartMm == null || headMm < blockStartMm || headMm > blockStartMm + getBlockLength(_currentBlock)) {
            log.debug("{}: tail left {}, head would be {}mm into Section {}, not in {}: not used as a fix",
                    _activeTrain.getTrainName(), b.getDisplayName(USERSYS), headMm,
                    stopping.getSection().getDisplayName(USERSYS), _currentBlock.getDisplayName(USERSYS));
            return;
        }
        replanStopByDistance(stopping, headMm, ranOnMm, "tail left " + b.getDisplayName(USERSYS));
    }

    // how far ahead of where train tracking had it each tail fix put the head, mm
    private final Map<Block, Double> _tailFixAheadMm = new ConcurrentHashMap<>();

    /**
     * Whether to go by a Block emptying as the tail leaving it. The first time,
     * yes. After that only if train tracking had the tail still to go some way
     * to leave it then, and it was empty for no longer than a detector loses a
     * train for a moment: it was lost that time, and leaves now.
     *
     * @param b             the Block that emptied
     * @param emptiedBefore whether it had been seen to empty before
     * @param farEndMm      how far its far end is from the start of the Section
     *                      the train is stopping in, or null
     * @param stopping      that Section
     */
    private boolean isGoodTailFix(Block b, boolean emptiedBefore, @CheckForNull Float farEndMm,
            @Nonnull AllocatedSection stopping) {
        if (emptiedBefore) {
            Double ahead = _tailFixAheadMm.remove(b);
            return ahead != null && ahead > TAIL_FIX_SLACK_MM
                    && _emptyForMs.getOrDefault(b, Long.MAX_VALUE) < LOSS_ALLOWED_MS;
        }
        TrainHeadPosition tracked = _trackedHead;
        TrainPositionEstimate estimate = tracked == null ? null : tracked.estimate(System.nanoTime());
        Block head = _currentBlock;
        if (estimate == null || farEndMm == null || estimate.getBlock() != head
                || !stopping.getSection().containsBlock(head)) {
            _tailFixAheadMm.remove(b);
        } else {
            float blockStartMm = stopping.getActualLength() - stopping.getLengthRemaining(head);
            _tailFixAheadMm.put(b, farEndMm + getMaxTrainLengthMM() - blockStartMm - estimate.getBestMm());
        }
        return true;
    }

    /**
     * Stop where the train turns round or starts again. It may do so as soon
     * as the stop is asked for, on another thread: not before its next Block
     * is set, which would then be the one in its new direction.
     *
     * @param task what to do once it has stopped
     * @param as   the Allocated Section the head has come into
     * @param b    the Block the head has come into
     */
    private void stopAtRouteEnd(int task, AllocatedSection as, Block b) {
        Block current;
        Block next;
        synchronized (this) {
            stopInCurrentSection(task, StopContext.DESTINATION);
            current = _currentBlock;
            next = getNextBlock(b, as);
            _previousBlock = current;
            _nextBlock = next;
        }
        // without the lock: a listener may wait for the layout thread (Swing thread), which may wait for the lock
        _activeTrain.setNextBlock(current, next);
    }

    // the Block the head was found in as the train turned round, until it enters another
    private volatile Block _turnedRoundIn = null;

    // the Blocks last seen occupied; when each of the others was seen to empty, on the System.nanoTime() scale; and
    // for how long each had been empty when it was last seen occupied, ms
    private final Set<Block> _shown = ConcurrentHashMap.newKeySet();
    private final Map<Block, Long> _emptiedNanos = new ConcurrentHashMap<>();
    private final Map<Block, Long> _emptyForMs = new ConcurrentHashMap<>();

    private void noteShown(Block b, int state) {
        if (state == Block.UNOCCUPIED) {
            _emptiedNanos.put(b, System.nanoTime());
            _shown.remove(b);
        } else if (state == Block.OCCUPIED) {
            _shown.add(b);
            Long emptied = _emptiedNanos.remove(b);
            if (emptied != null) {
                _emptyForMs.put(b, (System.nanoTime() - emptied) / 1_000_000L);
            }
        }
    }

    /**
     * @param b a Block
     * @return true if it shows occupied, or did until a moment ago: its
     *         detector may have lost the train
     */
    private boolean isShownOrJustWas(Block b) {
        Long emptied = _emptiedNanos.get(b);
        // _shown: its emptying is yet to be dealt with
        return b.getState() == Block.OCCUPIED || _shown.contains(b)
                || (emptied != null && System.nanoTime() - emptied < LOSS_ALLOWED_MS * 1_000_000L);
    }

    /**
     * Put the Section a train's tail has just left back at the start of its
     * allocated Sections, if it has been released since. The Block going
     * unoccupied both tells the train and has Dispatcher release the emptied
     * Section, on different threads, so the Section may be gone from the
     * train's list by the time the train deals with the Block.
     *
     * @param left     the Allocated Section holding the Block that went
     *                 unoccupied
     * @param sections the train's allocated Sections, oldest first
     * @return the Sections with the one left first, where it was released and
     *         is the one before the oldest still allocated; otherwise the
     *         Sections as given
     */
    static List<AllocatedSection> withSectionJustLeft(AllocatedSection left, List<AllocatedSection> sections) {
        if (sections.isEmpty() || sections.contains(left)) {
            return sections;
        }
        AllocatedSection oldest = sections.get(0);
        if (left.getNextSection() != oldest.getSection() || left.getNextSectionSequence() != oldest.getSequence()) {
            return sections;
        }
        List<AllocatedSection> all = new ArrayList<>(sections.size() + 1);
        all.add(left);
        all.addAll(sections);
        return all;
    }

    /**
     * Find how far the far end of a Block, in the train's direction of
     * travel, is from the start of the Section it is stopping in.
     *
     * @param block    the Block
     * @param stopping the Allocated Section the train is stopping in
     * @param sections the train's allocated Sections, oldest first
     * @return the distance in mm, negative for a Block behind the Section; null
     *         if the Block is not in the Sections up to the stopping one, or
     *         a Block between has no length
     */
    @CheckForNull
    static Float farEndFromSectionStart(Block block, AllocatedSection stopping, List<AllocatedSection> sections) {
        List<Block> inOrder = new ArrayList<>();
        int sectionStart = -1;
        for (AllocatedSection as : sections) {
            if (as == stopping) {
                sectionStart = inOrder.size();
            }
            List<Block> blocks = as.getSection().getBlockList();
            boolean reverse = as.getDirection() == Section.REVERSE;
            for (int i = 0; i < blocks.size(); i++) {
                inOrder.add(blocks.get(reverse ? blocks.size() - 1 - i : i));
            }
            if (as == stopping) {
                break;
            }
        }
        int index = inOrder.indexOf(block);
        if (sectionStart < 0 || index < 0) {
            return null;
        }
        float mm = 0.0f;
        for (int i = Math.min(index + 1, sectionStart); i < Math.max(index + 1, sectionStart); i++) {
            float length = inOrder.get(i).getLengthMm();
            if (length <= 0.0f) {
                return null;
            }
            mm += length;
        }
        return index + 1 >= sectionStart ? mm : -mm;
    }

    /**
     * How far the train has run on since its tail left a Block, where
     * Dispatcher hears of it late: for the sensor's delay going inactive,
     * and for its detector's own delay in reporting the Block empty where
     * train tracking has been given that or has measured it, at the train's
     * speed as train tracking has it.
     *
     * @param b the Block the tail left
     * @return the distance, mm; 0 if not reckoning, no such delay is known,
     *         or train tracking has no estimate
     */
    private float ranOnSinceTailLeft(Block b) {
        return ranOnInSensorDelay(b) + ranOnWhileJmriWasLate(b);
    }

    private float ranOnInSensorDelay(Block b) {
        TrainHeadPosition tracked = _trackedHead;
        Sensor sensor = b.getSensor();
        if (!_reckonInBlock || tracked == null || sensor == null) {
            return 0.0f;
        }
        long delayMs = sensor.getSensorDebounceGoingInActiveTimer();
        Double late = tracked.getEmptyLateness(b);
        if (late != null) {
            // the detector's own delay with the sensor's: never less than the sensor's alone
            delayMs = Math.max(delayMs, Math.round(late * 1000.0));
        }
        if (delayMs <= 0) {
            return 0.0f;
        }
        Double ran = tracked.getRunInLast(delayMs / 1000.0);
        return ran == null ? 0.0f : ran.floatValue();
    }

    /**
     * How far a tail fix may be from where train tracking has the head, beyond
     * the range of its estimate, mm: allows for the overhang at the head and
     * for detector timing.
     */
    static final float TAIL_FIX_SLACK_MM = 25.0f;
    /**
     * How far a tail fix may also be from where train tracking has the head,
     * as a fraction of how far the head has gone into its Block: for an error
     * in the train's speed, measured or taken from its speed profile.
     */
    static final float TAIL_FIX_MEASURED_FRACTION = 0.1f;
    static final float TAIL_FIX_UNMEASURED_FRACTION = 0.15f;
    private boolean _warnedTailFixLength = false;
    // the stop by distance being made is measured to the tail, so a tail fix places it whatever the length
    private boolean _distanceStopFromTail = false;

    /**
     * Check a tail fix against where train tracking has the head. A tail fix
     * puts the head the train's length beyond the Block the tail left, so a
     * train length set longer than the train puts the head too far on and
     * stops the train short, and one set shorter stops it past its stopping
     * point. Train tracking reckons the head from the head entering its
     * Block, which doesn't depend on the length. Where the two disagree by
     * more than an error in the train's speed and detector timing can
     * explain, the tail fix is not used: the stop
     * goes on as planned from the head's own fix. Either the length is wrong,
     * or the Block was reported empty later than is known: many detectors
     * hold a Block occupied for a time on purpose. The two can't be told
     * apart, so the warning names both. A stop measured to the
     * tail is the exception: its stopping point is the length beyond where
     * the tail is to stop, so a tail fix places the train for it whatever the
     * length.
     *
     * @param stopping the Allocated Section the train is stopping in
     * @param headMm   where the tail fix puts the head, from the start of the
     *                 Section
     * @param ranOnMm  how much of that is for the distance run since the tail
     *                 left
     * @param fix      what put it there, for the log
     * @return true to use the tail fix; true also where train tracking has no
     *         estimate to check it against
     */
    private boolean tailFixAgrees(AllocatedSection stopping, float headMm, float ranOnMm, String fix) {
        TrainHeadPosition tracked = _trackedHead;
        Block b = _currentBlock;
        if (_distanceStopFromTail || tracked == null || b == null || b.getIsGhost()) {
            return true;
        }
        Float blockStartMm = startFromSectionStart(stopping, b);
        if (blockStartMm == null) {
            return true;
        }
        TrainPositionEstimate estimate = tracked.estimate(System.nanoTime());
        if (estimate == null || estimate.getBlock() != b || estimate.isLimitedByBlock()) {
            return true;
        }
        double slack = tailFixSlackMm(tracked, estimate);
        double fixInBlock = headMm - blockStartMm;
        if (fixInBlock >= estimate.getMinMm() - slack && fixInBlock <= estimate.getMaxMm() + slack) {
            return true;
        }
        if (!_warnedTailFixLength) {
            _warnedTailFixLength = true;
            boolean ahead = fixInBlock > estimate.getBestMm();
            log.warn("{}: {} when train tracking had its head {}mm into {}, but its length of {}mm puts "
                    + "the head {}mm in: the train looks about {}mm {} than its length. Its tail leaving a Block is "
                    + "not used to place it; check its Max Train Length{}.",
                    _activeTrain.getTrainName(), fix, Math.round(estimate.getBestMm()),
                    b.getDisplayName(USERSYS), getMaxTrainLengthMM(), Math.round(fixInBlock),
                    Math.round(Math.abs(fixInBlock - estimate.getBestMm())), ahead ? "shorter" : "longer",
                    ahead && ranOnMm <= 0.0f ? ""
                            : ", and how late that Block's detector reports it empty (Train Tracking, Measurements)");
        }
        log.debug("{}: {}, head would be {}mm into {}; train tracking has it {} to {}mm: not used as a fix",
                _activeTrain.getTrainName(), fix, fixInBlock, b.getDisplayName(USERSYS),
                estimate.getMinMm(), estimate.getMaxMm());
        return false;
    }

    private static double tailFixSlackMm(TrainHeadPosition tracked, TrainPositionEstimate estimate) {
        float fraction = tracked.isSpeedMeasured() ? TAIL_FIX_MEASURED_FRACTION : TAIL_FIX_UNMEASURED_FRACTION;
        return TAIL_FIX_SLACK_MM + fraction * Math.max(0.0, estimate.getMaxMm());
    }

    /**
     * Where the head is, if a tail fix that has it further on than train
     * tracking does is right, and it is the head that was seen late to enter
     * its Block, as where a detector misses a train's first wheels. Not used,
     * such a fix lets the train run on past its stopping point; but a length
     * set too long looks the same. When the head entered the Block before
     * tells which: if that too has the train about as far on as the tail fix
     * does, or further, the head was seen late, and is taken to be as far on
     * as both have it.
     *
     * @param stopping the Allocated Section the train is stopping in
     * @param headMm   where the tail fix puts the head, from the start of the
     *                 Section
     * @param fix      what put it there, for the log
     * @return where the head is, from the start of the Section; null if it
     *         isn't known to have been seen late
     */
    @CheckForNull
    private Float headSeenLate(AllocatedSection stopping, float headMm, String fix) {
        TrainHeadPosition tracked = _trackedHead;
        Block b = _currentBlock;
        if (_distanceStopFromTail || tracked == null || b == null || b.getIsGhost()
                || !stopping.getSection().containsBlock(b)) {
            return null;
        }
        long now = System.nanoTime();
        TrainPositionEstimate estimate = tracked.estimate(now);
        TrainPositionEstimate fromBefore = tracked.estimateFromBlockBefore(now);
        if (estimate == null || estimate.getBlock() != b || fromBefore == null || fromBefore.getBlock() != b) {
            return null;
        }
        float blockStartMm = stopping.getActualLength() - stopping.getLengthRemaining(b);
        double fixInBlock = headMm - blockStartMm;
        double slack = tailFixSlackMm(tracked, estimate);
        if (fixInBlock <= estimate.getMaxMm() + slack || fromBefore.getMinMm() <= estimate.getBestMm()
                || fixInBlock - fromBefore.getMinMm() > slack) {
            return null;
        }
        log.debug("{}: {}, head would be {}mm into {}; train tracking has it {}mm in, but {}mm by when it entered the "
                + "Block before: seen late", _activeTrain.getTrainName(), fix, fixInBlock, b.getDisplayName(USERSYS),
                estimate.getBestMm(), fromBefore.getBestMm());
        return blockStartMm + (float) Math.min(fixInBlock, fromBefore.getBestMm());
    }

    /**
     * Plan the rest of a stop by distance from where the tail leaving a
     * Block puts the head, unless the stop has been cancelled or made since.
     * <p>
     * Where train tracking has the head further on, and has measured the
     * train's speed, the head is where train tracking has it: this fix can
     * be late, by its detector's own delay, never early. A train whose speed
     * hasn't been measured may not be running as its speed profile says, and
     * the tail leaving a Block is the better evidence of where it is.
     *
     * @param stopping the Allocated Section the stop is planned in
     * @param fixMm    where the fix puts the head, from the start of the
     *                 Section
     * @param ranOnMm  how much of that is for the distance run since the tail
     *                 left
     * @param fix      what put it there, for the log
     */
    private synchronized void replanStopByDistance(AllocatedSection stopping, float fixMm, float ranOnMm, String fix) {
        Float late = headSeenLate(stopping, fixMm, fix);
        if (late == null && !tailFixAgrees(stopping, fixMm, ranOnMm, fix)) {
            return;
        }
        float headMm = late == null ? fixMm : late;
        TrainHeadPosition trackedHead = _trackedHead;
        Float tracked = trackedHeadMm(stopping);
        if (tracked != null && trackedHead != null && trackedHead.isSpeedMeasured()) {
            headMm = Math.max(headMm, tracked);
        }
        planRestOfStop(stopping, headMm, fix);
    }

    /**
     * Plan the rest of a stop by distance from where the head is taken to
     * be on entering a Block, unless the stop has been cancelled or made
     * since. Where train tracking has the head in a Block of the Section, the
     * head is where it puts it, if that is further on: Dispatcher hears of a
     * Block late, by its sensor's delay, never early.
     *
     * @param stopping the Allocated Section the stop is planned in
     * @param fixMm    where the head is taken to be, from the start of the
     *                 Section
     * @param fix      what put it there, for the log
     */
    private synchronized void replanFromHead(AllocatedSection stopping, float fixMm, String fix) {
        Float tracked = trackedHeadMm(stopping);
        planRestOfStop(stopping, tracked == null ? fixMm : Math.max(fixMm, tracked), fix);
    }

    /**
     * Plan the rest of a stop by distance from where the head is, unless the
     * stop has been cancelled or made since.
     *
     * @param stopping the Allocated Section the stop is planned in
     * @param headMm   where the head is, from the start of the Section
     * @param fix      what put it there, for the log
     */
    private synchronized void planRestOfStop(AllocatedSection stopping, float headMm, String fix) {
        if (stopping == _distanceStopSection && _stopPlaceAhead) {
            approachStopAhead(-1.0f, stopping, headMm, fix);
            return;
        }
        if (stopping != _distanceStopSection || !_stoppingUsingSpeedProfile) {
            return;
        }
        if (isHeld()) {
            return; // it is running on after its operator stopped it: the stop is planned again when it is let go
        }
        float remainingMm = _distanceStopMm - headMm;
        log.debug("{}: {}, {}mm into Section {}: {}mm still to go", _activeTrain.getTrainName(), fix,
                headMm, _distanceStopSection.getSection().getDisplayName(USERSYS), remainingMm);
        if (remainingMm <= 0.0f && !_distanceStopToMinimum) {
            setStopNow();
        } else if (_autoEngineer != null) {
            slowOverRestOfStop(Math.max(0.0f, remainingMm), _distanceStopToMinimum);
        }
    }

    /**
     * Slow the train over the distance still to go to where it stops by
     * distance: through the speeds of its approach, where it approaches its
     * stops at caution, then at a crawl; otherwise evenly.
     *
     * @param remainingMm the distance still to go, mm
     * @param toMinimum   true to end at the minimum reliable operating
     *                    speed, held; false to stop
     */
    private void slowOverRestOfStop(float remainingMm, boolean toMinimum) {
        AllocatedSection stopping = _distanceStopSection;
        if (stopping != null && approachesStops()) {
            List<Float> fixes = fixesBefore(stopping, _distanceStopMm, _distanceStopMm - remainingMm);
            fixes.replaceAll(this::atMeasuredSpeed);
            if (_autoEngineer.approachOverDistance(atMeasuredSpeed(remainingMm), fixes, toMinimum, -1.0f,
                    stoppingSpeedSetting(), stopping)) {
                return;
            }
        }
        _autoEngineer.slowOverDistance(atMeasuredSpeed(remainingMm), toMinimum);
    }

    /**
     * @return true if the train approaches its stops by distance at caution,
     *         then at a crawl
     */
    private boolean approachesStops() {
        if (!_approachStops || !_reckonInBlock || _momentumBraking || re == null || re.getSpeedProfile() == null
                || _autoEngineer == null || _dispatcher.getStopByDistanceAsBefore()) {
            return false;
        }
        RosterSpeedProfile profile = re.getSpeedProfile();
        return _autoEngineer.getIsForward() ? profile.hasForwardSpeeds() : profile.hasReverseSpeeds();
    }

    /**
     * @return Dispatcher's Stopping Speed for this train, as a speed to set
     */
    private float stoppingSpeedSetting() {
        return getThrottleSettingFromSpeed(stoppingSignalSpeed());
    }

    /**
     * @return Dispatcher's Stopping Speed, as the signal speed map has it
     */
    private float stoppingSignalSpeed() {
        try {
            return InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(_dispatcher.getStoppingSpeedName());
        } catch (IllegalArgumentException ex) {
            log.error("Missing [{}] from Speed table - defaulting to 25",
                    _dispatcher.getStoppingSpeedName());
            return 25;
        }
    }

    /**
     * Find the Section the train must stop in if no more Sections are
     * allocated to it: the last allocated to it, where its head isn't there
     * yet.
     *
     * @return the Allocated Section, or null if the head is in its last
     *         allocated Section, or it has none
     */
    @CheckForNull
    private AllocatedSection stopAheadSection() {
        List<AllocatedSection> sections = _activeTrain.getAllocatedSectionList();
        if (sections.isEmpty()) {
            return null;
        }
        AllocatedSection last = sections.get(sections.size() - 1);
        return (last == _currentAllocatedSection || last.getEntered()) ? null : last;
    }

    /**
     * @param as an Allocated Section ahead of the train
     * @return true if the train stops there because its trip ends, or it
     *         reverses, there; false where it only stops there until more
     *         Sections are allocated to it, or runs on round its Transit
     */
    private boolean endsTripIn(AllocatedSection as) {
        if (_activeTrain.isTransitReversed()) {
            return as.getSequence() == _activeTrain.getStartBlockSectionSequenceNumber();
        }
        return as.getSequence() == _activeTrain.getEndBlockSectionSequenceNumber()
                && (_activeTrain.getReverseAtEnd() || !_activeTrain.getResetWhenDone()
                        || _activeTrain.getDelayedRestart() != ActiveTrain.NODELAY);
    }

    /**
     * Find how far into a Section ahead the head stops by distance, as
     * {@link #planStopByDistance} takes it for the Section the head is in:
     * the train's own stop distance where it ends its trip there, if it has
     * one; otherwise the Section's stop point for the direction of travel.
     *
     * @param as          the Allocated Section
     * @param destination true if the train ends its trip there
     * @return the distance from the start of the Section, mm, no more than
     *         the Section's length; 0 or less if it has neither
     */
    private float stopDistanceIn(AllocatedSection as, boolean destination) {
        float distanceMm = (destination && _stopByDistanceMm > 0.0f)
                ? _stopByDistanceMm + (_stopByDistanceRefTail ? getMaxTrainLengthMM() : 0.0f)
                : as.getSection().getStopPointMm(as.getDirection() == Section.REVERSE ? Section.REVERSE : Section.FORWARD);
        float sectionLength = as.getActualLength();
        return (sectionLength > 0.0f && distanceMm > sectionLength) ? sectionLength : distanceMm;
    }

    /**
     * Find the fixes expected before a stop by distance: the head entering
     * each detected Block still ahead of it, and, where the train's tail is
     * detected and its length is known, the tail leaving each Block, when
     * the head is the train's length beyond the Block's far end.
     *
     * @param stopping the Allocated Section the train stops in
     * @param stopMm   where the head stops, from the start of that Section
     * @param headMm   where the head is, from the start of that Section,
     *                 below 0 before it
     * @return for each fix, the distance the head then still has to go, mm
     */
    private List<Float> fixesBefore(AllocatedSection stopping, float stopMm, float headMm) {
        List<Float> fixes = new ArrayList<>();
        float trainMm = _activeTrain.getTrainDetection() == TrainDetection.TRAINDETECTION_HEADONLY
                ? 0.0f : getMaxTrainLengthMM();
        for (AllocatedSection as : _activeTrain.getAllocatedSectionList()) {
            for (Block b : as.getSection().getBlockList()) {
                Float startMm = startFromSectionStart(stopping, b);
                if (startMm == null || isUndetected(b)) {
                    continue;
                }
                if (startMm > headMm && startMm < stopMm) {
                    fixes.add(stopMm - startMm);
                }
                float tailLeftMm = startMm + b.getLengthMm() + trainMm;
                if (trainMm > 0.0f && tailLeftMm > headMm && tailLeftMm < stopMm) {
                    fixes.add(stopMm - tailLeftMm);
                }
            }
            if (as == stopping) {
                break;
            }
        }
        return fixes;
    }

    /**
     * Approach the stop ahead, where the train must stop by distance in a
     * Section its head isn't in yet: work out how far it has to go, and have
     * the engineer take its speed through the approach's speeds from when it
     * must begin to slow. Until then the train runs as it is told to, or at
     * the highest speed it can keep for a while where it would have to slow
     * from that at once, and this is called again when it is time. Called
     * whenever the train is told to run at a speed, a fix arrives or its
     * allocations change: the stop ahead, the distance to it and the speeds
     * are worked out afresh each time.
     * <p>
     * The approach ends at the train's crawl, held: the stop is made once
     * the head is seen in the Section, as any stop by distance.
     * <p>
     * Only a train told to run is taken through an approach. A fix, an
     * allocation or the time to slow changes the approach of a train that
     * is running; none of them starts a train that has been stopped.
     *
     * @param lineSpeed  the speed the train is being told to run at, as the
     *                   engineer takes it; below 0 to keep the speed it was
     *                   last told
     * @param fixSection the Allocated Section a fix places the head from,
     *                   or null if this is not for a fix
     * @param fixHeadMm  where the fix puts the head, from the start of that
     *                   Section, or null
     * @param why        what this is for, for the log
     * @return true if the approach has the train's speed, so that the speed
     *         it is told to run at isn't to be set
     */
    private synchronized boolean approachStopAhead(float lineSpeed, @CheckForNull AllocatedSection fixSection,
            @CheckForNull Float fixHeadMm, String why) {
        if (isStopping() || _autoEngineer == null) {
            return false;
        }
        float told = lineSpeed >= 0.0f ? lineSpeed : _autoEngineer.getToldSpeed();
        if (told <= 0.0f) {
            return false;
        }
        // whatever else has set the train's speed since has taken it from the approach
        boolean hadSpeed = _approachHasSpeed && _autoEngineer.approachHasSpeed();
        float ranAt = _approachRunsAt;
        AllocatedSection stopWas = _stopPlaceAhead ? _distanceStopSection : null;
        float stopWasMm = _distanceStopMm;
        forgetStopAhead();
        Block b = _currentBlock;
        AllocatedSection stopping = (b != null && approachesStops() && canSpeedBeSetOrChecked()) ? stopAheadSection() : null;
        boolean destination = stopping != null && endsTripIn(stopping);
        float stopMm = stopping == null ? 0.0f : stopDistanceIn(stopping, destination);
        Float blockStartMm = (stopping == null || b == null || stopMm <= 0.0f) ? null : startFromSectionStart(stopping, b);
        if (stopping != null && blockStartMm != null) {
            float headMm = (fixHeadMm != null && fixSection == stopping) ? fixHeadMm
                    : blockStartMm + reckonedIntoCurrentBlock();
            float remainingMm = Math.max(0.0f, stopMm - headMm);
            List<Float> fixes = fixesBefore(stopping, stopMm, headMm);
            fixes.replaceAll(this::atMeasuredSpeed);
            float distance = atMeasuredSpeed(remainingMm);
            float caution = stoppingSpeedSetting();
            boolean sameStop = stopping == stopWas && Float.compare(stopMm, stopWasMm) == 0;
            ApproachRun run = _autoEngineer.approachRunSpeed(distance, fixes, told, caution,
                    (sameStop && hadSpeed) ? ranAt : 0.0f, stopping);
            if (run == ApproachRun.NOW
                    && _autoEngineer.approachOverDistance(distance, fixes, true, told, caution, stopping)) {
                rememberStopAhead(stopping, stopMm, told, destination);
                _approachHasSpeed = true;
                log.debug("{}: {}: stop ahead {}mm into Section {}, {}mm to go: approaching", _activeTrain.getTrainName(),
                        why, stopMm, stopping.getSection().getDisplayName(USERSYS), remainingMm);
                return true;
            }
            if (run.speed > 0.0f) {
                rememberStopAhead(stopping, stopMm, told, destination);
                final int wait = ++_approachWait;
                jmri.util.ThreadingUtil.runOnLayoutDelayed(() -> timeToSlowForStopAhead(wait),
                        (int) Math.min(run.waitMs, Integer.MAX_VALUE));
                log.debug("{}: {}: stop ahead {}mm into Section {}, {}mm to go: to slow in {}ms, at {} of the {} it is told",
                        _activeTrain.getTrainName(), why, stopMm, stopping.getSection().getDisplayName(USERSYS),
                        remainingMm, run.waitMs, run.speed, told);
                if (run.speed < told) {
                    // it would have to slow at once from the speed it is told: the highest it can keep for a while
                    _approachHasSpeed = true;
                    _approachRunsAt = run.speed;
                    if (!(sameStop && hadSpeed && Float.compare(ranAt, run.speed) == 0
                            && Float.compare(told, _autoEngineer.getToldSpeed()) == 0)) {
                        _autoEngineer.runBelowTold(told, run.speed);
                    }
                    return true;
                }
                if (hadSpeed && lineSpeed < 0.0f) {
                    // where it must stop has moved on: back to the speed it is told to run at
                    log.debug("{}: {}: runs on at {}", _activeTrain.getTrainName(), why, told);
                    _autoEngineer.setTargetSpeed(told);
                }
                return false;
            }
        }
        if (hadSpeed && lineSpeed < 0.0f) {
            if (stopWas != null && stopWas == _currentAllocatedSection) {
                // its head is now in the Section it was approaching its stop in, which is why that stop is
                // no longer ahead. The stop is planned there as its head is seen in it, from the speed the
                // approach has brought it to: it is not sent back up to the speed it is told meanwhile.
                log.debug("{}: {}: in Section {}, where it stops: the approach keeps its speed",
                        _activeTrain.getTrainName(), why, stopWas.getSection().getDisplayName(USERSYS));
                return false;
            }
            // no longer approaching a stop: back to the speed it is told to run at
            log.debug("{}: {}: runs on at {}", _activeTrain.getTrainName(), why, told);
            _autoEngineer.setTargetSpeed(told);
        }
        return false;
    }

    /**
     * The train's speed has been set. Where that wasn't by its approach to a
     * stop ahead, as by a Transit action, which sets it straight, the
     * approach is planned again: it goes on, with the speed set as its limit.
     */
    private synchronized void speedSet() {
        if (_stopPlaceAhead && _autoEngineer != null && (_approachHasSpeed != _autoEngineer.approachHasSpeed()
                || Float.compare(_approachTold, _autoEngineer.getToldSpeed()) != 0)) {
            approachStopAhead(-1.0f, null, null, "speed set");
        }
    }

    private void rememberStopAhead(AllocatedSection stopping, float stopMm, float told, boolean destination) {
        _distanceStopSection = stopping;
        _distanceStopMm = stopMm;
        _distanceStopToMinimum = true;
        _distanceStopFromTail = destination && _stopByDistanceMm > 0.0f && _stopByDistanceRefTail;
        _stopPlaceAhead = true;
        _approachTold = told;
    }

    /**
     * What an approach to a stop ahead has a train do for now.
     */
    private static final class ApproachRun {

        /** Begin to slow now. */
        static final ApproachRun NOW = new ApproachRun(0.0f, 0);
        /** The train has no speeds to approach at. */
        static final ApproachRun NONE = new ApproachRun(-1.0f, 0);

        /** The speed to run at until it must slow, as the engineer takes it; 0 to begin to slow now; below 0 for no approach. */
        final float speed;
        /** How long until it must begin to slow from that speed, ms. */
        final long waitMs;

        ApproachRun(float speed, long waitMs) {
            this.speed = speed;
            this.waitMs = waitMs;
        }
    }

    private synchronized void timeToSlowForStopAhead(int wait) {
        if (wait == _approachWait && _stopPlaceAhead) {
            approachStopAhead(-1.0f, null, null, "time to slow");
        }
    }

    /**
     * The train is no longer working to a stop by distance in a Section
     * ahead of it, if it was.
     */
    private void forgetStopAhead() {
        if (_stopPlaceAhead) {
            forgetStopByDistance();
        }
    }

    /**
     * The Allocated Section the train was last stopped in as soon as it had
     * entered it, as it could not be brought further in: it then stands where
     * it came to rest, and its tail may still be in the Sections behind.
     */
    private volatile AllocatedSection _stoppedShortIn = null;

    /**
     * Stop the train where it is, having just entered its Section.
     */
    private void stopWhereItIs() {
        _stoppedShortIn = _currentAllocatedSection;
        setStopNow();
    }

    /**
     * Whether the train's last stop in a Section was made as soon as it had
     * entered it, so that the train need not be wholly in that Section.
     *
     * @param as the Allocated Section
     * @return true if it was stopped there on entering it
     */
    boolean isStoppedShortIn(AllocatedSection as) {
        return as != null && _stoppedShortIn == as;
    }

    /**
     * How far the head of the stopped train is known to have gone into a
     * Section, at the least: from train tracking, less an error in its speed
     * and the detectors' timing. A train that stands at the Section's stopping
     * sensor, active, is taken to be at the end of it, where such a sensor is
     * meant to be.
     *
     * @param as the Allocated Section its head is in
     * @return the distance from the start of the Section, mm; -1 if train
     *         tracking doesn't know where in it the train is, as with no speed
     *         profile
     */
    float getHeadAtLeastInto(AllocatedSection as) {
        float length = as.getActualLength();
        Sensor stop = as.getSection().getState() == Section.REVERSE ? as.getSection().getReverseStoppingSensor()
                : as.getSection().getForwardStoppingSensor();
        if (stop != null && stop.getKnownState() == Sensor.ACTIVE) {
            return length;
        }
        TrainHeadPosition tracked = _trackedHead;
        TrainPositionEstimate estimate = tracked == null ? null : tracked.estimate(System.nanoTime());
        if (tracked == null || estimate == null || !as.getSection().containsBlock(estimate.getBlock())) {
            return -1.0f;
        }
        float fraction = tracked.isSpeedMeasured() ? TAIL_FIX_MEASURED_FRACTION : TAIL_FIX_UNMEASURED_FRACTION;
        float inBlock = Math.max(0.0f, (float) estimate.getMinMm() * (1.0f - fraction) - TAIL_FIX_SLACK_MM);
        return length - as.getLengthRemaining(estimate.getBlock()) + inBlock;
    }

    private synchronized void stopInCurrentSection(int task, StopContext context) {
        noteToldToRun(false);  // whether or not it is standing already
        if (_currentAllocatedSection == null) {
            log.error("{}: Current allocated section null on entry to stopInCurrentSection", _activeTrain.getTrainName());
            setStopNow();
            return;
        }

        if (_autoEngineer == null) {
            // driven by hand into the Section it ends, or turns, in: that is done once it is given back
            log.debug("{}: driven by hand, no stop planned in {}, task[{}] waits", _activeTrain.getTrainName(),
                    _currentAllocatedSection.getSection().getDisplayName(USERSYS), task);
            _taskWhenGivenBack = task;
            return;
        }

        log.debug("{}: StopInCurrentSection called for {} task[{}] targetspeed[{}]", _activeTrain.getTrainName(),
                _currentAllocatedSection.getSection().getDisplayName(USERSYS), task, getTargetSpeed());
        if (task != NO_TASK && _waitForTrainToStop != null && !_pausingActive) {
            // it is stopping already, as for want of a Section a moment before it was seen to come to where its
            // route ends: this is still to be done once it has stopped
            startWaitForTrainToStop(task);
        }

        if (isHeld()) {
            startWaitForTrainToStop(task); // the stop is planned, and its task run, once it is let go
            return;
        }
        if (_heldOnItsWay) {
            int taskWas = takeUpStopAgain();
            if (taskWas != NO_TASK) {
                task = taskWas;
                context = StopContext.DESTINATION;
            }
        }
        if (!_goesOnToStop && (((_autoEngineer != null) && _autoEngineer.isStopped()) || isStopping())) {
            log.debug("{}: train is already stopped or stopping.", _activeTrain.getTrainName());
            // ignore if train is already stopped or if stopping is in progress
            if (_pausingActive && task != NO_TASK) {
                // it has run on, as it stopped for a pause, to where its trip ends: do this when the pause is up
                _taskAfterPause = task;
            }
            return;
        }
        _stoppedShortIn = null;

        // Stop by distance: where the train ends its trip, and at Sections with a stop point
        if (planStopByDistance(task, context == StopContext.DESTINATION)) {
            return;
        }

        // Do not exit before destination stop logic;
        // only bail out if the train is already at zero AND no profile/distance stop is requested.
        if (getTargetSpeed() == 0.0f && !_stopBySpeedProfile && _stopByDistanceMm <= 0.0f && !_goesOnToStop) {
            log.debug("{}: already stopped and no planned stop requested — skipping stop planning.", _activeTrain.getTrainName());
            return;
        }
        // if Section has stopping sensors, use them
        if (_currentAllocatedSection.getSection().getState() == Section.FORWARD) {
            _stopSensor = _currentAllocatedSection.getSection().getForwardStoppingSensor();
        } else {
            _stopSensor = _currentAllocatedSection.getSection().getReverseStoppingSensor();
        }
        // DEBUG
        if (_stopSensor != null && !_useStopSensor) {
            log.debug("{}: Override enabled - ignoring section stop sensor {}",
                    _activeTrain.getTrainName(), _stopSensor.getDisplayName(USERSYS));
        }
        if (_stopSensor != null && _useStopSensor) {
            if (!isReached(_stopSensor)) {
                setDecreasedSpeedBeforeStop();
            }
            armStopSensor(_stopSensor, false);
        } else if (useSpeedProfile && _stopBySpeedProfile) {
            log.debug("{}: Section [{}] Section Length[{}] Max Train Length [{}] StopBySpeedProfile [{}]. setStopNow", _activeTrain.getTrainName(),
                    _currentAllocatedSection.getSection().getDisplayName(USERSYS), _currentAllocatedSection.getActualLength(), getMaxTrainLengthMM(), _stopBySpeedProfile);
            // stopping by speed profile uses section length to stop

            setTargetSpeedState(STOP_SPEED,useSpeedProfile);

        } else if (_currentAllocatedSection.getActualLength()  < getMaxTrainLengthMM()) {
            log.debug("{}: Section [{}] Section Length[{}] Max Train Length [{}]. setStopNow({})",
                    _activeTrain.getTrainName(),
                    _currentAllocatedSection.getSection().getDisplayName(USERSYS),
                    _currentAllocatedSection.getActualLength(),
                    getMaxTrainLengthMM(), _stopBySpeedProfile);
            // train will not fit comfortably in the Section, stop it immediately
            stopWhereItIs();
        } else if (_activeTrain.getTrainDetection() != TrainDetection.TRAINDETECTION_HEADONLY) {
            log.debug("{}: train will fit in [{}] ({}>={}), stop when prev block clears.", _activeTrain.getTrainName(),
                    _currentAllocatedSection.getSection().getDisplayName(USERSYS), _currentAllocatedSection.getActualLength(), getMaxTrainLengthMM());
            // train will fit in current allocated Section and its tail is detected
            // try to stop by watching Section Block occupancy
            if (_currentAllocatedSection.getSection().getNumBlocks() == 1) {
                if (_previousAllocatedSection != null) {
                    Block tBlock = blockLeftBehind(_previousAllocatedSection);
                    if ((tBlock != null) && (tailLeavesWhenEmpty(tBlock).getState() == Block.OCCUPIED)) {
                        _stoppingBlock = tBlock;
                        setStopByBlockOccupancy(true);
                    } else {
                        stopWhereItIs();
                    }
                } else {
                    stopWhereItIs();
                }
            } else {
                // Section has multiple blocks
                Block exitBlock = _currentAllocatedSection.getExitBlock();
                Block enterBlock = _currentAllocatedSection.getEnterBlock(_previousAllocatedSection);
                if (enterBlock == null) {
                    // this is the first Section of the Transit, with train starting in this Section
                    stopWhereItIs();
                } else if (exitBlock == enterBlock) {
                    // entry and exit are from the same Block
                    if ((_previousBlock != null) && (_previousBlock.getState() == Block.OCCUPIED)
                            && (getBlockLength(exitBlock) > getMaxTrainLengthMM())) {
                        _stoppingBlock = _previousBlock;
                        setStopByBlockOccupancy(false);
                    } else {
                        stopWhereItIs();
                    }
                } else {
                    // try to move train as far into the Section as it will comfortably fit
                    Block tstBlock = exitBlock;
                    if (tstBlock == null) {
                        if (_currentAllocatedSection.getDirection() == Section.REVERSE) {
                            tstBlock = _currentAllocatedSection.getSection().getBlockBySequenceNumber(0);
                        } else {
                            tstBlock = _currentAllocatedSection.getSection().getBlockBySequenceNumber(
                                    _currentAllocatedSection.getSection().getNumBlocks() - 1);
                        }
                    }
                    int tstLength = getBlockLength(tstBlock);
                    int tstBlockSeq = _currentAllocatedSection.getSection().getBlockSequenceNumber(tstBlock);
                    while ((tstLength < getMaxTrainLengthMM()) && (tstBlock != enterBlock)) {
                        int newSeqNumber;
                        if (_currentAllocatedSection.getDirection() == Section.REVERSE) {
                            newSeqNumber = tstBlockSeq + 1;
                        } else {
                            newSeqNumber = tstBlockSeq - 1;
                        }
                        tstBlock = _currentAllocatedSection.getSection().getBlockBySequenceNumber(newSeqNumber);
                        tstBlockSeq = newSeqNumber;
                        tstLength += getBlockLength(tstBlock);
                    }
                    if (getMaxTrainLengthMM() > tstLength) {
                        stopWhereItIs();
                    } else if (tstBlock == enterBlock) {
                        // train fits, but needs all available Blocks
                        Block previousSectionExitBlock = _previousAllocatedSection.getExitBlock();
                        if ((previousSectionExitBlock != null)
                                && (tailLeavesWhenEmpty(previousSectionExitBlock).getState() == Block.OCCUPIED)) {
                            _stoppingBlock = previousSectionExitBlock;
                            setStopByBlockOccupancy(true);
                        } else {
                            stopWhereItIs();
                        }
                    } else {
                        // train fits, and doesn't need all available Blocks
                        int xSeqNumber = tstBlockSeq + 1;
                        if (_currentAllocatedSection.getDirection() == Section.FORWARD ) {
                            xSeqNumber = tstBlockSeq - 1;
                        }
                        _stoppingBlock = _currentAllocatedSection.getSection().
                                getBlockBySequenceNumber(xSeqNumber);
                        if (hasLeft(_stoppingBlock)) {
                            // told to stop part way along the track it needs: its tail is clear already
                            setStopNow();
                        } else {
                            setStopByBlockOccupancy(true);
                        }
                    }
                }
            }
        } else {
            // train will fit, but no way to stop it reliably
            stopWhereItIs();
        }

        // even if no task is required it must be run
        // as cleanup happens after train stops.
        startWaitForTrainToStop(task);
    }

    /**
     * The train was held on its way to a stop, and has been let go: have the
     * stop planned again from where it stands, and set it going for that,
     * unless it stands where it is to stop or further on. That is so of a train
     * held as it ran, too, that has to stop now.
     *
     * @return the task of the stop it was making, to run once it has stopped
     */
    private int takeUpStopAgain() {
        WaitForTrainToStop wait = _waitForTrainToStop;
        _waitForTrainToStop = null; // not cancelled: it is waited for again
        cancelStopInCurrentSection();
        _goesOnToStop = true;
        log.debug("{}: was held on its way: its stop is planned from where it is", _activeTrain.getTrainName());
        return wait == null ? NO_TASK : wait._task;
    }

    protected synchronized void executeStopTasks(int task) {
        Block stoodClearOf = _ghostStoodClearOf;
        // clean up stopping
        cancelStopInCurrentSection();
        if (task == NO_TASK || task == END_TRAIN) {
            // not a train about to go back: a ghost Block behind it is then next on its way
            letGoOfGhostsBehind(stoodClearOf);
        }
        _stoppingUsingSpeedProfile = false;  // queued stop has completed; allow normal speed logic again
        forgetStopByDistance();
        _dispatcher.queueReleaseOfCompletedAllocations();
        log.trace("exec[{}]",task);
        switch (task) {
            case END_TRAIN:
                _activeTrain.setStatus(ActiveTrain.DONE);
                break;
            case NO_TASK:
                // clean up stop
                break;
            case END_REVERSAL:
                /* Reset _previousBlock to be the _currentBlock if we do a continious reverse otherwise the stop in block method fails
                to stop the loco in the correct block
                 if the first block we come to has a stopped or held signal */
                _activeTrain.setRestart(_activeTrain.getDelayReverseRestart(),_activeTrain.getReverseRestartDelay(),
                        _activeTrain.getReverseRestartSensor(),_activeTrain.getResetReverseRestartSensor());
                _activeTrain.setTransitReversed(true);
                // a ghost Block held for this train going the other way: it comes back through it
                log.debug("{}: reverses at the end of its Transit; its route {}", _activeTrain.getTrainName(),
                        _activeTrain.getBlockList());
                GhostHold.turnBack(_activeTrain.getBlockList());
                _activeTrain.reverseAllAllocatedSections();
                // before its direction changes, from when train tracking has no estimate
                HeadInBlock head = getHeadInBlock();
                setEngineDirection();
                watchStopSensorOf(_currentAllocatedSection);
                _previousBlock = null;
                _headHasBeenIn.clear();
                _tailHasLeft.clear();
                _tailFixAheadMm.clear();
                // Set current block to head of train in reverse.
                _nextBlock = isHeadFoundAtTail(head) ? null : getNextBlock(_currentBlock,_currentAllocatedSection);
                while (_nextBlock != null && _nextBlock.getState()==Block.OCCUPIED) {
                    _previousBlock = _currentBlock;
                    _currentBlock = _nextBlock;
                    _nextBlock = getNextBlock(_currentBlock,_currentAllocatedSection);
                }
                noteWhereHeadStands(_currentAllocatedSection);
                _activeTrain.setNextBlock(null, _currentBlock);
                if (_activeTrain.getDelayReverseRestart() == ActiveTrain.NODELAY) {
                    _activeTrain.holdAllocation(false);
                    // a reversal can happen in mid section
                    setupNewCurrentSignal(_currentAllocatedSection, true);
                    setSpeedBySignal();
                    if ((_nextSection != null) && !_activeTrain.isInAllocatedList(_nextSection)) {
                        _dispatcher.queueScanOfAllocationRequests();
                        break;
                    }
                }
                break;
            case BEGINNING_RESET:
                _activeTrain.setRestart(_activeTrain.getDelayedRestart(),_activeTrain.getRestartDelay(),
                        _activeTrain.getRestartSensor(),_activeTrain.getResetRestartSensor());
                if (_activeTrain.getResetWhenDone()) {
                    if (_activeTrain.getDelayedRestart() == ActiveTrain.NODELAY && !_activeTrain.getReverseAtEnd()) {
                        log.error("[{}]: train is continueing without pause, should have been handled in handleBlockStateChange.",_activeTrain.getTrainName());
                    } else {
                        // then active train is delayed
                        // one that goes round and round has not turned round: it goes on the way it came
                        boolean turnsRound = _activeTrain.isTransitReversed();
                        _activeTrain.setTransitReversed(false);
                        log.debug("{}: back at the start of its Transit; its route {}", _activeTrain.getTrainName(),
                                _activeTrain.getBlockList());
                        if (turnsRound) {
                            // a ghost Block held for this train coming back: it goes out through it again
                            GhostHold.turnBack(_activeTrain.getBlockList());
                        }
                        _activeTrain.resetAllAllocatedSections();
                        _previousBlock = null;
                        _headHasBeenIn.clear();
                        _tailHasLeft.clear();
                        _tailFixAheadMm.clear();
                        _nextBlock = turnsRound && isHeadFoundAtTail(getHeadInBlock()) ? null
                                : getNextBlock(_currentBlock,_currentAllocatedSection);
                        // get head of train
                        while (_nextBlock != null && _nextBlock.getState()==Block.OCCUPIED && _currentAllocatedSection.getSection().containsBlock(_nextBlock)) {
                            _previousBlock = _currentBlock;
                            _currentBlock = _nextBlock;
                            _nextBlock = getNextBlock(_currentBlock,_currentAllocatedSection);
                        }
                        noteWhereHeadStands(_currentAllocatedSection);
                        _activeTrain.setNextBlock(_currentBlock, null);
                        setEngineDirection();
                        watchStopSensorOf(_currentAllocatedSection);
                        _activeTrain.setRestart(_activeTrain.getDelayedRestart(),_activeTrain.getRestartDelay(),
                                _activeTrain.getRestartSensor(), _activeTrain.getResetRestartSensor());
                        if ((_nextSection != null) && !_activeTrain.isInAllocatedList(_nextSection)) {
                            _dispatcher.queueScanOfAllocationRequests();
                        }
                        headOnIntoSectionsStoodIn();
                        // can be mid block
                        setupNewCurrentSignal(null, true);
                        setSpeedBySignal();

                    }
                } else {
                    // dispatcher cancelled auto restart while train was stopping?
                    log.warn("[{}]resetWhenDone flag reset, likely user cancelling while processing stop",
                            _activeTrain.getActiveTrainName());
                }
                break;
            default:
                log.debug("[{}]Invalid action [{}] in executeStopTasksRequest to execute BEGINNING_RESET cancelled", _activeTrain.getActiveTrainName(),task);
                break;
        }
    }

    /**
     * Back at the start of its Transit, a train longer than the Section it
     * starts from stands on into the Sections after it, which it still holds:
     * its head is in the furthest of them it stands in, not in the Block it
     * came back to. Left there, the signal out of that Block, at stop for the
     * train itself, was the one it waited for, for good. The head is moved on
     * through the Blocks of those Sections that show occupied. Which Block it
     * comes into next isn't known until its way on is allocated; the Section
     * it is taken to be in follows as the train goes on
     * ({@link #enteredUnseen}).
     */
    private void headOnIntoSectionsStoodIn() {
        AllocatedSection in = _currentAllocatedSection;
        Block head = _currentBlock;
        if (in == null || head == null || !_activeTrain.isInAllocatedList(in) || !isLastBlockOnItsWay(in, head)) {
            return;
        }
        boolean moved = false;
        AllocatedSection next = heldSectionAfter(in);
        while (next != null) {
            List<Block> blocks = new ArrayList<>(next.getSection().getBlockList());
            if (next.getDirection() == Section.REVERSE) {
                java.util.Collections.reverse(blocks);
            }
            boolean throughIt = true;
            for (Block b : blocks) {
                if (b.getState() != Block.OCCUPIED) {
                    throughIt = false;
                    break;
                }
                _previousBlock = head;
                head = b;
                moved = true;
            }
            next = throughIt ? heldSectionAfter(next) : null;
        }
        if (moved) {
            log.debug("{}: stands on from {} into the Sections after it: its head is in {}",
                    _activeTrain.getTrainName(), _currentBlock.getDisplayName(USERSYS), head.getDisplayName(USERSYS));
            Block was = _currentBlock;
            _currentBlock = head;
            _nextBlock = null;
            _activeTrain.setCurrentBlock(was, head);
        }
    }

    /** @return true if a Block is the last one of an Allocated Section, the way the train goes through it */
    private static boolean isLastBlockOnItsWay(AllocatedSection as, Block b) {
        List<Block> blocks = as.getSection().getBlockList();
        return !blocks.isEmpty()
                && blocks.get(as.getDirection() == Section.REVERSE ? 0 : blocks.size() - 1) == b;
    }

    /** @return the train's allocation of the next Section of its Transit after one, if it holds it; or null */
    @CheckForNull
    private AllocatedSection heldSectionAfter(AllocatedSection as) {
        for (AllocatedSection a : _activeTrain.getAllocatedSectionList()) {
            if (a != as && a.getSequence() == as.getSequence() + 1) {
                return a;
            }
        }
        return null;
    }

    /**
     * Remove the stopping sensor
     */
    private void cancelStoppingBySensor() {
        stopBackstop();
        if (_stopSensor != null) {
            unwatchStopSensor();
            _stoppingBySensor = false;
            _stopSensor = null;
        }
    }

    /**
     * Stop listening to the stopping sensor.
     */
    private void unwatchStopSensor() {
        _stopSensor.removePropertyChangeListener(_stopSensorListener);
        _stopSensorListener = null;
        if (_stopSensorRawListener != null) {
            _stopSensor.removeRawStateListener(_stopSensorRawListener);
            _stopSensorRawListener = null;
        }
    }

    // told of the stopping sensor's first report
    private Sensor.RawStateListener _stopSensorRawListener = null;
    // when the stopping sensor first reported active (System.nanoTime() scale), 0 if it hasn't
    private volatile long _stopSensorFirstReportNanos = 0L;

    /**
     * Stop the train when a stopping sensor goes active, or now if it is
     * already active. While waiting, a {@link StopBackstop} guards against
     * the sensor failing.
     * <p>
     * With Dispatcher's option to stop at stopping sensors as they first
     * report, the sensor's first report of active stops the train, before
     * any debounce delay it has going active. Either way the first report is
     * timed, and a debug message says how long after it the train was told.
     *
     * @param sensor the stopping sensor
     * @param reckon true to reckon the distance travelled against the end of
     *               the Section, as well as watching the Blocks beyond it
     */
    private void armStopSensor(Sensor sensor, boolean reckon) {
        _stopSensor = sensor;
        boolean atFirstReport = _dispatcher.getStopSensorsAtFirstReport();
        if (isReached(sensor)) {
            setStopNow();
            return;
        }
        sensor.addPropertyChangeListener(_stopSensorListener = this::handleStopSensorChange);
        // the sensor's first report is always timed, and stops the train where the option asks
        _stopSensorFirstReportNanos = 0L;
        _stopSensorRawListener = (s, oldState, newState, timeNanos) -> {
            _stopSensorFirstReportNanos = (newState == Sensor.ACTIVE) ? timeNanos : 0L;
            if (atFirstReport && newState == Sensor.ACTIVE) {
                stopSensorWentActive(s);
            }
        };
        sensor.addRawStateListener(_stopSensorRawListener);
        _stoppingBySensor = true;
        startBackstop(sensor, reckon);
    }

    /**
     * @param sensor a stopping sensor
     * @return true if the train is at it, or has passed it in its Section
     */
    private boolean isReached(Sensor sensor) {
        return sensor.getKnownState() == Sensor.ACTIVE
                || (_dispatcher.getStopSensorsAtFirstReport() && sensor.getRawState() == Sensor.ACTIVE)
                || (_stopSensorPassed && sensor == _sectionStopSensor);
    }

    // the stopping sensor of the train's current Section, for the way it goes through it; null if it has none
    private volatile Sensor _sectionStopSensor = null;
    // held while the sensor watched is changed. Not the train's lock: a Section's change comes with that Section's lock
    // held, and a thread with the train's lock may be waiting for it
    private final Object _sectionStopSensorLock = new Object();
    // true once that sensor has gone active with the train in the Section
    private volatile boolean _stopSensorPassed = false;
    private final PropertyChangeListener _sectionStopSensorListener = e -> {
        if ("KnownState".equals(e.getPropertyName()) && Integer.valueOf(Sensor.ACTIVE).equals(e.getNewValue())) {
            _stopSensorPassed = true;
        }
    };

    /**
     * Watch a Section's stopping sensor for the train passing it, from when the
     * train comes into the Section. One that is active only as the loco passes
     * it, such as a reed switch, doesn't show that by the time the train is told
     * to stop, as when its signal goes to stop after that: waiting for it, the
     * train would run on out of the Section. A sensor that is the detector of a
     * Block beyond the Section isn't watched: other trains work that.
     *
     * @param as the Section, as allocated; null to watch none
     */
    private void watchStopSensorOf(@CheckForNull AllocatedSection as) {
        synchronized (_sectionStopSensorLock) {
            if (_sectionStopSensor != null) {
                _sectionStopSensor.removePropertyChangeListener(_sectionStopSensorListener);
            }
            _sectionStopSensor = null;
            _stopSensorPassed = false;
            if (as == null) {
                return;
            }
            Sensor sensor = as.getDirection() == Section.REVERSE ? as.getSection().getReverseStoppingSensor()
                    : as.getSection().getForwardStoppingSensor();
            if (sensor == null || StopBackstop.blocksBeyond(as.getSection(), as.getDirection()).stream()
                    .anyMatch(b -> b.getSensor() == sensor)) {
                return;
            }
            _sectionStopSensor = sensor;
            sensor.addPropertyChangeListener(_sectionStopSensorListener);
        }
    }

    /**
     * Guard the stop the train is waiting to make at its stopping sensor: it
     * must not leave the Section it is stopping in. The Blocks just beyond the
     * Section that are unoccupied and not allocated to another train are
     * watched. When asked, and the train has a speed profile for its
     * direction, its distance travelled is also reckoned against the end of
     * the Section.
     * <p>
     * Some layouts use the detection sensor of a Block beyond the Section as
     * the stopping sensor, so that the train stops as it enters that Block.
     * That Block is then where the train is meant to go: it is not watched,
     * and the distance is not reckoned.
     *
     * @param sensor the stopping sensor
     * @param reckon true to reckon the distance travelled
     */
    private void startBackstop(Sensor sensor, boolean reckon) {
        stopBackstop();
        if (_currentAllocatedSection == null || _currentBlock == null) {
            return;
        }
        AllocatedSection stopping = _currentAllocatedSection;
        Section section = stopping.getSection();
        List<Block> beyond = new ArrayList<>();
        boolean sensorIsBeyond = false;
        for (Block b : StopBackstop.blocksBeyond(section, stopping.getDirection())) {
            if (b.getSensor() == sensor) {
                sensorIsBeyond = true;
            } else if (b.getState() != Block.OCCUPIED && !isAllocatedToAnotherTrain(b)) {
                beyond.add(b);
            }
        }
        DoubleSupplier speed = null;
        boolean forward = getForward();
        if (reckon && !sensorIsBeyond && hasSpeedsFor(forward)) {
            RosterSpeedProfile profile = re.getSpeedProfile();
            DccThrottle throttle = _throttle;
            speed = () -> profile.getSpeed(throttle.getSpeedSetting(), forward);
        }
        guard(new StopBackstop(section, beyond, _currentBlock, stopping::getLengthRemaining, speed,
                this::stopByBackstop));
    }

    /**
     * Tell the guard of a stop that the train has entered a Block, unless that
     * is in a Section the train came through before the one it is to stop in.
     * Between its two ends a Head and Tail train shows nothing, so a Block
     * behind can empty, and go occupied again as its tail comes in: that is not
     * its head leaving the Section it is to stop in.
     *
     * @param as the Section the Block is in, as allocated
     * @param b  the Block
     */
    private void tellBackstop(AllocatedSection as, Block b) {
        StopBackstop backstop = _backstop;
        if (backstop == null) {
            return;
        }
        for (AllocatedSection stopping : _activeTrain.getAllocatedSectionList()) {
            // an extra Section, -1, isn't on its way
            if (stopping.getSection() == backstop.getSection() && as.getAllocationNumber() != -1
                    && as.getAllocationNumber() < stopping.getAllocationNumber()) {
                return;
            }
        }
        backstop.headEntered(b);
    }

    /**
     * Guard a stop made as the Block behind the train empties, in case that
     * Block never does: the train must not leave the Section it is stopping in,
     * as for {@link #startBackstop a stop at a stopping sensor}.
     * <p>
     * The distance travelled is reckoned where a Block beyond the Section can't
     * be watched, and, for a train that uses its speed profile, where that stops
     * it inside the Section.
     */
    private void startBackstopForBlockBehind() {
        stopBackstop();
        if (_currentAllocatedSection == null || _currentBlock == null) {
            return;
        }
        AllocatedSection stopping = _currentAllocatedSection;
        Section section = stopping.getSection();
        List<Block> beyond = new ArrayList<>();
        boolean allWatched = true;
        for (Block b : StopBackstop.blocksBeyond(section, stopping.getDirection())) {
            if (b.getState() != Block.OCCUPIED && b.getSensor() != null && !b.getIsGhost()
                    && !isAllocatedToAnotherTrain(b)) {
                beyond.add(b);
            } else {
                allWatched = false;
            }
        }
        DoubleSupplier speed = null;
        float pastEndMm = 0.0f;
        boolean forward = getForward();
        if (hasSpeedsFor(forward) && section.getBlockList().stream().allMatch(b -> b.getLengthMm() > 0.0f)) {
            RosterSpeedProfile profile = re.getSpeedProfile();
            DccThrottle throttle = _throttle;
            pastEndMm = allowedPastEnd(stopping, profile.getSpeed(getTargetSpeed(), forward));
            if (!allWatched || (useSpeedProfile && pastEndMm < 0.0f)) {
                speed = () -> mostSpeedNow(profile.getSpeed(throttle.getSpeedSetting(), forward));
            }
        }
        float allowedMm = pastEndMm;
        guard(new StopBackstop(section, beyond, _currentBlock,
                b -> stopping.getLengthRemaining(b) + allowedMm, speed, this::stopAsBlockDidNotEmpty));
        watchDelayBehind(stopping);
    }

    /**
     * The part of the room ahead of the train, once its tail is clear of the
     * Block behind, that it may use up before it is stopped, where that Block's
     * sensor has a delay going inactive: the rest is for its momentum.
     */
    private static final float DELAY_ROOM_FRACTION = 0.25f;

    /**
     * The train is to stop as the Block behind it empties. Where that Block's
     * sensor has a delay going inactive, the Block empties that much after the
     * train's tail has left it, and the train runs on meanwhile, at speed out of
     * its Section. How far that is follows from the time its tail took to come
     * clear, no speeds being needed: where it is too far, the train is stopped
     * by what the detector shows, not at the end of the delay.
     *
     * @param stopping the Section it stops in, as allocated
     */
    private void watchDelayBehind(AllocatedSection stopping) {
        Block behind = _stoppingBlock;
        StopBackstop backstop = _backstop;
        if (behind == null || backstop == null) {
            return;
        }
        Sensor sensor = behind.getSensor();
        float trainMm = getMaxTrainLengthMM();
        TrainDetection detection = _activeTrain.getTrainDetection();
        if (sensor == null || sensor.getSensorDebounceGoingInActiveTimer() <= 0 || trainMm <= 0
                || detection == TrainDetection.TRAINDETECTION_HEADONLY) {
            return;
        }
        float behindMm = 0.0f; // of the Section, behind the train once its tail is clear
        if (stopping.getSection().containsBlock(behind)) {
            behindMm = stopping.getActualLength() - stopping.getLengthRemaining(behind) + behind.getLengthMm();
        } else if (_previousAllocatedSection == null || _previousAllocatedSection.getExitBlock() != behind) {
            return; // not the Block next behind the Section, as where that is a ghost Block
        }
        float roomMm = stopping.getActualLength() - behindMm - trainMm;
        // it has come this far, or less, in the time its tail took to come clear
        double roomInTimes = Math.max(0.0, DELAY_ROOM_FRACTION * roomMm / (behindMm + trainMm));
        backstop.watchDelayed(sensor, tookMs -> tookMs * roomInTimes,
                () -> detection != TrainDetection.TRAINDETECTION_HEADANDTAIL || isSeenClearBehind(behind),
                () -> stopAsBlockIsSeenEmpty(behind));
    }

    /**
     * With only its head and tail detected, a Block shows nothing as the middle
     * of the train goes through, with its tail in a Block further back.
     *
     * @param block a Block
     * @return true if no detector of a Block behind that, in the train's
     *         Sections, shows anything now, whatever delay its sensor has
     */
    private boolean isSeenClearBehind(Block block) {
        for (AllocatedSection as : _activeTrain.getAllocatedSectionList()) {
            List<Block> blocks = new ArrayList<>(as.getSection().getBlockList());
            if (as.getDirection() == Section.REVERSE) {
                java.util.Collections.reverse(blocks);
            }
            for (Block b : blocks) {
                if (b == block) {
                    return true;
                }
                Sensor sensor = b.getSensor();
                if (sensor == null ? b.getState() == Block.OCCUPIED : sensor.getRawState() != Sensor.INACTIVE) {
                    return false;
                }
            }
        }
        return false;
    }

    /**
     * The detector of the Block behind the train shows that its tail has left
     * it, though its sensor's delay is not over: stop as for the Block emptying.
     *
     * @param behind the Block
     */
    private synchronized void stopAsBlockIsSeenEmpty(Block behind) {
        if (isHeld() || !_stoppingByBlockOccupancy || _stoppingBlock != behind) {
            return;
        }
        log.debug("{}: Block {} seen empty, ahead of its sensor's delay; stopping", _activeTrain.getTrainName(),
                behind.getDisplayName(USERSYS));
        _backstop = null;
        _stoppingByBlockOccupancy = false;
        _stoppingBlock = null;
        if (_needSetSpeed) {
            _needSetSpeed = false;
            setSpeedBySignal();
        } else {
            setStopNow();
        }
    }

    /**
     * How far past the end of its Section, by reckoning, a train is let go
     * before the stop it makes as the Block behind it empties is taken to have
     * failed. It is stopped inside the Section, though it may be further on than
     * it is reckoned to be, and with room for its decoder's momentum to take it
     * on. But one about as long as the Section is let go until its tail must be
     * clear, though it may not be as far on as it is reckoned to be: stopped too
     * soon, its tail would be left in the Block behind.
     *
     * @param stopping    the Section it stops in, as allocated
     * @param mmPerSecond the speed it comes in at
     * @return the distance, mm; below 0 for short of the end
     */
    private float allowedPastEnd(AllocatedSection stopping, float mmPerSecond) {
        float sectionMm = stopping.getActualLength();
        float trainMm = getMaxTrainLengthMM() > 0 ? getMaxTrainLengthMM() : sectionMm;
        // the Blocks of the Section it leaves behind it: all up to the one it waits for, if that is in the Section
        float behindMm = stopping.getSection().containsBlock(_stoppingBlock)
                ? sectionMm - stopping.getLengthRemaining(_stoppingBlock) + _stoppingBlock.getLengthMm() : 0.0f;
        float runsOnMm = TAIL_FIX_SLACK_MM + 0.5f * getTargetSpeed() * _decelerationSeconds * mmPerSecond;
        float outBy = 1.0f + TAIL_FIX_UNMEASURED_FRACTION;
        return Math.max((sectionMm - runsOnMm) / outBy, behindMm + trainMm * outBy) - sectionMm;
    }

    /**
     * Put a backstop to work, reckoning from where the head is. It takes no
     * notice of another train entering a Block beyond the Section that has been
     * given to it since, as where two trains arrive to pass each other, or that
     * it is driven into by hand.
     */
    private void guard(StopBackstop backstop) {
        _backstop = backstop;
        backstop.ignoreBlocks(b -> isAllocatedToAnotherTrain(b) || isEnteredByAnotherTrain(b));
        Float into = headIntoBlock();
        if (into != null) {
            backstop.headIsInto(into);
        }
    }

    /**
     * @param forward the direction of travel
     * @return true if the train has a throttle and a speed profile that gives
     *         its speeds that way
     */
    private boolean hasSpeedsFor(boolean forward) {
        return _throttle != null && re != null && re.getSpeedProfile() != null
                && (forward ? re.getSpeedProfile().hasForwardSpeeds() : re.getSpeedProfile().hasReverseSpeeds());
    }

    /**
     * @param told the speed the train was last told to go at, mm/s
     * @return the most speed train tracking says it may be going at now, which
     *         is more than that while its decoder's momentum is slowing it; that
     *         speed if train tracking has no estimate
     */
    private double mostSpeedNow(double told) {
        TrainHeadPosition tracked = _trackedHead;
        TrainPositionEstimate estimate = tracked == null ? null : tracked.estimate(System.nanoTime());
        return estimate == null ? told : estimate.getMaxSpeed();
    }

    private void stopBackstop() {
        if (_backstop != null) {
            _backstop.dispose();
            _backstop = null;
        }
    }

    /**
     * @param b a Block
     * @return true if the Block is in a Section allocated to another train
     */
    private boolean isAllocatedToAnotherTrain(Block b) {
        for (AllocatedSection as : _dispatcher.getAllocatedSectionsList()) {
            if (as.getActiveTrain() != _activeTrain && as.getSection().containsBlock(b)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether it is another train that has entered a Block beyond the Section
     * this one is stopping in, such as one driven by hand, which has nothing
     * allocated to it. It is taken to be this one that has run past its stop
     * unless train tracking has another in the Block or next to it, and says
     * that this one's head is still inside its Section however fast it may
     * have gone.
     *
     * @param b the Block, which has gone occupied
     * @return true if it is another train
     */
    private boolean isEnteredByAnotherTrain(Block b) {
        AllocatedSection stopping = _currentAllocatedSection;
        Block head = _currentBlock;
        if (stopping == null || head == null || !stopping.getSection().containsBlock(head)
                || !isAnotherTrainBy(b)) {
            return false;
        }
        Float furthest = trackedIntoCurrentBlock(TrainPositionEstimate::getMaxMm);
        boolean anothers = furthest != null && furthest < stopping.getLengthRemaining(head);
        log.debug("{}: Block {}, beyond the Section it stops in, went occupied with another train by it; its own head is"
                + " at most {}mm into Block {}, {}mm from the end of the Section: {}", _activeTrain.getTrainName(),
                b.getDisplayName(USERSYS), furthest, head.getDisplayName(USERSYS), stopping.getLengthRemaining(head),
                anothers ? "the other train" : "it may be this one");
        return anothers;
    }

    /**
     * @param b a Block
     * @return true if train tracking has another train in the Block or in one
     *         next to it
     */
    private boolean isAnotherTrainBy(Block b) {
        TrainRecordManager manager = InstanceManager.getNullableDefault(TrainRecordManager.class);
        TrainRecord own = _activeTrain.getTrainRecord();
        if (manager == null || own == null) {
            return false;
        }
        List<Block> near = new ArrayList<>();
        near.add(b);
        b.getPaths().stream().map(Path::getBlock).filter(java.util.Objects::nonNull).forEach(near::add);
        return near.stream().anyMatch(n -> manager.getRecordsIn(n).stream().anyMatch(r -> r != own));
    }

    /**
     * The stopping sensor has not stopped the train and it is about to leave
     * the Section it should stop in: stop it now, with an emergency stop first
     * if Dispatcher's option asks for one.
     *
     * @param reason why the backstop stopped the train
     */
    private synchronized void stopByBackstop(String reason) {
        log.warn("{}: stopping sensor {} has not stopped the train, and {}; stopping it now",
                _activeTrain.getTrainName(),
                _stopSensor == null ? "" : _stopSensor.getDisplayName(USERSYS), reason);
        _backstop = null;
        cancelStoppingBySensor();
        if (_dispatcher.getEmergencyStopPastStoppingSensor()) {
            // the train is where it should not be: stop it in the shortest distance its decoder gives
            setSpeedImmediate(-1);
        }
        setStopNow();
    }

    /**
     * The Block behind the train that it was to stop for has not emptied, as
     * where its detector sticks or a wagon is left in it, and the train is about
     * to leave the Section it should stop in: stop it now.
     *
     * @param reason why the backstop stopped the train
     */
    private synchronized void stopAsBlockDidNotEmpty(String reason) {
        if (isHeld()) {
            return; // its operator has stopped it: the stop is planned again when it is let go
        }
        Block waitedFor = _stoppingBlock;
        if (waitedFor != null && waitedFor.getState() != Block.OCCUPIED) {
            // Head and Tail: that Block is empty, but one behind it is taken for the train's tail
            Block behind = occupiedBlockBehind(waitedFor, _activeTrain.getAllocatedSectionList());
            waitedFor = behind == null ? waitedFor : behind;
        }
        log.warn("{}: Block {} behind the train has not emptied to stop it, and {}; stopping it now."
                + " If its tail was clear of that Block, check the Block's detector, and that nothing is left in it",
                _activeTrain.getTrainName(), waitedFor == null ? "" : waitedFor.getDisplayName(USERSYS), reason);
        _backstop = null;
        _stoppingByBlockOccupancy = false;
        _stoppingBlock = null;
        setStopNow();
    }

    /**
     * When the stopping sensor we are waiting on goes active
     * stop the train or set a new speed and destroy itself
     * @param e  - the property change event
     */
    private void handleStopSensorChange(java.beans.PropertyChangeEvent e) {
        if (e.getPropertyName().equals("KnownState") && (int) e.getNewValue() == Sensor.ACTIVE
                && e.getSource() instanceof Sensor) {
            stopSensorWentActive((Sensor) e.getSource());
        }
    }

    /**
     * The stopping sensor the train is waiting on has gone active, or has
     * first reported active: stop the train or set a new speed, and stop
     * listening to the sensor. Whichever of the two comes second finds the
     * train no longer waiting on the sensor, and does nothing.
     *
     * @param reported the sensor that went active
     */
    private synchronized void stopSensorWentActive(Sensor reported) {
        if (_stopSensor != null && _stopSensor == reported) {
            Sensor sensor = _stopSensor;
            long firstReportNanos = _stopSensorFirstReportNanos;
            unwatchStopSensor();
            _stoppingBySensor = false;
            _stopSensor = null;
            if (firstReportNanos != 0L && log.isDebugEnabled()) {
                // what stopping at the sensor's first report would save, or has saved
                log.debug("{}: acting on stopping sensor {} {} ms after it first reported", _activeTrain.getTrainName(),
                        sensor.getDisplayName(USERSYS), (System.nanoTime() - firstReportNanos) / 1000000L);
            }
            if (_needSetSpeed) {
                _needSetSpeed = false;
                stopBackstop();
                setSpeedBySignal();
            } else {
                StopBackstop backstop = _backstop;
                if (backstop != null) {
                    // keep watching beyond the Section until the train is given a speed again
                    String section = _currentAllocatedSection == null ? ""
                            : _currentAllocatedSection.getSection().getDisplayName(USERSYS);
                    backstop.sensorStopped(reason -> reportRunPastStop(sensor, section, reason));
                }
                setStopNow();
            }
        }
    }

    /**
     * The stopping sensor stopped the train, but it has run on past the end of
     * the Section it was stopping in: say so, and why, as the sensor leaves the
     * train too little room to stop. The train has already been told to stop.
     *
     * @param sensor  the stopping sensor
     * @param section the name of the Section the train was stopping in
     * @param reason  what showed the train beyond the Section
     */
    private void reportRunPastStop(Sensor sensor, String section, String reason) {
        log.warn("{}: stopping sensor {} stopped the train, but it ran on past the end of Section {}: {}."
                + " The train needs more room to stop than the sensor leaves before the end of the Section;"
                + " move the sensor further from the end, or lower the stopping speed or the loco's"
                + " deceleration (momentum)",
                _activeTrain.getTrainName(), sensor.getDisplayName(USERSYS), section, reason);
    }

    private synchronized void setStopNow() {
        setStopNow(false);
    }

    private synchronized void setStopNow(boolean useSpeedProfile) {
        if (isHeld()) {
            return; // it ran on to here after its operator stopped it: the stop is made once it is let go
        }
        forgetStopByDistance();  // the train stops here, whatever a later fix says
        setTargetSpeedState(STOP_SPEED,useSpeedProfile);
        if (_currentAllocatedSection == null) {  // this may occur if the train is not in the selected block when initially created and the signal is held.
            _activeTrain.setStatus(ActiveTrain.WAITING);
        } else if (_currentAllocatedSection.getNextSection() == null) {
            // wait for train to stop - this lets action items complete in a timely fashion
            waitUntilStopped();
            _activeTrain.setStatus(ActiveTrain.DONE);
        } else {
            _activeTrain.setStatus(ActiveTrain.WAITING);
        }
    }

    /**
     * A train stopping when the Block behind it empties, where that Block is a
     * ghost Block: Dispatcher watches the Block before the ghost, so when that
     * empties the tail is only at the start of the ghost, still to run its
     * length. Stopped at once, the train is left standing on the ghost, a
     * turnout Block as a rule. A train that uses its speed profile, with
     * speeds for its direction, is stopped over the ghost's length instead, so
     * that it stands clear of it; it fits in the Section it stops in, as it
     * does to be stopped this way. Where there is room for it, it goes a
     * little further ({@link #GHOST_MARGIN}, {@link #GHOST_MARGIN_MM}), so that
     * it is clear though it runs slower than its speed profile says, and the
     * ghost is let go of once it stands.
     *
     * @return true if the train is stopped over the ghost's length; false to
     *         stop it at once
     */
    private boolean stopClearOfGhost() {
        float mm = _tailOnGhostMm;
        Block ghost = _ghostBehind;
        _tailOnGhostMm = 0.0f;
        _ghostBehind = null;
        if (mm <= 0.0f || ghost == null || !useSpeedProfile || re == null || re.getSpeedProfile() == null || _autoEngineer == null) {
            return false;
        }
        RosterSpeedProfile profile = re.getSpeedProfile();
        if (!(_autoEngineer.getIsForward() ? profile.hasForwardSpeeds() : profile.hasReverseSpeeds())) {
            return false;
        }
        log.debug("{}: the tail is off the Block before the ghost Block, {}mm of the ghost still to clear: stopping over it",
                _activeTrain.getTrainName(), mm);
        float margin = mm * GHOST_MARGIN + GHOST_MARGIN_MM;
        float room = roomBeyond(ghost) - getMaxTrainLengthMM();
        _stoppingUsingSpeedProfile = true;
        _ghostStoodClearOf = room >= margin ? ghost : null;
        _autoEngineer.slowOverDistance(mm + Math.max(0.0f, Math.min(margin, room)), false);
        return true;
    }

    /** How much further than a ghost Block's length a train goes to stand clear of it, as a share of that length. */
    private static final float GHOST_MARGIN = 0.1f;
    /** And as a distance, mm. */
    private static final float GHOST_MARGIN_MM = 25.0f;

    /**
     * @param ghost a ghost Block behind the train, held for it
     * @return the length from the end of the ghost to the end of the Section
     *         the train is in, mm; 0 if not known
     */
    private float roomBeyond(@Nonnull Block ghost) {
        Block after = GhostHold.blockAfter(ghost);
        AllocatedSection as = _currentAllocatedSection;
        return after == null || as == null || !as.getSection().containsBlock(after) ? 0.0f
                : as.getLengthRemaining(after);
    }

    /**
     * The train has stopped: let go of each ghost or dark Block held for it
     * that it stands clear of. Its tail can't be seen leaving one, so without
     * this the Block would stay occupied for as long as the train stands
     * beyond it. It is clear if it was stopped so as to be, or if by the least
     * train tracking has it come it is its whole length beyond.
     *
     * @param stoodClearOf the ghost Block the stop took it clear of, or null
     */
    private void letGoOfGhostsBehind(@CheckForNull Block stoodClearOf) {
        for (GhostHold h : GhostHold.passedBy(_activeTrain)) {
            if (h.ghost == stoodClearOf || isWhollyBeyond(h.after)) {
                log.debug("{}: stands clear of ghost Block {}", _activeTrain.getTrainName(),
                        h.ghost.getDisplayName(USERSYS));
                h.end();
            }
        }
    }

    /**
     * @param after the Block after a ghost Block, on the train's way
     * @return true if the whole train is known to be beyond the start of it: a
     *         train with a length set, by the least distance train tracking
     *         gives for its head, and the lengths of the Blocks on the way
     */
    private boolean isWhollyBeyond(@Nonnull Block after) {
        TrainHeadPosition tracked = _trackedHead;
        TrainPositionEstimate estimate = tracked == null ? null : tracked.estimate(System.nanoTime());
        if (estimate == null || getMaxTrainLengthMM() <= 0.0f) {
            return false;
        }
        List<Block> route = _activeTrain.getBlockList();
        int from = route.indexOf(after);
        int to = route.indexOf(estimate.getBlock());
        if (from < 0 || to < 0) {
            return false;
        }
        double mm = estimate.getMinMm();
        for (int i = from; i != to; i += Integer.signum(to - from)) {
            mm += route.get(i).getLengthMm();
        }
        return mm >= getMaxTrainLengthMM();
    }

    /**
     * The Block that empties as the train's tail leaves a Block: the Block
     * itself, or for a ghost Block held for a train, the Block before it,
     * which {@link #setStopByBlockOccupancy} watches instead. A train shorter
     * than the ghost has left that Block already when it reaches the Section
     * it stops in: it is past it, so it is stopped at once, not left to wait
     * for the Block to empty again.
     *
     * @param b the Block the train leaves behind
     * @return the Block to check is still occupied
     */
    private static Block tailLeavesWhenEmpty(Block b) {
        Block beforeGhost = GhostHold.blockBefore(b);
        return beforeGhost != null ? beforeGhost : b;
    }

    /**
     * Whether the train has left a Block of its current Section behind it: its
     * head is in a Block further on, and its tail has left this one.
     *
     * @param b the Block
     * @return true if it is behind the train; false if the train is still in
     *         it, or has yet to come to it
     */
    private boolean hasLeft(Block b) {
        Section section = _currentAllocatedSection.getSection();
        if (_currentBlock == null || !section.containsBlock(_currentBlock)) {
            return false; // the head is only now coming into the Section
        }
        int ahead = section.getBlockSequenceNumber(_currentBlock) - section.getBlockSequenceNumber(b);
        if (_currentAllocatedSection.getDirection() == Section.REVERSE) {
            ahead = -ahead;
        }
        return ahead > 0 && tailLeavesWhenEmpty(b).getState() != Block.OCCUPIED
                && isTailClearOfBlock(_activeTrain.getTrainDetection(), b, _activeTrain.getAllocatedSectionList());
    }

    /*
     * When multi block stopping, the stopping block may not be occupied yet.
     */
    private void setStopByBlockOccupancy(boolean ignoreNotOccupied) {
        // note: _stoppingBlock must be set before invoking this method
        Block beforeGhost = GhostHold.blockBefore(_stoppingBlock);
        _tailOnGhostMm = 0.0f;
        _ghostBehind = null;
        if (beforeGhost != null) {
            // a ghost Block is held until the train is clear of it: watch the Block the train came from.
            // When that empties, the tail is only at the start of the ghost, its length still to clear.
            _tailOnGhostMm = Math.max(0.0f, _stoppingBlock.getLengthMm());
            _ghostBehind = _stoppingBlock;
            _stoppingBlock = beforeGhost;
        }
        //  verify that _stoppingBlock is actually occupied, if not stop immediately
        if (_stoppingBlock.getState() == Block.OCCUPIED || ignoreNotOccupied) {
            setDecreasedSpeedBeforeStop();
            _stoppingByBlockOccupancy = true;
            startBackstopForBlockBehind();
        } else {
            setStopNow();
        }
    }

    /**
     * The Block of the previous Section that the train leaves it by, into the
     * Section it is stopping in: the Block to watch for the tail to clear.
     * <p>
     * That is where the route leaves the previous Section for the next one,
     * which need not be the far end of the Section: a train can enter and
     * leave a Section by the same Block, through a turnout, without running
     * through the rest of it. Where the route's exit is not known, the far
     * end of the Section in its direction of travel is taken.
     *
     * @param previous the previous Allocated Section
     * @return the Block, or null if there is none
     */
    @CheckForNull
    static Block blockLeftBehind(AllocatedSection previous) {
        Section s = previous.getSection();
        if (s.getNumBlocks() == 1) {
            return s.getLastBlock();
        }
        Block exit = previous.getExitBlock();
        return (exit != null) ? exit : s.getExitBlock();
    }

    /**
     * Check whether a Block going unoccupied means the tail of the train has
     * left it, so a stop by block occupancy can complete.
     * <ul>
     * <li>"Entire Train": always, the whole train is detected.
     * <li>"Head and Tail": only when no Block behind it, in the train's
     * direction of travel, is still occupied. The middle of the train is not
     * detected, so a Block can go unoccupied when the locomotive leaves it while
     * the tail is still further back; it goes occupied again when the tail
     * arrives, and unoccupied for the last time when the tail leaves.
     * </ul>
     *
     * @param detection         the train detection setting
     * @param block             the Block that has gone unoccupied
     * @param allocatedSections the train's allocated Sections, oldest first
     * @return true if the tail has left the Block
     */
    static boolean isTailClearOfBlock(TrainDetection detection, Block block,
            java.util.List<AllocatedSection> allocatedSections) {
        if (detection != TrainDetection.TRAINDETECTION_HEADANDTAIL) {
            return true;
        }
        return !hasOccupiedBlockBehind(block, allocatedSections);
    }

    /**
     * How long, in milliseconds, a train goes on, or on with its stop, while
     * the detector of the Block its head is in doesn't see it, as with a dirty
     * wheel.
     */
    static final int LOSS_ALLOWED_MS = 500;

    /**
     * How far, in millimetres, a slow train may go over track its detector
     * doesn't see it on: a dirty patch takes a train at its crawl far longer
     * than {@link #LOSS_ALLOWED_MS} to cross.
     */
    static final double LOSS_ALLOWED_MM = 60.0;

    /** The most time, in milliseconds, a slow train is given to go that far. */
    static final int LOSS_ALLOWED_SLOW_MS = 3000;
    // the Block the head was in when it was lost while stopping, for no longer than that; or null
    private volatile Block _lostWhileStopping = null;
    private volatile java.util.TimerTask _lossTimer = null;
    // that Block still once the train is seen in it again, until the head enters another: train
    // tracking then takes the train to be at the start of it, so its figure is no use for the stop
    private volatile Block _lostInWhileStopping = null;
    // the Block the head is in, once its losing the train has been handled; or null
    private volatile Block _lossDealtWith = null;
    // until when the train may yet be seen in it again, on the System.nanoTime() scale
    private volatile long _lossAllowedUntilNanos = 0;

    /**
     * How long, in milliseconds, a train that its Block lost while it stood
     * may take to be seen again once it moves off.
     */
    static final int LOSS_ALLOWED_MOVING_OFF_MS = 3000;
    // the Block that lost the train as it stood waiting, until it is seen again; or null
    private volatile Block _lostWhileStanding = null;
    private volatile AllocatedSection _lostWhileStandingIn = null;

    /**
     * A Block has gone unoccupied. If it is the one the head is in, and that
     * would stop the train at once, as lost, while it is making a stop, leave
     * it to make that stop until it is seen again, and for no longer than
     * {@link #LOSS_ALLOWED_MS}, or a slow train for as long as it takes to go
     * {@link #LOSS_ALLOWED_MM}. The stop it is making takes it no further
     * than it would have. The same for a train on its way that has the next
     * Block too: what it runs on over is its own. If it isn't seen again by
     * then, the change is handled as usual.
     * <p>
     * A train that stands waiting is left waiting, and looked for again once
     * it moves off (see {@link #lookAgainMovingOff}).
     * <p>
     * While the Block behind still shows the tail the train isn't lost, and
     * the change is handled as usual; if the tail then leaves that one, see
     * {@link #mayBeSeenAgain}.
     *
     * @param as the Allocated Section holding the Block
     * @param b  the Block
     * @return true if the change is not to be handled now
     */
    private boolean waitsToBeSeenAgain(AllocatedSection as, Block b) {
        if (b == _lostWhileStopping) {
            if (_lossTimer != null) {
                return true;
            }
            _lostWhileStopping = null; // not seen again in time
            _lossDealtWith = b;
            _lossAllowedUntilNanos = System.nanoTime();
        } else if (b == _currentBlock) {
            if (_lostWhileStopping == null && isLeftToBeSeenAgain(as, b, lossAllowedMs())) {
                return true;
            }
            _lossDealtWith = b;
            _lossAllowedUntilNanos = System.nanoTime() + lossAllowedMs() * 1_000_000L;
        }
        return false;
    }

    /**
     * No Block shows the train, as its tail leaves one. The detector of the
     * head's own may have lost it just then: that Block's change is still to be
     * dealt with, or was no longer ago than the train is allowed to go unseen.
     *
     * @return true if the train may be seen again yet
     */
    private boolean mayBeSeenAgain() {
        Block head = _currentBlock;
        AllocatedSection headIn = _currentAllocatedSection;
        if (head == null || headIn == null || !headIn.getSection().containsBlock(head)) {
            return false;
        }
        long allowedMs = head != _lossDealtWith ? lossAllowedMs()
                : (_lossAllowedUntilNanos - System.nanoTime()) / 1_000_000L;
        return allowedMs > 0 && isLeftToBeSeenAgain(headIn, head, (int) allowedMs);
    }

    /**
     * The Block the head is in doesn't show the train. If that would stop it at
     * once, as lost, leave it to go on for a time, or as it stands.
     *
     * @param as        the Allocated Section holding the Block
     * @param b         the Block the head is in
     * @param allowedMs for how long
     * @return true if it is left so; false if it isn't to be
     */
    private boolean isLeftToBeSeenAgain(AllocatedSection as, Block b, int allowedMs) {
        if (isStandingOnItsWay() && !isShown()) {
            // a detector may not see a train that stands, as it draws little current: it is where it was
            log.info("{}: Block {} no longer shows the train, which is standing: looked for again when it moves off",
                    _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
            _lostWhileStandingIn = as;
            _lostWhileStanding = b;
            return true;
        }
        if (_nextBlock == null ? isStoppingOrRolling()
                : (isStopping() || hasNextBlock()) && _dispatcher.getUseStrictTrainTracking() && !isShown()) {
            waitToSeeAgain(as, b, allowedMs);
            return true;
        }
        return false;
    }

    /** @return true if the train stands, neither making a stop nor at the end of its trip, where losing it would stop it */
    private boolean isStandingOnItsWay() {
        return _autoEngineer != null && _autoEngineer.isStopped() && !isStopping()
                && (_nextBlock == null ? _activeTrain.getStatus() == ActiveTrain.WAITING
                        : _dispatcher.getUseStrictTrainTracking());
    }

    /** @return true if any Section allocated to the train shows occupied */
    private boolean isShown() {
        return _activeTrain.getAllocatedSectionList().stream()
                .anyMatch(as -> as.getSection().getOccupancy() == Section.OCCUPIED);
    }

    /** @return true if the Block the head goes into next is in a Section allocated to the train */
    private boolean hasNextBlock() {
        Block next = _nextBlock;
        return next != null && _activeTrain.getBlockList().contains(next);
    }

    /** Told to stop, a train rolls on while its decoder slows it. */
    private boolean isStoppingOrRolling() {
        return isStopping() || (_autoEngineer != null && _autoEngineer.isStopped());
    }

    /**
     * A train its Block lost while it stood moves off: it is to be seen again
     * soon, there or in the next Block, or it is lost after all.
     */
    private void lookAgainMovingOff() {
        Block b = _lostWhileStanding;
        AllocatedSection as = _lostWhileStandingIn;
        _lostWhileStanding = null;
        if (b != null && as != null && b == _currentBlock && b.getState() != Block.OCCUPIED) {
            waitToSeeAgain(as, b, LOSS_ALLOWED_MOVING_OFF_MS);
        }
    }

    /** @return how long the train may go unseen at the speed it is told to run at, ms */
    private int lossAllowedMs() {
        DccThrottle throttle = _throttle;
        RosterSpeedProfile profile = re == null ? null : re.getSpeedProfile();
        if (throttle == null || profile == null) {
            return LOSS_ALLOWED_MS;
        }
        boolean forward = throttle.getIsForward();
        float speed = (forward ? profile.hasForwardSpeeds() : profile.hasReverseSpeeds())
                ? profile.getSpeed(throttle.getSpeedSetting(), forward) : 0.0f;
        return speed <= 0.0f ? LOSS_ALLOWED_MS
                : (int) Math.max(LOSS_ALLOWED_MS, Math.min(LOSS_ALLOWED_SLOW_MS, 1000.0 * LOSS_ALLOWED_MM / speed));
    }

    private void waitToSeeAgain(AllocatedSection as, Block b, int allowedMs) {
        log.debug("{}: Block {} no longer shows the train, which goes on for up to {} ms",
                _activeTrain.getTrainName(), b.getDisplayName(USERSYS), allowedMs);
        java.util.TimerTask timer = new java.util.TimerTask() {
            @Override
            public void run() {
                _activeTrain.queueBlockStateChange(() -> {
                    if (_lossTimer == this) {
                        _lossTimer = null;
                        // shown occupied again just as the time ran out: that change, waiting to be dealt with
                        // after this, is the train seen again, not come into the Block anew
                        if (b.getState() != Block.OCCUPIED && !_activeTrain.isTerminating()) {
                            handleBlockStateChange(as, b, Block.UNOCCUPIED);
                        }
                    }
                });
            }
        };
        _lostWhileStopping = b;
        _lostInWhileStopping = b;
        _lossTimer = timer;
        jmri.util.TimerUtil.schedule(timer, allowedMs);
    }

    /**
     * @param b a Block that has gone occupied
     * @return true if it is the one the head is in, seen again in time: the
     *         train has not entered it anew
     */
    private boolean isSeenAgainAfterLoss(Block b) {
        boolean dealtWith = b == _lossDealtWith;
        if (dealtWith) {
            _lossDealtWith = null; // seen again: another loss is a new one
        }
        if (b == _turnedRoundIn && b == _currentBlock && _nextBlock == null && !dealtWith
                && b != _lostWhileStopping) {
            // lost just before it turned round there
            log.debug("{}: seen again in Block {}, where it turned round", _activeTrain.getTrainName(),
                    b.getDisplayName(USERSYS));
            return true;
        }
        if (b == _lostWhileStanding) {
            _lostWhileStanding = null;
            log.debug("{}: standing, seen again in Block {}", _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
            return b == _currentBlock;
        }
        if (b != _lostWhileStopping) {
            return false;
        }
        _lostWhileStopping = null;
        _lossTimer = null;
        log.debug("{}: seen again in Block {}", _activeTrain.getTrainName(), b.getDisplayName(USERSYS));
        return b == _currentBlock;
    }

    /**
     * Check whether any Block behind a given Block, in the train's direction
     * of travel through its allocated Sections, is occupied.
     *
     * @param block             the Block
     * @param allocatedSections the train's allocated Sections, oldest first
     * @return true if a Block behind it is occupied; false if none is, or the
     *         Block is not in the allocated Sections
     */
    static boolean hasOccupiedBlockBehind(Block block, java.util.List<AllocatedSection> allocatedSections) {
        return occupiedBlockBehind(block, allocatedSections) != null;
    }

    /**
     * Find the nearest occupied Block behind a given Block, in the train's
     * direction of travel through its allocated Sections.
     *
     * @param block             the Block
     * @param allocatedSections the train's allocated Sections, oldest first
     * @return the Block; null if none behind it is occupied, or the given Block
     *         is not in the allocated Sections
     */
    @CheckForNull
    static Block occupiedBlockBehind(Block block, java.util.List<AllocatedSection> allocatedSections) {
        Block occupiedBehind = null;
        for (AllocatedSection as : allocatedSections) {
            java.util.List<Block> blocks = as.getSection().getBlockList();
            boolean reverse = as.getDirection() == Section.REVERSE;
            for (int i = 0; i < blocks.size(); i++) {
                Block b = blocks.get(reverse ? blocks.size() - 1 - i : i);
                if (b == block) {
                    return occupiedBehind;
                }
                if (b.getState() == Block.OCCUPIED) {
                    occupiedBehind = b;
                }
            }
        }
        return null;
    }

    /**
     * The Blocks the head has entered, for each Section the train has had
     * allocated since, and since the train last turned round. A Section
     * allocated again, as on a circuit, starts afresh.
     */
    private final Map<AllocatedSection, Set<Block>> _headHasBeenIn = new ConcurrentHashMap<>();

    // the Blocks the tail was seen to leave as the train made a stop by distance, kept in the same way
    private final Map<AllocatedSection, Set<Block>> _tailHasLeft = new ConcurrentHashMap<>();

    /**
     * Note a Block of the train's, and forget those of Sections it has left.
     *
     * @return true if the Block was not noted before
     */
    private boolean note(Map<AllocatedSection, Set<Block>> noted, AllocatedSection as, Block b) {
        noted.keySet().retainAll(_activeTrain.getAllocatedSectionList());
        return noted.computeIfAbsent(as, k -> ConcurrentHashMap.newKeySet()).add(b);
    }

    /** How far the head has gone into its Block, at least and at most, mm. */
    private static class HeadInBlock {
        final double leastMm;
        final double mostMm;

        HeadInBlock(double leastMm, double mostMm) {
            this.leastMm = leastMm;
            this.mostMm = mostMm;
        }
    }

    /**
     * @return how far the head has gone into its Block: as train tracking has
     *         it, but for an error in its speed and the detectors' timing;
     *         without an estimate, anywhere in the Block
     */
    @Nonnull
    private HeadInBlock getHeadInBlock() {
        Block b = _currentBlock;
        float lengthMm = b == null ? 0.0f : b.getLengthMm();
        double mostMm = lengthMm > 0.0f ? lengthMm : Double.MAX_VALUE;
        TrainHeadPosition tracked = _trackedHead;
        TrainPositionEstimate estimate = tracked == null ? null : tracked.estimate(System.nanoTime());
        if (tracked == null || estimate == null || estimate.getBlock() != b || estimate.isLimitedByBlock()) {
            return new HeadInBlock(0.0, mostMm);
        }
        float fraction = tracked.isSpeedMeasured() ? TAIL_FIX_MEASURED_FRACTION : TAIL_FIX_UNMEASURED_FRACTION;
        return new HeadInBlock(Math.max(0.0, estimate.getMinMm() * (1.0f - fraction) - TAIL_FIX_SLACK_MM),
                Math.min(mostMm, estimate.getMaxMm() * (1.0f + fraction) + TAIL_FIX_SLACK_MM));
    }

    /**
     * As a train detected at its head and tail turns round, take the Block its
     * tail is in for the one its head is in now. The Blocks between can show
     * empty, under its middle.
     * <p>
     * Only where the tail can't have come into the Block the head was in: the
     * head has not gone in as far as the train is long. The tail shows where it
     * is, so it is then in the nearest Block back that is occupied, or in one
     * next to that, occupied as well, if the train reaches that far. Only
     * Sections the train holds are looked at. A train that may be all in the
     * Block its head was in stays there: what is occupied behind it may not be
     * the train.
     * <p>
     * The train has been in the Blocks passed over: what comes into them now is
     * more of it.
     *
     * @param inBlock how far the head had gone into its Block
     * @return true if the tail is in a Block behind the one the head was in,
     *         which is now the current Block; false if that isn't so, or isn't
     *         certain, and for a train detected in another way
     */
    private boolean isHeadFoundAtTail(@Nonnull HeadInBlock inBlock) {
        float trainMm = getMaxTrainLengthMM();
        if (_activeTrain.getTrainDetection() != TrainDetection.TRAINDETECTION_HEADANDTAIL
                || inBlock.mostMm >= trainMm) {
            return false;
        }
        // the Blocks on the way back, and the Section of each: the last Section allocated first
        List<AllocatedSection> sections = _activeTrain.getAllocatedSectionList();
        sections.sort(Comparator.comparingInt(AllocatedSection::getAllocationNumber).reversed());
        List<Block> back = new ArrayList<>();
        List<AllocatedSection> backIn = new ArrayList<>();
        for (AllocatedSection as : sections) {
            List<Block> blocks = new ArrayList<>(as.getSection().getBlockList());
            if (as.getDirection() == Section.REVERSE) {
                Collections.reverse(blocks);
            }
            back.addAll(blocks);
            backIn.addAll(Collections.nCopies(blocks.size(), as));
        }
        int head = back.indexOf(_currentBlock);
        if (head < 0) {
            return false;
        }
        // one that has just emptied counts only if no other shows the tail: the tail may have left it, and if it is
        // still there the train is seen to come into it as it sets off
        int tail = findTail(back, head, inBlock.leastMm, false);
        if (tail == head) {
            tail = findTail(back, head, inBlock.leastMm, true);
        }
        if (tail == head) {
            return false;
        }
        for (int i = head; i < tail; i++) {
            note(_headHasBeenIn, backIn.get(i), back.get(i));
        }
        _previousBlock = back.get(tail - 1);
        _currentBlock = back.get(tail);
        _turnedRoundIn = _currentBlock;
        log.debug("{}: turned round with its head now in {}", _activeTrain.getTrainName(),
                _currentBlock.getDisplayName(USERSYS));
        return true;
    }

    /**
     * @param back    the Blocks on the way back
     * @param head    which of them the head was in
     * @param leastMm how far the head had gone into it, at least
     * @param justWas true to count one that showed occupied until a moment ago
     * @return which of them the tail is in: the last of the nearest that show
     *         the train, as far as it reaches; head if none does
     */
    private int findTail(List<Block> back, int head, double leastMm, boolean justWas) {
        float trainMm = getMaxTrainLengthMM();
        double toBlockMm = leastMm;
        int tail = head;
        for (int i = head + 1; i < back.size() && toBlockMm < trainMm; i++) {
            Block b = back.get(i);
            if (b.getState() == Block.OCCUPIED || (justWas && isShownOrJustWas(b))) {
                tail = i;
            } else if (tail != head) {
                break;
            }
            toBlockMm += b.getLengthMm();
        }
        return tail;
    }

    /**
     * Note the Block the head stands in as the train starts or has turned
     * round, and those before it in its Section: it is not seen to enter them.
     *
     * @param as the Allocated Section the head is in
     */
    private void noteWhereHeadStands(@CheckForNull AllocatedSection as) {
        Block head = _currentBlock;
        if (as == null || head == null) {
            return;
        }
        List<Block> blocks = new ArrayList<>(as.getSection().getBlockList());
        if (as.getDirection() == Section.REVERSE) {
            Collections.reverse(blocks);
        }
        int at = blocks.indexOf(head);
        if (at >= 0) {
            _headHasBeenIn.computeIfAbsent(as, k -> ConcurrentHashMap.newKeySet()).addAll(blocks.subList(0, at + 1));
        }
    }

    /**
     * @param as the Allocated Section holding a Block that went occupied
     * @param b  the Block
     * @return true if it is behind the train's head: the head has been in it and
     *         gone on, or it comes before the head's Block in the same Section
     */
    private boolean isBehindHead(AllocatedSection as, Block b) {
        Block head = _currentBlock;
        if (head == null || b == head) {
            return false;
        }
        List<Block> blocks = as.getSection().getBlockList();
        int at = blocks.indexOf(head);
        if (at >= 0) {
            return (blocks.indexOf(b) < at) == (as.getDirection() != Section.REVERSE);
        }
        return _headHasBeenIn.getOrDefault(as, Set.of()).contains(b);
    }

    /**
     * Before stopping by sensor alone, or by clearing previous block,
     * set the speed to the user defined preference.
     */
    private void setDecreasedSpeedBeforeStop() {
        float signalSpeed = stoppingSignalSpeed();
        if (getThrottleSettingFromSpeed(signalSpeed) < getTargetSpeed()) {
            if (useSpeedProfile && _currentRampRate == RAMP_SPEEDPROFILE) {
                // over 75 percent of what is left
                setTargetSpeed(lengthToStopIn(_stopBySpeedProfileAdjust * 0.75f), getThrottleSettingFromSpeed(signalSpeed));
            } else if (useSpeedProfile) {
                // use 75 percent or normal amount, dont clear isstopping for ramping.
                setTargetSpeedByProfile(signalSpeed,_stopBySpeedProfileAdjust*0.75f,false);
            } else {
                setTargetSpeed(signalSpeed/100.0f);
            }
        } else if (_goesOnToStop) {
            // it stands short of its stop: it goes on to it at this speed
            _autoEngineer.setSpeedImmediate(useSpeedProfile ? getThrottleSettingFromSpeed(signalSpeed) : signalSpeed / 100.0f);
        }
        _goesOnToStop = false;
    }

    ///**
    // * Sets the throttle percent unless it is already less than the new setting
    // * @param throttleSetting  Max ThrottleSetting required.
    // */
    //private synchronized void setToAMaximumThrottle(float throttleSetting) {
    //    if (throttleSetting < getTargetSpeed()) {
    //        setTargetSpeed(throttleSetting);
    //    }
    //}

    /**
     * Calculates the throttle setting for a given speed.
     * @param speed  the unadjusted speed.
     * @return - throttle setting (a percentage)
     */
    private synchronized float getThrottleSettingFromSpeed(float speed) {
        if (useSpeedProfile) {
            float throttleSetting = _activeTrain.getRosterEntry().getSpeedProfile()
                    .getThrottleSettingFromSignalMapSpeed(speed, getForward());
            return throttleSetting;
        }
        if (_activeTrain.getSignalType() == DispatcherFrame.SIGNALMAST) {
            float mls;
            SignalMast mast = _controllingSignalMast; // looked at once, as in setSpeedBySignalMast
            if (mast != null) {
                mls = mast.getSignalSystem().getMaximumLineSpeed();
            } else {
                //plan B
                mls = _dispatcher.getMaximumLineSpeed();
            }
            float throttleSetting = (speed / mls);
            return throttleSetting;
        } else
            return speed/100.0f;
    }


    /**
     * sets the throttle based on an index number into _speedRatio array
     * @param speedState  Index value
     */
    private synchronized void setTargetSpeedState(int speedState) {
        setTargetSpeedState(speedState,false);
    }

    /**
     * sets the throttle based on an index number into _speedRatio array
     * @param speedState  Index value
     * @param stopBySpeedProfile if true use speed profile
     */
    private synchronized void setTargetSpeedState(int speedState,boolean stopBySpeedProfile) {
        log.trace("{}: setTargetSpeedState:({})",_activeTrain.getTrainName(),speedState);
        if (_currentAllocatedSection == null) {
            log.debug("_currentAllocatedSection == null in setTargetSpeedState");
            return;
        }
        _autoEngineer.slowToStop(false);

        float stoppingDistanceAdjust =  _stopBySpeedProfileAdjust *
                ( _activeTrain.isTransitReversed() ?
                        _currentAllocatedSection.getTransitSection().getRevStopPerCent() :
                            _currentAllocatedSection.getTransitSection().getFwdStopPerCent());
        log.debug("stoppingDistanceAdjust[{}] isReversed[{}] stopBySpeedProfileAdjust[{}]",stoppingDistanceAdjust,
                _activeTrain.isTransitReversed(),_stopBySpeedProfileAdjust );
        float stopOver = stopBySpeedProfile ? lengthToStopIn(stoppingDistanceAdjust) : 0.0f;
        if (speedState > STOP_SPEED) {
            tellToRun();
            if (_currentRampRate == RAMP_SPEEDPROFILE && useSpeedProfile) {
                // we are going to ramp up  / down using section length and speed profile, to the speed of the
                // state with the train's speed factor, as below; the speed profile keeps it within the train's limits
                runAt(_currentAllocatedSection.getLengthRemaining(_currentBlock)
                        * stoppingDistanceAdjust, _speedRatio[speedState] * _speedFactor);
            } else {
                setTargetSpeed(_speedRatio[speedState]);
            }
        } else if (stopOver > 0.0f) {
            // we are going to stop by profile
            if (_goesOnToStop) {
                setDecreasedSpeedBeforeStop();
            }
            _stoppingUsingSpeedProfile = true;
            _autoEngineer.setTargetSpeed(stopOver, 0.0f);
        } else {
            _goesOnToStop = false;
            if (stopBySpeedProfile) {
                log.debug("{}: its head may be as far into {} as it is to stop: stops now", _activeTrain.getTrainName(),
                        _currentBlock == null ? "" : _currentBlock.getDisplayName(USERSYS));
            }
            _autoEngineer.setHalt(true);
            setTargetSpeed(0.0f);
        }
    }

    private synchronized void setTargetSpeedByProfile(float speedState, float stopBySpeedProfileAdjust, boolean cancelStopping) {
        // the speed comes in as units of warrents (mph, kph, mm/s etc)
        try {
            float throttleSetting = _activeTrain.getRosterEntry().getSpeedProfile().getThrottleSettingFromSignalMapSpeed(speedState, getForward());
            log.debug("{}: setTargetSpeedByProfile: {} SpeedState[{}]",
                    _activeTrain.getTrainName(),
                    throttleSetting,
                    speedState);
            if (throttleSetting > 0.009 && _currentRampRate != RAMP_SPEEDPROFILE && useSpeedProfile) {
                if (cancelStopping) {tellToRun();}
                setTargetSpeed(throttleSetting); // apply speed factor and max
            } else if (throttleSetting > 0.009) {
                if (cancelStopping) {tellToRun();}
                setTargetSpeed(_currentAllocatedSection.getLengthRemaining(_currentBlock)  * stopBySpeedProfileAdjust , throttleSetting);
            } else if (useSpeedProfile && _stopBySpeedProfile) {
                noteToldToRun(false);
                setTargetSpeed(0.0f);
                _stoppingUsingSpeedProfile = true;
                float stopOver = lengthToStopIn(stopBySpeedProfileAdjust);
                if (stopOver > 0.0f) {
                    _autoEngineer.setTargetSpeed(stopOver, 0.0f);
                } else {
                    _autoEngineer.setHalt(true);
                }
            } else {
                _autoEngineer.slowToStop(false);
                setTargetSpeed(0.0f);
                _autoEngineer.setHalt(true);
            }
        } catch (Exception ex) {
            log.error("setTargetSpeedByProfile crashed - Emergency Stop: ", ex );
            _autoEngineer.slowToStop(false);
            setSpeedImmediate(-1); //Estop;
            _autoEngineer.setHalt(true);
        }
    }

    /**
     * Pass in speed as shown on dialogs, and convert to decimal speed needed by
     * throttle.
     */
    private synchronized void setTargetSpeedValue(float speed) {
        log.debug("{}: setTargetSpeedValue: Speed[{}]",_activeTrain.getTrainName(),speed);
        if (useSpeedProfile) {
            setTargetSpeedByProfile(speed,_stopBySpeedProfileAdjust,true);
            return;
        }
        _autoEngineer.slowToStop(false);
        float mls;
        SignalMast mast = _controllingSignalMast; // looked at once, as in setSpeedBySignalMast
        if (mast != null) {
            mls = mast.getSignalSystem().getMaximumLineSpeed();
        } else {
            mls = _dispatcher.getMaximumLineSpeed();
        }
        float decSpeed = (speed / mls);
        if (decSpeed > 0.0f) {
            tellToRun();
            setTargetSpeed(decSpeed);
        } else {
            setTargetSpeed(0.0f);
            _autoEngineer.setHalt(true);
        }
    }

    private int getBlockLength(Block b) {
        if (b == null)
            return (0);
        return (int) b.getLengthMm();
        //        float fLength = b.getLengthMm() / (float) _dispatcher.getScale().getScaleFactor();
        //        if (_dispatcher.getUseScaleMeters()) {
        //            return (int) (fLength * 0.001f);
        //        }
        //        return (int) (fLength * 0.00328084f);
    }

    /**
     * Initiates running in manual mode with external throttle.
     * <p>
     * This method is triggered by an action in the Transit. The throttle in use
     * for automatic operation is dispatched.
     */
    protected void initiateWorking() {
        if (_activeTrain.getStatus() != ActiveTrain.WORKING) {
            _activeTrain.setMode(ActiveTrain.DISPATCHED);
            _activeTrain.setStatus(ActiveTrain.WORKING);
            saveSpeedAndDirection();
            _heldOnItsWay = false; // worked by hand, it is given back wherever it then stands
            if (_autoEngineer != null) {
                _autoEngineer.setHalt(true);
                waitUntilStopped();
                _autoEngineer.abort();
                _autoEngineer.followDecoder(false);
                // the operator takes the loco over: with its brake off
                stopFollowingSpeedWithBrakeFunctions(true);
                _autoEngineer.stopFollowingSpeed();
                InstanceManager.throttleManagerInstance().releaseThrottle(_throttle, this);
                _autoEngineer = null;
                _throttle = null;
            }
            _taskWhenGivenBack = NO_TASK;
            _placeGiven = new Place();
        }
    }

    // what is to be done where a person has driven the train to, such as ending its trip, once it is given back
    private int _taskWhenGivenBack = NO_TASK;

    // where Dispatcher had the train when it was given to a person to drive; null when it isn't, or can't go back there
    private volatile Place _placeGiven = null;

    /** Where Dispatcher has the train. */
    private final class Place {
        private final Block previousBlock = _previousBlock;
        private final Block block = _currentBlock;
        private final Block nextBlock = _nextBlock;
        private final AllocatedSection previousSection = _previousAllocatedSection;
        private final AllocatedSection section = _currentAllocatedSection;
        private final Section nextSection = _nextSection;
        private final boolean allocationHeld = _activeTrain.holdAllocation();
    }

    /**
     * Whether a train driven by hand to the end of its way has come back into
     * a Section behind that.
     *
     * @param as the Section it has gone into a Block of
     * @return true if it has
     */
    private boolean isDrivenBack(AllocatedSection as) {
        return _placeGiven != null && _nextBlock == null && as != _currentAllocatedSection;
    }

    /**
     * Find a train that is given back by the person who drove it. Dispatcher
     * has followed it on along its Transit. Where it has been brought back
     * instead to the Block it was in when it was given to its driver, Dispatcher
     * has it there again, with the Sections beyond still to be entered.
     *
     * @return true if the train is where Dispatcher now has it; false if it
     *         isn't, so that it can't be run
     */
    private boolean findWhereGivenBack() {
        Place given = _placeGiven;
        _placeGiven = null;
        if (!_dispatcher.getHasOccupancyDetection() || _currentBlock == null
                || _currentBlock.getState() != Block.UNOCCUPIED) {
            return true;
        }
        if (given == null || given.block == null || given.block.getState() != Block.OCCUPIED
                || !_activeTrain.isInAllocatedList(given.section)) {
            // where in its Section isn't known, or it isn't in it
            return _currentAllocatedSection.getSection().getOccupancy() == Section.OCCUPIED;
        }
        log.debug("{}: given back in Block {}, where its driver took it over", _activeTrain.getTrainName(),
                given.block.getDisplayName(USERSYS));
        _previousBlock = given.previousBlock;
        _currentBlock = given.block;
        _nextBlock = given.nextBlock;
        _stoodIn = _currentBlock; // anywhere in it
        _previousAllocatedSection = given.previousSection;
        _currentAllocatedSection = given.section;
        _nextSection = given.nextSection;
        _activeTrain.setNextBlock(_currentBlock, _nextBlock);
        _activeTrain.holdAllocation(given.allocationHeld);
        _taskWhenGivenBack = NO_TASK; // that was to be done further on
        for (AllocatedSection as : _activeTrain.getAllocatedSectionList()) {
            if (as.getAllocationNumber() >= given.section.getAllocationNumber()) {
                as.reset();
            }
        }
        return true;
    }

    /**
     * Returns when train is stopped.
     * <p>
     * Note: Provides for _autoEngineer becoming null during wait Ties up the
     * current autoActiveTrain thread.
     */
    protected void waitUntilStopped() {
        boolean doneWaiting = false;
        while (!doneWaiting) {
            if (_autoEngineer != null) {
                doneWaiting = _autoEngineer.isStopped();
            } else {
                doneWaiting = true;
            }
            if (!doneWaiting) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    // ignore this exception
                }
            }
        }
    }

    /**
     * Resumes automatic running after a working session using an external
     * throttle This method is triggered by the dispatcher hitting the "Resume
     * Auto Running" button A new throttle is acquired to allow automatic
     * running to resume, once the turnouts of the train's Sections are set for
     * it again.
     */
    protected void resumeAutomaticRunning() {
        if (isWithEngineer()) {
            setTurnoutsAgain(this::takeOverAgain);
        }
    }

    /**
     * Set the turnouts of the train's Sections for it again, before it is run
     * automatically again: see {@link AutoTurnouts#setAgain}.
     *
     * @param then what to do when they are set; not done if one can't be
     */
    void setTurnoutsAgain(Runnable then) {
        _dispatcher.getAutoTurnoutsHelper().setAgain(_activeTrain, then);
    }

    private boolean isWithEngineer() {
        return _activeTrain.getStatus() == ActiveTrain.WORKING || _activeTrain.getStatus() == ActiveTrain.READY;
    }

    private void takeOverAgain() {
        if (isWithEngineer()) {
            _autoTrainAction.cancelDoneSensor();
            if (initialize()) {
                _resumingAutomatic = true;
            } else {
                log.error("Failed to initialize throttle when resuming automatic mode.");
            }
        }
    }

    /**
     * Pause the auto active train for a specified number of fast clock minutes.
     *
     * @param fastMinutes the number of minutes to pause the train
     * @return the thread waiting on the pause or null if already paused
     */
    public Thread pauseTrain(int fastMinutes) {
        if (_pausingActive)
            // if a pause train thread is currently active, ignore this call
            return (null);
        Runnable pauseTrain = new PauseTrain(fastMinutes);
        Thread tPause = jmri.util.ThreadingUtil.newThread(pauseTrain, "pause train " + _activeTrain.getTrainName());
        tPause.start();
        return tPause;
    }

    public void terminate() {
        // stop the train and release its throttle. Interrupting the actions
        // ends any horn being sounded, which turns the horn off first. A train
        // that has ended its trip first runs its actions for when it stops.
        boolean tripEnded = _activeTrain.hasEndedTrip();
        if (tripEnded) {
            _autoTrainAction.runStopActionsAtTripEnd();
        }
        _autoTrainAction.clearRemainingActions(tripEnded);
        waitForHornsOff();
        // a terminated train has no stop tasks left to run, nor a stop to wait for
        _waitForTrainToStop = null;
        HeadReckoner reckoner = _headReckoner;
        _headReckoner = null;
        if (reckoner != null) {
            reckoner.dispose();
        }
        _trackedHeadEnded = true;
        TrainHeadPosition tracked = _trackedHead;
        _trackedHead = null;
        if (tracked != null) {
            jmri.util.ThreadingUtil.runOnLayoutEventually(tracked::dispose);
        }
        synchronized (this) {
            cancelStoppingBySensor();
            forgetStopAhead();
        }
        if (_autoEngineer != null) {
            // stopped at once, and nothing can set a speed from now on, so
            // there is nothing to wait for
            _autoEngineer.stopForGood();
            _autoEngineer.followDecoder(false);
            stopFollowingSpeedWithBrakeFunctions(false);
            _autoEngineer.stopFollowingSpeed();
            InstanceManager.throttleManagerInstance().releaseThrottle(_throttle, this);
        }
    }

    public void dispose() {
        if (_controllingSignalMast != null && _conSignalMastListener != null) {
            _controllingSignalMast.removePropertyChangeListener(_conSignalMastListener);
        }
        _controllingSignalMast = null;
        _conSignalMastListener = null;
        stopWatchingProtectedBlock();
        stopWaitingForTurnout();
        watchStopSensorOf(null);
    }

    // the wait for the train to stop whose stop tasks are still to run, null if none
    private volatile WaitForTrainToStop _waitForTrainToStop = null;

    /**
     * Run the stop tasks once the train has stopped. A train has one pending
     * stop: if it is already waiting to stop, that wait carries on, taking
     * this task unless it already has one. Cancelling the stop, or terminating
     * the train, drops it.
     *
     * @param task the stop task
     */
    private synchronized void startWaitForTrainToStop(int task) {
        if (_waitForTrainToStop != null) {
            if (_waitForTrainToStop._task == NO_TASK) {
                _waitForTrainToStop._task = task;
            } else if (task != NO_TASK && task != _waitForTrainToStop._task) {
                log.debug("{}: already stopping with task[{}], task[{}] not run",
                        _activeTrain.getTrainName(), _waitForTrainToStop._task, task);
            }
            return;
        }
        _waitForTrainToStop = new WaitForTrainToStop(task);
        startWait(_waitForTrainToStop);
    }

    private void startWait(WaitForTrainToStop wait) {
        Thread tWait = jmri.util.ThreadingUtil.newThread(wait,
                "Wait for stop " + getActiveTrain().getActiveTrainName());
        tWait.start();
    }

    private synchronized void runStopTasks(WaitForTrainToStop wait) {
        if (_waitForTrainToStop != wait) {
            log.debug("{}: stop cancelled, task[{}] not run", _activeTrain.getTrainName(), wait._task);
            return;
        }
        if (isHeld() || (_autoEngineer != null && !_autoEngineer.isStopped())) {
            startWait(wait); // held meanwhile, or let go and on its way again
            return;
        }
        _waitForTrainToStop = null;
        log.trace("executing task[{}]", wait._task);
        executeStopTasks(wait._task);
    }

    // _________________________________________________________________________________________
    // This class waits for train stop in a separate thread
    class WaitForTrainToStop implements Runnable {

        public WaitForTrainToStop(int task) {
            _task = task;
        }

        @Override
        public void run() {
            boolean waitingOnTrain = true;
            try {
                while (waitingOnTrain && _waitForTrainToStop == this) {
                    if ((getAutoEngineer() != null) && (getAutoEngineer().isStopped()) && !isHeld()) {
                        waitingOnTrain = false;
                    } else {
                        Thread.sleep(_delay);
                    }
                }
                // the stop tasks change the train, its Sections and sensors: do them on the layout
                // thread (Swing thread), where the train's events are handled under the same lock
                jmri.util.ThreadingUtil.runOnLayoutEventually(() -> endWaitForStop(this));
            } catch (InterruptedException e) {
                log.warn("Waiting for train to stop interrupted - stop tasks not executing");
            } catch (Exception e) {
                log.error("Waiting for train to stop crashed - stop tasks not executing.", e);
            }
        }

        private final int _delay = 91;
        private int _task = 0;
        private boolean _actionsRun = false; // on the layout thread only
    }

    /**
     * The train that a wait is for has stopped. If its trip ends here, or
     * turns back, perhaps at once, its actions for when it stops are run
     * first. As one of them may have terminated the train, or handed it over
     * to be driven by hand, the wait then looks at the train again before the
     * stop task is run. Called on the layout thread (Swing thread).
     *
     * @param wait the wait
     */
    private void endWaitForStop(WaitForTrainToStop wait) {
        if (_waitForTrainToStop != wait || wait._task == NO_TASK || wait._actionsRun) {
            runStopTasks(wait);
            return;
        }
        wait._actionsRun = true;
        _autoTrainAction.trainHasStopped();
        jmri.util.ThreadingUtil.newThread(wait, "Wait for stop " + _activeTrain.getActiveTrainName()).start();
    }

    /**
     * Pause the train in a separate thread. Train is stopped, then restarted
     * after specified number of fast Minutes have elapsed.
     */
    class PauseTrain implements Runnable {
        /**
         * Create a PauseTrain
         *
         * @param fastMinutes the number of fast clock minutes to pause the
         *                    train
         */
        public PauseTrain(int fastMinutes) {
            _fastMinutes = fastMinutes;
        }

        /**
         * Waits on this thread, holding no lock. The train's own work, stopping
         * it, setting its status and starting it again, is done on the layout
         * thread (Swing thread), where the train's sensor and Block events are
         * handled under the same lock.
         * <p>
         * A pause once begun runs its time and sets the train going again, also
         * where the train has left the Section the pause was for, as when it ran on
         * while stopping: leaving a Section cancels its actions, which interrupts
         * this thread. Only terminating the train ends it. A train its operator has
         * stopped meanwhile stays stopped when the pause is up, and one given to
         * its operator to run by hand stays so.
         */
        @Override
        public void run() {
            // set to pause at a fast ramp rate
            _taskAfterPause = NO_TASK;
            _pausingActive = true;
            jmri.util.ThreadingUtil.runOnLayout(() -> {
                // TODO: use stop in section or block?
                _savedRampRate = getRampRate();
                setCurrentRampRate(RAMP_FAST);
                stopInCurrentSection(NO_TASK);
            });
            // wait for train to stop
            boolean waitNow = true;
            while (waitNow && !_activeTrain.isTerminating()) {
                try {
                    Thread.sleep(101);
                    if (_autoEngineer != null) {
                        if (_autoEngineer.isStopped()) {
                            waitNow = false;
                        }
                    } else {
                        waitNow = false;
                    }
                } catch (InterruptedException e) {
                    log.trace("InterruptedException while waiting to stop for pause: the train has left the Section", e);
                }
            }
            jmri.util.ThreadingUtil.runOnLayout(this::showPaused);
            // wait for specified fast clock time
            Timebase _clock = InstanceManager.getDefault(jmri.Timebase.class);
            java.beans.PropertyChangeListener _clockListener = (java.beans.PropertyChangeEvent e) -> {
                _fastMinutes--;
            };
            _clock.addMinuteChangeListener(_clockListener);
            // wait for fast minutes to tick away
            waitNow = true;
            while (waitNow && !_activeTrain.isTerminating()) {
                try {
                    Thread.sleep(501);
                    if (_fastMinutes <= 0) {
                        waitNow = false;
                    }
                } catch (InterruptedException e) {
                    log.trace("InterruptedException while paused: the train has left the Section", e);
                }
            }
            _clock.removeMinuteChangeListener(_clockListener);
            jmri.util.ThreadingUtil.runOnLayoutEventually(this::goOn);
        }

        /**
         * @return true if the train has ended, or been given to its operator by
         *         Go to Manual Mode: its status is no longer the pause's to set.
         *         Resume Auto Running needs the status it has
         */
        private boolean isOver() {
            int status = _activeTrain.getStatus();
            return _activeTrain.isTerminating() || status == ActiveTrain.WORKING || status == ActiveTrain.READY;
        }

        private void showPaused() {
            if (isOver()) {
                return;
            }
            if (_activeTrain.getStatus() == ActiveTrain.STOPPED) {
                // its operator stopped it as it was stopping: it pauses if it is resumed before the pause is up
                setSavedStatus(ActiveTrain.PAUSED);
            } else {
                _activeTrain.setStatus(ActiveTrain.PAUSED);
            }
        }

        private void goOn() {
            _pausingActive = false;
            if (isOver()) {
                return;
            }
            setCurrentRampRate(_savedRampRate);
            if (_activeTrain.getStatus() == ActiveTrain.STOPPED) {
                // stopped meanwhile, by its operator or as track power went off: it goes on when it is resumed
                setSavedStatus(ActiveTrain.RUNNING);
                return;
            }
            _activeTrain.setStatus(ActiveTrain.RUNNING);
            if (_taskAfterPause != NO_TASK) {
                executeStopTasks(_taskAfterPause);
            } else {
                // Set speed by signal also works if signal missing
                // so we dont need to restore a previous value.
                setSpeedBySignal();
            }
        }
        private int _fastMinutes = 0;
        private int _savedRampRate = RAMP_NONE;
    }

    // _________________________________________________________________________________________
    // this class handles the interface with the throttle
    // (This class started from code by Pete Cressman contained in Warrant.java.)
    /**
     * The speed factor given to RosterSpeedProfile's planners: 1, since they
     * send their settings straight to the throttle, so those settings must be
     * the throttle's actual ones.
     */
    private static final float NO_SPEED_FACTOR = 1.0f;

    /**
     * Holds a ghost Block's sensor active, or a dark Block occupied, while a
     * train is on it. A ghost Block of no length is held only until the Block
     * before it empties, as before. Neither has a detector, so the train's tail can't be seen leaving it:
     * it has left once the Blocks either side of the ghost on the train's
     * route are both empty, the one before it emptied and the one after it
     * entered and emptied. Clearing the sensor when only the Block before
     * empties, as before, freed the ghost (often a turnout) with the end
     * of the train still on it, so another train could be given it.
     */
    static class GhostHold implements PropertyChangeListener {
        // by identity: Blocks are equal by system name, and a Block may be replaced by one of the same name
        private static final java.util.Map<Block, GhostHold> HELD =
                java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
        private final Block ghost;
        private Block before;
        private Block after;
        private final boolean untilClear;
        // the train it is held for; null if not known, when any train in the Block after it counts
        @CheckForNull
        private final ActiveTrain train;
        private boolean afterEntered = false;

        /**
         * @return true if a train is holding this ghost Block
         * @param ghost a ghost Block
         */
        static boolean isHeld(Block ghost) {
            return HELD.containsKey(ghost);
        }

        /**
         * The Block a train came into a held ghost Block from. Its tail is
         * off that Block when it empties, the moment the ghost's sensor
         * used to be cleared, so a stop that watches the ghost watches it
         * instead.
         *
         * @param ghost a Block
         * @return the Block before it, if a train is holding it; else null
         */
        @CheckForNull
        static Block blockBefore(Block ghost) {
            GhostHold h = HELD.get(ghost);
            return h == null ? null : h.before;
        }

        /**
         * @param ghost a Block
         * @return the Block after it on the way of the train it is held for,
         *         as far as is known; null if it isn't, or isn't held
         */
        @CheckForNull
        static Block blockAfter(Block ghost) {
            GhostHold h = HELD.get(ghost);
            return h == null ? null : h.after;
        }

        /**
         * @param train a train
         * @return the holds of ghost Blocks held until this train is clear of
         *         them, that its head has gone beyond and whose Block before
         *         it has left
         */
        static List<GhostHold> passedBy(ActiveTrain train) {
            List<GhostHold> passed;
            synchronized (HELD) {
                passed = new ArrayList<>(HELD.values());
            }
            passed.removeIf(h -> h.train != train || !h.untilClear || h.after == null || !h.afterEntered
                    || h.before.getState() != Block.UNOCCUPIED);
            return passed;
        }

        /**
         * @param ghost      the ghost or dark Block
         * @param before     the Block the train comes from
         * @param after      the Block the train goes into after it, if known
         * @param untilClear true to hold it until the train is clear of it;
         *                   false to clear it when the Block before empties
         */
        GhostHold(Block ghost, Block before, @CheckForNull Block after, boolean untilClear) {
            this(ghost, before, after, untilClear, null);
        }

        /**
         * @param ghost      the ghost or dark Block
         * @param before     the Block the train comes from
         * @param after      the Block the train goes into after it, if known
         * @param untilClear true to hold it until the train is clear of it;
         *                   false to clear it when the Block before empties
         * @param train      the train it is held for: the Block after it
         *                   counts as entered only while it is on that
         *                   train's route, not when another train goes into
         *                   it
         */
        GhostHold(Block ghost, Block before, @CheckForNull Block after, boolean untilClear,
                @CheckForNull ActiveTrain train) {
            this.ghost = ghost;
            this.before = before;
            this.after = untilClear ? after : null;
            this.untilClear = untilClear;
            this.train = train;
        }

        /**
         * @return true if a Block is on the route of the train the ghost is
         *         held for, or that train is not known
         */
        private boolean onTrainsRoute(Block b) {
            return train == null || train.getBlockList().contains(b);
        }

        /**
         * A train reverses: each ghost Block of its route that is held for it
         * is now watched from the side the train is on, the Block next to the
         * ghost on its route that it occupies, and stays occupied while the
         * train comes back through it. The side is found from the layout as
         * it is now, not from what the hold saw going the other way, which
         * may not be complete when the train reverses.
         *
         * @param route the Blocks of the train's allocated Sections
         */
        static void turnBack(java.util.Collection<Block> route) {
            List<GhostHold> holds;
            synchronized (HELD) {
                holds = new ArrayList<>(HELD.values());
            }
            for (GhostHold h : holds) {
                if (!h.untilClear || !route.contains(h.ghost)) {
                    log.debug("Ghost Block {} not turned round: until clear {}, on the route {}",
                            h.ghost.getDisplayName(), h.untilClear, route.contains(h.ghost));
                    continue;
                }
                Block trainSide = null;
                Block otherSide = null;
                for (Path p : h.ghost.getPaths()) {
                    Block n = p.getBlock();
                    if (n == null || n == h.ghost || !route.contains(n)) {
                        continue;
                    }
                    if (trainSide == null && n.getState() == Block.OCCUPIED) {
                        trainSide = n;
                    } else if (otherSide == null) {
                        otherSide = n;
                    }
                }
                if (trainSide == null) {
                    log.debug("Ghost Block {} not turned round: the train is in no Block next to it on its route"
                            + " (before {}, after {})", h.ghost.getDisplayName(), h.before.getDisplayName(),
                            h.after == null ? "none" : h.after.getDisplayName());
                    continue;
                }
                if (otherSide == null && h.before != trainSide && h.before != h.ghost) {
                    otherSide = h.before;
                }
                log.debug("Ghost Block {} turned round: was from {} to {}; now from {} to {}", h.ghost.getDisplayName(),
                        h.before.getDisplayName(), h.after == null ? "none" : h.after.getDisplayName(),
                        trainSide.getDisplayName(), otherSide == null ? "not known" : otherSide.getDisplayName());
                h.watch(trainSide, otherSide);
            }
        }

        /**
         * Watch the ghost from these Blocks, the train coming from the first.
         *
         * @param newBefore the Block the train is in, next to the ghost
         * @param newAfter  the Block it goes into after the ghost, if known
         */
        private void watch(Block newBefore, @CheckForNull Block newAfter) {
            before.removePropertyChangeListener(this);
            if (after != null) {
                after.removePropertyChangeListener(this);
            }
            before = newBefore;
            after = newAfter;
            afterEntered = false;
            before.addPropertyChangeListener(this);
            if (after != null) {
                after.addPropertyChangeListener(this);
            }
        }

        void start() {
            log.debug("Ghost Block {} held: from {} to {}, until clear {}", ghost.getDisplayName(),
                    before.getDisplayName(), after == null ? "not known" : after.getDisplayName(), untilClear);
            HELD.put(ghost, this);
            before.addPropertyChangeListener(this);
            if (after != null) {
                after.addPropertyChangeListener(this);
            }
            setGhost(Sensor.ACTIVE);
        }

        @Override
        public void propertyChange(PropertyChangeEvent e) {
            if (!"state".equals(e.getPropertyName())) {
                return;
            }
            log.debug("Ghost Block {}: {} now {}; from {} ({}) to {} ({}), entered after {}", ghost.getDisplayName(),
                    e.getSource() instanceof Block ? ((Block) e.getSource()).getDisplayName() : e.getSource(),
                    e.getNewValue(), before.getDisplayName(), before.getState(),
                    after == null ? "none" : after.getDisplayName(), after == null ? "" : after.getState(), afterEntered);
            if (!untilClear) {
                if (before.getState() == Block.UNOCCUPIED) {
                    end(); // a ghost of no length: the train is past it
                }
                return;
            }
            if (after == null && before.getState() == Block.UNOCCUPIED) {
                // not known when the ghost was set: the neighbour the train's front is in
                for (Path p : ghost.getPaths()) {
                    Block n = p.getBlock();
                    if (n != null && n != before && n.getState() == Block.OCCUPIED && onTrainsRoute(n)) {
                        after = n;
                        after.addPropertyChangeListener(this);
                        log.debug("Ghost Block {}: the Block after it is {}", ghost.getDisplayName(), n.getDisplayName());
                        break;
                    }
                }
                if (after == null) {
                    if (wholeTrainOnGhost()) {
                        // its front went into the ghost and it is in no other Block: it is on the ghost, as when
                        // its route ends there and it stops in it. Hold it, and watch the far side for it going on.
                        for (Path p : ghost.getPaths()) {
                            Block n = p.getBlock();
                            if (n != null && n != before) {
                                after = n;
                                after.addPropertyChangeListener(this);
                                break;
                            }
                        }
                        log.debug("Ghost Block {}: its train is in no other Block, so on it: held",
                                ghost.getDisplayName());
                        return;
                    }
                    end(); // nothing either side of the ghost: the train is not on it
                    return;
                }
            }
            if (after != null && after.getState() == Block.OCCUPIED) {
                ActiveTrain t = train;
                if (t != null && !t.getBlockList().contains(after)) {
                    log.debug("Ghost Block {}: {} is occupied, but not on {}'s route: another train",
                            ghost.getDisplayName(), after.getDisplayName(), t.getTrainName());
                } else {
                    afterEntered = true;
                }
            }
            if (before.getState() == Block.UNOCCUPIED && afterEntered
                    && after.getState() == Block.UNOCCUPIED) {
                end();
            }
        }

        /**
         * @return true if the train the ghost is held for is known, the ghost
         *         is still on its route, and it shows in no Block of its route
         *         but the ghost: having come into the ghost, it is wholly on
         *         it. A train whose route no longer has the ghost, as one
         *         terminated and driven away, is not taken to be on it.
         */
        private boolean wholeTrainOnGhost() {
            ActiveTrain t = train;
            if (t == null || !t.getBlockList().contains(ghost)) {
                return false;
            }
            for (Block b : t.getBlockList()) {
                if (b != ghost && b.getState() == Block.OCCUPIED) {
                    return false;
                }
            }
            return true;
        }

        private void end() {
            log.debug("Ghost Block {} released: from {} to {}", ghost.getDisplayName(), before.getDisplayName(),
                    after == null ? "none" : after.getDisplayName());
            before.removePropertyChangeListener(this);
            if (after != null) {
                after.removePropertyChangeListener(this);
            }
            HELD.remove(ghost);
            setGhost(Sensor.INACTIVE);
        }

        private void setGhost(int state) {
            Sensor s = ghost.getSensor();
            if (s == null) {
                // a dark Block: no sensor, so set the Block itself
                log.trace("Dark Block {} {}", ghost.getDisplayName(), state == Sensor.ACTIVE ? "occupied" : "unoccupied");
                if (state == Sensor.ACTIVE) {
                    ghost.goingActive();
                } else {
                    ghost.goingInactive();
                }
                return;
            }
            try {
                log.trace("Ghost Block {} sensor {}", ghost.getDisplayName(), state == Sensor.ACTIVE ? "active" : "inactive");
                s.setKnownState(state);
            } catch (jmri.JmriException ex) {
                log.error("Could not set ghost Block {}'s sensor", ghost.getDisplayName(), ex);
            }
        }
    }

    class AutoEngineer  {

        AutoEngineer(DccThrottle throttle, RosterEntry rosterEntry) {
            this.throttle = throttle;
            followSpeed();
            this.rosterEntry = rosterEntry;
            followDecoder(_approachStops);
        }

        private DccThrottle throttle;
        // follows the loco's decoder through the speeds it is sent, for a train that approaches its stops;
        // null for any other train, and where the loco has no speed profile
        private DecoderFollower decoderFollower = null;

        /**
         * Follow the loco's decoder through the speeds it is sent, or stop
         * following it, as when its throttle is let go. Only a train that
         * approaches its stops is followed, and only where its loco has a
         * speed profile.
         *
         * @param on true to follow it; false to stop
         */
        final synchronized void followDecoder(boolean on) {
            RosterSpeedProfile profile = rosterEntry == null ? null : rosterEntry.getSpeedProfile();
            if (on && decoderFollower == null && profile != null && !stoppedForGood) {
                decoderFollower = new DecoderFollower(throttle, profile);
            } else if (!on && decoderFollower != null) {
                decoderFollower.dispose();
                decoderFollower = null;
            }
        }

        /**
         * @return the speed setting the loco's decoder is taken to be at:
         *         with momentum, not the one last sent, while the loco is
         *         still slowing or speeding up to that
         */
        private synchronized float decoderSetting() {
            return decoderFollower != null ? decoderFollower.getSetting()
                    : Math.max(0.0f, throttle.getSpeedSetting());
        }

        private int ramping;
        private boolean speedProfileStoppingIsRunning = false;
        private float speedIncrement = 0.0f; //will be recalculated
        private float targetSpeed;
        // the speed the train is told to run at, as setTargetSpeed takes it; 0 once it is told to stop. An
        // approach to a stop ahead may have it run below this meanwhile.
        private float toldSpeed = 0.0f;
        // true while a speed set by an approach to a stop is in effect: nothing else has set one since
        private boolean approachHasSpeed = false;
        // the stop the approach last planned is to, and when, by that plan, the train begins to slow for it;
        // no stop once anything else has set the train's speed
        private Object approachStop = null;
        private long approachSlowsAtNanos = Long.MAX_VALUE;
        private RosterEntry rosterEntry;
        private int throttleInterval;
        private float minReliableOperatingSpeed;
        private float maxSpeed;
        private float speedFactor;

        public void setRamping(int ramping, int fullRampTime, int minThrottleInterval, int rampRate) {
            this.ramping = ramping;
            this.throttleInterval = minThrottleInterval;
            //calculate speed increment to use in each minInterval time
            speedIncrement = (100.0f / ((float) fullRampTime / minThrottleInterval)
                    / rampRate) / 100.0f;
            log.debug("{}: _speedIncrement={}", throttle.getLocoAddress(), speedIncrement);
        }

        // Once physics ramping is found to be unusable for this train, permanently disable it
        // for the remainder of this AutoEngineer instance to avoid repeated stalls or repeated warnings.
        private boolean physicsRampingDisabled = false;

        private void disablePhysicsRamping(String reason, float weightKg, float powerKw, float tractiveEffortKn) {
            if (!physicsRampingDisabled) {
                String id = (rosterEntry != null) ? rosterEntry.getId() : "<unknown>";
                log.warn(
                        "{}: Physics ramp disabled ({}). Roster physics: weightKg={}, powerKw={}, tractiveEffortKn={}; forcing RAMP_MEDIUM.",
                        id, reason, Float.valueOf(weightKg), Float.valueOf(powerKw), Float.valueOf(tractiveEffortKn));
            }
            physicsRampingDisabled = true;

            // Ensure the AutoActiveTrain state is no longer RAMP_PHYSICS
            AutoActiveTrain.this.setRampRate(RAMP_MEDIUM);

            // Ensure this AutoEngineer instance is no longer in physics mode
            this.ramping = RAMP_MEDIUM;

            // Recompute ramp parameters for medium ramp so speedIncrement matches the selected mode
            if (AutoActiveTrain.this._dispatcher != null) {
                setRamping(RAMP_MEDIUM, AutoActiveTrain.this._dispatcher.getFullRampTime(),
                        AutoActiveTrain.this._dispatcher.getMinThrottleInterval(), RAMP_MEDIUM);
            }
        }


        public  void setIsForward(boolean isForward) {
            throttle.setIsForward(isForward);
        }

        public boolean getIsForward() {
            return(throttle.getIsForward());
        }

        public synchronized void setTargetSpeed(float speed) {
            if (refuseAfterStop("speed " + speed)) {
                return;
            }
            stopAllTimers();
            approachStop = null;
            toldSpeed = Math.max(0.0f, speed);
            if (speed < 0.0f) {
                // estop is estop
                throttle.setSpeedSetting(-1);
                return;
            }

            // Physics ramp: only if enabled AND speed profile exists for current direction
            boolean physicsRamp = (ramping == RAMP_PHYSICS);
            boolean forward = getIsForward();
            boolean profileAvailable = false;
            if (AutoActiveTrain.this.re != null && AutoActiveTrain.this.re.getSpeedProfile() != null) {
                profileAvailable = forward
                        ? AutoActiveTrain.this.re.getSpeedProfile().hasForwardSpeeds()
                                : AutoActiveTrain.this.re.getSpeedProfile().hasReverseSpeeds();
            }


            log.debug("[{}] setTargetSpeed: ramping={}, physicsRamp={}, profileAvailable={}, forward={}, speedArg={}",
                    AutoActiveTrain.this._activeTrain.getTrainName(),
                    ramping, physicsRamp, profileAvailable, forward, speed);



            // If physics ramping is selected, ensure a usable speed profile and defined physics parameters exist.
            // If not, permanently fall back to RAMP_MEDIUM for this Auto Active Train.
            if (physicsRamp) {
                if (physicsRampingDisabled) {
                    physicsRamp = false;
                } else if (!profileAvailable) {
                    disablePhysicsRamping("no speed profile for current direction", 0.0f, 0.0f, 0.0f);
                    physicsRamp = false;
                } else {
                    float wKg = 0.0f;
                    float pKw = 0.0f;
                    float teKn = 0.0f;
                    try {
                        if (rosterEntry != null) {
                            wKg = rosterEntry.getPhysicsWeightKg();
                            pKw = rosterEntry.getPhysicsPowerKw();
                            teKn = rosterEntry.getPhysicsTractiveEffortKn();
                        }
                    } catch (Throwable ex) {
                        // Older roster entries may not have physics fields
                        wKg = 0.0f;
                        pKw = 0.0f;
                        teKn = 0.0f;
                    }
                    if ((wKg <= 0.0f) && (pKw <= 0.0f) && (teKn <= 0.0f)) {
                        disablePhysicsRamping("no physics parameters defined", wKg, pKw, teKn);
                        physicsRamp = false;
                    }
                }
            }
            if (physicsRamp && profileAvailable) {
                // Physics ramp drives throttle asynchronously via RosterSpeedProfile; keep targetSpeed in sync
                // so higher-level stop logic does not treat a moving train as already stopped.
                targetSpeed = applyMaxThrottleAndFactor(speed);
                // Mark that a RosterSpeedProfile timer/queue may be active so stopAllTimers() can cancel it on terminate.
                speedProfileStoppingIsRunning = true;

                // Run physics planner off the EDT, unless this speed change has
                // been cancelled before the thread starts
                final int generation = rampGeneration;
                Thread phys = jmri.util.ThreadingUtil.newThread(() -> {
                    synchronized (AutoEngineer.this) {
                        if (generation != rampGeneration || stoppedForGood) {
                            log.debug("{}: physics ramp cancelled before it started", _activeTrain.getTrainName());
                            return;
                    }
                        // Ensure min/max limits (including optional scale km/h cap) are in the profile
                        warnScaleCapNotApplicable("setTargetSpeed (physics ramp)", forward);
                        re.getSpeedProfile().setMinMaxLimitsKmh(
                            minReliableOperatingSpeed,
                            maxSpeed,
                            AutoActiveTrain.this._maxSpeedScaleKmh,
                            (float) AutoActiveTrain.this._dispatcher.getScale().getScaleRatio(),
                            forward
                        );
                        // Delegate the acceleration plan & execution to RosterSpeedProfile
                        // the target is the actual setting, speed factor and
                        // limits applied, as for any other speed change; the
                        // profile sends its settings straight to the throttle.
                        // With Dispatcher's "as in earlier versions" option, the
                        // requested speed and the speed factor, as before.
                        boolean asBefore = _dispatcher.getStopByDistanceAsBefore();
                        re.getSpeedProfile().runPhysicsAccelerationToTargetThrottle(
                            throttle,
                            asBefore ? speed : targetSpeed,
                            AutoActiveTrain.this._driverPowerPercent,
                            AutoActiveTrain.this._additionalWeightTonnes,
                            AutoActiveTrain.this._rollingResistanceCoeff,
                            (float) AutoActiveTrain.this._dispatcher.getScale().getScaleRatio(),
                            asBefore ? speedFactor : NO_SPEED_FACTOR
                        );
                    }
                }, "PhysicsRamp " + AutoActiveTrain.this._activeTrain.getTrainName());
                phys.start();
                return;
            }
            // Fallback to existing behaviour
            targetSpeed = applyMaxThrottleAndFactor(speed);
            log.debug("setTargetSpeed: Set Speed[{}] adjusted to TargetSpeed[{}] ", speed, targetSpeed);
            if (ramping == RAMP_NONE || ramping == RAMP_SPEEDPROFILE) {
                throttle.setSpeedSetting(targetSpeed);
            } else {
                rampToTarget();
            }
        }

        public synchronized float getTargetSpeed(){
            return(targetSpeed);
        }

        /**
         *
         * @param throttleSetting the throttle setting that would normally be set
         * @return the adjusted throttle setting after applying Max Throttle and Percentage throttle settings
         */
        private float applyMaxThrottleAndFactor(float throttleSetting) {
            // Apply speedFactor first (this is how the existing code behaves)
            float applied = (throttleSetting > 0.0f) ? (throttleSetting * speedFactor) : throttleSetting;

            if (applied <= 0.0f)
                return applied;

            // Compute the active upper cap:
            //  - If a scale km/h cap is set AND a speed profile exists in the current direction,
            //    derive an equivalent throttle cap using the roster profile + layout scale ratio.
            //  - Otherwise, fall back to the throttle % cap (maxSpeed).
            float maxApplied;
            boolean forward = getIsForward();
            boolean profileAvailable = false;
            if (AutoActiveTrain.this.re != null && AutoActiveTrain.this.re.getSpeedProfile() != null) {
                // Direction-aware availability
                profileAvailable = forward ? AutoActiveTrain.this.re.getSpeedProfile().hasForwardSpeeds()
                        : AutoActiveTrain.this.re.getSpeedProfile().hasReverseSpeeds();
            }

            if (AutoActiveTrain.this._maxSpeedScaleKmh > 0.0f && profileAvailable && AutoActiveTrain.this._dispatcher != null) {
                // scale km/h -> actual mm/s
                float kmh = AutoActiveTrain.this._maxSpeedScaleKmh;
                float scaleRatio = (float) AutoActiveTrain.this._dispatcher.getScale().getScaleRatio();
                float modelKmh = kmh / ((scaleRatio <= 0.0f) ? 1.0f : scaleRatio);
                float targetMms = modelKmh * 277.7778f; // 1 km/h = 277.7778 mm/s
                // Invert the roster profile to get the required throttle [% 0..1] via RosterSpeedProfile
                float thrCapPct = AutoActiveTrain.this.re.getSpeedProfile().getThrottleSetting(targetMms, forward);
                // This cap applies to the FINAL applied throttle (after speedFactor),
                // so clamp 'applied' directly to thrCapPct.
                maxApplied = thrCapPct;
            } else {
                // Fallback to the existing throttle % cap
                AutoActiveTrain.this.warnScaleCapNotApplicable("applyMaxThrottleAndFactor (speed command)", forward);
                maxApplied = maxSpeed;
            }

            // Enforce min and max caps
            if (applied > maxApplied) { applied = maxApplied; }
            if (applied < minReliableOperatingSpeed) { applied = minReliableOperatingSpeed; }

            return applied;
        }

        // true once the train is terminated: it is stopped, and no speed is set again
        private boolean stoppedForGood = false;

        /**
         * Stop the train at once and for good, as it is terminated. Every
         * speed change under way is cancelled, and none is made after this,
         * whichever thread asks for it.
         */
        public synchronized void stopForGood() {
            stopAllTimers();
            stoppedForGood = true;
            toldSpeed = 0.0f;
            targetSpeed = 0.0f;
            throttle.setSpeedSetting(0.0f);
        }

        private boolean refuseAfterStop(String what) {
            if (stoppedForGood) {
                log.debug("{}: terminated, {} ignored", _activeTrain.getTrainName(), what);
            }
            return stoppedForGood;
        }

        /**
         * Flag from user's control.
         *
         * @param halt true to immediately stop the train; false otherwise
         */
        public synchronized void setHalt(boolean halt) {
            if (halt) {
                toldToRun = false;
                this.setSpeedImmediate(0.0f);
            }
        }

        // Dispatcher's last word to the train: true to run, false to stop, or none yet
        private boolean toldToRun = false;

        /**
         * Note what Dispatcher has told the train to do. It stands until
         * Dispatcher next decides, whatever the train does meanwhile: a train
         * told to stop may not have stopped yet, or may have been standing
         * already.
         *
         * @param run true to run, false to stop
         */
        synchronized void setToldToRun(boolean run) {
            toldToRun = run;
            if (run) {
                stoppedByAction = false;
            }
        }

        /**
         * Whether the speed a Transit action asks for may be set. A stop
         * always may. A speed above zero may while Dispatcher has the train
         * running, a train that an action has stopped among them. Once
         * Dispatcher has told the train to stop, for track it has not been
         * given, a signal or the end of its trip, it may not: it would take
         * the train on past where it must stand. The one exception is a stop
         * that comes whatever the train's speed until then, at a stopping
         * sensor or as a Block empties: an action may slow the train further
         * on its way there.
         *
         * @param speed           the speed asked for
         * @param stopStillToCome true if the train is on its way to such a stop
         * @return true if it may be set
         */
        synchronized boolean maySetSpeedForAction(float speed, boolean stopStillToCome) {
            return speed <= 0.0f || toldToRun
                    || (stopStillToCome && applyMaxThrottleAndFactor(speed) <= targetSpeed);
        }

        /**
         * Set the speed a Transit action asks for, at once, if it may be set.
         *
         * @param speed           the speed asked for
         * @param stopStillToCome as for {@link #maySetSpeedForAction}
         * @return true if it was set
         */
        synchronized boolean setSpeedForAction(float speed, boolean stopStillToCome) {
            if (!maySetSpeedForAction(speed, stopStillToCome)) {
                return false;
            }
            stoppedByAction = speed <= 0.0f;
            setSpeedImmediate(speed);
            return true;
        }

        /**
         * Take the train to the speed a Transit action asks for, or that it is
         * to start at once its start delay is up, at its ramp rate, if it may
         * be set.
         *
         * @param distance        the distance to reach the speed in, or below
         *                        0 for none
         * @param speed           the speed asked for
         * @param stopStillToCome as for {@link #maySetSpeedForAction}
         * @return true if it was set
         */
        synchronized boolean rampForAction(float distance, float speed, boolean stopStillToCome) {
            if (!maySetSpeedForAction(speed, stopStillToCome)) {
                return false;
            }
            stoppedByAction = speed <= 0.0f;
            if (distance < 0.0f) {
                setTargetSpeed(speed);
            } else {
                setTargetSpeed(distance, speed);
            }
            return true;
        }

        /**
         * Slow the train to its maximum speed, if it is going, or speeding up,
         * to more.
         */
        synchronized void slowToMaximum() {
            if (targetSpeed > 0.0f && speedFactor > 0.0f) {
                float asked = targetSpeed / speedFactor;
                if (targetSpeed - applyMaxThrottleAndFactor(asked) > 0.0001f) {
                    setTargetSpeed(asked);
                }
            }
        }

        /**
         * Set the limits and adjustment factore for train speed.
         * Active train will calculate the required setting and it will be adjusted if not 0.0f
         * required setting * speed Factor  then test for less than max and greater than min.
         * @param minReliableOperatingSpeed lowest throttle % train will reliably move.
         * @param maxSpeed max throttle % for train.
         * @param speedFactor multiplier
         */
        public void setSpeedLimits(float minReliableOperatingSpeed, float maxSpeed, float speedFactor) {
            this.minReliableOperatingSpeed = minReliableOperatingSpeed;
            this.maxSpeed = maxSpeed;
            this.speedFactor = speedFactor;
        }

        public synchronized void setTargetSpeed(float distance, float speed) {
            if (refuseAfterStop("speed " + speed + " over " + distance)) {
                return;
            }
            log.debug("Set Target Speed[{}] with distance{{}] from speed[{}]",speed,distance,throttle.getSpeedSetting());
            stopAllTimers();
            approachStop = null;
            toldSpeed = Math.max(0.0f, speed);
            if (speed < 0.0f) {
                setTargetSpeed((-1));
            }
            if (rosterEntry != null) {
                rosterEntry.getSpeedProfile().setExtraInitialDelay(_dispatcher.getStopResponseTime());
                warnScaleCapNotApplicable("setTargetSpeed (speed profile stop planner)", getIsForward());
                rosterEntry.getSpeedProfile().setMinMaxLimitsKmh(minReliableOperatingSpeed, maxSpeed,
                        AutoActiveTrain.this._maxSpeedScaleKmh,
                        (float) AutoActiveTrain.this._dispatcher.getScale().getScaleRatio(), getIsForward());
                rosterEntry.getSpeedProfile().changeLocoSpeed(_throttle, distance, speed);
                if (speed <= 0.0f) {
                    coastWithDecoder(rosterEntry.getSpeedProfile());
                }
                speedProfileStoppingIsRunning = true;
                targetSpeed = speed;
            } else {
                setTargetSpeed((0.0f));
            }
        }

        /**
         * Slow the train over a distance, using its speed profile: to a stop,
         * or to its minimum reliable operating speed, which it then holds
         * until it is told to stop. The speed profile runs the schedule; it is
         * cancelled, like any other speed change, by {@link #stopAllTimers()}.
         * The target speed is left as it was.
         *
         * @param distanceMm the distance in mm
         * @param toMinimum  true to slow to the minimum reliable operating
         *                   speed; false to stop
         */
        public synchronized void slowOverDistance(float distanceMm, boolean toMinimum) {
            if (refuseAfterStop("slowing over " + distanceMm)) {
                return;
            }
            stopAllTimers();
            approachStop = null;
            toldSpeed = 0.0f;
            RosterSpeedProfile profile = rosterEntry.getSpeedProfile();
            profile.setMinCommandIntervalMs(_dispatcher.getMinThrottleInterval());
            if (brakeWithMomentum(profile, distanceMm, toMinimum)) {
                return;
            }
            warnScaleCapNotApplicable(toMinimum ? "slowOverDistance (approach-to-minimum stop)"
                    : "slowOverDistance (distance stop-to-zero)", getIsForward());
            profile.setMinMaxLimitsKmh(minReliableOperatingSpeed, maxSpeed, _maxSpeedScaleKmh,
                    (float) _dispatcher.getScale().getScaleRatio(), getIsForward());
            speedProfileStoppingIsRunning = true;
            // The profile sends its settings straight to the throttle, so they
            // must be the throttle's actual settings: no speed factor, which
            // only scales the speeds this train is asked to run at. With
            // Dispatcher's "as in earlier versions" option, planned as before.
            boolean asBefore = _dispatcher.getStopByDistanceAsBefore();
            float plannerFactor = asBefore ? speedFactor : NO_SPEED_FACTOR;
            if (toMinimum) {
                profile.planApproachToMinOverDistance(throttle, distanceMm, plannerFactor, asBefore);
            } else {
                profile.planStopToZeroOverDistance(throttle, distanceMm, plannerFactor, asBefore);
                coastWithDecoder(profile);
            }
        }

        /**
         * The decoder goes on slowing the train after the last command of a
         * stop planned with its speed profile, which may be the first: a train
         * that can't stop within the distance is told to stop at once, and is
         * still moving. It isn't taken to have stopped until then.
         */
        private void coastWithDecoder(RosterSpeedProfile profile) {
            float seconds = profile.getPlanSecondsWithDecoder();
            if (seconds > 0.0f) {
                coastUntilNanos = System.nanoTime() + (long) (seconds * 1.0e9);
                coasting = true;
            }
        }

        /** How long before it must begin to slow for a stop ahead the approach takes the train's speed, seconds. */
        private static final float APPROACH_LEAD_SECONDS = 0.5f;
        /** A speed is worth taking a train up to, short of the speed it is told, only if it is this much above its own. */
        private static final float APPROACH_RAISE = 1.2f;

        /**
         * @return the speed the train is told to run at, as
         *         {@link #setTargetSpeed(float)} takes it; 0 once it is
         *         told to stop
         */
        synchronized float getToldSpeed() {
            return toldSpeed;
        }

        /**
         * @return true while a speed set by an approach to a stop is in
         *         effect; false once anything else has set the train's
         *         speed
         */
        synchronized boolean approachHasSpeed() {
            return approachHasSpeed;
        }

        /**
         * Run the train below the speed it is told to run at, for an
         * approach to a stop ahead.
         *
         * @param told  the speed it is told to run at
         * @param speed the speed to run at meanwhile, both as
         *              {@link #setTargetSpeed(float)} takes them
         */
        synchronized void runBelowTold(float told, float speed) {
            setTargetSpeed(speed);
            if (!stoppedForGood) {
                toldSpeed = told;
                approachHasSpeed = true;
            }
        }

        /**
         * The speeds and the slowing of this train's approach to a stop
         * ({@link StopApproach}). The crawl is the minimum reliable
         * operating speed, or the lowest step of the speed profile where
         * that isn't set. The train slows at its ramp rate, which is
         * Dispatcher's Full Ramp Time for the whole range of the speed
         * profile at Fast, twice that at Medium, and so on, and as Fast
         * where the ramp rate isn't a time; or as its decoder's own momentum
         * allows, where that is slower.
         */
        private final class ApproachTerms {

            private final RosterSpeedProfile profile = rosterEntry.getSpeedProfile();
            private final boolean forward = getIsForward();
            private final float crawl;
            private final float crawlMms;
            private final float cautionMms;
            // the setting the loco's decoder is at, and its speed: not the speed last sent, with momentum
            private final float nowSetting;
            private final float nowMms;
            private final StopApproach.Slowing slowing;
            private final float stopRunMm;

            ApproachTerms(float cautionSpeed) {
                float lowest = minReliableOperatingSpeed;
                if (lowest <= 0.0f && !profile.getProfileSpeeds().isEmpty()) {
                    lowest = profile.getProfileSpeeds().firstKey() / 1000.0f;
                }
                crawl = lowest;
                crawlMms = profile.getSpeed(crawl, forward);
                cautionMms = profile.getSpeed(applyMaxThrottleAndFactor(cautionSpeed), forward);
                nowSetting = decoderSetting();
                nowMms = profile.getSpeed(nowSetting, forward);
                // mm/s/s: the whole range of the speed profile in the full ramp time, or two to four times that
                int rampTimes = (ramping == RAMP_MEDIUM || ramping == RAMP_MED_SLOW || ramping == RAMP_SLOW) ? ramping : 1;
                float rate = profile.getSpeed(1.0f, forward) * 1000.0f
                        / (Math.max(1, _dispatcher.getFullRampTime()) * rampTimes);
                slowing = new StopApproach.Slowing() {
                    @Override
                    public float distance(float fromMms, float toMms) {
                        return fromMms <= toMms ? 0.0f
                                : Math.max((fromMms * fromMms - toMms * toMms) / (2.0f * rate), least(fromMms, toMms));
                    }

                    @Override
                    public float least(float fromMms, float toMms) {
                        // a little more than the decoder takes, so that a leg planned for it is never too short
                        return fromMms <= toMms ? 0.0f
                                : profile.getDecoderSlowingDistance(throttle, fromMms, toMms) * 1.05f;
                    }
                };
                float overrunSec = Math.max(0.0f, forward ? profile.getOverRunTimeForward() : profile.getOverRunTimeReverse())
                        / 1000.0f;
                stopRunMm = crawlMms * overrunSec + profile.getDecoderSlowingDistance(throttle, crawlMms, 0.0f);
            }

            boolean hasSpeeds() {
                return crawl > 0.0f && crawlMms > 0.0f;
            }

            /** @return the speed of a speed as {@link #setTargetSpeed(float)} takes it, mm/s */
            float mms(float speed) {
                return profile.getSpeed(applyMaxThrottleAndFactor(speed), forward);
            }

            StopApproach plan(float distanceMm, List<Float> fixesMm, boolean holdCrawl, float lineMms,
                    float slowWithinSeconds) {
                return new StopApproach(distanceMm, nowMms, lineMms, cautionMms, crawlMms, slowing, fixesMm, stopRunMm,
                        holdCrawl, slowWithinSeconds);
            }

            /**
             * @return how much further a train running at a speed can go
             *         before an approach must take its speed, less what it
             *         covers in a time at that speed, mm
             */
            float room(float distanceMm, List<Float> fixesMm, float lineMms, float forSeconds) {
                return distanceMm
                        - plan(distanceMm, fixesMm, true, lineMms, Float.POSITIVE_INFINITY).getSlowingBeginsMm()
                        - lineMms * (APPROACH_LEAD_SECONDS + forSeconds);
            }
        }

        /**
         * Find the speed a train told to run should run at for now, as it
         * comes up to a stop ahead: the speed it is told, until it must
         * begin to slow for the stop. A train that would have to slow from
         * that at once, as when it starts from a stand near its stop, or
         * its stop has moved on while it was slowing for it, runs instead at
         * the highest speed it can keep for {@link StopApproach#MIN_RUN_SECONDS}
         * before it must slow, if that is worth taking it up to.
         *
         * @param distanceMm   the distance to the stopping point, mm, as a
         *                     train at the speed profile's speeds would
         *                     cover it
         * @param fixesMm      for each fix expected on the way, the
         *                     distance the head then still has to go, on
         *                     the same scale
         * @param lineSpeed    the speed the train is told to run at, as
         *                     {@link #setTargetSpeed(float)} takes it
         * @param cautionSpeed the caution speed, likewise
         * @param keepSpeed    the speed an approach to this stop already
         *                     has the train run at, likewise, kept while
         *                     the train need not slow from it; 0 if none
         * @param stop         what the train stops in, to tell this stop
         *                     from another. A train with an approach
         *                     planned to the same stop goes on with it,
         *                     planned again from where it now is, unless
         *                     something else has set its speed since.
         * @return the speed to run at and how long for; or that the train
         *         must begin to slow now, or go on slowing; or that it has
         *         no speeds to approach at
         */
        synchronized ApproachRun approachRunSpeed(float distanceMm, List<Float> fixesMm, float lineSpeed,
                float cautionSpeed, float keepSpeed, Object stop) {
            if (stoppedForGood) {
                return ApproachRun.NONE;
            }
            if (stop != null && stop == approachStop) {
                return ApproachRun.NOW;
            }
            ApproachTerms terms = new ApproachTerms(cautionSpeed);
            float lineMms = terms.mms(lineSpeed);
            if (!terms.hasSpeeds() || lineMms <= 0.0f) {
                return ApproachRun.NONE;
            }
            if (keepSpeed > 0.0f && keepSpeed <= lineSpeed
                    && terms.room(distanceMm, fixesMm, terms.mms(keepSpeed), 0.0f) > 0.0f) {
                return approachRun(terms, distanceMm, fixesMm, keepSpeed);
            }
            // a speed above its own is taken only if it can be kept for a while
            float raiseFromMms = Math.max(terms.nowMms, terms.crawlMms) * APPROACH_RAISE;
            boolean raise = lineMms > raiseFromMms;
            if (terms.room(distanceMm, fixesMm, lineMms, raise ? StopApproach.MIN_RUN_SECONDS : 0.0f) > 0.0f) {
                return approachRun(terms, distanceMm, fixesMm, lineSpeed);
            }
            if (!raise) {
                return ApproachRun.NOW;
            }
            // the highest speed below that it can keep for a while: the room falls as the speed rises
            float low = 0.0f;
            float high = lineSpeed;
            for (int i = 0; i < 12; i++) {
                float mid = (low + high) / 2.0f;
                if (terms.room(distanceMm, fixesMm, terms.mms(mid), StopApproach.MIN_RUN_SECONDS) > 0.0f) {
                    low = mid;
                } else {
                    high = mid;
                }
            }
            return terms.mms(low) > raiseFromMms ? approachRun(terms, distanceMm, fixesMm, low) : ApproachRun.NOW;
        }

        private ApproachRun approachRun(ApproachTerms terms, float distanceMm, List<Float> fixesMm, float speed) {
            float mms = terms.mms(speed);
            return new ApproachRun(speed,
                    Math.max(50L, (long) (terms.room(distanceMm, fixesMm, mms, 0.0f) / mms * 1000.0f)));
        }

        /**
         * Take the train to where it stops through the speeds of an approach
         * ({@link StopApproach}), from the speed it is at: the caution
         * speed, then its crawl, then to a stand or held at the crawl. The
         * speed profile runs the schedule; it is cancelled, like any other
         * speed change, by {@link #stopAllTimers()}.
         *
         * @param distanceMm   the distance to the stopping point, mm, as a
         *                     train at the speed profile's speeds would
         *                     cover it
         * @param fixesMm      for each fix expected on the way, the
         *                     distance the head then still has to go, on
         *                     the same scale
         * @param holdCrawl    true to end at the crawl, held; false to stop
         * @param lineSpeed    the speed the train is told to run at, as
         *                     {@link #setTargetSpeed(float)} takes it,
         *                     which it keeps to as a limit; below 0 for a
         *                     train that is told to stop here
         * @param cautionSpeed the caution speed, as
         *                     {@link #setTargetSpeed(float)} takes it
         * @param stop         what the train stops in, to tell this stop
         *                     from another. A train begins to slow no later
         *                     than the plan before for the same stop had
         *                     it, unless something else has set its speed
         *                     since: a fix can be late, never early.
         * @return true if the approach now has the train's speed; false if
         *         the train has no speeds to approach at
         */
        synchronized boolean approachOverDistance(float distanceMm, List<Float> fixesMm, boolean holdCrawl,
                float lineSpeed, float cautionSpeed, Object stop) {
            if (refuseAfterStop("approach over " + distanceMm)) {
                return false;
            }
            long now = System.nanoTime();
            boolean follows = stop != null && stop == approachStop;
            ApproachTerms terms = new ApproachTerms(cautionSpeed);
            float line = lineSpeed >= 0.0f ? applyMaxThrottleAndFactor(lineSpeed) : targetSpeed;
            // a train told to stop here has no speed to keep to but the one it is at
            float lineMms = lineSpeed >= 0.0f ? terms.profile.getSpeed(line, terms.forward)
                    : Math.max(terms.profile.getSpeed(line, terms.forward), terms.nowMms);
            if (!terms.hasSpeeds() || lineMms <= 0.0f) {
                return false;
            }
            float slowWithin = follows ? Math.max(0.0f, (approachSlowsAtNanos - now) / 1.0e9f)
                    : Float.POSITIVE_INFINITY;
            StopApproach approach = terms.plan(distanceMm, fixesMm, holdCrawl, lineMms, slowWithin);
            log.debug("{}: approach over {}mm, caution {}mm/s from {}mm, crawl {}mm/s from {}mm, now {}mm/s, "
                    + "to slow within {}s: {}",
                    _activeTrain.getTrainName(), distanceMm, terms.cautionMms, approach.getCautionFromMm(),
                    terms.crawlMms, approach.getCrawlFromMm(), terms.nowMms, slowWithin, approach);
            approachStop = stop;
            float toSlowing = approach.getSecondsToSlowing();
            approachSlowsAtNanos = Float.isInfinite(toSlowing) ? Long.MAX_VALUE : now + (long) (toSlowing * 1.0e9f);
            stopAllTimers();
            if (lineSpeed >= 0.0f) {
                toldSpeed = lineSpeed;
                targetSpeed = line;
            } else {
                toldSpeed = 0.0f;
            }
            terms.profile.setMinCommandIntervalMs(_dispatcher.getMinThrottleInterval());
            warnScaleCapNotApplicable("approachOverDistance (approach to a stop)", terms.forward);
            terms.profile.setMinMaxLimitsKmh(minReliableOperatingSpeed, maxSpeed, _maxSpeedScaleKmh,
                    (float) _dispatcher.getScale().getScaleRatio(), terms.forward);
            speedProfileStoppingIsRunning = true;
            approachHasSpeed = true;
            if (approach.getLegs().isEmpty()) {
                // at its stopping point already
                throttle.setSpeedSetting(holdCrawl ? terms.crawl : 0.0f);
            } else {
                terms.profile.planLegsOverDistance(throttle, approach.getStartMms(), terms.nowSetting,
                        approach.getLegs(), !holdCrawl);
            }
            return true;
        }

        private javax.swing.Timer brakePointTimer;
        // with momentum braking, when the train is taken to have stopped after being told to
        private boolean coasting = false;
        private long coastUntilNanos = 0;

        /**
         * Brake with the decoder's momentum, if the train is set to and its
         * speed profile has a measured braking for the direction: keep the
         * speed until the train is its stopping distance short of the
         * distance, then tell it to stop, or to go at its minimum reliable
         * speed.
         *
         * @return true if braking with momentum; false to slow step by step
         */
        private boolean brakeWithMomentum(RosterSpeedProfile profile, float distanceMm, boolean toMinimum) {
            if (!_momentumBraking) {
                return false;
            }
            boolean forward = getIsForward();
            float speed = profile.getSpeed(throttle.getSpeedSetting(), forward);
            // at this speed, where the braking test ran at more than one
            float deceleration = profile.getBrakingDeceleration(forward, speed);
            float decoderStop = profile.getDecoderStopDistance(forward);
            if (!toMinimum && decoderStop > 0.0f && speed > 0.0f) {
                // the decoder stops in a set distance whatever its speed: keep
                // the speed until that distance short, then tell it to stop
                long holdMs = (long) ((distanceMm - decoderStop) / speed * 1000.0f);
                // taken to have stopped after slowing evenly over the distance
                float decel = deceleration > 0.0f ? deceleration : speed * speed / (2.0f * decoderStop);
                log.debug("{}: decoder stops in {}mm from {}mm/s over {}mm: in {}ms",
                        _activeTrain.getTrainName(), decoderStop, speed, distanceMm, holdMs);
                scheduleBrake(holdMs, 0.0f, speed, decel, 0.0f);
                return true;
            }
            if (deceleration <= 0.0f) {
                return false;
            }
            float target = toMinimum ? minReliableOperatingSpeed : 0.0f;
            float targetSpeedMms = target > 0.0f ? profile.getSpeed(target, forward) : 0.0f;
            float delaySec = (forward ? profile.getOverRunTimeForward() : profile.getOverRunTimeReverse()) / 1000.0f;
            long holdMs = brakePointMs(speed, targetSpeedMms, deceleration, delaySec, distanceMm);
            log.debug("{}: momentum braking from {}mm/s to {}mm/s at {}mm/s/s over {}mm: in {}ms",
                    _activeTrain.getTrainName(), speed, targetSpeedMms, deceleration, distanceMm, holdMs);
            scheduleBrake(holdMs, target, speed, deceleration, delaySec);
            return true;
        }

        /**
         * Tell the train to go at the target speed now, or after a time.
         */
        private void scheduleBrake(long holdMs, float target, float speed, float deceleration, float delaySec) {
            if (holdMs <= 0) {
                brakeNow(target, speed, deceleration, delaySec);
            } else {
                brakePointTimer = new javax.swing.Timer((int) Math.min(holdMs, Integer.MAX_VALUE), e -> {
                    synchronized (AutoEngineer.this) {
                        if (brakePointTimer == e.getSource()) {
                            brakePointTimer = null;
                            brakeNow(target, speed, deceleration, delaySec);
                        }
                    }
                });
                brakePointTimer.setRepeats(false);
                brakePointTimer.start();
            }
        }

        private void brakeNow(float target, float speed, float deceleration, float delaySec) {
            throttle.setSpeedSetting(target);
            if (target <= 0.0f) {
                // the decoder slows the train after the delay
                coastUntilNanos = System.nanoTime() + (long) ((delaySec + speed / deceleration) * 1.0e9);
                coasting = true;
            }
        }

        public synchronized void slowToStop(boolean on) {
            stopAllTimers();
            if (on) {
                log.debug("SlowToStopOn");
                setTargetSpeed((0.0f));
            }
        }

        /**
         * Have the train look at its approach to a stop ahead, if it has one,
         * once its speed has been set: later, as this may hold the engineer's
         * lock, and the train's is taken before that.
         */
        private void lookAtApproachLater() {
            if (decoderFollower != null) {
                jmri.util.ThreadingUtil.runOnLayoutEventually(AutoActiveTrain.this::speedSet);
            }
        }

        public synchronized void stopAllTimers() {
            approachHasSpeed = false;
            lookAtApproachLater();
            if (speedProfileStoppingIsRunning) {
                re.getSpeedProfile().cancelSpeedChange();
                speedProfileStoppingIsRunning = false;
            }
            // a ramp step that is already running waits for this lock, then finds it is stale
            rampGeneration++;
            if (rampingTimer != null) {
                rampingTimer.stop();
                rampingTimer = null;
            }
            stepQueue = null;
            if (brakePointTimer != null) {
                brakePointTimer.stop();
                brakePointTimer = null;
            }
        }

        LinkedList<SpeedSetting> stepQueue;
        private javax.swing.Timer rampingTimer;
        private int rampGeneration = 0; // changed whenever the ramp is stopped

        private void rampToTarget() {
            // target already adjusted.
            log.debug("RampToTarget[{}]current[{}]", getTargetSpeed(), throttle.getSpeedSetting());
            stepQueue = new LinkedList<>();
            if (throttle.getSpeedSetting() == getTargetSpeed())
                return;
            else if (throttle.getSpeedSetting() < getTargetSpeed()) {
                // Up (accelerate)
                float newSpeed = throttle.getSpeedSetting();
                if (newSpeed < minReliableOperatingSpeed) {
                    // from rest, with the start delay allowed for: hold the
                    // first step until the decoder has started the train
                    int delay = newSpeed <= 0.0f ? startDelayMs() : 0;
                    if (delay > 0) {
                        _startDelayUntilNanos = System.nanoTime() + delay * 1_000_000L;
                    }
                    stepQueue.add(new SpeedSetting(minReliableOperatingSpeed, throttleInterval + delay));
                    newSpeed = minReliableOperatingSpeed;
                }
                while (newSpeed < getTargetSpeed()) {
                    newSpeed += speedIncrement;
                    if (newSpeed > getTargetSpeed()) {
                        newSpeed = getTargetSpeed();
                    }
                    log.trace("NewSpeedUp[{}]", newSpeed);
                    stepQueue.add(new SpeedSetting(newSpeed, throttleInterval));
                }
            } else {
                // Down (decelerate)
                boolean andStop = false;
                if (getTargetSpeed() <= 0.0f) {
                    andStop = true;
                }
                float newSpeed = throttle.getSpeedSetting();
                while (newSpeed > getTargetSpeed()) {
                    newSpeed -= speedIncrement;
                    if (newSpeed < getTargetSpeed()) {
                        newSpeed = getTargetSpeed();
                    }
                    log.trace("NewSpeedDown[{}]", newSpeed);
                    stepQueue.add(new SpeedSetting(newSpeed, throttleInterval));
                }
                if (andStop) {
                    stepQueue.add(new SpeedSetting(0.0f, throttleInterval));
                }
            }
            if (rampingTimer == null) { //If this is the first time round then kick off the speed change
                setNextStep(rampGeneration);
            }
        }

        private void finishChange() {
            if (rampingTimer != null) {
                rampingTimer.stop();
            }
            rampingTimer = null;
            stepQueue.clear();
            stepQueue = null;
        }

        private synchronized void setNextStep(int generation) {
            if (generation != rampGeneration || stoppedForGood) {
                log.trace("Ramp stopped, step ignored");
                return;
            }
            if (stepQueue.isEmpty()) {
                log.trace("Empty");
                finishChange();
                return;
            }
            SpeedSetting ss = stepQueue.getFirst();
            if (ss.getDuration() == 0) {
                log.trace("Duratiom Zero");
                finishChange();
                return;
            }
            stepQueue.removeFirst();
            log.trace("Set New Speed[{}]",ss.getSpeedStep());
            throttle.setSpeedSetting(ss.getSpeedStep());
            log.debug("{}: ramp step -> {}", _activeTrain.getTrainName(), ss.getSpeedStep());
            rampingTimer = new javax.swing.Timer(ss.getDuration(), (java.awt.event.ActionEvent e) -> {
                setNextStep(generation);
            });
            rampingTimer.setRepeats(false);
            rampingTimer.start();
        }

        private class SpeedSetting {

            float step = 0.0f;
            int duration = 0;

            SpeedSetting(float step, int duration) {
                this.step = step;
                this.duration = duration;
            }

            float getSpeedStep() {
                return step;
            }

            int getDuration() {
                return duration;
            }
        }

        /**
         * Set the train speed directly, bypassing ramping.
         *
         * @param speed 0.0 (stop) to 1.0 (full)
         */
        public synchronized void setSpeedImmediate(float speed) {
            if (refuseAfterStop("speed " + speed)) {
                return;
            }
            log.trace("{}: setting speed directly to {}%", _activeTrain.getTrainName(), (int) (speed * 100));
            if (approachHasSpeed && speed > 0.0f) {
                if (toldSpeed <= 0.0f) {
                    log.debug("{}: stopping, speed {} not set", _activeTrain.getTrainName(), speed);
                    return;
                }
                if (applyMaxThrottleAndFactor(speed) >= throttle.getSpeedSetting()) {
                    // approaching a stop ahead: a limit to keep to, and not a reason to go faster now
                    toldSpeed = speed;
                    lookAtApproachLater();
                    return;
                }
            }
            stopAllTimers();
            approachStop = null;
            toldSpeed = Math.max(0.0f, speed);
            targetSpeed = applyMaxThrottleAndFactor(speed);
            log.debug("{}: setSpeedImmediate -> {}", _activeTrain.getTrainName(), speed);
            throttle.setSpeedSetting(targetSpeed);
        }

        // the highest speed setting that is taken to be stopped
        private static final float STOPPED_SETTING = 0.0004f;

        /**
         * How long a train that Dispatcher has stopped must stand, in ms,
         * before the actions for when it stops, or next starts, take it to
         * have stopped.
         */
        static final int STOP_LASTS_MS = 1000;

        // whether the throttle has a speed, whether it has had one yet, and when it last went to 0
        private volatile boolean running = false;
        private volatile boolean hasRun = false;
        private volatile long stoppedAtNanos = System.nanoTime();
        // true from when a Transit action tells the train to stop until it is next told to run
        private volatile boolean stoppedByAction = false;

        // From the throttle itself: a speed profile sends its speeds straight to it. This takes no lock, as
        // speeds are sent by threads holding the engineer's and the throttle's.
        private final PropertyChangeListener speedFollower = e -> {
            if (Throttle.SPEEDSETTING.equals(e.getPropertyName()) && e.getNewValue() instanceof Float) {
                if ((Float) e.getNewValue() > STOPPED_SETTING) {
                    running = true;
                    hasRun = true;
                } else if (running) {
                    stoppedAtNanos = System.nanoTime();
                    running = false;
                }
            }
        };

        private void followSpeed() {
            throttle.addPropertyChangeListener(speedFollower);
            if (throttle.getSpeedSetting() > STOPPED_SETTING) {
                // its operator gave it back moving
                running = true;
                hasRun = true;
            }
        }

        /**
         * Stop following the throttle's speed, so that the throttle can be
         * released. This takes no lock, as removing a throttle's last
         * listener may take its manager's.
         */
        void stopFollowingSpeed() {
            throttle.removePropertyChangeListener(speedFollower);
        }

        /**
         * Whether a stopped train may be so only for the moment. Dispatcher
         * sets a train's speed to 0 as it enters a Section if the next one
         * isn't its own yet, or the signal ahead is at stop, and most often
         * sets it running again a small part of a second later, when the next
         * Section has been allocated to it or the signal has cleared.
         *
         * @return true if the train was told to stop less than
         *         {@link #STOP_LASTS_MS} ago, and not by a Transit action
         */
        public boolean isStopMomentary() {
            return !stoppedByAction
                    && (running || System.nanoTime() - stoppedAtNanos < STOP_LASTS_MS * 1_000_000L);
        }

        /**
         * @return true if the train has been given a speed since it was given
         *         its throttle
         */
        public boolean hasRun() {
            return hasRun;
        }

        /**
         * Check if train is moving or stopped.
         *
         * @return true if stopped; false otherwise
         */
        public synchronized boolean isStopped() {
            // when stopping by speed profile you must refresh the throttle speed.
            // with momentum braking, the decoder is still slowing the train for a time
            return throttle.getSpeedSetting() <= STOPPED_SETTING
                    && (!coasting || System.nanoTime() - coastUntilNanos >= 0);
        }

        /**
         * Check if train is moving at its current requested speed.
         *
         * @return true if at requested speed; false otherwise
         */
        public synchronized boolean isAtSpeed() {
            return java.lang.Math.abs(throttle.getSpeedSetting() - targetSpeed) <= 0.01;
        }

        /**
         * Flag from user to end run.
         */
        public synchronized void abort() {
            stopAllTimers();
        }

        protected void setFunction(int cmdNum, boolean isSet) {
            throttle.setFunction(cmdNum, isSet);
        }
        }

        /**
         * Convert ramp rate name, stored as a string into the constant value
         * assigned.
         *
         * @param rampRate name of ramp rate, such as "RAMP_FAST"
         * @return integer representing a ramp rate constant value
         */
        public static int getRampRateFromName(String rampRate) {
            if (rampRate.equals(Bundle.getMessage("RAMP_FAST")))
                return RAMP_FAST;
            else if (rampRate.equals(Bundle.getMessage("RAMP_MEDIUM")))
                return RAMP_MEDIUM;
            else if (rampRate.equals(Bundle.getMessage("RAMP_MED_SLOW")))
                return RAMP_MED_SLOW;
            else if (rampRate.equals(Bundle.getMessage("RAMP_SLOW")))
                return RAMP_SLOW;
            else if (rampRate.equals(Bundle.getMessage("RAMP_SPEEDPROFILE")))
                return RAMP_SPEEDPROFILE;
            else if (rampRate.equals(Bundle.getMessage("RAMP_PHYSICS")))
                return RAMP_PHYSICS;
            return RAMP_NONE;
        }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AutoActiveTrain.class);
}
