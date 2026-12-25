package jmri;

import java.util.Set;
import javax.annotation.Nonnull;
import javax.annotation.CheckForNull;

/**
 * Represent a Turnout on the layout.
 * <p>
 * A Turnout has two states:
 * <ul>
 * <li>The "commandedState" records the state that's been commanded in the
 * program. It might take some time, perhaps a long time, for that to actually
 * take effect.
 * <li>The "knownState" is the program's best idea of the actual state on the
 * the layout.
 * </ul>
 * <p>
 * There are a number of reasons that commandedState and knownState differ:
 * <ul>
 * <li>A change has been commanded, but it hasn't had time to happen yet
 * <li>Something has gone wrong, and a commanded change isn't actually going to
 * happen
 * <li>Although the program hasn't commanded a change, something on the layout
 * has made the turnout change. This could be a local electrical button, a
 * mechanical movement of the points, or something else.
 * <li>For a bus-like system, e.g. LocoNet or XpressNet, some other device might
 * have sent a command to change the turnout.
 * </ul>
 * <p>
 * Turnout feedback is involved in the connection between these two states; for
 * more information see the
 * <a href="http://jmri.org/help/en/html/doc/Technical/TurnoutFeedback.shtml">feedback
 * page</a>.
 * <p>
 * The AbstractTurnout class contains a basic implementation of the state and
 * messaging code, and forms a useful start for a system-specific
 * implementation. Specific implementations, e.g. for
 * LocoNet and NCE, will convert to and from the layout commands.
 * <p>
 * The states and names are Java Bean parameters, so that listeners can be
 * registered to be notified of any changes.
 * <p>
 * A sample use of the Turnout interface can be seen in the
 * jmri.jmrit.simpleturnoutctrl.SimpleTurnoutCtrlFrame class, which provides a
 * simple GUI for controlling a single turnout.
 * <p>
 * Each Turnout object has a two names. The "user" name is entirely free form,
 * and can be used for any purpose. The "system" name is provided by the
 * system-specific implementations, and provides a unique mapping to the layout
 * control system (for example LocoNet or NCE) and address within that system.
 * <p>
 * Turnouts exhibit some complex behaviors. At the same time, they are sometimes
 * used as generic binary outputs where those get in the way. Eventually, we
 * need to have a separate e.g. Output class, but for now you can defeat much of
 * the advanced behaviors with the setBinaryOutput(true) method. This is a
 * configuration property; changing it on the fly may give unexpected results.
 * It's value is not persisted.
 * <p>
 * This file is part of JMRI.
 * <p>
 * JMRI is free software; you can redistribute it and/or modify it under the
 * terms of version 2 of the GNU General Public License as published by the Free
 * Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Bob Jacobsen Copyright (C) 2001
 * @see jmri.TurnoutManager
 * @see jmri.InstanceManager
 * @see jmri.jmrit.simpleturnoutctrl.SimpleTurnoutCtrlFrame
 */
public interface Turnout extends DigitalIO, VariableControlSpanBean {

    /**
     * Constant representing a "closed" state, either in readback or as a
     * commanded state. Note that it's possible to be both CLOSED and THROWN at
     * the same time on some systems, which should be called INCONSISTENT
     */
    static final int CLOSED = DigitalIO.ON;

    /**
     * Constant representing a "thrown" state, either in readback or as a
     * commanded state. Note that it's possible to be both CLOSED and THROWN at
     * the same time on some systems, which should be called INCONSISTENT
     */
    static final int THROWN = DigitalIO.OFF;

    /**
     * Constant representing "direct feedback method". In this case, the
     * commanded state is provided when the known state is requested. The two
     * states never differ. This mode is always possible!
     */
    static final int DIRECT = 1;

    /**
     * Constant representing "exact feedback method". In this case, the layout
     * hardware can sense both positions of the turnout, which is used to set
     * the known state.
     */
    static final int EXACT = 2;

    /**
     * Constant representing "indirect feedback". In this case, the layout
     * hardware can only sense one setting of the turnout. The known state is
     * inferred from that info.
     */
    static final int INDIRECT = 4;  // only one side directly sensed

    /**
     * Constant representing "feedback by monitoring sent commands". In this
     * case, the known state tracks commands seen on the rails or bus.
     */
    static final int MONITORING = 8;

