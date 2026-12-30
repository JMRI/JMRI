package jmri.jmrit.dispatcher;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import jmri.Block;
import jmri.EntryPoint;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Sensor;
import jmri.TransitSection;
import jmri.jmrit.display.layoutEditor.LayoutTrackExpectedState;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This class holds information and options for an AllocatedSection, a Section
 * that is currently allocated to an ActiveTrain.
 * <p>
 * AllocatedSections are referenced via a list in DispatcherFrame, which serves
 * as a manager for AllocatedSection objects. Each ActiveTrain also maintains a
 * list of AllocatedSections currently assigned to it.
 * <p>
 * AllocatedSections are transient, and are not saved to disk.
 * <p>
 * AllocatedSections keep track of whether they have been entered and exited.
 * <p>
 * If the Active Train this Section is assigned to is being run automatically,
 * support is provided for monitoring Section changes and changes for Blocks
 * within the Section.
 * <hr>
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
public class AllocatedSection {

    private final PropertyChangeSupport pcs = new PropertyChangeSupport(this);

    /**
     * Create an AllocatedSection.
     *
     * @param s         the section to allocation
     * @param at        the train to allocate the section to
     * @param seq       the sequence location of the section in the route
     * @param next      the following section
     * @param nextSeqNo the sequence location of the following section
     */
    public AllocatedSection(@Nonnull Section s, ActiveTrain at, int seq, Section next, int nextSeqNo) {
        mSection = s;
        mActiveTrain = at;
        mSequence = seq;
        mNextSection = next;
        mNextSectionSequence = nextSeqNo;
        mDirection = mSection.getState();
        if (mSection.getOccupancy() == Section.OCCUPIED) {
            mEntered = true;
        }
        // listen for changes in Section occupancy
        mSection.addPropertyChangeListener(mSectionListener = (PropertyChangeEvent e) -> {
            handleSectionChange(e);
            tellOfSectionChange(e);
        });
        setStoppingSensors();
        if ((mActiveTrain.getAutoActiveTrain() == null) && !supportVSDecoder()) {
            // for manual running, monitor block occupancy for selected Blocks only
            if (mActiveTrain.getReverseAtEnd()
                    && ((mSequence == mActiveTrain.getEndBlockSectionSequenceNumber())
                    || (mActiveTrain.getResetWhenDone()
                    && (mSequence == mActiveTrain.getStartBlockSectionSequenceNumber())))) {
                initializeMonitorBlockOccupancy();
            } else if (mSequence == mActiveTrain.getEndBlockSectionSequenceNumber()) {
                initializeMonitorBlockOccupancy();
            }
        } else {
            // monitor block occupancy for all Sections of automatially running trains
            initializeMonitorBlockOccupancy();
        }
    }

    // instance variables
    private Section mSection = null;
    private ActiveTrain mActiveTrain = null;
    private int mSequence = 0;
    private Section mNextSection = null;
    private int mNextSectionSequence = 0;
    private PropertyChangeListener mSectionListener = null;
    // the direction the Section is allocated in, kept after it is released
    private volatile int mDirection;
    private boolean mEntered = false;
    private boolean mExited = false;
    private volatile boolean mWentThroughUnseen = false;
    private volatile boolean mHasHadHead = false;
    private volatile boolean mTrainMayBeIn = false;
    private int mAllocationNumber = 0;     // used to keep track of allocation order
    private Sensor mForwardStoppingSensor = null;
    private Sensor mReverseStoppingSensor = null;
    // list of expected states of turnouts in allocated section
    // used for delayed checking
    private List<LayoutTrackExpectedState<LayoutTurnout>> autoTurnoutsResponse = null;

    //
    // Access methods
    //
    public void setAutoTurnoutsResponse(List<LayoutTrackExpectedState<LayoutTurnout>> atr) {
        autoTurnoutsResponse = atr;
    }

    /**
     * Get the length of the section remaining including current block
     * @param block block to start totaling block lengths
     * @return length in millimetres
     */
    public float getLengthRemaining(Block block) {
        float length = 0.0f;
        if (mSection == null) {
            return length;
        }
        int bStart = mSection.getBlockSequenceNumber(block);
        if (mSection.getState() == Section.FORWARD) {
            for (int ix = bStart;ix < mSection.getNumBlocks();ix++) {
                Block b = (mSection.getBlockBySequenceNumber(ix));
                if (b != null) {
                    length += b.getLengthMm();
                }
            }
        }
        else if (mSection.getState() == Section.REVERSE) {
            for (int ix =  0 ;ix <= bStart ;ix++) {
                Block b = (mSection.getBlockBySequenceNumber(ix));
                if (b != null) {
                    length += b.getLengthMm();
                }
            }
        }
        log.trace("Remaining length in section[{}] is [{}]",mSection.getDisplayName(), length);
        return length;
    }

