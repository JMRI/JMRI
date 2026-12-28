package jmri.jmrit.dispatcher;

import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.CheckForNull;
import javax.annotation.OverridingMethodsMustInvokeSuper;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBeanHandle;
import jmri.Path;
import jmri.Section;
import jmri.Sensor;
import jmri.Transit;
import jmri.Transit.TransitType;
import jmri.TrainRecord;
import jmri.TransitSection;
import jmri.Section.SectionType;
import jmri.beans.PropertyChangeProvider;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.util.LoggingUtil;

/**
 * This class holds information and options for an ActiveTrain, that is a train
 * that has been linked to a Transit and activated for transit around the
 * layout.
 * <p>
 * An ActiveTrain may be assigned one of the following modes, which specify how
 * the active train will be run through its transit: AUTOMATIC - indicates the
 * ActiveTrain will be run under automatic control of the computer. (Automatic
 * Running) MANUAL - indicates an ActiveTrain running in AUTOMATIC mode has
 * reached a Special Action in its Transit that requires MANUAL operation. When
 * this happens, the status changes to WORKING, and the mode changes to MANUAL.
 * The ActiveTrain will be run by an operator using a throttle. AUTOMATIC
 * running is resumed when the work has been completed. DISPATCHED - indicates
 * the ActiveTrain will be run by an operator using a throttle. A dispatcher
 * will allocate Sections to the ActiveTrain as needed, control optional signals
 * using a CTC panel or computer logic, and arbitrate any conflicts between
 * ActiveTrains. (Human Dispatcher).
 * <p>
 * An ActiveTrain will have one of the following statuses:
 * <dl>
 * <dt>RUNNING</dt><dd>Actively running on the layout, according to its mode of
 * operation.</dd>
 * <dt>PAUSED</dt><dd>Paused waiting for a user-specified number of fast clock
 * minutes. The Active Train is expected to move to either RUNNING or WAITING
 * once the specified number of minutes has elapsed. This is intended for
 * automatic station stops. (automatic trains only)</dd>
 * <dt>WAITING</dt><dd>Stopped waiting for a Section allocation. This is the
 * state the Active Train is in when it is created in Dispatcher.</dd>
 * <dt>WORKING</dt><dd>Performing work under control of a human engineer. This is
 * the state an Active Train assumes when an engineer is picking up or setting
 * out cars at industries. (automatic trains only)</dd>
 * <dt>READY</dt><dd>Train has completed WORKING, and is awaiting a restart -
 * dispatcher clearance to resume running. (automatic trains only)</dd>
 * <dt>STOPPED</dt><dd>Train was stopped by the dispatcher. Dispatcher must
 * resume. (automatic trains only)</dd>
 * <dt>DONE</dt><dd>Train has completed its transit of the layout and is ready to
 * be terminated by the dispatcher, or Restart pressed to repeat the automated
 * run.</dd>
 * </dl>
 * Status is a bound property.
 * <p>
 * The ActiveTrain status should maintained (setStatus) by the running class, or
 * if running in DISPATCHED mode, by Dispatcher. When an ActiveTrain is WAITING,
 * and the dispatcher allocates a section to it, the status of the ActiveTrain
 * is automatically set to RUNNING. So an autoRun class can listen to the status
 * of the ActiveTrain to trigger start up if the train has been waiting for the
 * dispatcher. Note: There is still more to be programmed here.
 * <p>
 * Train information supplied when the ActiveTrain is created can come from any
 * of the following:
 * <dl>
 * <dt>ROSTER</dt><dd>The train was selected from the JMRI roster menu</dd>
 * <dt>OPERATIONS</dt><dd>The train was selected from trains available from JMRI
 * operations</dd>
 * <dt>USER</dt><dd>Neither menu was used--the user entered a name and DCC
 * address.</dd>
 * </dl>
 * Train source information is recorded when an ActiveTrain is created,
 * and may be referenced by getTrainSource if it is needed by other objects. The
 * train source should be specified in the Dispatcher Options window prior to
 * creating an ActiveTrain.
 * <p>
 * ActiveTrains are referenced via a list in DispatcherFrame, which serves as a
 * manager for ActiveTrain objects.
 * <p>
 * ActiveTrains are transient, and are not saved to disk. Active Train
 * information can be saved to disk, making set up with the same options, etc
 * very easy.
 * <p>
 * An ActiveTrain runs through its Transit in the FORWARD direction, until a
 * Transit Action reverses the direction of travel in the Transit. When running
 * with its Transit reversed, the Active Train returns to its starting Section.
 * Upon reaching and stopping in its starting Section, the Transit is
 * automatically set back to the forward direction. If AutoRestart is set, the
 * run is repeated. The direction of travel in the Transit is maintained here.
 *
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
 *
 * @author Dave Duchamp Copyright (C) 2008-2011
 */
public class ActiveTrain implements PropertyChangeProvider, jmri.BlockHolders.HolderForTrain {

    private static final jmri.NamedBean.DisplayOptions USERSYS = jmri.NamedBean.DisplayOptions.USERNAME_SYSTEMNAME;

    /**
     * Create an ActiveTrain.
     *
     * @param t           the transit linked to this ActiveTrain
     * @param name        the train name
     * @param trainSource the source for this ActiveTrain
     */
    public ActiveTrain(Transit t, String name, int trainSource) {
        mTransit = t;
        mTrainName = name;
        mTrainSource = trainSource;
    }

    /**
     * Constants representing the Status of this ActiveTrain When created, the
     * Status of an Active Train is always WAITING,
     */
    public static final int RUNNING = 0x01;   // running on the layout
    public static final int PAUSED = 0x02;    // paused for a number of fast minutes
    public static final int WAITING = 0x04;   // waiting for a section allocation
    public static final int WORKING = 0x08;   // actively working
    public static final int READY = 0x10;   // completed work, waiting for restart
    public static final int STOPPED = 0x20;   // stopped by the dispatcher (auto trains only)
    public static final int DONE = 0x40;   // completed its transit

    /**
     * Constants representing Type of ActiveTrains.
     */
    public static final int NONE = 0x00;               // no train type defined
    public static final int LOCAL_PASSENGER = 0x01;    // low priority local passenger train
    public static final int LOCAL_FREIGHT = 0x02;      // low priority freight train performing local tasks
    public static final int THROUGH_PASSENGER = 0x03;  // normal priority through passenger train
    public static final int THROUGH_FREIGHT = 0x04;    // normal priority through freight train
    public static final int EXPRESS_PASSENGER = 0x05;  // high priority passenger train
    public static final int EXPRESS_FREIGHT = 0x06;    // high priority freight train
    public static final int MOW = 0x07;          // low priority maintenance of way train

    /**
     * Constants representing the mode of running of the Active Train The mode
     * is set when the Active Train is created. The mode may be switched during
     * a run.
     */
    public static final int AUTOMATIC = 0x02;   // requires mAutoRun to be "true" (auto trains only)
    public static final int MANUAL = 0x04;    // requires mAutoRun to be "true" (auto trains only)
    public static final int DISPATCHED = 0x08;
    public static final int TERMINATED = 0x10; //terminated

    /**
     * Constants representing the source of the train information
     */
    public static final int ROSTER = 0x01;
    public static final int OPERATIONS = 0x02;
    public static final int USER = 0x04;

    /**
     * The value of {@link #getAllocateMethod()} if allocating as many sections as are clear.
     */
    public static final int ALLOCATE_AS_FAR_AS_IT_CAN = -1;
    /**
     * The value of {@link #getAllocateMethod()} if allocating up until the next safe section
     */
    public static final int ALLOCATE_BY_SAFE_SECTIONS = 0;

    /**
     * String property constant for status.
     */
    public static final String PROPERTY_STATUS = "status";
    /** Property name for what a waiting train is waiting for. */
    public static final String PROPERTY_WAITING_FOR = "waitingFor";

    /**
     * String property constant for mode.
     */
    public static final String PROPERTY_MODE = "mode";

    /**
     * String property constant for signal.
     */
    public static final String PROPERTY_SIGNAL = "signal";

    /**
     * String property constant for signal.
     */
    public static final String PROPERTY_CURRENT_BLOCK = "currentblock";

    /**
     * String property constant for signal.
     */
    public static final String PROPERTY_NEXT_BLOCK = "nextblock";

    /**
     * String property constant for section allocated.
     */
    public static final String PROPERTY_SECTION_ALLOCATED = "sectionallocated";

    /**
     * String property constant for section de-allocated.
     */
    public static final String PROPERTY_SECTION_DEALLOCATED = "sectiondeallocated";

    /**
     * How much of the train can be detected
     */
    public enum TrainDetection {
        TRAINDETECTION_WHOLETRAIN,
        TRAINDETECTION_HEADONLY,
        TRAINDETECTION_HEADANDTAIL
    }