    /**
     * Constant representing "feedback by monitoring one sensor". The sensor
     * sets the state CLOSED when INACTIVE and THROWN when ACTIVE
     */
    static final int ONESENSOR = 16;

    /**
     * Constant representing "feedback by monitoring two sensors". The first
     * sensor sets the state THROWN when ACTIVE; the second sensor sets the
     * state CLOSED when ACTIVE.
     */
    static final int TWOSENSOR = 32;

    /**
     * Constant representing "feedback for signals" . This is DIRECT feedback,
     * with minimal delay (for use with systems that wait for responses returned
     * by from the command station).
     */
    static final int SIGNAL = 64;

    /**
     * Constant representing "automatic delayed feedback" . This is DIRECT feedback
     * with a fixed delay before the feedback (known state) takes effect.
     */
    static final int DELAYED = 128;

    /**
     * Constant representing "loconet alternate feedback method". In this case, the layout
     * hardware can sense both positions of the turnout, which is used to set
     * the known state. Hardware use OPS_SW_REP alternate message.
     */
    static final int LNALTERNATE = 256;

    /**
     * Constant representing "CS VPIN output mode". The command station drives a
     * VPIN directly via the {@code <z>} command with no pre-definition required
     * in the CS output table. Differs from {@link #DIRECT} (which sends a DCC
     * accessory packet); this sends a VPIN pin-control command resolved by the
     * CS HAL layer at runtime. The known state is updated optimistically on send.
     */
    static final int CS_VPIN = 512;

    /**
     * Constant representing turnout lockout cab commands
     */
    static final int CABLOCKOUT = 1;

    /**
     * Constant representing turnout lockout pushbuttons
     */
    static final int PUSHBUTTONLOCKOUT = 2;

    /**
     * Constant representing a unlocked turnout
     */
    static final int UNLOCKED = 0;

    /**
     * Constant representing a locked turnout
     */
    static final int LOCKED = 1;

    /**
     * String constant for Property Change to set Commanded State.
     */
    String PROPERTY_COMMANDED_STATE = "CommandedState";

    /**
     * String constant for Property Change to set Feedback Mode.
     */
    String PROPERTY_FEEDBACK_MODE = "feedbackchange";

    /**
     * String constant for Property Change to set the Inverted Mode.
     */
    String PROPERTY_INVERTED = "inverted";

    /**
     * String constant for Property Change to set the Locked state.
     */
    String PROPERTY_LOCKED = "locked";

    /**
     * String constant for Property Change to set the Report Locked state.
     */
    String PROPERTY_REPORT_LOCKED = "reportlocked";

    /**
     * String constant for the Property Change fired when the holders of the
     * turnout's lock change. See {@link #lock(Object, int)}.
     * @since 5.19.2
     */
    String PROPERTY_LOCK_HOLDERS = "lockHolders";

    /**
     * The holder of a lock set by hand in the Turnout Table, and of a lock
     * loaded from a panel file. See {@link #setLocked(Object, int, boolean)}.
     * @since 5.19.2
     */
    Object TABLE_LOCK_HOLDER = new Object() {
        @Override
        public String toString() {
            return Bundle.getMessage("LockHolderTurnoutTable");
        }
    };

    /**
     * String constant for Property Change to set Decoder Name.
     */
    String PROPERTY_DECODER_NAME = "decoderNameChange";

    /**
     * String constant for Property Change to set Turnout Operator.
     */
    String PROPERTY_TURNOUT_OPERATION_STATE = "TurnoutOperationState";

    /**
     * String constant for when changing the First Feedback Sensor in use.
     */
    String PROPERTY_TURNOUT_FEEDBACK_FIRST_SENSOR = "turnoutFeedbackFirstSensorChange";

    /**
     * String constant for when changing the Second Feedback Sensor in use.
     */
    String PROPERTY_TURNOUT_FEEDBACK_SECOND_SENSOR = "turnoutFeedbackSecondSensorChange";

    /**
     * String constant for when the Diverging Speed has changed.
     */
    String PROPERTY_TURNOUT_DIVERGING_SPEED = "TurnoutDivergingSpeedChange";

    /**
     * String constant for when the Straight Speed has changed.
     */
    String PROPERTY_TURNOUT_STRAIGHT_SPEED = "TurnoutStraightSpeedChange";