    public List<LayoutTrackExpectedState<LayoutTurnout>> getAutoTurnoutsResponse() {
        return autoTurnoutsResponse;
    }

    public Section getSection() {
        return mSection;
    }

    public String getSectionName() {
        String s = mSection.getDisplayName();
        return s;
    }

    public ActiveTrain getActiveTrain() {
        return mActiveTrain;
    }

    public String getActiveTrainName() {
        return (mActiveTrain.getTrainName() + "/" + mActiveTrain.getTransitName());
    }

    public int getSequence() {
        return mSequence;
    }

    public Section getNextSection() {
        return mNextSection;
    }

    public int getNextSectionSequence() {
        return mNextSectionSequence;
    }

    protected boolean setNextSection(Section sec, int i) {
        if (sec == null) {
            mNextSection = null;
            mNextSectionSequence = i;
            return true;
        }
        if (mNextSection != null) {
            log.error("Next section is already set");
            return false;
        }
        mNextSection = sec;
        return true;
    }

    public void setNextSectionSequence(int i) {
        mNextSectionSequence = i;
    }

    public boolean getEntered() {
        return mEntered;
    }

    public boolean getExited() {
        return mExited;
    }

    public int getAllocationNumber() {
        return mAllocationNumber;
    }

    public void setAllocationNumber(int n) {
        mAllocationNumber = n;
    }

    public Sensor getForwardStoppingSensor() {
        return mForwardStoppingSensor;
    }

    public Sensor getReverseStoppingSensor() {
        return mReverseStoppingSensor;
    }

    // instance variables used with automatic running of trains
    private int mIndex = 0;
    private PropertyChangeListener mExitSignalListener = null;
    private final List<PropertyChangeListener> mBlockListeners = new ArrayList<>();
    private List<Block> mBlockList = null;
    private final List<Block> mActiveBlockList = new ArrayList<>();
    // the Blocks whose last change was to occupied, or that were occupied when this Section was allocated
    private final List<Block> mSeenOccupied = new ArrayList<>();

    //
    // Access methods for automatic running instance variables
    //
    public void setIndex(int i) {
        mIndex = i;
    }

    public int getIndex() {
        return mIndex;
    }

    public void setExitSignalListener(PropertyChangeListener xSigListener) {
        mExitSignalListener = xSigListener;
    }

    public PropertyChangeListener getExitSignalListener() {
        return mExitSignalListener;
    }

    /**
     * Methods
     */
    protected final void setStoppingSensors() {
        if (mSection.getState() == Section.FORWARD) {
            mForwardStoppingSensor = mSection.getForwardStoppingSensor();
            mReverseStoppingSensor = mSection.getReverseStoppingSensor();
        } else {
            mForwardStoppingSensor = mSection.getReverseStoppingSensor();
            mReverseStoppingSensor = mSection.getForwardStoppingSensor();
        }
    }

    protected TransitSection getTransitSection() {
        return mActiveTrain.getTransit().getTransitSectionFromSectionAndSeq(mSection, mSequence);
    }

    /**
     * The train has gone through the Section, none of whose Blocks saw it, into
     * the next one. It counts as entered and left, but as nothing shows when
     * the train's rear is clear of it, it is kept until the train's length does
     * ({@link #isWentThroughUnseen()}).
     */
    void setWentThroughUnseen() {
        mEntered = true;
        mExited = true;
        mWentThroughUnseen = true;
    }

    /**
     * @return true if the train went through the Section without being seen in
     *         it
     */
    boolean isWentThroughUnseen() {
        return mWentThroughUnseen;
    }

    /**
     * Get the direction the Section is allocated in: FORWARD or REVERSE,
     * following any change of direction while it is allocated, for example
     * when the train reverses.
     * <p>
     * Once the Section has been released, this is still the direction it was
     * allocated in, not the Section's state then, so that a Block change in it
     * that is still being handled finds the next Block the way the train was
     * going.
     *
     * @return Section.FORWARD or Section.REVERSE, or the Section's state if it
     *         has not yet been given a direction
     */
    public int getDirection() {
        int direction = mDirection;
        if (direction == Section.FORWARD || direction == Section.REVERSE) {
            return direction;
        }
        return mSection.getState();
    }