    /**
     * Scale Length type
     */
    public enum TrainLengthUnits {
        TRAINLENGTH_SCALEFEET,
        TRAINLENGTH_SCALEMETERS,
        TRAINLENGTH_ACTUALINCHS,
        TRAINLENGTH_ACTUALCM
    }

    // instance variables
    private DispatcherFrame mDispatcher = null;
    private Transit mTransit = null;
    private String mTrainName = "";
    private int mTrainSource = ROSTER;
    private jmri.jmrit.roster.RosterEntry mRoster = null;
    private volatile int mStatus = WAITING;
    private volatile String mWaitingFor = null;
    private volatile int mMode = DISPATCHED;
    private boolean mTransitReversed = false;  // true if Transit is running in reverse
    private boolean mAllocationReversed = false;  // true if allocating Sections in reverse
    private AutoActiveTrain mAutoActiveTrain = null;
    // Changed as Sections are allocated and released, and read by the train's
    // Block change handling on another thread: each read sees one whole list
    private final List<AllocatedSection> mAllocatedSections = new CopyOnWriteArrayList<>();
    // the train's allocations made while it was allocating its Transit in reverse
    private final java.util.Set<AllocatedSection> allocatedInReverse =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private Section mLastAllocatedSection = null;
    private Section mLastAllocOverrideSafe = null;
    private int mLastAllocatedSectionSeqNumber = 0;
    private Section mSecondAllocatedSection = null;
    private int mNextAllocationNumber = 1;
    private Section mNextSectionToAllocate = null;
    private int mNextSectionSeqNumber = 0;
    private int mNextSectionDirection = 0;
    private Block mStartBlock = null;
    private int mStartBlockSectionSequenceNumber = 0;
    private Block mEndBlock = null;
    private Section mEndBlockSection = null;
    private int mEndBlockSectionSequenceNumber = 0;
    private int mPriority = 0;
    private boolean mAutoRun = false;
    private String mDccAddress = "";
    private boolean mResetWhenDone = true;
    private boolean mReverseAtEnd = false;
    private int mAllocateMethod = 3;
    public static final int NODELAY = 0x00;
    public static final int TIMEDDELAY = 0x01;
    public static final int SENSORDELAY = 0x02;
    private TrainDetection trainDetection = TrainDetection.TRAINDETECTION_HEADONLY;

    private int mDelayedRestart = NODELAY;
    private int mDelayedStart = NODELAY;
    private int mDepartureTimeHr = 8;
    private int mDepartureTimeMin = 0;
    private int mRestartDelay = 0;
    private NamedBeanHandle<Sensor> mStartSensor = null; // A Sensor that when changes state to active will trigger the trains start.
    private boolean resetStartSensor = true;
    private NamedBeanHandle<Sensor> mRestartSensor = null; // A Sensor that when changes state to active will trigger the trains restart.
    private boolean resetRestartSensor = true;
    private NamedBeanHandle<Sensor> mReverseRestartSensor = null; // A Sensor that when changes state to active will trigger the trains restart.
    private boolean resetReverseRestartSensor = true;
    private int mDelayReverseRestart = NODELAY;
    private int mTrainType = LOCAL_FREIGHT;
    private boolean terminateWhenFinished = false;
    private String mNextTrain = "";
    private final LateTrainWarning lateWarning = new LateTrainWarning(this);
    private int mSignalType;
    // Runtime/config flag: whether to honour section stop sensors
    private boolean useStopSensor = true;

    // start up instance variables
    private boolean mStarted = false;

    //
    // Access methods
    //
    public boolean getStarted() {
        return mStarted;
    }

    /**
     * Get the Dispatcher that runs this train.
     *
     * @return the Dispatcher, or null if not set
     */
    @CheckForNull
    public DispatcherFrame getDispatcher() {
        return mDispatcher;
    }

    public void setDispatcher(DispatcherFrame df) {
        mDispatcher = df;
        mSignalType = df.getSignalType();
        if (mTransit.getTransitType() == TransitType.DYNAMICADHOC) {
            mSignalType = DispatcherFrame.SECTIONSALLOCATED;
        }
    }

    public void setStarted() {
        mStarted = true;
        lateWarning.tripStarted();
        mStatus = RUNNING;
        holdAllocation(false);
        setStatus(WAITING);
        if (mAutoActiveTrain != null) {
            mAutoActiveTrain.setupNewCurrentSignal(null,false);
        }
    }

    public Transit getTransit() {
        return mTransit;
    }

    public String getTransitName() {
        return mTransit.getDisplayName();
    }

    public String getActiveTrainName() {
        return (mTrainName + " / " + getTransitName());
    }

    // Note: Transit and Train may not be changed once an ActiveTrain is created.
    public String getTrainName() {
        return mTrainName;
    }

    public int getTrainSource() {
        return mTrainSource;
    }

    public void setRosterEntry(jmri.jmrit.roster.RosterEntry re) {
        mRoster = re;
    }
    
    public boolean getUseStopSensor() { 
        return useStopSensor;
    }
    
    public void setUseStopSensor(boolean value) {
        useStopSensor = value; 
    }

    public jmri.jmrit.roster.RosterEntry getRosterEntry() {
        if (mRoster == null && getTrainSource() == ROSTER) {
            //Try to resolve the roster based upon the train name
            mRoster = jmri.jmrit.roster.Roster.getDefault().getEntryForId(getTrainName());
        } else if (getTrainSource() != ROSTER) {
            mRoster = null;
        }
        return mRoster;
    }

    public int getStatus() {
        return mStatus;
    }

    public void setStatus(int status) {
        if (restartPoint) {
            return;
        }
        if ((status == RUNNING) || (status == PAUSED) || (status == WAITING) || (status == WORKING)
                || (status == READY) || (status == STOPPED) || (status == DONE)) {
            if (mStatus != status) {
                int old = mStatus;
                mStatus = status;
                reserveInTrainRecord();
                firePropertyChange(PROPERTY_STATUS, old, mStatus);
                if (mStatus == DONE) {
                    lateWarning.tripOver();
                    if (terminateWhenFinished) {
                        endTrip();
                    }
                    mDispatcher.terminateActiveTrain(this,terminateWhenFinished,true);
                }
            }
        } else {
            log.error("Invalid ActiveTrain status - {}", status);
        }
    }

    public void setControlingSignal(Object oldSignal, Object newSignal) {
        firePropertyChange(PROPERTY_SIGNAL, oldSignal, newSignal);
    }

    public void setNextBlock(Object oldSignal, Object newSignal) {
        firePropertyChange(PROPERTY_NEXT_BLOCK, oldSignal, newSignal);
    }

    public void setCurrentBlock(Object oldSignal, Object newSignal) {
        firePropertyChange(PROPERTY_CURRENT_BLOCK, oldSignal, newSignal);
    }

    /**
     * Say what a waiting train is waiting for, to be shown with its status.
     * It is forgotten when the train is next given a Section.
     *
     * @param what a few words, such as "turnout LT5"; null when it is no
     *             longer waiting for it
     */
    public void setWaitingFor(@CheckForNull String what) {
        String old = mWaitingFor;
        if (!java.util.Objects.equals(old, what)) {
            mWaitingFor = what;
            firePropertyChange(PROPERTY_WAITING_FOR, old, what);
        }
    }

    /**
     * @return what the train is waiting for, if it has been said; or null
     */
    @CheckForNull
    public String getWaitingFor() {
        return mWaitingFor;
    }

    public String getStatusText() {
        if (mStatus == RUNNING) {
            return Bundle.getMessage("RUNNING");
        } else if (mStatus == PAUSED) {
            return Bundle.getMessage("PAUSED");
        } else if (mStatus == WAITING) {
            if (!mStarted) {
                if (mDelayedStart == TIMEDDELAY) {
                    return jmri.jmrit.beantable.LogixTableAction.formatTime(mDepartureTimeHr,
                            mDepartureTimeMin) + " " + Bundle.getMessage("START");
                } else if (mDelayedStart == SENSORDELAY) {
                    return (Bundle.getMessage("BeanNameSensor") + " " + getDelaySensorName());
                }
            }
            String waitingFor = mWaitingFor;
            if (waitingFor != null) {
                return Bundle.getMessage("WaitingFor", waitingFor);
            }
            return Bundle.getMessage("WAITING");
        } else if (mStatus == WORKING) {
            return Bundle.getMessage("WORKING");
        } else if (mStatus == READY) {
            if (restartPoint && getDelayedRestart() == TIMEDDELAY) {
                return jmri.jmrit.beantable.LogixTableAction.formatTime(restartHr,
                        restartMin) + " " + Bundle.getMessage("START");
            } else if (restartPoint && getDelayedRestart() == SENSORDELAY) {
                return (Bundle.getMessage("BeanNameSensor") + " " + getRestartSensorName());
            }
            return Bundle.getMessage("READY");
        } else if (mStatus == STOPPED) {
            return Bundle.getMessage("STOPPED");
        } else if (mStatus == DONE) {
            return Bundle.getMessage("DONE");
        }
        return ("");
    }

