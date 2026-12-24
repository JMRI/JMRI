package jmri.jmrix;

import com.fasterxml.jackson.databind.util.StdDateFormat;
import java.beans.PropertyChangeListener;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.BasicRosterEntry;
import jmri.CommandStation;
import jmri.LocoAddress;
import jmri.SpeedStepMode;
import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.SystemConnectionMemo;
import jmri.Throttle;
import jmri.ThrottleListener;
import jmri.ThrottleManager;
import jmri.beans.PropertyChangeSupport;

import jmri.jmrit.roster.RosterEntry;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.GuardedBy;

/**
 * An abstract implementation of DccThrottle. Based on Glen Oberhauser's
 * original LnThrottleManager implementation.
 * <p>
 * Note that this implements DccThrottle, not Throttle directly, so it has some
 * DCC-specific content.
 *
 * @author Bob Jacobsen Copyright (C) 2001, 2005
 */
abstract public class AbstractThrottle extends PropertyChangeSupport implements DccThrottle {

    /**
     * Volatile, so that a change made on one thread is seen on any other:
     * subclasses set it directly, from the layout thread (Swing thread) and
     * from their connection's threads, and the throttle manager reads it when
     * it reports a change of direction to its {@link jmri.LocoSpeedSource}
     * listeners.
     */
    @GuardedBy("this")
    protected volatile float speedSetting;
    /**
     * Question: should we set a default speed step mode so it's never zero?
     */
    protected SpeedStepMode speedStepMode = SpeedStepMode.UNKNOWN;
    /**
     * Volatile, so that a change made on one thread is seen on any other:
     * subclasses set it directly, from the layout thread (Swing thread) and
     * from their connection's threads, and the throttle manager reads it when
     * it reports a change of speed to its {@link jmri.LocoSpeedSource}
     * listeners.
     */
    protected volatile boolean isForward;

    /**
     * Array of Function values.
     * <p>
     * Contains current Boolean value for functions.
     * This array should not be accessed directly by Throttles,
     * use setFunction / getFunction / updateFunction.
     * Needs to be same length as FUNCTION_MOMENTARY_BOOLEAN_ARRAY.
     */
    private final boolean[] FUNCTION_BOOLEAN_ARRAY;

    /**
     * Array of Momentary Function values.
     * <p>
     * Contains current Boolean value for Momentary function settings.
     * Needs to be same length as FUNCTION_BOOLEAN_ARRAY.
     */
    private final boolean[] FUNCTION_MOMENTARY_BOOLEAN_ARRAY;

    /**
     * Constants to represent Function Groups.
     * <p>
     * The are the same groupings for both normal Functions and Momentary.
     */
    protected static final int[] FUNCTION_GROUPS = new int[]{
        1, 1, 1, 1, 1, /** 0-4 */
        2, 2, 2, 2, /** 5-8 */   3, 3, 3, 3, /** 9-12 */
        4, 4, 4, 4, 4, 4, 4, 4, /** 13-20 */ 5, 5, 5, 5, 5, 5, 5, 5, /** 21-28 */
        6, 6, 6, 6, 6, 6, 6, 6, /** 29-36 */ 7, 7, 7, 7, 7, 7, 7, 7, /** 37-44 */
        8, 8, 8, 8, 8, 8, 8, 8, /** 45-52 */ 9, 9, 9, 9, 9, 9, 9, 9, /** 53-60 */
        10, 10, 10, 10, 10, 10, 10, 10,  /** 61-68 */
    };

    /**
     * Is this object still usable? Set false after dispose, this variable is
     * used to check for incorrect usage.
     */
    protected boolean active;

    /**
     * Create a new AbstractThrottle with Functions 0-28..
     * <p>
     * All function and momentary functions set to Off.
     * @param memo System Connection.
     */
    public AbstractThrottle(@Nonnull SystemConnectionMemo memo) {
        this( memo, 29);
    }

    /**
     * Create a new AbstractThrottle with custom number of functions.
     * <p>
     * All function and momentary functions set to Off.
     * @param memo System Connection this throttle is on
     * @param totalFunctions total number of functions available, including 0
     */
    public AbstractThrottle(@Nonnull SystemConnectionMemo memo, int totalFunctions) {
        active = true;
        adapterMemo = memo;
        FUNCTION_BOOLEAN_ARRAY = new boolean[totalFunctions];
        FUNCTION_MOMENTARY_BOOLEAN_ARRAY = new boolean[totalFunctions];
        synchronized (LIVE) {
            LIVE.add(this);
        }
    }

    /**
     * Every throttle made, held weakly, so that a speed limit set or lifted for
     * a locomotive can be applied at once to its throttles.
     */
    private static final java.util.Set<AbstractThrottle> LIVE =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /**
     * Send again the speed last requested of every throttle of a locomotive,
     * limited as the {@link jmri.ThrottleSpeedLimiter} now says: called when
     * its limit has been set or lifted, so a locomotive already running above
     * a new limit is slowed to it at once, and one whose limit is lifted, or
     * raised, is taken back up to the speed requested in steps
     * ({@link #reapplySpeedLimit()}). A throttle stopped, or not active, is left
     * alone.
     *
     * @param address the locomotive's address
     * @since 5.19.3
     */
    public static void reapplySpeedLimits(@Nonnull LocoAddress address) {
        java.util.List<AbstractThrottle> throttles = new java.util.ArrayList<>();
        synchronized (LIVE) {
            for (AbstractThrottle t : LIVE) {
                if (t.active && address.equals(t.getLocoAddress())) {
                    throttles.add(t);
                }
            }
        }
        for (AbstractThrottle t : throttles) {
            t.reapplySpeedLimit();
        }
    }