    public int getActualLength() {
        return mSection.getActualLength();
    }

    /**
     * Take the train to have entered this Section only if it is occupied now,
     * and not to have left it.
     */
    public void reset() {
        mExited = false;
        mEntered = false;
        if (mSection.getOccupancy() == Section.OCCUPIED) {
            mEntered = true;
        }
    }

    /**
     * Note that Dispatcher has the head of the train in this Section.
     */
    void setHasHadHead() {
        mHasHadHead = true;
    }

    /**
     * A Section that shows occupied has been entered, by the train or by a
     * false detection ahead of it. This tells the two apart.
     *
     * @return true once Dispatcher has had the head of the train in this
     *         Section
     */
    boolean hasHadHead() {
        return mHasHadHead;
    }

    /**
     * Note whether the train can be in this Section, as it went occupied while
     * the train was in the one before it.
     */
    void setTrainMayBeIn(boolean mayBeIn) {
        mTrainMayBeIn = mayBeIn;
    }

    boolean trainMayBeIn() {
        return mTrainMayBeIn;
    }

    private synchronized void handleSectionChange(PropertyChangeEvent e) {
        if ("state".equals(e.getPropertyName())) {
            int state = mSection.getState();
            if (state == Section.FORWARD || state == Section.REVERSE) {
                // set free on release: keep the direction it was allocated in
                mDirection = state;
            }
        }
        log.trace("{}:AllocatedSection[{}]:handleSectionChange Property Name[{}] old[{}] New[{}]",
                mActiveTrain.getActiveTrainName(), mSection.getDisplayName(),
                e.getPropertyName(), e.getOldValue(), e.getNewValue());
        if (mSection.getOccupancy() == Section.OCCUPIED) {
            mEntered = true;
        } else if (mSection.getOccupancy() == Section.UNOCCUPIED) {
            if (mEntered) {
                mExited = true;
            }
        }
    }

    /**
     * Tell the train and Dispatcher of a change of the Section, once it has
     * been noted. This must not be locked then: the train takes its own lock,
     * and asks its Allocated Sections about their Blocks holding that.
     */
    private void tellOfSectionChange(PropertyChangeEvent e) {
        if (mExited && mSection.getOccupancy() == Section.UNOCCUPIED) {
            // set colour to still allocated.
            // release will reset the colour to unoccupied.
            DispatcherFrame colouring = dispatcher();
            if (colouring != null && colouring.getExtraColorForAllocated()) {
                mSection.setAlternateColorFromActiveBlock(true);
            }
        }
        if (mActiveTrain.getAutoActiveTrain() != null) {
            if (e.getPropertyName().equals("state")) {
                mActiveTrain.getAutoActiveTrain().handleSectionStateChange(this);
            } else if (e.getPropertyName().equals("occupancy")) {
                mActiveTrain.getAutoActiveTrain().handleSectionOccupancyChange(this);
            }
        }
        DispatcherFrame dispatcher = dispatcher();
        if (dispatcher != null) {
            dispatcher.sectionOccupancyChanged();
        }
    }

    /**
     * Get the Dispatcher that runs the train: the one that made it active,
     * else the default Dispatcher if there is one. A Dispatcher is never made
     * here. A Section change can come after the Dispatcher has gone, e.g. from
     * a release the allocation thread finishes after the Dispatcher was
     * disposed. Making a new one then would read the Dispatcher options, and
     * could show a dialog while the InstanceManager is making it.
     *
     * @return the Dispatcher, or null if there is none
     */
    @CheckForNull
    private DispatcherFrame dispatcher() {
        DispatcherFrame dispatcher = mActiveTrain.getDispatcher();
        if (dispatcher == null && InstanceManager.containsDefault(DispatcherFrame.class)) {
            dispatcher = InstanceManager.getDefault(DispatcherFrame.class);
        }
        return dispatcher;
    }

    private boolean supportVSDecoder() {
        DispatcherFrame dispatcher = dispatcher();
        return dispatcher != null && dispatcher.getSupportVSDecoder();
    }

