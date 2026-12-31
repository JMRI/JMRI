package jmri.implementation;

import java.beans.*;
import java.time.LocalDateTime;
import java.util.*;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.*;

/**
 * Abstract base for the Turnout interface.
 * <p>
 * Implements basic feedback modes:
 * <ul>
 * <li>NONE feedback, where the KnownState and CommandedState track each other.
 * <li>ONESENSOR feedback where the state of a single sensor specifies THROWN vs
 * CLOSED
 * <li>TWOSENSOR feedback, where one sensor specifies THROWN and another CLOSED.
 * </ul>
 * If you want to implement some other feedback, override and modify
 * setCommandedState() here.
 * <p>
 * Implements the parameter binding support.
 * <p>
 * Note that we consider it an error for there to be more than one object that
 * corresponds to a particular physical turnout on the layout.
 *
 * @author Bob Jacobsen Copyright (C) 2001, 2009
 */
public abstract class AbstractTurnout extends AbstractNamedBean implements
        Turnout, PropertyChangeListener {

    private Turnout leadingTurnout = null;
    private boolean followingCommandedState = true;

    protected AbstractTurnout(String systemName) {
        super(systemName);
    }

    protected AbstractTurnout(String systemName, String userName) {
        super(systemName, userName);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public String getBeanType() {
        return Bundle.getMessage("BeanNameTurnout");
    }

    private final String closedText = InstanceManager.turnoutManagerInstance().getClosedText();
    private final String thrownText = InstanceManager.turnoutManagerInstance().getThrownText();

    /**
     * Handle a request to change state, typically by sending a message to the
     * layout in some child class. Public version (used by TurnoutOperator)
     * sends the current commanded state without changing it.
     * Implementing classes will typically check the value of s and send a system specific sendMessage command.
     *
     * @param s new state value
     */
    abstract protected void forwardCommandChangeToLayout(int s);

    protected void forwardCommandChangeToLayout() {
        forwardCommandChangeToLayout(_commandedState);
    }

    /**
     * Preprocess a Turnout state change request for {@link #forwardCommandChangeToLayout(int)}
     * Public access to allow use in tests.
     *
     * @param newState the Turnout state command value passed
     * @return true if a Turnout.CLOSED was requested and Turnout is not set to _inverted
     * @throws IllegalArgumentException when needed
     */
    public boolean stateChangeCheck(int newState) throws IllegalArgumentException {
        // sort out states
        if ((newState & Turnout.CLOSED) != 0) {
            if (statesOk(newState)) {
                // request a CLOSED command (or THROWN if inverted)
                return (!_inverted);
            } else {
                throw new IllegalArgumentException("Can't set state for Turnout " + newState);
            }
        }
        // request a THROWN command (or CLOSED if inverted)
        return (_inverted);
    }

    /**
     * Look for the case in which the state is neither Closed nor Thrown, which we can't handle.
     * Separate method to allow it to be used in {@link #stateChangeCheck} and Xpa/MqttTurnout.
     *
     * @param state the Turnout state passed
     * @return false if s = Turnout.THROWN, which is what we want
     */
    protected boolean statesOk(int state) {
        if ((state & Turnout.THROWN) != 0) {
            // this is the disaster case!
            log.error("Cannot command both CLOSED and THROWN");
            return false;
        }
        return true;
    }

    /**
     * Set a new Commanded state, if need be notifying the listeners, but do
     * NOT send the command downstream.
     * <p>
     * This is used when a new commanded state
     * is noticed from another command.
     *
     * @param s new state
     */
    protected void newCommandedState(int s) {
        if (_commandedState != s) {
            int oldState = _commandedState;
            _commandedState = s;
            firePropertyChange(PROPERTY_COMMANDED_STATE, oldState, _commandedState);
            putBackIfHeld(s);
        }
    }

    /** {@inheritDoc} */
    @Override
    public int getKnownState() {
        return _knownState;
    }

    /**
     * Public access to changing turnout state. Sets the commanded state and, if
     * appropriate, starts a TurnoutOperator to do its thing. If there is no
     * TurnoutOperator (not required or nothing suitable) then just tell the
     * layout and hope for the best.
     * <p>
     * This method is final, so that the turnout's lock is always checked: a
     * subclass that sets its state its own way overrides
     * {@link #setCommandedStateInternal(int)} instead.
     *
     * @param s commanded state to set
     */
    @Override
    public final void setCommandedState(int s) {
        if (refusedByLock(s)) {
            return;
        }
        setCommandedStateInternal(s);
    }

    /**
     * Set the commanded state and send it to the layout, once
     * {@link #setCommandedState(int)} has checked the turnout's lock.
     * Implementations that set their state their own way override this
     * rather than {@link #setCommandedState(int)}, so the lock applies to
     * them too.
     *
     * @param s commanded state to set
     * @since 5.19.2
     */
    protected void setCommandedStateInternal(int s) {
        log.debug("set commanded state for turnout {} to {}", getDisplayName(DisplayOptions.USERNAME_SYSTEMNAME),
                (s == Turnout.CLOSED ? closedText : thrownText));
        newCommandedState(s);
        myOperator = getTurnoutOperator(); // MUST set myOperator before starting the thread
        if (myOperator == null) {
            log.debug("myOperator NULL");
            forwardCommandChangeToLayout(s);
            // optionally handle feedback
            if (_activeFeedbackType == DIRECT) {
                newKnownState(s);
            } else if (_activeFeedbackType == DELAYED) {
                newKnownStateDelayed(s);
            }
        } else {
            log.debug("myOperator NOT NULL");
            myOperator.start();
        }
    }

    /**
     * Duration in Milliseconds of delay for DELAYED feedback mode.
     * <p>
     * Defined as "public non-final" so it can be changed in e.g.
     * the jython/SetDefaultDelayedTurnoutDelay script.
     */
    public static int DELAYED_FEEDBACK_INTERVAL = 4000;

    /**
     * Counts the DELAYED feedback timers started, so that a timer from an
     * earlier command does not overwrite the state of a later one.
     */
    private final java.util.concurrent.atomic.AtomicInteger delayedFeedbackCount
            = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * For DELAYED feedback: set the known state to INCONSISTENT now and to
     * the given state after {@link #DELAYED_FEEDBACK_INTERVAL}, unless
     * another DELAYED feedback change has been started in the meantime.
     *
     * @param s the state the turnout will be in after the delay
     */
    protected void newKnownStateDelayed(int s) {
        int count = delayedFeedbackCount.incrementAndGet();
        newKnownState(INCONSISTENT);
        jmri.util.ThreadingUtil.runOnLayoutDelayed( () -> {
            if (count == delayedFeedbackCount.get()) {
                newKnownState(s);
            }
        }, DELAYED_FEEDBACK_INTERVAL );
    }

    /**
     * No longer used: delayed commands from
     * {@link #setCommandedStateAtInterval(int)} run on the layout thread.
     */
    @Deprecated(since="5.17.5", forRemoval=true)
    protected Thread thr;
    /**
     * No longer used: delayed commands from
     * {@link #setCommandedStateAtInterval(int)} run on the layout thread.
     */
    @Deprecated(since="5.17.5", forRemoval=true)
    protected Runnable r;

    /** {@inheritDoc}
     * Used in {@link jmri.implementation.DefaultRoute#setRoute()} and
     * {@link jmri.implementation.MatrixSignalMast#updateOutputs(char[])}.
     */
    @Override
    public void setCommandedStateAtInterval(int s) {
        if (InstanceManager.turnoutManagerInstance().isOutputIntervalKept()) {
            // sent in the order requested, spaced by the output interval when
            // sent, however busy the layout thread (Swing thread) is
            InstanceManager.getDefault(OutputIntervalSender.class).send(() -> setCommandedState(s));
            return;
        }
        // each call gets its own end time, later calls get later times
        LocalDateTime nextWait = InstanceManager.turnoutManagerInstance().outputIntervalEnds();
        // nextWait time is calculated using actual turnoutInterval in TurnoutManager
        if (nextWait.isAfter(LocalDateTime.now())) { // don't wait if nextWait =< now()
            log.debug("Turnout now() = {}, waitUntil = {}", LocalDateTime.now(), nextWait);
            // insert wait before sending next output command to the layout;
            // the delayed commands run on the layout thread at their end
            // times, so in the order of those times
            Date runAt = Date.from(nextWait.atZone(java.time.ZoneId.systemDefault()).toInstant());
            jmri.util.TimerUtil.scheduleOnLayoutThread(new TimerTask() {
                @Override
                public void run() {
                    log.debug("back from wait, forward on {}", LocalDateTime.now());
                    setCommandedState(s);
                }
            }, runAt);
        } else {
            log.debug("nextWait has passed");
            setCommandedState(s);
        }
    }

    /** {@inheritDoc} */
    @Override
    public int getCommandedState() {
        return _commandedState;
    }

    /**
     * Add a newKnownState() for use by implementations.
     * <p>
     * Use this to update internal information when a state change is detected
     * <em>outside</em> the Turnout object, e.g. via feedback from sensors on
     * the layout.
     * <p>
     * If the layout status of the Turnout is observed to change to THROWN or
     * CLOSED, this also sets the commanded state, because it's assumed that
     * somebody somewhere commanded that move. If it's observed to change to
     * UNKNOWN or INCONSISTENT, that's perhaps either an error or a move in
     * progress, and no change is made to the commanded state.
     * <p>
     * This implementation sends a command to the layout for the new state if
     * going to THROWN or CLOSED, because there may be others listening to
     * network state.
     * <p>
     * This method is not intended for general use, e.g. for users to set the
     * KnownState, so it doesn't appear in the Turnout interface.
     * <p>
     * On change, fires Property Change "KnownState".
     * @param s New state value
     */
    public void newKnownState(int s) {
        if (_knownState != s) {
            int oldState = _knownState;
            _knownState = s;
            firePropertyChange(PROPERTY_KNOWN_STATE, oldState, _knownState);
        }
        _knownState = s;
        // if known state has moved to Thrown or Closed,
        // set the commanded state to match
        if ((_knownState == THROWN && _commandedState != THROWN)
                || (_knownState == CLOSED && _commandedState != CLOSED)) {
            newCommandedState(_knownState);
        }
    }

    /**
     * Show whether state is one you can safely run trains over.
     *
     * @return true if state is a valid one and the known state is the same as
     *         commanded.
     */
    @Override
    public boolean isConsistentState() {
        return _commandedState == _knownState
                && (_commandedState == CLOSED || _commandedState == THROWN);
    }

    /**
     * The name pretty much says it.
     * <p>
     * Triggers all listeners, etc. For use by the TurnoutOperator classes.
     */
    void setKnownStateToCommanded() {
        newKnownState(_commandedState);
    }

    /**
     * Implement a shorter name for setCommandedState.
     * <p>
     * This generally shouldn't be used by Java code; use setCommandedState
     * instead. The is provided to make Jython script access easier to read.
     * <p>
     * Note that getState() and setState(int) are not symmetric: getState is the
     * known state, and set state modifies the commanded state.
     * @param s new state
     */
    @Override
    public void setState(int s) {
        setCommandedState(s);
    }

    /**
     * Implement a shorter name for getKnownState.
     * <p>
     * This generally shouldn't be used by Java code; use getKnownState instead.
     * The is provided to make Jython script access easier to read.
     * <p>
     * Note that getState() and setState(int) are not symmetric: getState is the
     * known state, and set state modifies the commanded state.
     * @return current state
     */
    @Override
    public int getState() {
        return getKnownState();
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public String describeState(int state) {
        switch (state) {
            case THROWN: return thrownText;
            case CLOSED: return closedText;
            default: return super.describeState(state);
        }
    }

    protected String[] _validFeedbackNames = {"DIRECT", "ONESENSOR",
        "TWOSENSOR", "DELAYED"};

    protected int[] _validFeedbackModes = {DIRECT, ONESENSOR, TWOSENSOR, DELAYED};

    protected int _validFeedbackTypes = DIRECT | ONESENSOR | TWOSENSOR | DELAYED;

    protected int _activeFeedbackType = DIRECT;

    private int _knownState = UNKNOWN;

    private int _commandedState = UNKNOWN;

    private int _numberControlBits = 1;

    /** Number of bits to control a turnout - defaults to one */
    private int _controlType = 0;

    /** Type of turnout control - defaults to 0 for /'steady state/' */
    @Override
    public int getNumberControlBits() {
        return _numberControlBits;
    }

    /** {@inheritDoc} */
    @Override
    public void setNumberControlBits(int num) {
        _numberControlBits = num;
    }

    /** {@inheritDoc} */
    @Override
    public int getControlType() {
        return _controlType;
    }

    /** {@inheritDoc} */
    @Override
    public void setControlType(int num) {
        _controlType = num;
    }

    /** {@inheritDoc} */
    @Override
    public Set<Integer> getValidFeedbackModes() {
        Set<Integer> modes = new HashSet<>();
        Arrays.stream(_validFeedbackModes).forEach(modes::add);
        return modes;
    }

    /** {@inheritDoc} */
    @Override
    public int getValidFeedbackTypes() {
        return _validFeedbackTypes;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public String[] getValidFeedbackNames() {
        return Arrays.copyOf(_validFeedbackNames, _validFeedbackNames.length);
    }

    /** {@inheritDoc} */
    @Override
    public void setFeedbackMode(@Nonnull String mode) throws IllegalArgumentException {
        for (int i = 0; i < _validFeedbackNames.length; i++) {
            if (mode.equals(_validFeedbackNames[i])) {
                setFeedbackMode(_validFeedbackModes[i]);
                setInitialKnownStateFromFeedback();
                return;
            }
        }
        throw new IllegalArgumentException("Unexpected mode: " + mode);
    }

    /**
     * On change, fires Property Change "feedbackchange".
     * {@inheritDoc}
     */
    @Override
    public void setFeedbackMode(int mode) throws IllegalArgumentException {
        // check for error - following removed the low bit from mode
        int test = mode & (mode - 1);
        if (test != 0) {
            throw new IllegalArgumentException("More than one bit set: " + mode);
        }
        // set the value
        int oldMode = _activeFeedbackType;
        _activeFeedbackType = mode;
        // release the hardware cab lockout if feedback is changed; locks
        // held by holders don't depend on the feedback mode
        boolean cabWasLocked = _cabLockout;
        releaseCabLockouts();
        if (cabWasLocked) {
            firePropertyChange(PROPERTY_LOCKED, true, false);
        }
        if (oldMode != _activeFeedbackType) {
            // a pending DELAYED feedback timer must not set the state any more
            delayedFeedbackCount.incrementAndGet();
            firePropertyChange(PROPERTY_FEEDBACK_MODE, oldMode,
                    _activeFeedbackType);
        }
    }

    /** {@inheritDoc} */
    @Override
    public int getFeedbackMode() {
        return _activeFeedbackType;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public String getFeedbackModeName() {
        for (int i = 0; i < _validFeedbackNames.length; i++) {
            if (_activeFeedbackType == _validFeedbackModes[i]) {
                return _validFeedbackNames[i];
            }
        }
        throw new IllegalArgumentException("Unexpected internal mode: "
                + _activeFeedbackType);
    }

    /** {@inheritDoc} */
    @Override
    public void requestUpdateFromLayout() {
        if (_activeFeedbackType == ONESENSOR || _activeFeedbackType == TWOSENSOR) {
            Sensor s1 = getFirstSensor();
            if (s1 != null) s1.requestUpdateFromLayout();
        }
        if (_activeFeedbackType == TWOSENSOR) {
            Sensor s2 = getSecondSensor();
            if (s2 != null) s2.requestUpdateFromLayout();
        }
    }

    /**
     * On change, fires Property Change "inverted".
     * {@inheritDoc}
     */
    @Override
    public void setInverted(boolean inverted) {
        boolean oldInverted = _inverted;
        _inverted = inverted;
        if (oldInverted != _inverted) {
            int state = _knownState;
            if (state == THROWN) {
                newKnownState(CLOSED);
            } else if (state == CLOSED) {
                newKnownState(THROWN);
            }
            firePropertyChange(PROPERTY_INVERTED, oldInverted, _inverted);
        }
    }

    /**
     * Get the turnout inverted state. If true, commands sent to the layout are
     * reversed. Thrown becomes Closed, and Closed becomes Thrown.
     * <p>
     * Used in polling loops in system-specific code, so made final to allow
     * optimization.
     *
     * @return inverted status
     */
    @Override
    public final boolean getInverted() {
        return _inverted;
    }

    protected boolean _inverted = false;

    /**
     * Determine if the turnouts can be inverted. If true, inverted turnouts
     * are supported.
     * @return invert supported
     */
    @Override
    public boolean canInvert() {
        return false;
    }

    /**
     * Turnouts that are locked should only respond to JMRI commands to change
     * state.
     * We simulate a locked turnout by monitoring the known state (turnout
     * feedback is required) and if we detect that the known state has
     * changed,
     * negate it by forcing the turnout to return to the commanded
     * state.
     * Turnouts that have local buttons can also be locked if their
     * decoder supports it.
     * <p>
     * Where the turnout has none of the lockouts asked for, JMRI refuses its
     * own commands to move it instead, as {@link #lock(Object, int)} does,
     * from the position it is commanded to, or else the position it is known
     * to be in. Every caller of this method shares one holder.
     * <p>
     * On change, fires Property Change "locked".
     *
     * @param turnoutLockout lockout state to monitor. Possible values
     *                       {@link #CABLOCKOUT}, {@link #PUSHBUTTONLOCKOUT}.
     *                       Can be combined to monitor both states.
     * @param locked         true if turnout to be locked
     */
    @Override
    public void setLocked(int turnoutLockout, boolean locked) {
        setLockedFor(SHARED_LOCK_HOLDER, turnoutLockout, locked);
    }

    /**
     * {@inheritDoc}
     * <p>
     * On change, fires Property Change "locked".
     */
    @Override
    public void setLocked(@Nonnull Object holder, int turnoutLockout, boolean locked) {
        setLockedFor(Objects.requireNonNull(holder, "holder"), turnoutLockout, locked);
    }

    /** {@inheritDoc} */
    @Override
    public void setLockout(@Nonnull Object holder, int turnoutLockout, boolean on) {
        boolean wasLocked = isLocked();
        setHardwareLocked(Objects.requireNonNull(holder, "holder"), turnoutLockout, on);
        boolean isLocked = isLocked();
        if (wasLocked != isLocked) {
            firePropertyChange(PROPERTY_LOCKED, wasLocked, isLocked);
        }
    }

    /**
     * Lock or unlock for a holder: with the cab and push button lockouts it
     * asks for, where the turnout has any of them, so that only JMRI can move
     * it; and otherwise against JMRI's own commands.
     *
     * @param holder         the holder; {@link #SHARED_LOCK_HOLDER} for
     *                       {@link #setLocked(int, boolean)}
     * @param turnoutLockout the lockouts asked for or released
     * @param locked         true to lock
     */
    private void setLockedFor(@Nonnull Object holder, int turnoutLockout, boolean locked) {
        boolean wasLocked = isLocked();
        boolean hardwareChanged;
        if (locked) {
            int position = lockPositionNow();
            if (canLock(turnoutLockout)) {
                unlockHolder(holder); // if it locked the turnout before it could be locked in this way
            } else if (position == CLOSED || position == THROWN) {
                lockHolder(holder, position);
            } else {
                log.debug("turnout {} not locked by JMRI for {}: neither commanded nor known to be closed or thrown",
                        getDisplayName(), describeHolder(holder));
            }
        } else {
            unlockHolder(holder);
        }
        hardwareChanged = setHardwareLocked(holder, turnoutLockout, locked);
        boolean isLocked = isLocked();
        if (wasLocked != isLocked) {
            firePropertyChange(PROPERTY_LOCKED, wasLocked, isLocked);
        } else if (hardwareChanged) {
            // as before turnouts could be locked by JMRI
            firePropertyChange(PROPERTY_LOCKED, !locked, locked);
        }
    }

    /**
     * The cab and push button lockouts each holder has asked for, as bits of
     * {@link #CABLOCKOUT} and {@link #PUSHBUTTONLOCKOUT}. A lockout is on
     * while any holder asks for it, where the hardware supports it.
     */
    private final Map<Object, Integer> lockoutRequests = new LinkedHashMap<>();

    /**
     * Ask for, or release, a holder's cab and push button lockouts, and set
     * the hardware to what all the holders together ask for, where it
     * supports them. With one holder this is what
     * {@link #setLocked(int, boolean)} did before turnouts could be locked by
     * JMRI.
     *
     * @param holder         the holder
     * @param turnoutLockout {@link #CABLOCKOUT}, {@link #PUSHBUTTONLOCKOUT},
     *                       both or neither
     * @param locked         true to ask for them, false to release them
     * @return true if a lockout was asked to change, so that
     *         {@link #setLocked(int, boolean)} fires its change as it did
     */
    private boolean setHardwareLocked(@Nonnull Object holder, int turnoutLockout, boolean locked) {
        int asked = turnoutLockout & (CABLOCKOUT | PUSHBUTTONLOCKOUT);
        boolean changed = ((asked & CABLOCKOUT) != 0 && _cabLockout != locked)
                || ((asked & PUSHBUTTONLOCKOUT) != 0 && _pushButtonLockout != locked);
        int all;
        synchronized (this) {
            int mine = lockoutRequests.getOrDefault(holder, 0);
            mine = locked ? (mine | asked) : (mine & ~asked);
            if (mine == 0) {
                lockoutRequests.remove(holder);
            } else {
                lockoutRequests.put(holder, mine);
            }
            all = 0;
            for (int r : lockoutRequests.values()) {
                all |= r;
            }
        }
        applyHardwareLockouts(all);
        return changed;
    }

    /**
     * Release the cab lockout every holder asked for, as a change of feedback
     * mode does.
     */
    private void releaseCabLockouts() {
        int all = 0;
        synchronized (this) {
            Iterator<Map.Entry<Object, Integer>> it = lockoutRequests.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Object, Integer> e = it.next();
                int r = e.getValue() & ~CABLOCKOUT;
                if (r == 0) {
                    it.remove();
                } else {
                    e.setValue(r);
                    all |= r;
                }
            }
        }
        applyHardwareLockouts(all);
    }

    /**
     * Set the cab and push button lockouts to those asked for, where the
     * hardware supports them; a change of push button lockout is sent to the
     * layout.
     *
     * @param asked the lockouts asked for, as bits
     */
    private void applyHardwareLockouts(int asked) {
        _cabLockout = (asked & CABLOCKOUT) != 0 && canLock(CABLOCKOUT);
        boolean pushButton = (asked & PUSHBUTTONLOCKOUT) != 0;
        if (pushButton != _pushButtonLockout) {
            if (canLock(PUSHBUTTONLOCKOUT)) {
                _pushButtonLockout = pushButton;
                // now change pushbutton lockout state on layout
                turnoutPushbuttonLockout();
            } else {
                _pushButtonLockout = false;
            }
        }
    }

    /**
     * The position {@link #setLocked(int, boolean)} locks the turnout in:
     * where it is commanded to, or else where it is known to be.
     *
     * @return CLOSED, THROWN, or another state if neither applies
     */
    private int lockPositionNow() {
        int commanded = getCommandedState();
        if (commanded == CLOSED || commanded == THROWN) {
            return commanded;
        }
        return getKnownState();
    }

    /**
     * Determine if turnout is locked. There
     * are two types of locks: cab lockout, and pushbutton lockout.
     * These are the hardware lockouts; see {@link #isLocked()} for whether
     * the turnout is locked at all.
     *
     * @param turnoutLockout turnout to check
     * @return locked state, true if turnout is locked
     */
    @Override
    public boolean getLocked(int turnoutLockout) {
        switch (turnoutLockout) {
            case CABLOCKOUT:
                return _cabLockout;
            case PUSHBUTTONLOCKOUT:
                return _pushButtonLockout;
            case CABLOCKOUT + PUSHBUTTONLOCKOUT:
                return _cabLockout || _pushButtonLockout;
            default:
                return false;
        }
    }

    /**
     * The one holder shared by every caller of
     * {@link #setLocked(int, boolean)}.
     */
    private static final Object SHARED_LOCK_HOLDER = new Object() {
        @Override
        public String toString() {
            return Bundle.getMessage("LockHolderShared");
        }
    };

    /**
     * The holders of the turnout's lock, each with the position it locked
     * the turnout in; all hold the same position. In the order they locked
     * it.
     */
    private final Map<Object, Integer> lockHolders = new LinkedHashMap<>();

    /** {@inheritDoc} */
    @Override
    public boolean lock(@Nonnull Object holder, int position) {
        boolean wasLocked = isLocked();
        boolean result = lockHolder(holder, position);
        if (!wasLocked && isLocked()) {
            firePropertyChange(PROPERTY_LOCKED, false, true);
        }
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public boolean lock(@Nonnull Object holder, int position, boolean putBack) {
        boolean result = lock(holder, position);
        synchronized (this) {
            if (result && putBack) {
                putBackHolders.add(holder);
            } else if (result) {
                putBackHolders.remove(holder);
            }
        }
        return result;
    }

    /**
     * The holders that asked for the turnout to be put back when it is
     * changed from outside JMRI.
     */
    private final Set<Object> putBackHolders = new HashSet<>();

    /**
     * A change of the commanded position that reaches the turnout while it is
     * locked the other way can only have come from outside JMRI, since JMRI
     * refuses its own: from the bus, or from its feedback. If a holder asked
     * for it to be put back, command it back, once the change has been
     * handled.
     *
     * @param s the commanded position it has just changed to
     */
    private void putBackIfHeld(int s) {
        int locked;
        String holders;
        synchronized (this) {
            locked = getLockedPosition();
            if ((s != CLOSED && s != THROWN) || locked == UNKNOWN || s == locked
                    || java.util.Collections.disjoint(putBackHolders, lockHolders.keySet())) {
                return;
            }
            holders = describeHolders();
        }
        log.warn("Turnout {} was set {} from outside JMRI while held {} by {}: put back {}", getDisplayName(),
                stateText(s), stateText(locked), holders, stateText(locked));
        jmri.util.ThreadingUtil.runOnLayoutEventually(() -> {
            // still held that way, and not already back
            if (getLockedPosition() == locked && _commandedState != locked) {
                setCommandedState(locked);
            }
        });
    }

    /** {@inheritDoc} */
    @Override
    public void unlock(@Nonnull Object holder) {
        boolean wasLocked = isLocked();
        synchronized (this) {
            putBackHolders.remove(holder);
        }
        unlockHolder(holder);
        boolean askedForLockouts;
        synchronized (this) {
            askedForLockouts = lockoutRequests.containsKey(holder);
        }
        if (askedForLockouts) {
            setHardwareLocked(holder, CABLOCKOUT | PUSHBUTTONLOCKOUT, false);
        }
        if (wasLocked && !isLocked()) {
            firePropertyChange(PROPERTY_LOCKED, true, false);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void unlockAll() {
        boolean wasLocked = isLocked();
        Set<Object> oldHolders;
        Set<Object> lockouts;
        synchronized (this) {
            oldHolders = new LinkedHashSet<>(lockHolders.keySet());
            lockouts = getLockoutHolders();
            lockHolders.clear();
            lockoutRequests.clear();
            putBackHolders.clear();
        }
        applyHardwareLockouts(0);
        if (wasLocked) {
            StringJoiner held = new StringJoiner(", ");
            Set<Object> all = new LinkedHashSet<>(oldHolders);
            all.addAll(lockouts);
            all.forEach(h -> held.add(describeHolder(h)));
            log.info("Turnout {} unlocked: every lock released, held by {}", getDisplayName(),
                    all.isEmpty() ? "a cab or push button lockout" : held.toString());
        }
        if (!oldHolders.isEmpty()) {
            firePropertyChange(PROPERTY_LOCK_HOLDERS, oldHolders, new LinkedHashSet<>());
        }
        if (wasLocked && !isLocked()) {
            firePropertyChange(PROPERTY_LOCKED, true, false);
        }
    }

    /**
     * Add or move a holder's lock, firing only the change of holders.
     *
     * @param holder   the holder
     * @param position CLOSED or THROWN
     * @return true if the holder now holds the turnout in that position
     */
    private boolean lockHolder(@Nonnull Object holder, int position) {
        Objects.requireNonNull(holder, "holder");
        if (position != CLOSED && position != THROWN) {
            throw new IllegalArgumentException("A turnout can only be locked closed or thrown, not " + position);
        }
        Set<Object> oldHolders;
        Set<Object> newHolders;
        synchronized (this) {
            int lockedPosition = getLockedPosition();
            if (lockedPosition != UNKNOWN && lockedPosition != position
                    && !(lockHolders.size() == 1 && lockHolders.containsKey(holder))) {
                log.debug("turnout {} not locked {} for {}: locked {} by {}", getDisplayName(),
                        stateText(position), describeHolder(holder), stateText(lockedPosition), describeHolders());
                return false;
            }
            Integer old = lockHolders.get(holder);
            if (old != null && old == position) {
                return true;
            }
            oldHolders = new LinkedHashSet<>(lockHolders.keySet());
            lockHolders.put(holder, position);
            newHolders = new LinkedHashSet<>(lockHolders.keySet());
        }
        if (!oldHolders.equals(newHolders)) {
            firePropertyChange(PROPERTY_LOCK_HOLDERS, oldHolders, newHolders);
        }
        return true;
    }

    /**
     * Release a holder's lock, firing only the change of holders.
     *
     * @param holder the holder
     */
    private void unlockHolder(@Nonnull Object holder) {
        Set<Object> oldHolders;
        Set<Object> newHolders;
        synchronized (this) {
            if (!lockHolders.containsKey(holder)) {
                return;
            }
            oldHolders = new LinkedHashSet<>(lockHolders.keySet());
            lockHolders.remove(holder);
            newHolders = new LinkedHashSet<>(lockHolders.keySet());
        }
        firePropertyChange(PROPERTY_LOCK_HOLDERS, oldHolders, newHolders);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public synchronized Set<Object> getLockHolders() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(lockHolders.keySet()));
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public synchronized Set<Object> getLockoutHolders() {
        Set<Object> holders = new LinkedHashSet<>(lockoutRequests.keySet());
        holders.removeIf(h -> !hasLockout(h));
        return Collections.unmodifiableSet(holders);
    }

    // whether a lockout the holder asked for is on; call it holding this turnout's lock
    private boolean hasLockout(Object holder) {
        int asked = lockoutRequests.getOrDefault(holder, 0);
        return ((asked & CABLOCKOUT) != 0 && _cabLockout) || ((asked & PUSHBUTTONLOCKOUT) != 0 && _pushButtonLockout);
    }

    /** {@inheritDoc} */
    @Override
    public synchronized boolean isLockedBy(@Nonnull Object holder) {
        return lockHolders.containsKey(holder) || hasLockout(holder);
    }

    /** {@inheritDoc} */
    @Override
    public synchronized int getLockedPosition() {
        if (lockHolders.isEmpty()) {
            return UNKNOWN;
        }
        return lockHolders.values().iterator().next();
    }

    /**
     * Refuse a command through JMRI to a position other than the one the
     * turnout is locked in, logging why.
     *
     * @param s the commanded state asked for
     * @return true if the command is refused
     */
    private boolean refusedByLock(int s) {
        String holders;
        int lockedPosition;
        synchronized (this) {
            lockedPosition = getLockedPosition();
            if (lockedPosition == UNKNOWN || s == lockedPosition || (s != CLOSED && s != THROWN)) {
                return false;
            }
            holders = describeHolders();
        }
        log.warn("Turnout {} not set {}: it is locked {} by {}", getDisplayName(), stateText(s),
                stateText(lockedPosition), holders);
        return true;
    }

    private String stateText(int s) {
        return s == CLOSED ? closedText : (s == THROWN ? thrownText : Integer.toString(s));
    }

    private synchronized String describeHolders() {
        StringJoiner j = new StringJoiner(", ");
        for (Object h : lockHolders.keySet()) {
            j.add(describeHolder(h));
        }
        return j.toString();
    }

    private static String describeHolder(Object holder) {
        if (holder instanceof NamedBean) {
            return ((NamedBean) holder).getDisplayName(DisplayOptions.USERNAME_SYSTEMNAME);
        }
        return holder.toString();
    }

    protected boolean _cabLockout = false;

    protected boolean _pushButtonLockout = false;

    protected boolean _enableCabLockout = false;

    protected boolean _enablePushButtonLockout = false;

    /**
     * This implementation by itself doesn't provide locking support.
     * Override this in subclasses that do.
     *
     * @return One of 0 for none
     */
    @Override
    public int getPossibleLockModes() { return 0; }

    /**
     * This implementation by itself doesn't provide locking support.
     * Override this in subclasses that do.
     *
     * @return false for not supported
     */
    @Override
    public boolean canLock(int turnoutLockout) {
        return false;
    }

    /** {@inheritDoc}
     * Not implemented in AbstractTurnout.
     */
    @Override
    public void enableLockOperation(int turnoutLockout, boolean enabled) {
    }

    /**
     * When true, report to console anytime a cab attempts to change the state
     * of a turnout on the layout.
     * When a turnout is cab locked, only JMRI is
     * allowed to change the state of a turnout.
     * On setting changed, fires Property Change "reportlocked".
     *
     * @param reportLocked report locked state
     */
    @Override
    public void setReportLocked(boolean reportLocked) {
        boolean oldReportLocked = _reportLocked;
        _reportLocked = reportLocked;
        if (oldReportLocked != _reportLocked) {
            firePropertyChange(PROPERTY_REPORT_LOCKED, oldReportLocked,
                    _reportLocked);
        }
    }

    /**
     * When true, report to console anytime a cab attempts to change the state
     * of a turnout on the layout. When a turnout is cab locked, only JMRI is
     * allowed to change the state of a turnout.
     *
     * @return report locked state
     */
    @Override
    public boolean getReportLocked() {
        return _reportLocked;
    }

    protected boolean _reportLocked = true;

    /**
     * Valid stationary decoder names.
     */
    protected String[] _validDecoderNames = PushbuttonPacket
            .getValidDecoderNames();

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public String[] getValidDecoderNames() {
        return Arrays.copyOf(_validDecoderNames, _validDecoderNames.length);
    }

    // set the turnout decoder default to unknown
    protected String _decoderName = PushbuttonPacket.unknown;

    /** {@inheritDoc} */
    @Override
    public String getDecoderName() {
        return _decoderName;
    }

    /**
     * {@inheritDoc}
     * On change, fires Property Change "decoderNameChange".
     */
    @Override
    public void setDecoderName(final String decoderName) {
        if (!(Objects.equals(_decoderName, decoderName))) {
            String oldName = _decoderName;
            _decoderName = decoderName;
            firePropertyChange(PROPERTY_DECODER_NAME, oldName, decoderName);
        }
    }

    abstract protected void turnoutPushbuttonLockout(boolean locked);

    protected void turnoutPushbuttonLockout() {
        turnoutPushbuttonLockout(_pushButtonLockout);
    }

    /*
     * Support for turnout automation (see TurnoutOperation and related classes).
     */
    protected TurnoutOperator myOperator;

    protected TurnoutOperation myTurnoutOperation;

    protected boolean inhibitOperation = true; // do not automate this turnout, even if globally operations are on

    public TurnoutOperator getCurrentOperator() {
        return myOperator;
    }

    /** {@inheritDoc} */
    @Override
    public TurnoutOperation getTurnoutOperation() {
        return myTurnoutOperation;
    }

    /**
     * {@inheritDoc}
     * Fires Property Change "TurnoutOperationState".
     */
    @Override
    public void setTurnoutOperation(TurnoutOperation toper) {
        log.debug("setTurnoutOperation Called for turnout {}.  Operation type {}", this.getSystemName(), toper);
        TurnoutOperation oldOp = myTurnoutOperation;
        if (myTurnoutOperation != null) {
            myTurnoutOperation.removePropertyChangeListener(this);
        }
        myTurnoutOperation = toper;
        if (myTurnoutOperation != null) {
            myTurnoutOperation.addPropertyChangeListener(this);
        }
        firePropertyChange(PROPERTY_TURNOUT_OPERATION_STATE, oldOp, myTurnoutOperation);
    }

    protected void operationPropertyChange(PropertyChangeEvent evt) {
        if (evt.getSource() == myTurnoutOperation) {
            if (((TurnoutOperation) evt.getSource()).isDeleted()) {
                setTurnoutOperation(null);
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean getInhibitOperation() {
        return inhibitOperation;
    }

    /** {@inheritDoc} */
    @Override
    public void setInhibitOperation(boolean io) {
        inhibitOperation = io;
    }

    /**
     * Find the TurnoutOperation class for this turnout, and get an instance of
     * the corresponding operator. Override this function if you want another way
     * to choose the operation.
     *
     * @return newly-instantiated TurnoutOperator, or null if nothing suitable
     */
    protected TurnoutOperator getTurnoutOperator() {
        TurnoutOperator to = null;
        if (!inhibitOperation) {
            if (myTurnoutOperation != null) {
                to = myTurnoutOperation.getOperator(this);
            } else {
                TurnoutOperation toper = InstanceManager.getDefault(TurnoutOperationManager.class)
                        .getMatchingOperation(this,
                                getFeedbackModeForOperation());
                if (toper != null) {
                    to = toper.getOperator(this);
                }
            }
        }
        return to;
    }

    /**
     * Allow an actual turnout class to transform private feedback types into
     * ones that the generic turnout operations know about.
     *
     * @return    apparent feedback mode for operation lookup
     */
    protected int getFeedbackModeForOperation() {
        return getFeedbackMode();
    }

    /**
     * Support for associated sensor or sensors.
     */
    private NamedBeanHandle<Sensor> _firstNamedSensor;

    private NamedBeanHandle<Sensor> _secondNamedSensor;

    /** {@inheritDoc} */
    @Override
    public void provideFirstFeedbackSensor(String pName) throws JmriException, IllegalArgumentException {
        if (InstanceManager.getNullableDefault(SensorManager.class) != null) {
            if (pName == null || pName.isEmpty()) {
                provideFirstFeedbackNamedSensor(null);
            } else {
                Sensor sensor = InstanceManager.sensorManagerInstance().provideSensor(pName);
                provideFirstFeedbackNamedSensor(InstanceManager.getDefault(NamedBeanHandleManager.class)
                    .getNamedBeanHandle(pName, sensor));
            }
        } else {
            log.error("No SensorManager for this protocol");
            throw new JmriException("No Sensor Manager Found");
        }
    }

    /**
     * On change, fires Property Change "TurnoutFeedbackFirstSensorChange".
     * @param s the Handle for First Feedback Sensor
     */
    public void provideFirstFeedbackNamedSensor(NamedBeanHandle<Sensor> s) {
        // remove existing if any
        Sensor temp = getFirstSensor();
        if (temp != null) {
            temp.removePropertyChangeListener(this);
        }

        _firstNamedSensor = s;

        // if need be, set listener
        temp = getFirstSensor();  // might have changed
        if (temp != null) {
            temp.addPropertyChangeListener(this, s.getName(), "Feedback Sensor for " + getDisplayName());
        }
        // set initial state
        setInitialKnownStateFromFeedback();
        firePropertyChange(PROPERTY_TURNOUT_FEEDBACK_FIRST_SENSOR, temp, s);
    }

    /** {@inheritDoc} */
    @Override
    public Sensor getFirstSensor() {
        if (_firstNamedSensor == null) {
            return null;
        }
        return _firstNamedSensor.getBean();
    }

    /** {@inheritDoc} */
    @Override
    public NamedBeanHandle<Sensor> getFirstNamedSensor() {
        return _firstNamedSensor;
    }

    /** {@inheritDoc} */
    @Override
    public void provideSecondFeedbackSensor(String pName) throws JmriException, IllegalArgumentException {
        if (InstanceManager.getNullableDefault(SensorManager.class) != null) {
            if (pName == null || pName.isEmpty()) {
                provideSecondFeedbackNamedSensor(null);
            } else {
                Sensor sensor = InstanceManager.sensorManagerInstance().provideSensor(pName);
                provideSecondFeedbackNamedSensor(InstanceManager.getDefault(NamedBeanHandleManager.class)
                    .getNamedBeanHandle(pName, sensor));
            }
        } else {
            log.error("No SensorManager for this protocol");
            throw new JmriException("No Sensor Manager Found");
        }
    }

    /**
     * On change, fires Property Change "TurnoutFeedbackSecondSensorChange".
     * @param s the Handle for Second Feedback Sensor
     */
    public void provideSecondFeedbackNamedSensor(NamedBeanHandle<Sensor> s) {
        // remove existing if any
        Sensor temp = getSecondSensor();
        if (temp != null) {
            temp.removePropertyChangeListener(this);
        }

        _secondNamedSensor = s;

        // if need be, set listener
        temp = getSecondSensor();  // might have changed
        if (temp != null) {
            temp.addPropertyChangeListener(this, s.getName(), "Feedback Sensor for " + getDisplayName());
        }
        // set initial state
        setInitialKnownStateFromFeedback();
        firePropertyChange(PROPERTY_TURNOUT_FEEDBACK_SECOND_SENSOR, temp, s);
    }

    /** {@inheritDoc} */
    @CheckForNull
    @Override
    public Sensor getSecondSensor() {
        if (_secondNamedSensor == null) {
            return null;
        }
        return _secondNamedSensor.getBean();
    }

    /** {@inheritDoc} */
    @CheckForNull
    @Override
    public NamedBeanHandle<Sensor> getSecondNamedSensor() {
        return _secondNamedSensor;
    }

    /** {@inheritDoc} */
    @Override
    public void setInitialKnownStateFromFeedback() {
        Sensor firstSensor = getFirstSensor();
        if (_activeFeedbackType == ONESENSOR) {
            // ONESENSOR feedback
            if (firstSensor != null) {
                // set according to state of sensor
                int sState = firstSensor.getKnownState();
                if (sState == Sensor.ACTIVE) {
                    newKnownState(THROWN);
                } else if (sState == Sensor.INACTIVE) {
                    newKnownState(CLOSED);
                }
            } else {
                log.warn("expected Sensor 1 not defined - {}", getSystemName());
                newKnownState(UNKNOWN);
            }
        } else if (_activeFeedbackType == TWOSENSOR) {
            // TWOSENSOR feedback
            int s1State = Sensor.UNKNOWN;
            int s2State = Sensor.UNKNOWN;
            if (firstSensor != null) {
                s1State = firstSensor.getKnownState();
            } else {
                log.warn("expected Sensor 1 not defined - {}", getSystemName());
            }
            Sensor secondSensor = getSecondSensor();
            if (secondSensor != null) {
                s2State = secondSensor.getKnownState();
            } else {
                log.warn("expected Sensor 2 not defined - {}", getSystemName());
            }
            // set Turnout state according to sensors
            if ((s1State == Sensor.ACTIVE) && (s2State == Sensor.INACTIVE)) {
                newKnownState(THROWN);
            } else if ((s1State == Sensor.INACTIVE) && (s2State == Sensor.ACTIVE)) {
                newKnownState(CLOSED);
            } else if (_knownState != UNKNOWN) {
                newKnownState(UNKNOWN);
            }
        // nothing required at this time for other modes
        }
    }

    /**
     * React to sensor changes by changing the KnownState if using an
     * appropriate sensor mode.
     */
    @Override
    public void propertyChange(PropertyChangeEvent evt) {
        if (evt.getSource() == myTurnoutOperation) {
            operationPropertyChange(evt);
        } else if (evt.getSource() == getFirstSensor()
                || evt.getSource() == getSecondSensor()) {
            sensorPropertyChange(evt);
        } else if (evt.getSource() == leadingTurnout) {
            leadingTurnoutPropertyChange(evt);
        }
    }

    protected void sensorPropertyChange(PropertyChangeEvent evt) {
        // top level, find the mode
        Sensor src = (Sensor) evt.getSource();
        Sensor s1 = getFirstSensor();
        if (src == null || s1 == null) {
            log.warn("Turnout feedback sensors configured incorrectly ");
            return; // can't complete
        }

        if (_activeFeedbackType == ONESENSOR) {
            // check for match
            if (src == s1) {
                // check change type
                if (!PROPERTY_KNOWN_STATE.equals(evt.getPropertyName())) {
                    return;
                }
                // OK, now handle it
                switch ((Integer) evt.getNewValue()) {
                    case Sensor.ACTIVE:
                        newKnownState(THROWN);
                        break;
                    case Sensor.INACTIVE:
                        newKnownState(CLOSED);
                        break;
                    default:
                        newKnownState(INCONSISTENT);
                        break;
                }
            } else {
                // unexpected mismatch
                NamedBeanHandle<Sensor> firstNamed = getFirstNamedSensor();
                if (firstNamed != null) {
                    log.warn("expected sensor {} was {}", firstNamed.getName(), src.getSystemName());
                } else {
                    log.error("unexpected (null) sensors");
                }
            }
            // end ONESENSOR block
        } else if (_activeFeedbackType == TWOSENSOR) {
            // check change type
            if (!PROPERTY_KNOWN_STATE.equals(evt.getPropertyName())) {
                return;
            }
            // OK, now handle it
            Sensor s2 = getSecondSensor();
            if (s2 == null) {
                log.warn("Turnout feedback sensor 2 configured incorrectly ");
                return; // can't complete
            }
            if (s1.getKnownState() == Sensor.INACTIVE && s2.getKnownState() == Sensor.ACTIVE) {
                newKnownState(CLOSED);
            } else if (s1.getKnownState() == Sensor.ACTIVE && s2.getKnownState() == Sensor.INACTIVE) {
                newKnownState(THROWN);
            } else if (s1.getKnownState() == Sensor.UNKNOWN && s2.getKnownState() == Sensor.UNKNOWN) {
                newKnownState(UNKNOWN);
            } else {
                newKnownState(INCONSISTENT);
            }
            // end TWOSENSOR block
        }
    }

    protected void leadingTurnoutPropertyChange(PropertyChangeEvent evt) {
        int state = (int) evt.getNewValue();
        if (PROPERTY_KNOWN_STATE.equals(evt.getPropertyName())
                && leadingTurnout != null) {
            if (followingCommandedState || state != leadingTurnout.getCommandedState()) {
                newKnownState(state);
            } else {
                newKnownState(getCommandedState());
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    public void setBinaryOutput(boolean state) {
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        Sensor temp;
        temp = getFirstSensor();
        if (temp != null) {
            temp.removePropertyChangeListener(this);
        }
        _firstNamedSensor = null;
        temp = getSecondSensor();
        if (temp != null) {
            temp.removePropertyChangeListener(this);
        }
        _secondNamedSensor = null;
        super.dispose();
    }

    private String _divergeSpeed = "";
    private String _straightSpeed = "";

    /** {@inheritDoc} */
    @Override
    public float getDivergingLimit() {
        if ((_divergeSpeed == null) || (_divergeSpeed.isEmpty())) {
            return -1;
        }

        String speed = _divergeSpeed;
        if (_divergeSpeed.equals("Global")) {
            speed = InstanceManager.turnoutManagerInstance().getDefaultThrownSpeed();
        }
        if (speed.equals("Block")) {
            return -1;
        }
        try {
            return Float.parseFloat(speed);
        } catch (NumberFormatException nx) {
            //considered normal if the speed is not a number.
        }
        try {
            return InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(speed);
        } catch (IllegalArgumentException ex) {
            return -1;
        }
    }

    /** {@inheritDoc} */
    @Override
    public String getDivergingSpeed() {
        if (_divergeSpeed.equals("Global")) {
            return (Bundle.getMessage("UseGlobal", "Global") + " " +
                InstanceManager.turnoutManagerInstance().getDefaultThrownSpeed());
        }
        if (_divergeSpeed.equals("Block")) {
            return (Bundle.getMessage("UseGlobal", "Block Speed"));
        }
        return _divergeSpeed;
    }

    /**
     * {@inheritDoc}
     * On change, fires Property Change "TurnoutDivergingSpeedChange".
     */
    @Override
    public void setDivergingSpeed(String s) throws JmriException {
        if (s == null) {
            throw new JmriException("Value of requested turnout thrown speed can not be null");
        }
        if (_divergeSpeed.equals(s)) {
            return;
        }
        if (s.contains("Global")) {
            s = "Global";
        } else if (s.contains("Block")) {
            s = "Block";
        } else {
            try {
                Float.parseFloat(s);
            } catch (NumberFormatException nx) {
                try {
                    InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(s);
                } catch (IllegalArgumentException ex) {
                    throw new JmriException("Value of requested block speed is not valid");
                }
            }
        }
        String oldSpeed = _divergeSpeed;
        _divergeSpeed = s;
        firePropertyChange(PROPERTY_TURNOUT_DIVERGING_SPEED, oldSpeed, s);
    }

    /** {@inheritDoc} */
    @Override
    public float getStraightLimit() {
        if ((_straightSpeed == null) || (_straightSpeed.isEmpty())) {
            return -1;
        }
        String speed = _straightSpeed;
        if (_straightSpeed.equals("Global")) {
            speed = InstanceManager.turnoutManagerInstance().getDefaultClosedSpeed();
        }
        if (speed.equals("Block")) {
            return -1;
        }
        try {
            return Float.parseFloat(speed);
        } catch (NumberFormatException nx) {
            //considered normal if the speed is not a number.
        }
        try {
            return InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(speed);
        } catch (IllegalArgumentException ex) {
            return -1;
        }
    }

    /** {@inheritDoc} */
    @Override
    public String getStraightSpeed() {
        if (_straightSpeed.equals("Global")) {
            return (Bundle.getMessage("UseGlobal", "Global") + " " +
                InstanceManager.turnoutManagerInstance().getDefaultClosedSpeed());
        }
        if (_straightSpeed.equals("Block")) {
            return (Bundle.getMessage("UseGlobal", "Block Speed"));
        }
        return _straightSpeed;
    }

    /**
     * {@inheritDoc}
     * On change, fires Property Change "TurnoutStraightSpeedChange".
     */
    @Override
    public void setStraightSpeed(String s) throws JmriException {
        if (s == null) {
            throw new JmriException("Value of requested turnout straight speed can not be null");
        }
        if (_straightSpeed.equals(s)) {
            return;
        }
        if (s.contains("Global")) {
            s = "Global";
        } else if (s.contains("Block")) {
            s = "Block";
        } else {
            try {
                Float.parseFloat(s);
            } catch (NumberFormatException nx) {
                try {
                    InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(s);
                } catch (IllegalArgumentException ex) {
                    throw new JmriException("Value of requested turnout straight speed is not valid");
                }
            }
        }
        String oldSpeed = _straightSpeed;
        _straightSpeed = s;
        firePropertyChange(PROPERTY_TURNOUT_STRAIGHT_SPEED, oldSpeed, s);
    }

    /** {@inheritDoc} */
    @Override
    public void vetoableChange(PropertyChangeEvent evt) throws PropertyVetoException {
        if ( Manager.PROPERTY_CAN_DELETE.equals(evt.getPropertyName())) {
            Object old = evt.getOldValue();
            if (old.equals(getFirstSensor()) || old.equals(getSecondSensor()) || old.equals(leadingTurnout)) {
                PropertyChangeEvent e = new PropertyChangeEvent(
                    this, Manager.PROPERTY_DO_NOT_DELETE, null, null);
                throw new PropertyVetoException(
                    Bundle.getMessage("InUseSensorTurnoutVeto", getDisplayName()), e); // NOI18N
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    public List<NamedBeanUsageReport> getUsageReport(NamedBean bean) {
        List<NamedBeanUsageReport> report = new ArrayList<>();
        if (bean != null) {
            if (bean.equals(getFirstSensor())) {
                report.add(new NamedBeanUsageReport("TurnoutFeedback1"));  // NOI18N
            }
            if (bean.equals(getSecondSensor())) {
                report.add(new NamedBeanUsageReport("TurnoutFeedback2"));  // NOI18N
            }
            if (bean.equals(getLeadingTurnout())) {
                report.add(new NamedBeanUsageReport("LeadingTurnout")); // NOI18N
            }
        }
        return report;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isCanFollow() {
        return false;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @CheckForNull
    public Turnout getLeadingTurnout() {
        return leadingTurnout;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void setLeadingTurnout(@CheckForNull Turnout turnout) {
        if (isCanFollow()) {
            Turnout old = leadingTurnout;
            leadingTurnout = turnout;
            firePropertyChange(PROPERTY_LEADING_TURNOUT, old, leadingTurnout);
            if (old != null) {
                old.removePropertyChangeListener(PROPERTY_KNOWN_STATE, this);
            }
            if (leadingTurnout != null) {
                leadingTurnout.addPropertyChangeListener(PROPERTY_KNOWN_STATE, this);
            }
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void setLeadingTurnout(@CheckForNull Turnout turnout, boolean followingCommandedState) {
        setLeadingTurnout(turnout);
        setFollowingCommandedState(followingCommandedState);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isFollowingCommandedState() {
        return followingCommandedState;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void setFollowingCommandedState(boolean following) {
        followingCommandedState = following;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AbstractTurnout.class);

}