    /**
     * String constant for when the Leading Turnout is set.
     */
    String PROPERTY_LEADING_TURNOUT = "LeadingTurnout";

    /**
     * Get a list of valid feedback types. The valid types depend on the
     * implemented system.
     *
     * @return array of feedback types
     */
    Set<Integer> getValidFeedbackModes();

    /**
     * Get a representation of the feedback type. This is the OR of possible
     * values: DIRECT, EXACT, etc. The valid combinations depend on the
     * implemented system.
     *
     * @return the ORed combination of feedback types
     */
    int getValidFeedbackTypes();

    /**
     * Get a human readable representation of the feedback type. The values
     * depend on the implemented system.
     *
     * @return the names of the feedback types or an empty list if no feedback
     *         is available
     */
    @Nonnull
    String[] getValidFeedbackNames();

    /**
     * Set the feedback mode from a human readable name. This must be one of the
     * names defined in a previous {@link #getValidFeedbackNames} call.
     *
     * @param mode the feedback type name
     * @throws IllegalArgumentException if mode is not valid
     */
    @InvokeOnLayoutThread
    void setFeedbackMode(@Nonnull String mode) throws IllegalArgumentException;

    /**
     * Set the feedback mode from a integer. This must be one of the bit values
     * defined in a previous {@link #getValidFeedbackTypes} call. Having more
     * than one bit set is an error.
     *
     * @param mode the feedback type to set
     * @throws IllegalArgumentException if mode is not valid
     */
    @InvokeOnLayoutThread
    void setFeedbackMode(int mode) throws IllegalArgumentException;

    /**
     * Get the feedback mode in human readable form. This will be one of the
     * names defined in a {@link #getValidFeedbackNames} call.
     *
     * @return the feedback type
     */
    @Nonnull
    String getFeedbackModeName();

    /**
     * Get the feedback mode in machine readable form. This will be one of the
     * bits defined in a {@link #getValidFeedbackTypes} call.
     *
     * @return the feedback type
     */
    int getFeedbackMode();

    /**
     * Get if automatically retrying an operation is blocked for this turnout.
     *
     * @return true if retrying is disabled; false otherwise
     */
    boolean getInhibitOperation();

    /**
     * Set if automatically retrying an operation is blocked for this turnout.
     *
     * @param io true if retrying is to be disabled; false otherwise
     */
    void setInhibitOperation(boolean io);

    /**
     * @return current operation automation class
     */
    @CheckForNull
    TurnoutOperation getTurnoutOperation();

    /**
     * set current automation class
     *
     * @param toper TurnoutOperation subclass instance
     */
    @InvokeOnLayoutThread
    void setTurnoutOperation(@CheckForNull TurnoutOperation toper);

    /**
     * Return the inverted state of the specified state
     * Does NOT invert INCONSISTENT
     * @param inState the specified state
     * @return the inverted state
     */
    static int invertTurnoutState(int inState) {
        int result = UNKNOWN;
        if (inState == CLOSED) {
            result = THROWN;
        } else if (inState == THROWN){
            result = CLOSED;
        } else if (inState == INCONSISTENT){
            result = INCONSISTENT;
        }
        return result;
    }

    /**
     * Provide Sensor objects needed for some feedback types.
     *
     * Since we defined two feedback methods that require monitoring, we provide
     * these methods to define those sensors to the Turnout.
     * <p>
     * The second sensor can be null if needed.
     * <p>
     * Sensor-based feedback will not function until these sensors have been
     * provided.
     *
     * @param name the user or system name of the sensor
     * @param number the feedback number of the sensor, indexed from 0
     * @throws jmri.JmriException if unable to assign the feedback sensor
     */
    default void provideFeedbackSensor(@CheckForNull String name, int number) throws JmriException {
        switch (number) {
            case 0:
                provideFirstFeedbackSensor(name);
                break;
            case 1:
                provideSecondFeedbackSensor(name);
                break;
            default:
                throw new IllegalArgumentException("Turnouts have no more than two sensors");
        }
    }

    void provideFirstFeedbackSensor(@CheckForNull String pName) throws JmriException;

    void provideSecondFeedbackSensor(@CheckForNull String pName) throws JmriException;

    /**
     * Get the first feedback sensor.
     *
     * @return the sensor or null if no Sensor set
     */
    @CheckForNull
    Sensor getFirstSensor();