    public synchronized final void initializeMonitorBlockOccupancy() {
        if (mBlockList != null) {
            return;
        }
        mBlockList = mSection.getBlockList();
        for (Block b : mBlockList) {
            if (b != null && b.getState() == Block.OCCUPIED) {
                mSeenOccupied.add(b);
            }
        }
        for (int i = 0; i < mBlockList.size(); i++) {
            Block b = mBlockList.get(i);
            if (b != null) {
                final int index = i;  // block index
                PropertyChangeListener listener = (PropertyChangeEvent e) -> {
                    handleBlockChange(index, e);
                };
                b.addPropertyChangeListener(listener);
                mBlockListeners.add(listener);
                watchSensor(b);
            }
        }
    }

    // when each Block's sensor last changed, on the System.nanoTime() scale
    private final Map<Sensor, Long> sensorChangedNanos = new ConcurrentHashMap<>();
    private final Sensor.RawStateListener sensorWatcher =
            (sensor, was, now, timeNanos) -> sensorChangedNanos.put(sensor, timeNanos);

    private final Set<Sensor> sensorsWatched = new HashSet<>();

    private void watchSensor(Block b) {
        Sensor sensor = b.getSensor();
        if (sensor != null && !sensorsWatched.contains(sensor)) {
            sensor.addRawStateListener(sensorWatcher);
            sensorsWatched.add(sensor);
        }
    }

    /**
     * When a Block's change would have come here if JMRI had been in no way
     * behind: when its sensor changed, with the sensor's own delay.
     *
     * @param b the Block
     * @return the time, on the {@link System#nanoTime()} scale; now, if it
     *         isn't known
     */
    private long changeDueNanos(Block b) {
        long now = System.nanoTime();
        Sensor sensor = b.getSensor();
        if (sensor == null) {
            return now;
        }
        Long changed = sensorChangedNanos.remove(sensor);
        if (changed == null) {
            return now;
        }
        long delayMs = sensor.getRawState() == Sensor.ACTIVE ? sensor.getSensorDebounceGoingActiveTimer()
                : sensor.getSensorDebounceGoingInActiveTimer();
        long due = changed + delayMs * 1_000_000L;
        return due - now > 0 ? now : due;
    }

    private synchronized void handleBlockChange(int index, PropertyChangeEvent e) {
        if (e.getPropertyName().equals("state")) {
            if (mBlockList == null) {
                mBlockList = mSection.getBlockList();
            }

            Block b = mBlockList.get(index);
            mSeenOccupied.remove(b);
            if (Integer.valueOf(Block.OCCUPIED).equals(e.getNewValue())) {
                mSeenOccupied.add(b);
            }
            // Handle every change, with the state it changed to, in the order the
            // changes happen; all the train's Blocks share one queue. The Block is
            // in the active Block list until its change has been handled.
            int occ = (e.getNewValue() instanceof Integer) ? (Integer) e.getNewValue() : b.getState();
            addToActiveBlockList(b);
            mActiveTrain.queueBlockStateChange(new RespondToBlockStateChange(b, occ, this, changeDueNanos(b)));
            if (supportVSDecoder()) {
                firePropertyChangeEvent("BlockStateChange", null, b.getSystemName()); // NOI18N
            }
        }
    }

    protected Block getExitBlock() {
        if (mNextSection == null) {
            return null;
        }
        EntryPoint ep = mSection.getExitPointToSection(mNextSection, mSection.getState());
        if (ep != null) {
            return ep.getBlock();
        }
        return null;
    }

    protected Block getEnterBlock(AllocatedSection previousAllocatedSection) {
        if (previousAllocatedSection == null) {
            return null;
        }
        Section sPrev = previousAllocatedSection.getSection();
        EntryPoint ep = mSection.getEntryPointFromSection(sPrev, mSection.getState());
        if (ep != null) {
            return ep.getBlock();
        }
        return null;
    }

    // The active Block list holds each Block with a change waiting to be handled, or
    // being handled, once for each such change.
    protected synchronized void addToActiveBlockList(Block b) {
        if (b != null) {
            mActiveBlockList.add(b);
        }
    }

    protected synchronized void removeFromActiveBlockList(Block b) {
        if (b != null) {
            for (int i = 0; i < mActiveBlockList.size(); i++) {
                if (b == mActiveBlockList.get(i)) {
                    mActiveBlockList.remove(i);
                    return;
                }
            }
        }
    }