    /**
     * How fast a locomotive is taken back up to the speed requested when its
     * limit is lifted or raised: speed setting gained per step.
     */
    static final float RAMP_STEP = 0.025f;

    /**
     * Time between the steps of that ramp, in milliseconds: with
     * {@link #RAMP_STEP}, full speed in 10 seconds.
     */
    static final int RAMP_STEP_MS = 250;

    // counts speed requests and limit changes; a ramp step made for an older count is not sent
    private final java.util.concurrent.atomic.AtomicInteger rampCount = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * How long the layout may take to report a speed sent, in milliseconds.
     * Until then a throttle's speed setting may still be an earlier speed.
     */
    static final int REPORT_MS = 1000;

    // the speed last sent, as limited, or NaN before the first; and when it was sent
    private float lastSent = Float.NaN;
    private long lastSentNanos;

    /**
     * Send again the speed last requested, limited as the
     * {@link jmri.ThrottleSpeedLimiter} now says, if it was a speed above 0.
     * Down to a lower limit at once; the decoder's own momentum applies. Up,
     * when the limit has been lifted or raised, in steps of
     * {@link #RAMP_STEP} every {@link #RAMP_STEP_MS} ms, not in one jump. A new
     * speed request, or another change of limit, ends the ramp and starts from
     * there.
     * <p>
     * If another cab sharing the locomotive has set its speed since, as the
     * layout has reported, that is the speed last requested: a locomotive it
     * has stopped or slowed is left as it is.
     *
     * @since 5.19.3
     */
    protected final void reapplySpeedLimit() {
        reapplySpeedLimit(isForward);
    }

    /**
     * As {@link #reapplySpeedLimit()}, for the direction given.
     *
     * @param forward the direction to apply the limits for
     */
    private void reapplySpeedLimit(boolean forward) {
        int count;
        boolean again;
        synchronized (this) {
            count = rampCount.incrementAndGet(); // a ramp step for an older count is not sent (see rampStep)
            again = sendLimited(forward, false);
        }
        if (again) {
            jmri.util.ThreadingUtil.runOnLayoutDelayed(() -> rampStep(count), RAMP_STEP_MS);
        }
    }

    /**
     * One step of the ramp back up to the speed requested, then the next
     * after {@link #RAMP_STEP_MS}, until the speed requested (or the limit
     * now in force) is reached.
     *
     * @param count the count the ramp was started for
     */
    private void rampStep(int count) {
        boolean again;
        // checked and sent under the throttle's lock, which setSpeedSetting takes to end a ramp, so a step can't
        // be sent after a newer speed request
        synchronized (this) {
            if (count != rampCount.get() || !active) {
                return; // a new request or limit since, or the throttle is gone
            }
            again = sendLimited(isForward, true);
        }
        if (again) {
            jmri.util.ThreadingUtil.runOnLayoutDelayed(() -> rampStep(count), RAMP_STEP_MS);
        }
    }

    /**
     * Send the speed last requested, as limited now: a lower speed at once, a
     * higher one a step nearer. Called with this throttle's lock held.
     * <p>
     * A speed setting other than the speed last sent is another cab's, once
     * the layout has had time to report that one. Until then it may be an
     * earlier speed, so the locomotive is only slowed, never started or sped
     * up, and this is called again.
     *
     * @param forward the direction to apply the limits for
     * @param step    true to take a step up, false only to say if one is due
     * @return true to be called again in {@link #RAMP_STEP_MS}
     */
    private boolean sendLimited(boolean forward, boolean step) {
        float from = lastSent;
        if (!isSameSpeed(speedSetting, lastSent)) {
            if (!Float.isNaN(lastSent) && System.nanoTime() - lastSentNanos < REPORT_MS * 1000000L) {
                float limited = applySpeedLimit(lastSent, forward);
                if (limited < Math.min(speedSetting, lastSent)) {
                    send(limited);
                }
                return true;
            }
            requestedSpeed = speedSetting;
            from = speedSetting;
        }
        float target = applySpeedLimit(requestedSpeed, forward);
        if (!(requestedSpeed > 0) || Math.abs(target - from) < 0.0001f) {
            return false; // stopped, or already there
        }
        if (target < from) {
            send(target);
            return false;
        }
        if (step) {
            send(Math.min(target, from + RAMP_STEP));
        }
        return lastSent < target;
    }

    private void send(float limited) {
        noteSent(limited);
        sendSpeedSetting(limited, false, false);
    }

    /**
     * Note a speed, already limited, as the one last sent: just before it is,
     * so that a limit set meanwhile on another thread is applied to it.
     */
    private synchronized void noteSent(float limited) {
        lastSent = limited;
        lastSentNanos = System.nanoTime();
    }

    /**
     * Whether two speeds are the same to the locomotive, though the layout may
     * have rounded one of them to a speed step. Two stops are, and two
     * emergency stops.
     */
    private boolean isSameSpeed(float a, float b) {
        if (a > 0 && b > 0) {
            return Math.abs(a - b) <= 1.5f / Math.max(14, getSpeedStepMode().numSteps);
        }
        return Math.signum(a) == Math.signum(b);
    }

    /**
     * Get the System Connection this throttle is on.
     * @return non-null system connection.
     */
    @Nonnull
    protected SystemConnectionMemo getMemo() {
        return adapterMemo;
    }

    protected final SystemConnectionMemo adapterMemo;

    /**
     * Told when a throttle's speed setting or direction changes.
     */
    interface SpeedObserver {