    /**
     * sets the train detection type
     * @param value {@link ActiveTrain.TrainDetection}
     */
    public void setTrainDetection(TrainDetection value) {
        trainDetection = value;
        copyToTrainRecord();
    }

    /**
     * Gets the train detection type
     * @return {@link ActiveTrain.TrainDetection}
     */
    public TrainDetection getTrainDetection() {
        return trainDetection;
    }

    private List<TrainRecord.DetectionMarker> detectionMarkers = List.of();

    /**
     * Set the train's own list of detection markers, given to its train
     * record as a custom list, for train tracking. Dispatcher's own handling
     * still follows Train Detection.
     *
     * @param markers the markers, front first; empty for none, when the
     *                record's detection follows Train Detection
     * @since 5.19.2
     */
    public void setDetectionMarkers(@Nonnull List<TrainRecord.DetectionMarker> markers) {
        detectionMarkers = List.copyOf(markers);
        copyToTrainRecord();
    }

    /**
     * @return the train's own detection markers, front first; empty for none
     * @since 5.19.2
     */
    @Nonnull
    public List<TrainRecord.DetectionMarker> getDetectionMarkers() {
        return detectionMarkers;
    }

    private long maxTrainLengthMM = 0;
    private boolean noLengthWarningGiven = false;
    private TrainRecord trainRecord = null;

    /**
     * The record of this train, which is kept when this Active Train is
     * terminated, so that the next Active Train for the same train refers to
     * it again.
     *
     * @return the record, or null if none has been given
     */
    @CheckForNull
    public TrainRecord getTrainRecord() {
        return trainRecord;
    }

    /**
     * {@inheritDoc}
     * <p>
     * A Section stays allocated to its train for a while after the train is
     * done or terminated, until it is released.
     */
    @Override
    public boolean isHolderFor(@Nonnull TrainRecord train) {
        return train == trainRecord;
    }

    /**
     * Give this Active Train its record, and record in it the Train Detection
     * and Max Train Length entered for this train. They are recorded again
     * whenever they are changed.
     *
     * @param record the record
     */
    void setTrainRecord(@Nonnull TrainRecord record) {
        trainRecord = record;
        copyToTrainRecord();
        reserveInTrainRecord();
    }

    /**
     * Tell this train's record the Blocks of the Sections allocated to it,
     * and whether the train is kept to them: it is while Dispatcher runs it
     * automatically, and not once it is done or being terminated, or driven
     * by a person. Worked out on the layout thread (Swing thread), as things
     * are when it is told, so that of two changes made on two threads the
     * record isn't left with the earlier.
     */
    private void reserveInTrainRecord() {
        TrainRecord record = trainRecord;
        if (record == null) {
            return;
        }
        if (jmri.util.ThreadingUtil.isLayoutThread()) {
            reserveIn(record);
        } else {
            jmri.util.ThreadingUtil.runOnLayoutEventually(() -> reserveIn(record));
        }
    }

    private void reserveIn(TrainRecord record) {
        java.util.Set<Block> blocks = new java.util.HashSet<>();
        if (mMode != TERMINATED && mStatus != DONE) {
            for (AllocatedSection as : mAllocatedSections) {
                blocks.addAll(as.getSection().getBlockList());
            }
        }
        record.setReservedBlocks(blocks, mMode == AUTOMATIC && mStatus != DONE && !mTerminating);
    }

    /**
     * Record this train's own detection markers, if it has any, or else its
     * Train Detection, unless the record has a custom list of detection
     * markers from elsewhere, which Train Detection can't express; and its
     * Max Train Length as the entered length.
     */
    private void copyToTrainRecord() {
        if (trainRecord == null || trainRecord.isDisposed()) {
            return;
        }
        if (!detectionMarkers.isEmpty()) {
            if (!detectionMarkers.equals(trainRecord.getMarkers())
                    || trainRecord.getDetection() != TrainRecord.Detection.CUSTOM) {
                trainRecord.setCustomMarkers(detectionMarkers);
            }
        } else if (trainRecord.getDetection() != TrainRecord.Detection.CUSTOM) {
            trainRecord.setDetection(toRecordDetection(trainDetection));
        }
        trainRecord.setLength(TrainRecord.LengthSource.ENTERED,
                maxTrainLengthMM > 0 ? Double.valueOf(maxTrainLengthMM) : null);
    }

    /**
     * @param detection a Train Detection setting
     * @return the train record's equivalent
     */
    @Nonnull
    static TrainRecord.Detection toRecordDetection(@Nonnull TrainDetection detection) {
        switch (detection) {
            case TRAINDETECTION_WHOLETRAIN:
                return TrainRecord.Detection.ENTIRE_TRAIN;
            case TRAINDETECTION_HEADONLY:
                return TrainRecord.Detection.HEAD_ONLY;
            case TRAINDETECTION_HEADANDTAIL:
                return TrainRecord.Detection.HEAD_AND_TAIL;
            default:
                throw new IllegalArgumentException("unknown Train Detection " + detection);
        }
    }

    /**
     * Set the train length, used for any train whose tail is not always
     * detected.
     *
     * @param lengthMM length in layout mm, 0 if not known
     */
    public void setMaxTrainLengthMM(long lengthMM) {
        maxTrainLengthMM = Math.max(0, lengthMM);
        copyToTrainRecord();
    }

    /**
     * Get the train length.
     *
     * @return length in layout mm, 0 if not known
     */
    public long getMaxTrainLengthMM() {
        return maxTrainLengthMM;
    }

    /**
     * Report, once only, that this train has no length.
     *
     * @return true the first time it is called
     */
    boolean firstNoLengthWarning() {
        boolean first = !noLengthWarningGiven;
        noLengthWarningGiven = true;
        return first;
    }

    public boolean isTransitReversed() {
        return mTransitReversed;
    }

    public void setTransitReversed(boolean set) {
        mTransitReversed = set;
    }

    public boolean isAllocationReversed() {
        return mAllocationReversed;
    }

    public void setAllocationReversed(boolean set) {
        mAllocationReversed = set;
    }

    public int getDelayedStart() {
        return mDelayedStart;
    }

    public void setNextTrain(String nextTrain) {
        mNextTrain = nextTrain;
    }

    public String getNextTrain() {
        return mNextTrain;
    }

    public void setDelayedStart(int delay) {
        mDelayedStart = delay;
    }

    public int getDelayedRestart() {
        return mDelayedRestart;
    }

    public void setDelayedRestart(int delay) {
        mDelayedRestart = delay;
    }

    public int getDelayReverseRestart() {
        return mDelayReverseRestart;
    }

    public void setReverseDelayRestart(int delay) {
        mDelayReverseRestart = delay;
    }

    public int getDepartureTimeHr() {
        return mDepartureTimeHr;
    }

    public void setDepartureTimeHr(int hr) {
        mDepartureTimeHr = hr;
    }

    public int getDepartureTimeMin() {
        return mDepartureTimeMin;
    }

    public void setDepartureTimeMin(int min) {
        mDepartureTimeMin = min;
    }

    public void setRestartDelay(int min) {
        mRestartDelay = min;
    }

    public int getRestartDelay() {
        return mRestartDelay;
    }

    int mReverseRestartDelay;
    public int getReverseRestartDelay() {
        return mReverseRestartDelay;
    }
    public void setReverseRestartDelay(int min) {
        mReverseRestartDelay = min;
    }

    int restartHr = 0;
    int restartMin = 0;

    public int getRestartDepartHr() {
        return restartHr;
    }

    public int getRestartDepartMin() {
        return restartMin;
    }

    /**
     * Have train tracking warn if the train isn't at its destination in time.
     * Each trip is timed from when the train starts or restarts, by the fast
     * clock while it is running.
     *
     * @param minutes the fast clock minutes each trip may take, from the next
     *                one on; 0 for no warning, as it is unless set
     * @since 5.19.4
     */
    public void setWarnIfLateMinutes(int minutes) {
        lateWarning.setMinutes(minutes);
    }

    /**
     * @return the fast clock minutes each trip may take before train tracking
     *         warns that the train is late; 0 for no warning
     * @since 5.19.4
     */
    public int getWarnIfLateMinutes() {
        return lateWarning.getMinutes();
    }

    public void setTerminateWhenDone(boolean boo) {
        terminateWhenFinished = boo;
    }

    public Sensor getDelaySensor() {
        if (mStartSensor == null) {
            return null;
        }
        return mStartSensor.getBean();
    }