    protected synchronized boolean isInActiveBlockList(Block b) {
        if (b != null) {
            for (int i = 0; i < mActiveBlockList.size(); i++) {
                if (b == mActiveBlockList.get(i)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a Block of this Section has just gone occupied, by its sensor,
     * and this Section has still to be told.
     *
     * @param b a Block whose sensor shows occupied
     * @return true if its change is still on its way
     */
    synchronized boolean isYetToSeeOccupied(Block b) {
        return mBlockList != null && mBlockList.contains(b) && !mSeenOccupied.contains(b);
    }

    public synchronized void dispose() {
        if ((mSectionListener != null) && (mSection != null)) {
            mSection.removePropertyChangeListener(mSectionListener);
        }
        mSectionListener = null;
        for (int i = mBlockListeners.size(); i > 0; i--) {
            Block b = mBlockList.get(i - 1);
            b.removePropertyChangeListener(mBlockListeners.get(i - 1));
        }
        for (Sensor sensor : sensorsWatched) {
            sensor.removeRawStateListener(sensorWatcher);
        }
    }

// _________________________________________________________________________________________
    // This class responds to a Block state change, run from the train's Block change queue
    class RespondToBlockStateChange implements Runnable {

        public RespondToBlockStateChange(Block b, int occ, AllocatedSection as) {
            this(b, occ, as, System.nanoTime());
        }

        RespondToBlockStateChange(Block b, int occ, AllocatedSection as, long dueNanos) {
            _block = b;
            _aSection = as;
            _occ = occ;
            _dueNanos = dueNanos;
        }

        @Override
        public void run() {
            try {
                respond();
            } finally {
                removeFromActiveBlockList(_block);
            }
        }

        private void respond() {
            // delay to insure that change is not a short spike
            // The forced delay has been removed. The delay can be controlled by the debounce
            // values in the sensor table. The use of an additional fixed 250 milliseconds
            // caused it to always fail when crossing small blocks at speed.
            if (mActiveTrain.isTerminating()) {
                // the train is being terminated, or was while this change was waiting to be handled
                return;
            }
            if (mActiveTrain.getAutoActiveTrain() != null) {
                // automatically running train
                mActiveTrain.getAutoActiveTrain().handleBlockStateChange(_aSection, _block, _occ, _dueNanos);
            } else if (_occ == Block.OCCUPIED) {
                // manual running train - block newly occupied
                if (!mActiveTrain.getAutoRun()) {
                    if ((_block == mActiveTrain.getEndBlock()) && mActiveTrain.getReverseAtEnd()) {
                        // reverse direction of Allocated Sections
                        mActiveTrain.reverseAllAllocatedSections();
                        mActiveTrain.setRestart(mActiveTrain.getDelayReverseRestart(),mActiveTrain.getReverseRestartDelay(),
                                mActiveTrain.getReverseRestartSensor(),mActiveTrain.getResetReverseRestartSensor());
                    } else if ((_block == mActiveTrain.getStartBlock()) && mActiveTrain.getResetWhenDone()) {
                        // reset the direction of Allocated Sections
                        mActiveTrain.resetAllAllocatedSections();
                        mActiveTrain.setRestart(mActiveTrain.getDelayedRestart(),mActiveTrain.getRestartDelay(),
                                mActiveTrain.getRestartSensor(),mActiveTrain.getResetRestartSensor());
                    } else if (_block == mActiveTrain.getEndBlock() || _block == mActiveTrain.getStartBlock() ) {
                        mActiveTrain.setStatus(ActiveTrain.DONE);
                    }
                }
            }
        }

        private Block _block = null;
        private int _occ = 0;
        private AllocatedSection _aSection = null;
        private final long _dueNanos;
    }

    public void addPropertyChangeListener(PropertyChangeListener listener) {
        pcs.addPropertyChangeListener(listener);
    }

    public void removePropertyChangeListener(PropertyChangeListener listener) {
        pcs.removePropertyChangeListener(listener);
    }

    protected void firePropertyChangeEvent(PropertyChangeEvent evt) {
        pcs.firePropertyChange(evt);
    }

    protected void firePropertyChangeEvent(String name, Object oldVal, Object newVal) {
        pcs.firePropertyChange(name, oldVal, newVal);
    }

    private static final Logger log = LoggerFactory.getLogger(AllocatedSection.class);
}