        /**
         * The throttle's speed setting or direction has changed.
         *
         * @param throttle     the throttle
         * @param propertyName {@link Throttle#SPEEDSETTING} or
         *                     {@link Throttle#ISFORWARD}
         * @param newValue     the new value, as the event gives it: some
         *                     throttles tell their listeners before setting
         *                     their own field, so it is taken from the event
         */
        void speedOrDirectionChanged(@Nonnull AbstractThrottle throttle, @Nonnull String propertyName,
                @CheckForNull Object newValue);

        /**
         * One of the throttle's functions has been turned on or off.
         *
         * @param throttle the throttle
         * @param function the function number
         * @param on       true if it is now on
         */
        default void functionChanged(@Nonnull AbstractThrottle throttle, int function, boolean on) {
        }
    }

    /**
     * Set by the throttle manager that made this throttle, so that it can
     * report the throttle's speed, direction and functions as a
     * {@link jmri.LocoSpeedSource}. It is not a property change listener, so
     * it does not keep the throttle from being disposed.
     */
    private volatile SpeedObserver speedObserver = null;

    /**
     * Set or clear the observer told when this throttle's speed setting or
     * direction changes.
     *
     * @param observer the observer, or null for none
     */
    void setSpeedObserver(@CheckForNull SpeedObserver observer) {
        speedObserver = observer;
    }

    /**
     * Tell the speed observer, if there is one, that the speed setting or
     * direction has changed. Every throttle reports those changes through
     * firePropertyChange, whatever caused them, so this sees them all.
     *
     * @param propertyName the property changed
     * @param newValue     its new value
     */
    private void observeSpeed(@CheckForNull String propertyName, @CheckForNull Object newValue) {
        SpeedObserver observer = speedObserver;
        if (observer == null || propertyName == null) {
            return;
        }
        if (SPEEDSETTING.equals(propertyName) || ISFORWARD.equals(propertyName)) {
            observer.speedOrDirectionChanged(this, propertyName, newValue);
        } else if (newValue instanceof Boolean) {
            int function = functionNumber(propertyName);
            if (function >= 0) {
                observer.functionChanged(this, function, (Boolean) newValue);
            }
        }
    }

    /**
     * The function a property name is for, as
     * {@link Throttle#getFunctionString(int)} makes it ("F0" to "F68"), or -1
     * if it is not a function's name (a momentary function's, for example).
     *
     * @param propertyName the property name
     * @return the function number, or -1
     */
    static int functionNumber(@Nonnull String propertyName) {
        int n = propertyName.length();
        if (n < 2 || n > 3 || propertyName.charAt(0) != 'F') {
            return -1;
        }
        int f = 0;
        for (int i = 1; i < n; i++) {
            char c = propertyName.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            f = f * 10 + (c - '0');
        }
        return f;
    }