    public String getDelaySensorName() {
        if (mStartSensor == null) {
            return null;
        }
        return mStartSensor.getName();
    }

    public void setDelaySensor(Sensor s) {
        if (s == null) {
            mStartSensor = null;
            return;
        }
        mStartSensor = InstanceManager.getDefault(jmri.NamedBeanHandleManager.class).getNamedBeanHandle(s.getDisplayName(), s);
    }

    public void setResetStartSensor(boolean b) {
        resetStartSensor = b;
    }

    public boolean getResetStartSensor() {
        return resetStartSensor;
    }

    public Sensor getReverseRestartSensor() {
        if (mReverseRestartSensor == null) {
            return null;
        }
        return mReverseRestartSensor.getBean();
    }

    public String getReverseRestartSensorName() {
        if (mReverseRestartSensor == null) {
            return null;
        }
        return mReverseRestartSensor.getName();
    }

    public void setReverseDelaySensor(Sensor s) {
        if (s == null) {
            mReverseRestartSensor = null;
            return;
        }
        mReverseRestartSensor = InstanceManager.getDefault(jmri.NamedBeanHandleManager.class).getNamedBeanHandle(s.getDisplayName(), s);
    }

    public void setReverseResetRestartSensor(boolean b) {
        resetReverseRestartSensor = b;
    }

    public boolean getResetReverseRestartSensor() {
        return resetReverseRestartSensor;
    }

    public Sensor getRestartSensor() {
        if (mRestartSensor == null) {
            return null;
        }
        return mRestartSensor.getBean();
    }

    public String getRestartSensorName() {
        if (mRestartSensor == null) {
            return null;
        }
        return mRestartSensor.getName();
    }

    public void setRestartSensor(Sensor s) {
        if (s == null) {
            mRestartSensor = null;
            return;
        }
        mRestartSensor = InstanceManager.getDefault(jmri.NamedBeanHandleManager.class).getNamedBeanHandle(s.getDisplayName(), s);
    }

    public void setResetRestartSensor(boolean b) {
        resetRestartSensor = b;
    }

    public boolean getResetRestartSensor() {
        return resetRestartSensor;
    }

    public int getSignalType() {
        return mSignalType;
    }

    private java.beans.PropertyChangeListener delaySensorListener = null;
    private java.beans.PropertyChangeListener restartSensorListener = null;
    private java.beans.PropertyChangeListener restartAllocationSensorListener = null;

    /**
     * Start the train when its start sensor goes active, or at once if it is
     * active already.
     */
    public void initializeDelaySensor() {
        if (mStartSensor == null) {
            log.error("Call to initialise delay on start sensor, but none specified");
            return;
        }
        if (delaySensorListener == null) {
            delaySensorListener = e -> {
                if (Sensor.PROPERTY_KNOWN_STATE.equals(e.getPropertyName())
                        && ((Integer) e.getNewValue()) == Sensor.ACTIVE) {
                    startOnDelaySensor();
                }
            };
        }
        getDelaySensor().addPropertyChangeListener(delaySensorListener);
        if (getDelaySensor().getKnownState() == Sensor.ACTIVE) {
            startOnDelaySensor();
        }
    }

    /**
     * The start sensor is active: start the train, and set the sensor back to
     * inactive if asked to.
     */
    private void startOnDelaySensor() {
        getDelaySensor().removePropertyChangeListener(delaySensorListener);
        mDispatcher.removeDelayedTrain(this);
        setStarted();
        mDispatcher.queueScanOfAllocationRequests();
        if (resetStartSensor) {
            try {
                getDelaySensor().setKnownState(Sensor.INACTIVE);
                log.debug("Start sensor {} set back to inActive", getDelaySensor().getDisplayName(USERSYS));
            } catch (jmri.JmriException ex) {
                log.error("Error resetting start sensor {} back to inActive",
                    getDelaySensor().getDisplayName(USERSYS));
            }
        }
    }

    public void initializeRestartSensor(Sensor restartSensor, boolean resetSensor) {
        if (restartSensor == null) {
            log.error("Call to initialise delay on restart sensor, but none specified");
            return;
        }
        if (restartSensorListener == null) {
            final ActiveTrain at = this;
            restartSensorListener = e -> {
                if (Sensor.PROPERTY_KNOWN_STATE.equals(e.getPropertyName())
                        && ((Integer) e.getNewValue()) == Sensor.ACTIVE) {
                    restartSensor.removePropertyChangeListener(restartSensorListener);
                    restartSensorListener = null;
                    mDispatcher.removeDelayedTrain(at);
                    restart();
                    mDispatcher.queueScanOfAllocationRequests();
                    if (resetSensor) {
                        try {
                            restartSensor.setKnownState(Sensor.INACTIVE);
                            log.debug("Restart sensor {} set back to inActive",
                                getRestartSensor().getDisplayName(USERSYS));
                        } catch (jmri.JmriException ex) {
                            log.error("Error resetting restart sensor back to inActive");
                        }
                    }
                }
            };
        }
        restartSensor.addPropertyChangeListener(restartSensorListener);
    }

    public void initializeRestartAllocationSensor(NamedBeanHandle<Sensor> restartAllocationSensor) {
        if (restartAllocationSensor == null) {
            log.error("Call to initialise delay on restart allocation sensor, but none specified");
            return;
        }
        if (restartAllocationSensorListener == null) {
            restartAllocationSensorListener = e -> {
                if (Sensor.PROPERTY_KNOWN_STATE.equals(e.getPropertyName())
                        && (((Integer) e.getNewValue()) == Sensor.INACTIVE)) {
                    restartAllocationSensor.getBean().removePropertyChangeListener(restartAllocationSensorListener);
                    restartAllocationSensorListener = null;
                    mDispatcher.queueScanOfAllocationRequests();
                }
            };
        }
        restartAllocationSensor.getBean().addPropertyChangeListener(restartAllocationSensorListener);
    }

    public void setTrainType(int type) {
        mTrainType = type;
    }

    /**
     * The name shown for a train with no type, {@link #NONE}, as offered in the
     * Activate New Train window.
     *
     * @return "&lt;none&gt;", localized
     * @since 5.19.2
     */
    public static String getNoTrainTypeText() {
        return "<" + Bundle.getMessage("None").toLowerCase() + ">"; // <none>
    }

    /**
     * set train type using localized string name as stored
     *
     * @param sType  name, such as "LOCAL_PASSENGER", or {@link #getNoTrainTypeText()}
     *               for no type
     */
    public void setTrainType(String sType) {
        if (sType.equals(getNoTrainTypeText())) {
            setTrainType(NONE);
        } else if (sType.equals(Bundle.getMessage("LOCAL_FREIGHT"))) {
            setTrainType(LOCAL_FREIGHT);
        } else if (sType.equals(Bundle.getMessage("LOCAL_PASSENGER"))) {
            setTrainType(LOCAL_PASSENGER);
        } else if (sType.equals(Bundle.getMessage("THROUGH_FREIGHT"))) {
            setTrainType(THROUGH_FREIGHT);
        } else if (sType.equals(Bundle.getMessage("THROUGH_PASSENGER"))) {
            setTrainType(THROUGH_PASSENGER);
        } else if (sType.equals(Bundle.getMessage("EXPRESS_FREIGHT"))) {
            setTrainType(EXPRESS_FREIGHT);
        } else if (sType.equals(Bundle.getMessage("EXPRESS_PASSENGER"))) {
            setTrainType(EXPRESS_PASSENGER);
        } else if (sType.equals(Bundle.getMessage("MOW"))) {
            setTrainType(MOW);
        }
    }

    public int getTrainType() {
        return mTrainType;
    }

    public String getTrainTypeText() {
        if (mTrainType == LOCAL_FREIGHT) {
            return Bundle.getMessage("LOCAL_FREIGHT");
        } else if (mTrainType == LOCAL_PASSENGER) {
            return Bundle.getMessage("LOCAL_PASSENGER");
        } else if (mTrainType == THROUGH_FREIGHT) {
            return Bundle.getMessage("THROUGH_FREIGHT");
        } else if (mTrainType == THROUGH_PASSENGER) {
            return Bundle.getMessage("THROUGH_PASSENGER");
        } else if (mTrainType == EXPRESS_FREIGHT) {
            return Bundle.getMessage("EXPRESS_FREIGHT");
        } else if (mTrainType == EXPRESS_PASSENGER) {
            return Bundle.getMessage("EXPRESS_PASSENGER");
        } else if (mTrainType == MOW) {
            return Bundle.getMessage("MOW");
        }
        return ("");
    }

    public int getMode() {
        return mMode;
    }