    /**
     * Get the handle for the first feedback sensor.
     *
     * @return the sensor handle or null if no Sensor set
     */
    @CheckForNull
    NamedBeanHandle<Sensor> getFirstNamedSensor();

    /**
     * Get the second feedback sensor.
     *
     * @return the sensor or null if no Sensor set
     */
    @CheckForNull
    Sensor getSecondSensor();

    /**
     * Get the second feedback sensor handle.
     *
     * @return the sensor handle or null if no Sensor set
     */
    @CheckForNull
    NamedBeanHandle<Sensor> getSecondNamedSensor();

    /**
     * Sets the initial known state (CLOSED,THROWN,UNKNOWN) from feedback
     * information, if appropriate.
     * <p>
     * This method is designed to be called only when Turnouts are loaded and
     * when a new Turnout is defined in the Turnout table.
     * <p>
     * No change to known state is made if feedback information is not
     * available. If feedback information is inconsistent, or if sensor
     * definition is missing in ONESENSOR and TWOSENSOR feedback, turnout state
     * is set to UNKNOWN.
     */
    @InvokeOnLayoutThread
    void setInitialKnownStateFromFeedback();

    /**
     * Get control type.
     *
     * @return 0 for steady state or the number of time units the control pulses
     */
    int getControlType();

    /**
     * Set control type.
     *
     * @param num 0 for steady state or the number of time units the control
     *            pulses
     */
    @InvokeOnLayoutThread
    void setControlType(int num);

    /**
     * Get turnout inverted. When a turnout is inverted the {@link #CLOSED} and
     * {@link #THROWN} states are reversed on the layout.
     *
     * @return true if inverted; false otherwise
     */
    boolean getInverted();

    /**
     * Get turnout inverted. When a turnout is inverted the {@link #CLOSED} and
     * {@link #THROWN} states are reversed on the layout.
     *
     * @param inverted true if inverted; false otherwise
     */
    void setInverted(boolean inverted);

    /**
     * Determine if turnout can be inverted. When a turnout is inverted the
     * {@link #CLOSED} and {@link #THROWN} states are inverted on the layout.
     *
     * @return true if can be inverted; false otherwise
     */
    boolean canInvert();

    /**
     * Get the locked state of the turnout. A turnout can be locked to prevent
     * it being thrown from a cab or push button on the layout if supported by
     * the protocol. This is the hardware lockout only; see {@link #isLocked()}
     * for whether the turnout is locked at all.
     *
     * @param turnoutLockout the type of lock
     * @return true if turnout is locked using specified lock method
     */
    boolean getLocked(int turnoutLockout);

    /**
     * Determine whether the turnout is locked at all: by any holder (see
     * {@link #lock(Object, int)}), or by a cab or push button lockout.
     *
     * @return true if locked
     * @since 5.19.2
     */
    default boolean isLocked() {
        return !getLockHolders().isEmpty() || getLocked(CABLOCKOUT + PUSHBUTTONLOCKOUT);
    }

    /**
     * Enable turnout lock operators. A turnout can be locked to prevent it
     * being thrown from a cab or push button on the layout if supported by the
     * protocol.
     *
     * @param turnoutLockout the type of lock
     * @param locked         true if locking is enabled for the given type;
     *                       false otherwise
     */
    @InvokeOnLayoutThread
    void enableLockOperation(int turnoutLockout, boolean locked);

    /**
     * Determine if turnout can be locked as currently configured. A turnout can be locked to prevent it
     * being thrown from a cab or push button on the layout if supported by the
     * protocol.
     *
     * @param turnoutLockout the type of lock, one of CABLOCKOUT, PUSHBUTTONLOCKOUT
     * or BOTH = CABLOCKOUT | PUSHBUTTONLOCKOUT
     * @return true if turnout is locked using specified lock method; false
     *         otherwise
     */
    boolean canLock(int turnoutLockout);

    /**
     * Provide the possible locking modes for a turnout.
     * These may require additional configuration, e.g.
     * setting of a decoder definition for PUSHBUTTONLOCKOUT,
     * before {@link #canLock(int)} will return true.
     *
     * @return One of 0 for none, CABLOCKOUT, PUSHBUTTONLOCKOUT
     * or CABLOCKOUT | PUSHBUTTONLOCKOUT for both
     */
    int getPossibleLockModes();