    /**
     * {@inheritDoc}
     * <p>
     * A change of speed setting or direction is also reported to the
     * throttle manager's {@link jmri.LocoSpeedSource.Listener}s.
     */
    @Override
    public void firePropertyChange(String propertyName, Object oldValue, Object newValue) {
        if (!java.util.Objects.equals(oldValue, newValue)) {
            observeSpeed(propertyName, newValue);
        }
        super.firePropertyChange(propertyName, oldValue, newValue);
        if (!java.util.Objects.equals(oldValue, newValue)) {
            directionChanged(propertyName, newValue);
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * A change of direction is also reported to the throttle manager's
     * {@link jmri.LocoSpeedSource.Listener}s.
     */
    @Override
    public void firePropertyChange(String propertyName, boolean oldValue, boolean newValue) {
        if (oldValue != newValue) {
            observeSpeed(propertyName, newValue);
        }
        super.firePropertyChange(propertyName, oldValue, newValue);
        if (oldValue != newValue) {
            directionChanged(propertyName, newValue);
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * A change of speed setting or direction is also reported to the
     * throttle manager's {@link jmri.LocoSpeedSource.Listener}s.
     */
    @Override
    public void firePropertyChange(java.beans.PropertyChangeEvent event) {
        if (!java.util.Objects.equals(event.getOldValue(), event.getNewValue())) {
            observeSpeed(event.getPropertyName(), event.getNewValue());
        }
        super.firePropertyChange(event);
        if (!java.util.Objects.equals(event.getOldValue(), event.getNewValue())) {
            directionChanged(event.getPropertyName(), event.getNewValue());
        }
    }

    /**
     * When the direction changes, apply the speed limits again for the new
     * direction, as a limit may apply to one direction only. Every throttle
     * reports a change of direction through firePropertyChange, whether or not
     * it calls {@link #setIsForward(boolean)} here, and some before setting
     * their own field, so the direction is taken from the event. Nothing is
     * done unless a {@link jmri.ThrottleSpeedLimiter} is registered.
     *
     * @param propertyName the property changed
     * @param newValue     its new value
     */
    private void directionChanged(@CheckForNull String propertyName, @CheckForNull Object newValue) {
        if (ISFORWARD.equals(propertyName) && newValue instanceof Boolean
                && InstanceManager.getNullableDefault(jmri.ThrottleSpeedLimiter.class) != null) {
            reapplySpeedLimit((Boolean) newValue);
        }
    }

    /**
     * speed - expressed as a value {@literal 0.0 -> 1.0.} Negative means
     * emergency stop. This is a bound parameter.
     *
     * @return speed
     */
    @Override
    public final synchronized float getSpeedSetting() {
        return speedSetting;
    }

    /**
     * The speed last requested through {@link #setSpeedSetting(float)},
     * {@link #setSpeedSetting(float, boolean, boolean)} or
     * {@link #setSpeedSettingAgain(float)}, before any limit: what the user,
     * or the program driving the loco, asked for. Or the speed another cab
     * has set since, once a limit has been applied to it
     * ({@link #sendLimited(boolean, boolean)}).
     */
    private volatile float requestedSpeed = 0.0f;

    /**
     * Set the speed, as {@link #setSpeedSetting(float, boolean, boolean)}
     * does with duplicates suppressed.
     * <p>
     * This is final, so that every speed request is kept and limited: a
     * system's throttle implements {@link #sendSpeedSetting(float, boolean,
     * boolean)} instead.
     */
    @Override
    public final void setSpeedSetting(float speed) {
        setSpeedSetting(speed, false, false);
    }

    /**
     * Set the speed: the one way in for every speed requested of this
     * throttle. Keeps the request, applies any speed limit
     * ({@link #applySpeedLimit(float)}), and sends the result with
     * {@link #sendSpeedSetting(float, boolean, boolean)}.
     * <p>
     * This is final, so that every speed request is kept and limited: a
     * system's throttle implements {@link #sendSpeedSetting(float, boolean,
     * boolean)} instead.
     *
     * @param speed                 the new speed
     * @param allowDuplicates       don't suppress messages
     * @param allowDuplicatesOnStop don't suppress messages if the new speed is
     *                              'stop'
     */
    @Override
    public final void setSpeedSetting(float speed, boolean allowDuplicates, boolean allowDuplicatesOnStop) {
        float limited;
        synchronized (this) {
            rampCount.incrementAndGet(); // a ramp back up from a limit ends here (see rampStep)
            requestedSpeed = speed;
            limited = applySpeedLimit(speed);
            noteSent(limited);
        }
        sendSpeedSetting(limited, allowDuplicates, allowDuplicatesOnStop);
    }

    /**
     * Another cab has commanded a stop: for systems whose messages tell its
     * commands from this throttle's own. Where a limit already holds the
     * locomotive at 0 the speed setting can't show that, and lifting the limit
     * would start it.
     *
     * @since 5.19.4
     */
    protected final void stoppedByAnotherCab() {
        requestedSpeed = 0.0f;
    }

    /**
     * Send a speed to the layout. Each system's throttle implements this with
     * its own messages, and then stores the speed and tells listeners, as
     * {@link #speedSettingChanged(float)} does. Implementations that normally
     * suppress a message that would make no difference to the system state
     * (the speed is the same, or effectively the same, as the existing speed)
     * send it anyway as the two flags say.
     * <p>
     * This one, for a throttle with no layout to send to, only stores the speed
     * and tells listeners.
     *
     * @param speed                 the speed to send, already limited
     * @param allowDuplicates       don't suppress messages
     * @param allowDuplicatesOnStop don't suppress messages if the new speed is
     *                              'stop'
     * @since 5.19.2
     */
    protected void sendSpeedSetting(float speed, boolean allowDuplicates, boolean allowDuplicatesOnStop) {
        speedSettingChanged(speed);
    }

    /**
     * Store a new speed setting and tell listeners, as for a speed sent or
     * reported by the layout.
     *
     * @param speed the speed setting
     * @since 5.19.2
     */
    protected final synchronized void speedSettingChanged(float speed) {
        if (Math.abs(this.speedSetting - speed) > 0.0001) {
            firePropertyChange(SPEEDSETTING, this.speedSetting, this.speedSetting = speed);
        }
        record(speed);
    }

    /**
     * The speed last requested, before any limit.
     *
     * @return the speed requested, from -1 to 1
     * @since 5.19.2
     */
    protected final float getRequestedSpeed() {
        return requestedSpeed;
    }

    /**
     * The speed to send for a requested speed: the request itself, unless a
     * {@link jmri.ThrottleSpeedLimiter} is registered in the InstanceManager
     * and limits this throttle's locomotive to less. A stop (0) or emergency
     * stop (less than 0) is never changed, and the result is never more than
     * the request or less than 0.
     *
     * @param speed the requested speed, from -1 to 1
     * @return the speed to send
     * @since 5.19.2
     */
    protected final float applySpeedLimit(float speed) {
        return applySpeedLimit(speed, isForward);
    }

    /**
     * As {@link #applySpeedLimit(float)}, for the direction given.
     *
     * @param speed   the speed asked for
     * @param forward the direction the limits are taken for
     * @return the speed to send
     */
    private float applySpeedLimit(float speed, boolean forward) {
        if (!(speed > 0)) {
            return speed; // stop, emergency stop, or NaN: unchanged
        }
        jmri.ThrottleSpeedLimiter limiter = InstanceManager.getNullableDefault(jmri.ThrottleSpeedLimiter.class);
        if (limiter == null) {
            return speed;
        }
        LocoAddress address = getLocoAddress();
        if (address == null) {
            return speed;
        }
        float limit = limiter.getSpeedLimit(address, forward);
        if (Float.isNaN(limit) || limit >= speed) {
            return speed;
        }
        return Math.max(0.0f, limit);
    }

    /**
     * setSpeedSettingAgain - set the speed and don't ever suppress the sending
     * of messages to the system
     *
     * @param speed the new speed
     */
    @Override
    public void setSpeedSettingAgain(float speed) {
        setSpeedSetting(speed, true, true);
    }

    /**
     * direction This is an bound parameter.
     *
     * @return true if locomotive is running forward
     */
    @Override
    public final boolean getIsForward() {
        return isForward;
    }

    /**
     * Implementing functions should override this function, but should either
     * make a call to super.setIsForward() to notify the listeners, or should
     * notify the listeners themselves.
     *
     * @param forward true if forward; false otherwise
     */
    @Override
    public void setIsForward(boolean forward) {
        firePropertyChange(ISFORWARD, isForward, isForward = forward);
    }

    /*
     * functions - note that we use the naming for DCC, though that's not the
     * implication; see also DccThrottle interface
     */

    /**
     * {@inheritDoc}
     */
    @Override
    @Nonnull
    public boolean[] getFunctions() {
        return Arrays.copyOf(FUNCTION_BOOLEAN_ARRAY,FUNCTION_BOOLEAN_ARRAY.length);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Nonnull
    public boolean[] getFunctionsMomentary() {
        return Arrays.copyOf(FUNCTION_MOMENTARY_BOOLEAN_ARRAY,
            FUNCTION_MOMENTARY_BOOLEAN_ARRAY.length);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean getFunction(int fN) {
        if (fN<0 || fN > FUNCTION_BOOLEAN_ARRAY.length-1){
            log.warn("Unhandled get function: {} {}", fN, this.getClass().getName());
            return false;
        }
        return FUNCTION_BOOLEAN_ARRAY[fN];
    }

    /**
     * Get Function Number without warning if Throttle does not support.
     * When sending a whole Function Group, a function number may not be present.
     * @param fN Function Number
     * @return Function value, or false if not present.
     */
    protected boolean getFunctionNoWarn(int fN) {
        if (fN<0 || fN > FUNCTION_BOOLEAN_ARRAY.length-1){
            return false;
        }
        return FUNCTION_BOOLEAN_ARRAY[fN];
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean getFunctionMomentary(int fN) {
        if (fN<0 || fN > FUNCTION_MOMENTARY_BOOLEAN_ARRAY.length-1){
            log.warn("Unhandled get momentary function: {} {}", fN, this.getClass().getName());
            return false;
        }
        return FUNCTION_MOMENTARY_BOOLEAN_ARRAY[fN];

    }

    /**
     * Get Momentary Function Number without warning if Throttle does not support.
     * When sending a whole Function Group, a function number may not be present.
     * @param fN Function Number
     * @return Function value, or false if not present.
     */
    protected boolean getFunctionMomentaryNoWarn(int fN) {
        if (fN<0 || fN > FUNCTION_MOMENTARY_BOOLEAN_ARRAY.length-1){
            return false;
        }
        return FUNCTION_MOMENTARY_BOOLEAN_ARRAY[fN];
    }

    /**
     * Notify listeners that a Throttle has disconnected and is no longer
     * available for use.
     * <p>
     * For when throttles have been stolen or encounter hardware error, and a
     * normal release / dispose is not possible.
     */
    protected void notifyThrottleDisconnect() {
        firePropertyChange(CONNECTED, true, false);
    }

    // set initial values purely for changelistener following
    // the 1st true or false will always get sent
    private Boolean _dispatchEnabled = null;
    private Boolean _releaseEnabled = null;

    /**
     * Notify listeners that a Throttle has Dispatch enabled or disabled.
     * <p>
     * For systems where dispatch availability is variable.
     * <p>
     * Does not notify if existing value is unchanged.
     *
     * @param newVal true if Dispatch enabled, else false
     *
     */
    @Override
    public void notifyThrottleDispatchEnabled(boolean newVal) {
        firePropertyChange(DISPATCH_ENABLED, _dispatchEnabled, _dispatchEnabled = newVal); // NOI18N
    }

    /**
     * Notify listeners that a Throttle has Release enabled or disabled.
     * <p>
     * For systems where release availability is variable.
     * <p>
     * Does not notify if existing value is unchanged.
     *
     * @param newVal true if Release enabled, else false
     *
     */
    @Override
    public void notifyThrottleReleaseEnabled(boolean newVal) {
        firePropertyChange(RELEASE_ENABLED, _releaseEnabled, _releaseEnabled = newVal); // NOI18N
    }

    /**
     * Temporary behaviour only allowing unique PCLs.
     * To support Throttle PCL's ( eg. WiThrottle Server ) that rely on the
     * previous behaviour of only allowing 1 unique PCL instance.
     * To be removed when WiThrottle Server has been updated.
     * {@inheritDoc}
     */
    @Override
    public void addPropertyChangeListener(PropertyChangeListener l) {
        if (l == null) {
            return;
        }        
        log.debug("addPropertyChangeListener(): Adding property change {} to {}", l.getClass().getSimpleName(), getLocoAddress());
        if ( Arrays.asList(getPropertyChangeListeners()).contains(l) ){
            log.warn("Preventing {} adding duplicate PCL to {}",  l.getClass().getSimpleName(), this.getClass().getName());
            return;
        }
        super.addPropertyChangeListener(l);
        log.debug("addPropertyChangeListener(): throttle: {} listeners size is {}", getLocoAddress(), getPropertyChangeListeners().length);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void removePropertyChangeListener(PropertyChangeListener l) {
        if (l == null) {
            return;
        }
        log.debug("removePropertyChangeListener(): Removing property change {} from {}", l.getClass().getSimpleName(), getLocoAddress());
        super.removePropertyChangeListener(l);
        log.debug("removePropertyChangeListener(): throttle: {} listeners size is {}", getLocoAddress(), getPropertyChangeListeners().length);
        if (getPropertyChangeListeners().length == 0) {
            log.debug("No listeners so calling ThrottleManager.dispose with an empty ThrottleListener for {}",getLocoAddress());
            getThrottleManager().disposeThrottle(this, new ThrottleListener() {
                @Override
                public void notifyFailedThrottleRequest(LocoAddress address, String reason) {
                }

                @Override
                public void notifyThrottleFound(DccThrottle t) {
                }

                @Override
                public void notifyDecisionRequired(LocoAddress address, DecisionType question) {
                }
            });
        }
    }

    /**
     * Call from a ThrottleListener to dispose of the throttle instance
     *
     * @param l the listener requesting the dispose
     *
     */
    @Override
    public void dispose(ThrottleListener l) {
        if (!active) {
            log.error("Dispose called when not active {}", this.getClass().getName());
        }
        getThrottleManager().disposeThrottle(this, l);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void dispatch(ThrottleListener l) {
        if (!active) {
            log.warn("dispatch called when not active {}", this.getClass().getName());
        }
        getThrottleManager().dispatchThrottle(this, l);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void release(ThrottleListener l) {
        if (!active) {
            log.warn("release called when not active {}",this.getClass().getName());
        }
        getThrottleManager().releaseThrottle(this, l);
    }

    private ThrottleManager getThrottleManager(){
        if (adapterMemo != null && adapterMemo.get(ThrottleManager.class) !=null) {
            return adapterMemo.get(ThrottleManager.class);
        }
        log.error("No {} Throttle Manager for {}", adapterMemo, this.getClass());
        return InstanceManager.getDefault(ThrottleManager.class);
    }

    /**
     * Dispose when finished with this Throttle. May be used in tests for cleanup.
     * Throttles normally call {@link #finishRecord()} here.
     */
    protected abstract void throttleDispose();

    /**
     * Handle quantized speed. Note this can change! Value returned is
     * always positive.
     *
     * @return 1 divided by the number of speed steps this DCC throttle supports
     */
    @Override
    public float getSpeedIncrement() {
        return speedStepMode.increment;
    }

    /*
     * functions - note that we use the naming for DCC, though that's not the
     * implication; see also DccThrottle interface
     */

    /**
     * Send whole (DCC) Function Group for a particular function number.
     * @param functionNum Function Number
     * @param momentary False to send normal function status, true to send momentary.
     */
    protected void sendFunctionGroup(int functionNum, boolean momentary){
        if (functionNum >= FUNCTION_GROUPS.length) {
            if (momentary) sendMomentaryFunctionGroupRest(); else sendFunctionGroupRest();
        } else {
            switch (FUNCTION_GROUPS[functionNum]) {
                case 1:
                    if (momentary) sendMomentaryFunctionGroup1(); else sendFunctionGroup1();
                    break;
                case 2:
                    if (momentary) sendMomentaryFunctionGroup2(); else sendFunctionGroup2();
                    break;
                case 3:
                    if (momentary) sendMomentaryFunctionGroup3(); else sendFunctionGroup3();
                    break;
                case 4:
                    if (momentary) sendMomentaryFunctionGroup4(); else sendFunctionGroup4();
                    break;
                case 5:
                    if (momentary) sendMomentaryFunctionGroup5(); else sendFunctionGroup5();
                    break;
                case 6:
                    if (momentary) sendMomentaryFunctionGroup6(); else sendFunctionGroup6();
                    break;
                case 7:
                    if (momentary) sendMomentaryFunctionGroup7(); else sendFunctionGroup7();
                    break;
                case 8:
                    if (momentary) sendMomentaryFunctionGroup8(); else sendFunctionGroup8();
                    break;
                case 9:
                    if (momentary) sendMomentaryFunctionGroup9(); else sendFunctionGroup9();
                    break;
                case 10:
                    if (momentary) sendMomentaryFunctionGroup10(); else sendFunctionGroup10();
                    break;
                default:
                    break;
            }
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void setFunction(int functionNum, boolean newState) {
        if (functionNum < 0 || functionNum > FUNCTION_BOOLEAN_ARRAY.length-1) {
            log.warn("Unhandled set function number: {} {}", functionNum, this.getClass().getName());
            return;
        }
        boolean old = FUNCTION_BOOLEAN_ARRAY[functionNum];
        FUNCTION_BOOLEAN_ARRAY[functionNum] = newState;
        sendFunctionGroup(functionNum,false);
        firePropertyChange(Throttle.getFunctionString(functionNum), old, newState);
    }

    /**
     * Update the state of a single function. Updates function value and
     * ChangeListener. Does not send outward message TO hardware.
     *
     * @param fn    Function Number 0-28
     * @param state On - True, Off - False
     */
    public void updateFunction(int fn, boolean state) {
        if (fn < 0 || fn > FUNCTION_BOOLEAN_ARRAY.length-1) {
            log.warn("Unhandled update function number: {} {}", fn, this.getClass().getName());
            return;
        }
        boolean old = FUNCTION_BOOLEAN_ARRAY[fn];
        FUNCTION_BOOLEAN_ARRAY[fn] = state;
        firePropertyChange(Throttle.getFunctionString(fn), old, state);
    }

    /**
     * Update the Momentary state of a single function.
     * Updates function value and ChangeListener.
     * Does not send outward message TO hardware.
     *
     * @param fn    Momentary Function Number 0-28
     * @param state On - True, Off - False
     */
    public void updateFunctionMomentary(int fn, boolean state) {
        if (fn < 0 || fn > FUNCTION_MOMENTARY_BOOLEAN_ARRAY.length-1) {
            log.warn("Unhandled update momentary function number: {} {}", fn, this.getClass().getName());
            return;
        }
        boolean old = FUNCTION_MOMENTARY_BOOLEAN_ARRAY[fn];
        FUNCTION_MOMENTARY_BOOLEAN_ARRAY[fn] = state;
        firePropertyChange(Throttle.getFunctionMomentaryString(fn), old, state);
    }

    /**
     * Send the message to set the state of functions F0, F1, F2, F3, F4.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup1() {
        log.error("sendFunctionGroup1 needs to be implemented if invoked");
    }

    /**
     * Send the message to set the state of functions F5, F6, F7, F8.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup2() {
        log.error("sendFunctionGroup2 needs to be implemented if invoked");
    }

    /**
     * Send the message to set the state of functions F9, F10, F11, F12.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup3() {
        log.error("sendFunctionGroup3 needs to be implemented if invoked");
    }

    /**
     * Send the message to set the state of functions F13, F14, F15, F16, F17,
     * F18, F19, F20.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup4() {
        DccLocoAddress a = (DccLocoAddress) getLocoAddress();
        byte[] result = jmri.NmraPacket.function13Through20Packet(
                a.getNumber(), a.isLongAddress(),
                getFunction(13), getFunction(14), getFunction(15), getFunction(16),
                getFunction(17), getFunction(18), getFunction(19), getFunction(20));

        //if the result returns as null, we should quit.
        if (result == null) {
            return;
        }
        CommandStation c;
        if ((adapterMemo != null) && (adapterMemo.get(jmri.CommandStation.class) != null)) {
            c = adapterMemo.get(jmri.CommandStation.class);
        } else {
            c = InstanceManager.getNullableDefault(CommandStation.class);
        }

        // send it 3 times
        if (c != null) {
            c.sendPacket(result, 3);
        } else {
            log.error("Can't send F13-F20 since no command station defined");
        }
    }

    /**
     * Send the message to set the state of functions F21, F22, F23, F24, F25,
     * F26, F27, F28.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup5() {
        DccLocoAddress a = (DccLocoAddress) getLocoAddress();
        byte[] result = jmri.NmraPacket.function21Through28Packet(
                a.getNumber(), a.isLongAddress(),
                getFunction(21), getFunction(22), getFunction(23), getFunction(24),
                getFunction(25), getFunction(26), getFunction(27), getFunction(28));
        //if the result returns as null, we should quit.
        if (result == null) {
            return;
        }
        CommandStation c;
        if ((adapterMemo != null) && (adapterMemo.get(jmri.CommandStation.class) != null)) {
            c = adapterMemo.get(jmri.CommandStation.class);
        } else {
            c = InstanceManager.getNullableDefault(CommandStation.class);
        }

        // send it 3 times
        if (c != null) {
            c.sendPacket(result, 3);
        } else {
            log.error("Can't send F21-F28 since no command station defined");
        }
    }

    /**
     * Send the message to set the state of functions F29 - F36.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup6() {
        log.error("sendFunctionGroup6 needs to be implemented if invoked");
    }

    /**
     * Send the message to set the state of functions F37 - F44.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup7() {
        log.error("sendFunctionGroup7 needs to be implemented if invoked");
    }

    /**
     * Send the message to set the state of functions F45 - F52.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup8() {
        log.error("sendFunctionGroup8 needs to be implemented if invoked");
    }

    /**
     * Send the message to set the state of functions F53 - F60.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup9() {
        log.error("sendFunctionGroup9 needs to be implemented if invoked");
    }

    /**
     * Send the message to set the state of functions F61 - F68.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroup10() {
        log.error("sendFunctionGroup10 needs to be implemented if invoked");
    }

    /**
     * Send the message to set the state of functions F69 and above.
     * <p>
     * This is used in the setFn implementations provided in this class, but a
     * real implementation needs to be provided.
     */
    protected void sendFunctionGroupRest() {
        log.error("sendFunctionGroupRest needs to be implemented if invoked");
    }

    /**
     * Sets Momentary Function and sends to layout.
     * {@inheritDoc}
     */
    @Override
    public void setFunctionMomentary(int momFuncNum, boolean state){
        if (momFuncNum < 0 || momFuncNum > FUNCTION_MOMENTARY_BOOLEAN_ARRAY.length-1) {
            log.warn("Unhandled set momentary function number: {} {}", momFuncNum, this.getClass().getName());
            return;
        }
        boolean old = FUNCTION_MOMENTARY_BOOLEAN_ARRAY[momFuncNum];
        FUNCTION_MOMENTARY_BOOLEAN_ARRAY[momFuncNum] = state;
        sendFunctionGroup(momFuncNum,true);
        firePropertyChange(Throttle.getFunctionMomentaryString(momFuncNum), old, state);
    }

    /**
     * Send the message to set the momentary state of functions F0, F1, F2, F3,
     * F4.
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup1() {
    }

    /**
     * Send the message to set the momentary state of functions F5, F6, F7, F8.
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup2() {
    }

    /**
     * Send the message to set the Momentary state of functions F9, F10, F11,
     * F12
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup3() {
    }

    /**
     * Send the message to set the Momentary state of functions F13, F14, F15,
     * F16, F17, F18, F19, F20
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup4() {
    }

    /**
     * Send the message to set the Momentary state of functions F21, F22, F23,
     * F24, F25, F26, F27, F28
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup5() {
    }

    /**
     * Send the message to set the Momentary state of functions F29 - F36
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup6() {
    }

    /**
     * Send the message to set the Momentary state of functions F37 - F44
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup7() {
    }

    /**
     * Send the message to set the Momentary state of functions F45 - 52
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup8() {
    }

    /**
     * Send the message to set the Momentary state of functions F53 - F60
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup9() {
    }

    /**
     * Send the message to set the Momentary state of functions F61 - F68
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroup10() {
    }

    /**
     * Send the message to set the Momentary state of functions F69 and above.
     * <p>
     * This is used in the setFnMomentary implementations provided in this
     * class, but a real implementation needs to be provided if the hardware
     * supports setting functions momentary.
     */
    protected void sendMomentaryFunctionGroupRest() {
    }

    /**
     * Set the speed step value. Default should be 128 speed step mode in most
     * cases.
     * <p>
     * Specific implementations should override this function.
     *
     * @param mode the current speed step mode
     */
    @Override
    public void setSpeedStepMode(SpeedStepMode mode) {
        log.debug("Speed Step Mode Change from:{} to:{}", speedStepMode, mode);
        firePropertyChange(SPEEDSTEPS, speedStepMode, speedStepMode = mode);
    }

    @Override
    public SpeedStepMode getSpeedStepMode() {
        return speedStepMode;
    }

    long durationRunning = 0;
    protected long start;

    /**
     * Processes updated speed from subclasses. Tracks total operating time for
     * the roster entry by starting the clock if speed is non-zero or stopping
     * the clock otherwise.
     *
     * @param speed the current speed
     */
    protected synchronized void record(float speed) {
        if (re == null) {
            return;
        }
        if (speed == 0) {
            stopClock();
        } else {
            startClock();
        }
    }

    protected synchronized void startClock() {
        if (start == 0) {
            start = System.currentTimeMillis();
        }
    }

    void stopClock() {
        if (start == 0) {
            return;
        }
        long stop = System.currentTimeMillis();
        //Set running duration in seconds
        durationRunning = durationRunning + ((stop - start) / 1000);
        start = 0;
    }

    protected synchronized void finishRecord() {
        if (re == null) {
            return;
        }
        stopClock();
        String currentDurationString = re.getAttribute(RosterEntry.ATTRIBUTE_OPERATING_DURATION);
        long currentDuration = 0;
        if (currentDurationString == null) {
            currentDurationString = "0";
            log.info("operating duration for {} starts as zero", getLocoAddress());
        }
        try {
            currentDuration = Long.parseLong(currentDurationString);
        } catch (NumberFormatException e) {
            log.warn("current stored duration is not a valid number \"{} \"", currentDurationString);
        }
        currentDuration = currentDuration + durationRunning;
        re.putAttribute(RosterEntry.ATTRIBUTE_OPERATING_DURATION, "" + currentDuration);
        re.putAttribute(RosterEntry.ATTRIBUTE_LAST_OPERATED, new StdDateFormat().format(new Date()));
        //Only store if the roster entry isn't open.
        if (!re.isOpen()) {
            re.store();
        } else {
            log.warn("Roster Entry {} running time not saved as entry is already open for editing", re.getId());
        }
        re = null;
    }

    @GuardedBy("this")
    BasicRosterEntry re = null;

    @Override
    public synchronized void setRosterEntry(BasicRosterEntry re) {
        this.re = re;
    }

    @Override
    public synchronized BasicRosterEntry getRosterEntry() {
        return re;
    }

    /**
     * Get an integer speed for the given raw speed value. This is a convenience
     * method that calls {@link #intSpeed(float, int)} with a maxStep of 127.
     *
     * @param speed the speed as a percentage of maximum possible speed;
     *              negative values indicate a need for an emergency stop
     * @return an integer in the range 0-127
     */
    protected int intSpeed(float speed) {
        return intSpeed(speed, 127);
    }

    /**
     * Get an integer speed for the given raw speed value.
     *
     * @param speed the speed as a percentage of maximum possible speed;
     *              negative values indicate a need for an emergency stop
     * @param steps number of possible speeds; values less than 2 will cause
     *              errors
     * @return an integer in the range 0-steps
     */
    protected static int intSpeed(float speed, int steps) {
        // test that speed is < 0 for emergency stop since calculation of
        // value returns 0 for some values of -1 < rawSpeed < 0
        if (speed < 0) {
            return 1; // emergency stop
        }

        // Stretch speed input to full output range
        // Since Emergency Stop (estop) is speed 1, subtract 1 from steps
        speed *= (steps - 1);
        // convert to integer by rounding
        int value = Math.round(speed);

        // Only return stop if value is actually 0, jump to first speed
        // step for small positive inputs.
        // speeds (at this point) larger than 0.5f are already handled
        // by the rounding above.
        if (speed > 0.0f && speed <= 0.5f) {
            value = 1;
        }

        if (value < 0) {
            // if we get here, something is wrong and needs to be reported.
            Exception ex = new Exception("Please send logs to the JMRI developers.");
            log.error("Error calculating speed.", ex);
            return 1;  // return estop anyway
        } else if (value >= steps) {
            return steps; // maximum possible speed
        } else if (value > 0) {
            return value + 1; // add 1 to the value to avoid the estop
        } else {
            return 0; // non-emergency stop
        }
    }

    private final List<SpeedSentListener> speedSentListeners = new CopyOnWriteArrayList<>();

    /**
     * {@inheritDoc}
     */
    @Override
    public void addSpeedSentListener(@Nonnull SpeedSentListener listener) {
        speedSentListeners.add(listener);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void removeSpeedSentListener(@Nonnull SpeedSentListener listener) {
        speedSentListeners.remove(listener);
    }

    /**
     * Is anything listening for speed or direction commands being sent? A
     * Throttle that reports them can skip asking its connection when not.
     *
     * @return true if there is a {@link jmri.Throttle.SpeedSentListener}
     * @since 5.19.1
     */
    protected boolean hasSpeedSentListeners() {
        return !speedSentListeners.isEmpty();
    }

    /**
     * Tell the {@link jmri.Throttle.SpeedSentListener}s that a speed or
     * direction command has been sent. For a Throttle that
     * {@link #reportsSpeedSent() reports} it, when its connection has
     * written the command. One that throws is logged and does not stop the
     * others.
     *
     * @param speed     the speed the command set, -1 for an emergency stop
     * @param forward   the direction the command set
     * @param timeNanos when the command was written to the connection, on the
     *                  {@link System#nanoTime()} scale
     * @since 5.19.1
     */
    protected void fireSpeedSent(float speed, boolean forward, long timeNanos) {
        for (SpeedSentListener l : speedSentListeners) {
            try {
                l.speedSent(this, speed, forward, timeNanos);
            } catch (RuntimeException e) {
                log.error("Speed sent listener of throttle {} failed", getLocoAddress(), e);
            }
        }
    }

    // initialize logging
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AbstractThrottle.class);

}