    public void forcePassNextSafeSection() {
        for (AllocatedSection as: mAllocatedSections) {
            if (as.getTransitSection().getSection() == mLastAllocatedSection
                    && as.getTransitSection().isSafe()
                    && as.getNextSection().getOccupancy() == Section.UNOCCUPIED) {
                mLastAllocOverrideSafe = mLastAllocatedSection;
            }
        }
    }

    public void setMode(int mode) {
        if ((mode == AUTOMATIC) || (mode == MANUAL)
                || (mode == DISPATCHED || mode == TERMINATED)) {
            int old = mMode;
            mMode = mode;
            if (mode == TERMINATED) {
                lateWarning.tripOver();
            }
            reserveInTrainRecord();
            firePropertyChange(PROPERTY_MODE, old, mMode);
        } else {
            log.error("Attempt to set ActiveTrain mode to illegal value - {}", mode);
        }
    }

    @Nonnull
    public String getModeText() {
        switch (mMode) {
            case AUTOMATIC:
                return Bundle.getMessage("AUTOMATIC");
            case MANUAL:
                return Bundle.getMessage("MANUAL");
            case DISPATCHED:
                return Bundle.getMessage("DISPATCHED");
            case TERMINATED:
                return Bundle.getMessage("TERMINATED");
            default:
                return "";
        }
    }

    public void setAutoActiveTrain(AutoActiveTrain aat) {
        mAutoActiveTrain = aat;
    }

    public AutoActiveTrain getAutoActiveTrain() {
        return mAutoActiveTrain;
    }