    /**
     * Lock a turnout. A turnout can be locked to prevent it being thrown from a
     * cab or push button on the layout if supported by the protocol.
     * <p>
     * Where the turnout can't be locked in that way (see {@link #canLock}),
     * JMRI refuses its own commands to move it instead, as
     * {@link #lock(Object, int)} does, from the position it is commanded to,
     * or else the position it is known to be in. Where it can, commands sent
     * through JMRI still move it. All callers of this method share one holder, so unlocking with it releases what any
     * of them locked; locks of other holders are not released. A feature that
     * locks turnouts uses {@link #setLocked(Object, int, boolean)} with a
     * holder of its own instead.
     *
     * @param turnoutLockout the type of lock
     * @param locked         true if turnout is locked using specified lock
     *                       method; false otherwise
     */
    @InvokeOnLayoutThread
    void setLocked(int turnoutLockout, boolean locked);

    /**
     * Lock the turnout in a position for a holder. While any holder holds the
     * turnout, a command sent through JMRI to set it to the other position is
     * refused, on every system, and the refusal is logged naming the holders.
     * A command to the position it is locked in is carried out as usual.
     * <p>
     * Any number of holders may lock the turnout in the same position. A
     * holder asking for the other position is refused, and nothing changes,
     * until every other holder has unlocked it. A holder that already holds
     * the turnout and asks again for the same position keeps its lock; one
     * asking for the other position while it is the only holder moves the
     * lock, but not the turnout.
     * <p>
     * This lock is kept by JMRI and doesn't depend on the hardware. Commands
     * that reach the turnout from outside JMRI, such as from a cab or a push
     * button, are not stopped by it; {@link #setLocked(int, boolean)} with a
     * system that supports it does that, and
     * {@link #lock(Object, int, boolean)} can put the turnout back after
     * such a change.
     * <p>
     * On a change of holders, fires Property Change
     * {@link #PROPERTY_LOCK_HOLDERS}.
     *
     * @param holder   the holder, for example a Route or the Turnout Table;
     *                 its {@code toString()}, or its display name if it is a
     *                 {@link NamedBean}, names it in messages
     * @param position {@link #CLOSED} or {@link #THROWN}
     * @return true if the holder now holds the turnout in that position; false
     *         if another holder holds it in the other position
     * @throws IllegalArgumentException if position is neither CLOSED nor
     *                                  THROWN
     * @since 5.19.2
     */
    @InvokeOnLayoutThread
    default boolean lock(@Nonnull Object holder, int position) {
        return false;
    }

    /**
     * Lock the turnout for a holder, as {@link #lock(Object, int)} does, and,
     * if asked, put it back: while the holder holds it, a change to the other
     * position that comes from outside JMRI, such as a command from a cab or
     * another node seen on the bus, or points moved by hand that its feedback
     * reports, is undone at once by commanding the turnout back, with a
     * warning naming the turnout and its holders. A turnout held for a train
     * is held this way.
     *
     * @param holder   the holder; see {@link #lock(Object, int)}
     * @param position {@link #CLOSED} or {@link #THROWN}
     * @param putBack  true to put the turnout back when it is changed from
     *                 outside JMRI while this holder holds it
     * @return true if the holder now holds the turnout in that position; false
     *         if another holder holds it in the other position
     * @throws IllegalArgumentException if position is neither CLOSED nor
     *                                  THROWN
     * @since 5.19.3
     */
    @InvokeOnLayoutThread
    default boolean lock(@Nonnull Object holder, int position, boolean putBack) {
        return lock(holder, position);
    }

    /**
     * Release a holder's lock on the turnout. The turnout stays locked while
     * any other holder holds it. Releasing a lock a holder doesn't have does
     * nothing.
     * <p>
     * On a change of holders, fires Property Change
     * {@link #PROPERTY_LOCK_HOLDERS}.
     *
     * @param holder the holder whose lock is released
     * @since 5.19.2
     */
    @InvokeOnLayoutThread
    default void unlock(@Nonnull Object holder) {
    }

    /**
     * Release every lock on the turnout: each holder's lock and the cab and
     * push button lockouts they asked for. This is for a user overriding a
     * lock that the feature holding it hasn't released; the holders aren't
     * told, and a holder locking the turnout again locks it as before.
     * <p>
     * On change, fires Property Change {@link #PROPERTY_LOCK_HOLDERS} and
     * {@link #PROPERTY_LOCKED}.
     *
     * @since 5.19.2
     */
    @InvokeOnLayoutThread
    default void unlockAll() {
        for (Object holder : getLockHolders()) {
            unlock(holder);
        }
        setLocked(CABLOCKOUT + PUSHBUTTONLOCKOUT, false);
    }

    /**
     * Lock or unlock the turnout for a holder, as
     * {@link #setLocked(int, boolean)} does for the one holder its callers
     * share: by the cab and push button lockouts named, where the turnout
     * supports any of them, and otherwise by {@link #lock(Object, int)}. A
     * lockout stays on while any holder asks for it. Unlocking releases this holder's
     * lock and its lockouts only, so a feature unlocking a turnout no longer
     * unlocks what another feature locked.
     * <p>
     * On change, fires Property Change {@link #PROPERTY_LOCKED}, and
     * {@link #PROPERTY_LOCK_HOLDERS} on a change of holders.
     *
     * @param holder         the holder, for example a Route or the Turnout
     *                       Table; see {@link #lock(Object, int)}
     * @param turnoutLockout the hardware lockouts to ask for:
     *                       {@link #CABLOCKOUT}, {@link #PUSHBUTTONLOCKOUT},
     *                       both, or neither
     * @param locked         true to lock, false to unlock
     * @since 5.19.2
     */
    @InvokeOnLayoutThread
    default void setLocked(@Nonnull Object holder, int turnoutLockout, boolean locked) {
        setLocked(turnoutLockout, locked);
    }

    /**
     * Ask for, or release, only the cab and push button lockouts for a
     * holder, where the hardware supports them. Unlike
     * {@link #setLocked(Object, int, boolean)} this never locks the turnout
     * against commands sent through JMRI: a panel, a Route or Dispatcher can
     * still move it. A lockout stays on while any holder asks for it.
     * <p>
     * On change, fires Property Change {@link #PROPERTY_LOCKED}.
     *
     * @param holder         the holder, for example a Signal Mast Logic
     * @param turnoutLockout the lockouts: {@link #CABLOCKOUT},
     *                       {@link #PUSHBUTTONLOCKOUT}, or both
     * @param on             true to ask for them, false to release them
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    default void setLockout(@Nonnull Object holder, int turnoutLockout, boolean on) {
    }

    /**
     * Get the holders of the turnout's lock against JMRI's own commands (see
     * {@link #lock(Object, int)}), in the order they locked it.
     *
     * @return the holders; empty if the turnout isn't locked in that way
     * @see #getLockoutHolders()
     * @since 5.19.2
     */
    @Nonnull
    default Set<Object> getLockHolders() {
        return Set.of();
    }

    /**
     * Get the holders that asked for a cab or push button lockout that is on.
     *
     * @return the holders; empty if there is no such lockout
     * @since 5.19.4
     */
    @Nonnull
    default Set<Object> getLockoutHolders() {
        return Set.of();
    }

    /**
     * Determine whether a holder holds the turnout's lock: a lock of
     * {@link #lock(Object, int)}, or a cab or push button lockout it asked
     * for with {@link #setLocked(Object, int, boolean)} that is on.
     *
     * @param holder the holder
     * @return true if the holder holds it
     * @since 5.19.2
     */
    default boolean isLockedBy(@Nonnull Object holder) {
        return getLockHolders().contains(holder);
    }

    /**
     * Get the position the turnout is locked in.
     *
     * @return {@link #CLOSED} or {@link #THROWN} while the turnout is locked;
     *         {@link #UNKNOWN} when it isn't
     * @since 5.19.2
     */
    default int getLockedPosition() {
        return UNKNOWN;
    }

    /**
     * Get reporting of use of locked turnout by a cab or throttle.
     *
     * @return true to report; false otherwise
     */
    boolean getReportLocked();

    /**
     * Set reporting of use of locked turnout by a cab or throttle.
     *
     * @param reportLocked true to report; false otherwise
     */
    @InvokeOnLayoutThread
    void setReportLocked(boolean reportLocked);

    /**
     * Get a human readable representation of the decoder types.
     *
     * @return a list of known stationary decoders that can be specified for locking
     */
    @Nonnull
    String[] getValidDecoderNames();