    // Block state changes in this train's Allocated Sections are handled one at a
    // time, in the order they happened. The worker thread ends when there is nothing
    // left to handle, and a new one is started for the next change.
    private final java.util.concurrent.ThreadPoolExecutor blockChangeExecutor =
            new java.util.concurrent.ThreadPoolExecutor(0, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(),
                    (Runnable r) -> jmri.util.ThreadingUtil.newThread(r, "Allocated Section Block Change for " + getActiveTrainName()));
    private final java.util.concurrent.atomic.AtomicInteger blockChangesPending = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Queue the handling of a Block state change in one of this train's
     * Allocated Sections. Changes are handled one at a time, off the event
     * thread, in the order they were queued.
     *
     * @param handler the handling of the change
     */
    protected void queueBlockStateChange(@Nonnull Runnable handler) {
        blockChangesPending.incrementAndGet();
        try {
            blockChangeExecutor.execute(() -> {
                try {
                    handler.run();
                } finally {
                    blockChangesPending.decrementAndGet();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // the train has been disposed
            blockChangesPending.decrementAndGet();
        }
    }

    /**
     * Check whether all queued Block state changes have been handled.
     *
     * @return true if none is waiting or being handled
     */
    protected boolean isBlockStateChangeQueueIdle() {
        return blockChangesPending.get() == 0;
    }

    public int getRunningDirectionFromSectionAndSeq(Section s, int seqNo) {
        int dir = mTransit.getDirectionFromSectionAndSeq(s, seqNo);
        if (mTransitReversed) {
            if (dir == Section.FORWARD) {
                dir = Section.REVERSE;
            } else {
                dir = Section.FORWARD;
            }
        }
        return dir;
    }

    public int getAllocationDirectionFromSectionAndSeq(Section s, int seqNo) {
        int dir = mTransit.getDirectionFromSectionAndSeq(s, seqNo);
        if (mAllocationReversed) {
            if (dir == Section.FORWARD) {
                dir = Section.REVERSE;
            } else {
                dir = Section.FORWARD;
            }
        }
        return dir;
    }

    public void addAllocatedSection(AllocatedSection as) {
        if (as != null) {
            mAllocatedSections.add(as);
            if (mAllocationReversed) {
                allocatedInReverse.add(as);
            }
            setWaitingFor(null);
            if (as.getSection() == mNextSectionToAllocate) {
                // this  is the next Section in the Transit, update pointers
                goOnInto(as);
            } else {
                // this is an extra allocated Section
                as.setAllocationNumber(-1);
            }
            if ((mStatus == WAITING) && mStarted) {
                setStatus(RUNNING);
            }
            if (as.getSequence() == 2) {
                mSecondAllocatedSection = as.getSection();
            }
            if (mDispatcher.getNameInAllocatedBlock()) {
                LoggingUtil.infoOnce(log, ALLOCATED_VALUE_NOTE);
                as.getSection().setAllocatedValue(getAllocatedBlockValue());
            }
            if (mDispatcher.getExtraColorForAllocated()) {
                as.getSection().setAlternateColorFromActiveBlock(true);
            }
            reserveInTrainRecord();
            // notify anyone interested
            firePropertyChange(PROPERTY_SECTION_ALLOCATED,as , null);
            refreshPanel();
        } else {
            log.error("Null Allocated Section reference in addAllocatedSection of ActiveTrain");
        }
    }

    /*
     * The train's next Section in its Transit is now allocated to it: the
     * Section after it is next.
     */
    private void goOnInto(AllocatedSection as) {
        mLastAllocatedSection = as.getSection();
        mLastAllocOverrideSafe = null;
        mLastAllocatedSectionSeqNumber = mNextSectionSeqNumber;
        mNextSectionToAllocate = as.getNextSection();
        mNextSectionSeqNumber = as.getNextSectionSequence();
        mNextSectionDirection = getAllocationDirectionFromSectionAndSeq(
                mNextSectionToAllocate, mNextSectionSeqNumber);
        as.setAllocationNumber(mNextAllocationNumber);
        mNextAllocationNumber++;
    }

    /**
     * The allocation this train holds of the next Section of its Transit, if
     * it holds one from before it turned round: after reversing, or going
     * back to its start, a train may still hold the Section it came through,
     * while its tail is in it. A Section held from this way round, as when a
     * train's route goes round a loop to where its own tail is, is not one:
     * the train waits for its tail to leave it.
     *
     * <p>
     * Only once the train has turned round: it runs the way its Sections
     * are now allocated. Allocation turns round as soon as the last Section
     * of the way it was going is allocated, while the train may still be on
     * its way there, holding the Sections ahead of it; those are not behind
     * it to go back through. The train turns round when it stops there, at
     * the end of its Transit or back at its start.
     *
     * @param s   the Section asked for
     * @param seq its sequence number in the Transit
     * @return the train's allocation of it at that sequence number, if the
     *         Section is the train's next, the train has held it since
     *         before it turned round, and has turned round; otherwise null
     */
    AllocatedSection getAllocationToGoBackThrough(Section s, int seq) {
        if (s == null || s != mNextSectionToAllocate || seq != mNextSectionSeqNumber
                || mTransitReversed != mAllocationReversed) {
            return null;
        }
        synchronized (sectionStateLock) {
            for (AllocatedSection as : mAllocatedSections) {
                if (as.getSection() == s && as.getSequence() == seq && !releasing.contains(as)
                        && allocatedInReverse.contains(as) != mAllocationReversed) {
                    return as;
                }
            }
        }
        return null;
    }

    /**
     * Whether this train holds a Section.
     *
     * @param s the Section
     * @return true if one of the train's allocations is of it
     */
    boolean holds(Section s) {
        for (AllocatedSection as : mAllocatedSections) {
            if (as.getSection() == s) {
                return true;
            }
        }
        return false;
    }

    /**
     * Go on through a Section this train holds already, as the next Section
     * of its Transit: given a new allocation number, it is released after
     * the Sections the train now leaves behind it.
     *
     * @param as the train's allocation of the Section, with its next Section
     *           set for the way the train now goes
     */
    void goBackThrough(AllocatedSection as) {
        if (mAllocationReversed) {
            allocatedInReverse.add(as);
        } else {
            allocatedInReverse.remove(as);
        }
        setWaitingFor(null);
        goOnInto(as);
        if ((mStatus == WAITING) && mStarted) {
            setStatus(RUNNING);
        }
        reserveInTrainRecord();
        firePropertyChange(PROPERTY_SECTION_ALLOCATED, as, null);
        refreshPanel();
    }

    private void refreshPanel() {
        var editorManager = InstanceManager.getDefault(jmri.jmrit.display.EditorManager.class);
        for (var panel : editorManager.getAll(jmri.jmrit.display.layoutEditor.LayoutEditor.class)) {
            panel.redrawPanel();
        }
    }

    public void removeAllocatedSection(AllocatedSection as) {
        if (as == null) {
            log.error("Null AllocatedSection reference in removeAllocatedSection of ActiveTrain");
            return;
        }
        boolean removed;
        synchronized (sectionStateLock) {
            removed = mAllocatedSections.remove(as);
            allocatedInReverse.remove(as);
        }
        if (!removed) {
            log.error("Attempt to remove an unallocated Section {}", as.getSection().getDisplayName(USERSYS));
            return;
        }
        afterSectionRemoved(as);
    }

    /**
     * Set the Section of an Allocated Section free and take it off this
     * train, in that order, as a release always has.
     * <p>
     * If the train is setting the direction of its Sections at that moment,
     * reversing or resetting, the release is done once the train has
     * finished, and the train skips a Section whose release has begun.
     * Otherwise the train could give the Section a direction after it had
     * been set free, leaving it allocated to nobody but not free, so that it
     * could never be allocated again.
     *
     * @param as the Allocated Section being released
     */
    protected void releaseAllocatedSection(AllocatedSection as) {
        synchronized (sectionStateLock) {
            if (settingDirections) {
                releaseAfterSettingDirections.add(as);
                return;
            }
            releasing.add(as);
        }
        doReleaseAllocatedSection(as);
    }

    private void doReleaseAllocatedSection(AllocatedSection as) {
        try {
            as.getSection().setState(Section.FREE);
            removeAllocatedSection(as);
        } finally {
            synchronized (sectionStateLock) {
                releasing.remove(as);
            }
        }
    }

    private void afterSectionRemoved(AllocatedSection as) {
        for (Block b: as.getSection().getBlockList()) {
            // A Block that is also in another allocated Section keeps its
            // name and colour until that Section is released too.
            if (!mDispatcher.checkForBlockInAllocatedSection(b, as.getSection())) {
                releaseBlockDisplay(b);
            }
        }
        reserveInTrainRecord();
        // notify anyone interested
        firePropertyChange(PROPERTY_SECTION_DEALLOCATED,as , null);
        refreshPanel();
        if (as.getSection() == mLastAllocatedSection) {
            mLastAllocatedSection = null;
            mLastAllocOverrideSafe = null;
            if (!mAllocatedSections.isEmpty()) {
                // the most recent allocation along the Transit, ignoring extra Sections
                AllocatedSection lastAs = mAllocatedSections.get(mAllocatedSections.size() - 1);
                for (AllocatedSection a : mAllocatedSections) {
                    if (a.getAllocationNumber() > lastAs.getAllocationNumber()) {
                        lastAs = a;
                    }
                }
                int releasedSeq = mLastAllocatedSectionSeqNumber;
                mLastAllocatedSection = lastAs.getSection();
                mLastAllocatedSectionSeqNumber = lastAs.getSequence();
                if (!as.getEntered() && (as.getSequence() == releasedSeq)
                        && (as.getNextSection() == mNextSectionToAllocate)
                        && (as.getNextSectionSequence() == mNextSectionSeqNumber)
                        && (mTransit.getTransitSectionFromSectionAndSeq(as.getSection(), as.getSequence()) != null)) {
                    // a Section ahead of the train was released: it is now the
                    // next one to allocate, so that no Section beyond it is
                    // allocated while it is free
                    AllocationRequest oldNext = mDispatcher.findAllocationRequestInQueue(mNextSectionToAllocate,
                            mNextSectionSeqNumber, mNextSectionDirection, this);
                    if (oldNext != null) {
                        mDispatcher.cancelAllocationRequest(oldNext);
                    }
                    mNextSectionToAllocate = as.getSection();
                    mNextSectionSeqNumber = as.getSequence();
                    mNextSectionDirection = getAllocationDirectionFromSectionAndSeq(
                            mNextSectionToAllocate, mNextSectionSeqNumber);
                }
            }
        }
    }

    /**
     * Get the value that identifies this train in the Blocks allocated to it:
     * its roster entry if "Use roster entry" is selected and it has one,
     * otherwise its name.
     *
     * @return the value given to the Blocks allocated to this train
     */
    private Object getAllocatedBlockValue() {
        if (mDispatcher.getRosterEntryInBlock() && getRosterEntry() != null) {
            return getRosterEntry();
        }
        return mTrainName;
    }

    /**
     * Remove what was shown for this train on a Block that is no longer
     * allocated: its allocated value and the extra colour.
     *
     * @param b the Block that is no longer allocated
     */
    private void releaseBlockDisplay(Block b) {
        b.setAllocatedValue(null);
        String userName = b.getUserName();
        if (userName != null) {
            LayoutBlock lb = InstanceManager.getDefault(LayoutBlockManager.class).getByUserName(userName);
            if (lb != null) {
                lb.setUseExtraColor(false);
            }
        }
    }

    private boolean allocatingAFresh = false;

    /**
     * This resets the state of the ActiveTrain so that it can be reallocated.
     * A request made while the train is already being reset is ignored.
     */
    public void allocateAFresh() {
        if (allocatingAFresh) {
            log.debug("{}: already being reset, request ignored", getTrainName());
            return;
        }
        allocatingAFresh = true;
        try {
            doAllocateAFresh();
        } finally {
            allocatingAFresh = false;
        }
    }

    /*
     * While this waits for the auto allocator on the GUI thread, other GUI
     * events, such as another Restart, are handled.
     */
    private void doAllocateAFresh() {
        setStatus(WAITING);
        holdAllocation = false;
        setTransitReversed(false);
        List<AllocatedSection> sectionsToRelease = new ArrayList<>();
        for (AllocatedSection as : mDispatcher.getAllocatedSectionsList()) {
            if (as.getActiveTrain() == this) {
                sectionsToRelease.add(as);
            }
        }
        for (AllocatedSection as : sectionsToRelease) {
            mDispatcher.releaseAllocatedSection(as, true); // need to find Allocated Section
            mDispatcher.queueWaitForEmpty(); //ensure release processed before proceding.
            as.getSection().setState(Section.FREE);
        }
        if (mLastAllocatedSection != null) {
            mLastAllocatedSection.setState(Section.FREE);
        }
        resetAllAllocatedSections();
        clearAllocations();
        setAllocationReversed(false);
        // wait for AutoAllocate to do complete.
        mDispatcher.queueWaitForEmpty();
        if (mAutoRun) {
            mAutoActiveTrain.allocateAFresh();
        }
        mDispatcher.allocateNewActiveTrain(this);
    }

    public void clearAllocations() {
        for (AllocatedSection as : getAllocatedSectionList()) {
            removeAllocatedSection(as);
        }
    }

    public List<AllocatedSection> getAllocatedSectionList() {
        return new ArrayList<>(mAllocatedSections);
    }

    /**
     * Returns list of all Blocks occupied by or allocated to this train. They
     * are in order from the tail of the train to the head of the train then on
     * to the forward-most allocated block. Note that unoccupied blocks can
     * exist before and after the occupied blocks.
     *
     * TODO: doesn't handle reversing of adjacent multi-block sections well
     *
     * @return the list of blocks order of occupation
     */
    public List<Block> getBlockList() {
        List<Block> list = new ArrayList<>();
        // the Sections as they are now: one may be released while this runs
        List<AllocatedSection> sections = getAllocatedSectionList();
        for (int i = 0; i < sections.size(); i++) { // loop thru allocated sections, then all blocks for each section
            Section s = sections.get(i).getSection();
            List<Block> bl = s.getBlockList();
            if (bl.size() > 1) { //sections with multiple blocks need extra logic

                boolean blocksConnected = true;
                //determine if blocks should be added in forward or reverse order based on connectivity
                if (i == 0) { //for first section, compare last block to first of next section
                    if (sections.size() > 1
                            && //only one section, assume forward
                            !connected(bl.get(bl.size() - 1), sections.get(i + 1).getSection().getBlockList().get(0))) {
                        blocksConnected = false;
                    }
                } else { //not first section, check for connectivity between last block in list, and first block in this section
                    if (!connected(list.get(list.size() - 1), bl.get(0))) { //last block is not connected to first block, add reverse
                        blocksConnected = false;
                    }
                }
                if (blocksConnected) { //blocks were connected, so add to outgoing in forward order
                    for (int j = 0; j < bl.size(); j++) {
                        Block b = bl.get(j);
                        list.add(b);
                        log.trace("block {} ({}) added to list for Section {} (fwd)", b.getDisplayName(USERSYS),
                                (b.getState() == Block.OCCUPIED ? "OCCUPIED" : "UNOCCUPIED"),
                                s.getDisplayName(USERSYS));
                    }
                } else { //not connected, add in reverse order
                    for (int j = bl.size() - 1; j >= 0; j--) {
                        Block b = bl.get(j);
                        list.add(b);
                        log.trace("block {} ({}) added to list for Section {} (rev)", b.getDisplayName(USERSYS),
                                (b.getState() == Block.OCCUPIED ? "OCCUPIED" : "UNOCCUPIED"),
                                s.getDisplayName(USERSYS));
                    }
                }

            } else { //single block sections are simply added to the outgoing list
                Block b = bl.get(0);
                list.add(b);
                log.trace("block {} ({}) added to list for Section {} (one)", b.getDisplayName(USERSYS),
                        (b.getState() == Block.OCCUPIED ? "OCCUPIED" : "UNOCCUPIED"),
                        s.getDisplayName(USERSYS));
            }
        }
        return list;
    }

    /* copied from Section.java */
    private boolean connected(Block b1, Block b2) {
        if ((b1 != null) && (b2 != null)) {
            List<Path> paths = b1.getPaths();
            for (int i = 0; i < paths.size(); i++) {
                if (paths.get(i).getBlock() == b2) {
                    return true;
                }
            }
        }
        return false;
    }

    public Section getLastAllocatedSection() {
        return mLastAllocatedSection;
    }

    public Section getLastAllocOverrideSafe() {
        return mLastAllocOverrideSafe;
    }

    public int getLastAllocatedSectionSeqNumber() {
        return mLastAllocatedSectionSeqNumber;
    }

    public String getLastAllocatedSectionName() {
        if (mLastAllocatedSection == null) {
            return "<" + Bundle.getMessage("None").toLowerCase() + ">"; // <none>
        }
        return getSectionName(mLastAllocatedSection);
    }

    public Section getNextSectionToAllocate() {
        return mNextSectionToAllocate;
    }

    public int getNextSectionSeqNumber() {
        return mNextSectionSeqNumber;
    }

    public String getNextSectionToAllocateName() {
        if (mNextSectionToAllocate == null) {
            return "<" + Bundle.getMessage("None").toLowerCase() + ">"; // <none>
        }
        return getSectionName(mNextSectionToAllocate);
    }

    private String getSectionName(@Nonnull Section sc) {
        return sc.getDisplayName();
    }

    public Block getStartBlock() {
        return mStartBlock;
    }

    public void setStartBlock(Block sBlock) {
        mStartBlock = sBlock;
    }

    public int getStartBlockSectionSequenceNumber() {
        return mStartBlockSectionSequenceNumber;
    }

    public void setStartBlockSectionSequenceNumber(int sBlockSeqNum) {
        mStartBlockSectionSequenceNumber = sBlockSeqNum;
    }

    /**
     * The first sequence number of its Transit that a train with Reverse at
     * End runs: the one it started at, where it comes back to. What comes
     * before that in the Transit isn't part of its way.
     *
     * @return the sequence number; 1 for a train that started at, or beyond,
     *         the end of its way
     */
    int getSequenceNumberComesBackTo() {
        return mStartBlockSectionSequenceNumber < mEndBlockSectionSequenceNumber
                ? Math.max(1, mStartBlockSectionSequenceNumber) : 1;
    }

    public Block getEndBlock() {
        return mEndBlock;
    }

    public void setEndBlock(Block eBlock) {
        mEndBlock = eBlock;
    }

    public Section getEndBlockSection() {
        return mEndBlockSection;
    }

    public void setEndBlockSection(Section eSection) {
        mEndBlockSection = eSection;
    }

    public int getEndBlockSectionSequenceNumber() {
        return mEndBlockSectionSequenceNumber;
    }

    public void setEndBlockSectionSequenceNumber(int eBlockSeqNum) {
        mEndBlockSectionSequenceNumber = eBlockSeqNum;
    }

    public int getPriority() {
        return mPriority;
    }

    public void setPriority(int priority) {
        mPriority = priority;
    }

    public boolean getAutoRun() {
        return mAutoRun;
    }

    public void setAutoRun(boolean autoRun) {
        mAutoRun = autoRun;
    }

    public String getDccAddress() {
        return mDccAddress;
    }

    public void setDccAddress(String dccAddress) {
        mDccAddress = dccAddress;
    }

    public boolean getResetWhenDone() {
        return mResetWhenDone;
    }

    public void setResetWhenDone(boolean s) {
        mResetWhenDone = s;
    }

    public boolean getReverseAtEnd() {
        return mReverseAtEnd;
    }

    public void setReverseAtEnd(boolean s) {
        mReverseAtEnd = s;
    }

    protected Section getSecondAllocatedSection() {
        return mSecondAllocatedSection;
    }

    /**
     * Returns the AllocateM Method to be used by autoAllocate
     *
     * @return The number of Blocks ahead to be allocated or 0 = Allocate By Safe
     *         sections or -1 - Allocate All The Way.
     */
    public int getAllocateMethod() {
        return mAllocateMethod;
    }

    /**
     * Sets the Allocation Method to be used bu autoAllocate
     * @param i The number of Blocks ahead to be allocated or 0 = Allocate By Safe
     *          sections or -1 - Allocate All The Way.
     */
    public void setAllocateMethod(int i) {
        mAllocateMethod = i;
    }

    //
    // Operating methods
    //
    public AllocationRequest initializeFirstAllocation() {
        if (!mAllocatedSections.isEmpty()) {
            log.error("ERROR - Request to initialize first allocation, when allocations already present");
            return null;
        }
        if ((mStartBlockSectionSequenceNumber > 0) && (mStartBlock != null)) {
            mNextSectionToAllocate = mTransit.getSectionFromBlockAndSeq(mStartBlock,
                    mStartBlockSectionSequenceNumber);
            if (mNextSectionToAllocate == null) {
                mNextSectionToAllocate = mTransit.getSectionFromConnectedBlockAndSeq(mStartBlock,
                        mStartBlockSectionSequenceNumber);
                if (mNextSectionToAllocate == null) {
                    log.error("ERROR - Cannot find Section for first allocation of ActiveTrain{}", getActiveTrainName());
                    return null;
                }
            }
            mNextSectionSeqNumber = mStartBlockSectionSequenceNumber;
            mNextSectionDirection = getAllocationDirectionFromSectionAndSeq(mNextSectionToAllocate,
                    mNextSectionSeqNumber);
        } else {
            log.error("ERROR - Insufficient information to initialize first allocation");
            return null;
        }
        if (!mDispatcher.requestAllocation(this,
                mNextSectionToAllocate, mNextSectionDirection, mNextSectionSeqNumber, true, null, true)) {
            log.error("Allocation request failed for first allocation of {}", getActiveTrainName());
        }
        if (mDispatcher.getRosterEntryInBlock() && getRosterEntry() != null) {
            mStartBlock.setValue(getRosterEntry());
        } else if (mDispatcher.getShortNameInBlock()) {
            mStartBlock.setValue(mTrainName);
        }
        AllocationRequest ar = mDispatcher.findAllocationRequestInQueue(mNextSectionToAllocate,
                mNextSectionSeqNumber, mNextSectionDirection, this);
        return ar;
    }

    protected boolean addEndSection(Section s, int seq) {
        List<AllocatedSection> sections = getAllocatedSectionList();
        AllocatedSection as = sections.get(sections.size() - 1);
        if (!as.setNextSection(s, seq)) {
            return false;
        }
        setEndBlockSection(s);
        setEndBlockSectionSequenceNumber(seq);
        //At this stage the section direction hasn't been set, by default the exit block returned is the reverse if the section is free
        setEndBlock(s.getExitBlock());
        mNextSectionSeqNumber = seq;
        mNextSectionToAllocate = s;
        return true;
    }

    /*This is for use where the transit has been extended, then the last section has been cancelled no
     checks are performed, these should be done by a higher level code*/
    protected void removeLastAllocatedSection() {
        List<AllocatedSection> sections = getAllocatedSectionList();
        AllocatedSection as = sections.get(sections.size() - 1);
        //Set the end block using the AllocatedSections exit block before clearing the next section in the allocatedsection
        setEndBlock(as.getExitBlock());

        as.setNextSection(null, 0);
        setEndBlockSection(as.getSection());

        setEndBlockSectionSequenceNumber(getEndBlockSectionSequenceNumber() - 1);
        // In theory the following values should have already been set if there are no more sections to allocate.
        mNextSectionSeqNumber = 0;
        mNextSectionToAllocate = null;
    }

    // Guards the list of allocated Sections, and orders a release against
    // the train setting the direction of its Sections. Never held while
    // listeners are told of a change.
    private final Object sectionStateLock = new Object();
    // true while the train sets the direction of its Sections
    private boolean settingDirections = false;
    // Sections whose release has begun
    private final List<AllocatedSection> releasing = new ArrayList<>();
    // Sections to release once the train has finished setting directions
    private final List<AllocatedSection> releaseAfterSettingDirections = new ArrayList<>();

    /**
     * How much of the train goes ahead of what detection sees of it. With only
     * its head detected, a train that has reversed is seen at its rear: the
     * rest of it is in front of that, unseen. Where train tracking knows which
     * end leads, that counts: the loco of a train that has reversed may have run
     * round it since.
     *
     * @return the train's length, mm, if it runs with its detected head behind;
     *         otherwise 0
     */
    float getUnseenAheadMm() {
        if (trainDetection != TrainDetection.TRAINDETECTION_HEADONLY || mAutoActiveTrain == null) {
            return 0.0f;
        }
        TrainRecord record = getTrainRecord();
        TrainRecord.End leading = record == null || !record.isFrontKnown() ? null : record.getLeadingEnd();
        boolean headBehind = leading == null ? isTransitReversed() : leading == TrainRecord.End.REAR;
        return headBehind ? mAutoActiveTrain.getMaxTrainLengthMM() : 0.0f;
    }

    protected AllocatedSection reverseAllAllocatedSections() {
        return setDirectionOfAllAllocatedSections(true);
    }

    protected void resetAllAllocatedSections() {
        setDirectionOfAllAllocatedSections(false);
    }

    private AllocatedSection setDirectionOfAllAllocatedSections(boolean reverse) {
        List<AllocatedSection> sections;
        synchronized (sectionStateLock) {
            settingDirections = true;
            sections = new ArrayList<>(mAllocatedSections);
            // a Section being released is not the train's any more
            sections.removeAll(releasing);
        }
        AllocatedSection aSec = null;
        try {
            for (AllocatedSection as : sections) {
                aSec = as;
                int dir = mTransit.getDirectionFromSectionAndSeq(aSec.getSection(), aSec.getSequence());
                if (reverse) {
                    dir = (dir == Section.FORWARD) ? Section.REVERSE : Section.FORWARD;
                }
                aSec.getSection().setState(dir);
                aSec.setStoppingSensors();
            }
        } finally {
            List<AllocatedSection> toRelease;
            synchronized (sectionStateLock) {
                settingDirections = false;
                toRelease = new ArrayList<>(releaseAfterSettingDirections);
                releaseAfterSettingDirections.clear();
                releasing.addAll(toRelease);
            }
            for (AllocatedSection as : toRelease) {
                doReleaseAllocatedSection(as);
            }
            if (!toRelease.isEmpty()) {
                // the releases were made after the Dispatcher's own release task had finished
                mDispatcher.queueReleaseOfCompletedAllocations();
            }
        }
        return aSec;
    }

    protected void setRestart(int delayType, int restartDelay, Sensor delaySensor, boolean resetSensorAfter) {
        if (delayType == NODELAY) {
            lateWarning.tripStarted(); // one trip done, and off on the next
            holdAllocation(false);
            return;
        }

        lateWarning.tripOver();
        setStatus(READY);
        restartPoint = true;
        if (delayType == TIMEDDELAY) {
            Date now = InstanceManager.getDefault(jmri.Timebase.class).getTime();
            @SuppressWarnings("deprecation") // Date.getHours
            int nowHours = now.getHours();
            @SuppressWarnings("deprecation") // Date.getMinutes
            int nowMinutes = now.getMinutes();
            int hours = restartDelay / 60;
            int minutes = restartDelay % 60;
            restartHr = nowHours + hours + ((nowMinutes + minutes) / 60);
            restartMin = ((nowMinutes + minutes) % 60);
            if (restartHr>23){
                restartHr=restartHr-24;
            }
        }
        mDispatcher.addDelayedTrain(this, delayType, delaySensor, resetSensorAfter );
    }

    protected boolean isInAllocatedList(AllocatedSection as) {
        return mAllocatedSections.contains(as);
    }

    protected boolean isInAllocatedList(Section s) {
        for (AllocatedSection as : mAllocatedSections) {
            if (as.getSection() == s) {
                return true;
            }
        }
        return false;
    }


    boolean restartPoint = false;

    private boolean holdAllocation = false;

    protected void holdAllocation(boolean boo) {
        holdAllocation = boo;
    }

    protected boolean holdAllocation() {
        return holdAllocation;
    }

    protected boolean reachedRestartPoint() {
        return restartPoint;
    }

    protected void restart() {
        log.debug("{}: restarting", getTrainName());
        restartPoint = false;
        lateWarning.tripStarted();
        holdAllocation(false);
        setStatus(WAITING);
        if (mAutoActiveTrain != null) {
            mAutoActiveTrain.setupNewCurrentSignal(null,false);
        }
    }

    private volatile boolean mTerminating = false;

    /**
     * Mark this train as being terminated. Block changes in its Sections that
     * are still waiting to be handled are dropped from now on, as its Sections
     * are about to be released. Its record says at once that it isn't kept to
     * them any more, so that it is taken for a manual train, holding the track
     * it still needs, before any of them is released to another train.
     */
    protected void setTerminating() {
        mTerminating = true;
        lateWarning.tripOver();
        reserveInTrainRecord();
    }

    /**
     * Check whether this train is being terminated or has been.
     *
     * @return true once termination has begun
     */
    protected boolean isTerminating() {
        return mTerminating || getMode() == TERMINATED;
    }

    private volatile boolean tripEnded = false;

    /**
     * The train has ended its trip by itself: it has reached the end of its
     * Transit (DONE) with Terminate when Done, or a Transit action has
     * terminated it. Terminating it
     * then first runs its actions for when the train stops that were waiting
     * for it to stop, and keeps any Load Train Info action counting down its
     * delay, which still loads its train when the delay is up.
     */
    protected void endTrip() {
        tripEnded = true;
    }

    /**
     * @return true if the train has ended its trip by itself; false if it is
     *         still on it, or was terminated from outside, as from the Active
     *         Trains table
     */
    public boolean hasEndedTrip() {
        return tripEnded;
    }

    public void terminate() {
        mDispatcher.removeDelayedTrain(this);
        if (getDelaySensor() != null && delaySensorListener != null) {
            getDelaySensor().removePropertyChangeListener(delaySensorListener);
        }
        if (getRestartSensor() != null && restartSensorListener != null) {
            getRestartSensor().removePropertyChangeListener(restartSensorListener);
        }
        setMode(TERMINATED);
        mTransit.setState(Transit.IDLE);
        deleteAdHocTransit(mTransit);
    }

    /*
     * Deleting tells the combo boxes that list Transits and Sections, on the
     * layout thread (Swing thread), and waits for it. A trip can end on the
     * thread that handles the train's Block changes, holding a lock of the train
     * that the layout thread may be waiting for: so nothing waits here.
     */
    private void deleteAdHocTransit(Transit sysname) {
        Transit adht = sysname;
        if (adht != null && adht.getTransitType() == TransitType.DYNAMICADHOC) {
            List<Section> tmpSecs = new ArrayList<>();
            for (TransitSection ts : adht.getTransitSectionList()) {
                if (ts.getSection().getSectionType() == SectionType.DYNAMICADHOC) {
                    tmpSecs.add(ts.getSection());
                }
            }
            DispatcherFrame.onLayoutThreadWithoutWaiting(() -> {
                InstanceManager.getDefault(jmri.TransitManager.class).deleteTransit(adht);
                for (Section ts : tmpSecs) {
                    InstanceManager.getDefault(jmri.SectionManager.class).deleteSection(ts);
                }
            });
        }
    }

    public void dispose() {
        if (getTransit()!=null) {
            getTransit().removeTemporarySections();
        }
        // changes already queued are still handled
        blockChangeExecutor.shutdown();
    }

    // Property Change Support
    private final PropertyChangeSupport pcs = new PropertyChangeSupport(this);

    @OverridingMethodsMustInvokeSuper
    protected void firePropertyChange(String p, Object old, Object n) {
        pcs.firePropertyChange(p, old, n);
    }

    @Override
    public void addPropertyChangeListener(PropertyChangeListener listener) {
        pcs.addPropertyChangeListener(listener);
    }

    @Override
    public void addPropertyChangeListener(String propertyName, PropertyChangeListener listener) {
        pcs.addPropertyChangeListener(propertyName, listener);
    }

    @Override
    public PropertyChangeListener[] getPropertyChangeListeners() {
        return pcs.getPropertyChangeListeners();
    }

    @Override
    public PropertyChangeListener[] getPropertyChangeListeners(String propertyName) {
        return pcs.getPropertyChangeListeners(propertyName);
    }

    @Override
    public void removePropertyChangeListener(PropertyChangeListener listener) {
        pcs.removePropertyChangeListener(listener);
    }

    @Override
    public void removePropertyChangeListener(String propertyName, PropertyChangeListener listener) {
        pcs.removePropertyChangeListener(propertyName, listener);
    }

    /**
     * Logged once per session, the first time a Block is given an allocated
     * value, for anyone whose own script, Logix or LogixNG used to find the
     * train in an allocated Block's value.
     */
    static final String ALLOCATED_VALUE_NOTE = "Dispatcher's \"Place train name in allocated Blocks\" no longer"
            + " puts the train's name in the value of an allocated Block; it is kept as the Block's allocated value."
            + " A script, Logix or LogixNG that reads an allocated Block's value to find its train should use"
            + " getDisplayValue() or getAllocatedValue() instead (see the Block Table help).";

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ActiveTrain.class);

}