    /**
     * Get a human readable representation of the locking decoder type for this turnout.
     *
     * In AbstractTurnout this String defaults to PushbuttonPacket.unknown , ie "None"
     * @return the name of the decoder type; null indicates none defined
     */
    @CheckForNull
    String getDecoderName();

    /**
     * Set a human readable representation of the locking decoder type for this turnout.
     *
     * @param decoderName the name of the decoder type
     */
    void setDecoderName(@CheckForNull String decoderName);

    /**
     * Use a binary output for sending commands. This appears to expose a
     * LocoNet-specific feature.
     *
     * @param state true if the outputs are binary; false otherwise
     */
    @InvokeOnLayoutThread
    void setBinaryOutput(boolean state);

    float getDivergingLimit();

    String getDivergingSpeed();

    void setDivergingSpeed(String s) throws JmriException;

    float getStraightLimit();

    String getStraightSpeed();

    void setStraightSpeed(String s) throws JmriException;

    /**
     * Check if this Turnout can follow the state of another Turnout.
     *
     * @return true if this Turnout is capable of following; false otherwise
     */
    // Note: not `canFollow()` to allow JavaBeans introspection to find
    // the property "canFollow"
    boolean isCanFollow();

    /**
     * Get the Turnout this Turnout is following.
     *
     * @return the leading Turnout or null if none; null if
     *         {@link #isCanFollow()} is false
     */
    @CheckForNull
    Turnout getLeadingTurnout();

    /**
     * Set the Turnout this Turnout will follow.
     * <p>
     * It is valid for two or more turnouts to follow each other in a circular
     * pattern.
     * <p>
     * It is recommended that a following turnout's feedback mode be
     * {@link #DIRECT}.
     * <p>
     * It is recommended to explicitly call
     * {@link #setFollowingCommandedState(boolean)} after calling this method or
     * to use {@link #setLeadingTurnout(jmri.Turnout, boolean)} to ensure this
     * Turnout follows the leading Turnout in the expected manner.
     *
     * @param turnout the leading Turnout or null if this Turnout should not
     *                follow another Turnout; silently ignored if
     *                {@link #isCanFollow()} is false
     */
    void setLeadingTurnout(@CheckForNull Turnout turnout);

    /**
     * Set both the leading Turnout and if the commanded state of the leading
     * Turnout is followed. This is a convenience method for calling both
     * {@link #setLeadingTurnout(jmri.Turnout)} and
     * {@link #setFollowingCommandedState(boolean)}.
     *
     * @param turnout                 the leading Turnout or null if this
     *                                Turnout should not follow another Turnout;
     *                                silently ignored if {@link #isCanFollow()}
     *                                is false
     * @param followingCommandedState true to have all states match leading
     *                                turnout; false to only have non-commanded
     *                                states match
     */
    void setLeadingTurnout(@CheckForNull Turnout turnout, boolean followingCommandedState);

    /**
     * Check if this Turnout is following all states or only the non-commanded
     * states of the leading Turnout.
     *
     * @return true if following all states; false otherwise
     */
    boolean isFollowingCommandedState();

    /**
     * Set if this Turnout follows all states or only the non-commanded states
     * of the leading Turnout.
     * <p>
     * A Turnout can be commanded to be {@link #THROWN} or {@link #CLOSED}, but
     * can also have additional states {@link #INCONSISTENT} and
     * {@link #UNKNOWN}. There are some use cases where a following Turnout
     * should match all states of the leading Turnout, in which case this should
     * be true, but there are also use cases where the following Turnout should
     * only match the INCONSISTENT and UNKNOWN states of the leading Turnout,
     * but should otherwise be independently commanded, in which case this
     * should be false.
     *
     * @param following true to have all states match leading turnout; false to
     *                  only have non-commanded states match
     */
    void setFollowingCommandedState(boolean following);

    /**
     * Before setting commanded state, if required by manager, apply wait interval until
     * outputIntervalEnds() to put less pressure on the connection.
     * <p>
     * Used to insert a delay before calling {@link #setCommandedState(int)} to spread out a series of
     * output commands, as in {@link jmri.implementation.MatrixSignalMast#updateOutputs(char[])} and
     * {@link jmri.implementation.DefaultRoute} class SetRouteThread#run().
     * Interval value is kept in the Memo per hardware connection.
     *
     * @param s turnout state to forward
     */
    void setCommandedStateAtInterval(int s);

}
