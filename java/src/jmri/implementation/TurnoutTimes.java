package jmri.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.Manager;
import jmri.NamedBean;
import jmri.Turnout;
import jmri.TurnoutManager;

/**
 * When each turnout last really moved, so that train tracking can judge
 * which way a train could have gone as the turnouts lay when it got there,
 * not as they lie when the event is handled. Dispatcher often sets the
 * points for the next train as soon as one has passed, before its Block
 * change has been handled.
 * <p>
 * For each turnout only its last change of position is kept: the position
 * before and after, when the change started (the command was given, or seen
 * on the layout) and when it ended (feedback, or, for a turnout with no
 * feedback, the start plus {@link #NO_FEEDBACK_TRAVEL_NANOS}). Between them
 * the turnout is moving, and may be in either position. Only the last
 * change is kept, so an event earlier than {@link #LOOK_BACK_NANOS} is
 * judged as the turnouts lie now.
 * <p>
 * Times are on the {@link System#nanoTime()} scale, as sensor reports are.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class TurnoutTimes {

    /**
     * How long a turnout with no feedback is taken to be moving after it is
     * commanded: long enough for a slow-motion drive (servo or motor) to
     * finish, so either position counts while it may still be moving.
     */
    static final long NO_FEEDBACK_TRAVEL_NANOS = 2_000_000_000L;

    /**
     * How far back an event can be judged from the turnouts' last changes:
     * events are handled well within this, and an older one could predate
     * an earlier change that is no longer kept.
     */
    static final long LOOK_BACK_NANOS = 10_000_000_000L;

    /** {@link #stateAt} for a turnout that was moving, so may have been in either position. */
    static final int MOVING = -1;

    /** {@link #stateAt} for a turnout whose state then is taken to be its state now. */
    static final int AS_NOW = -2;

    private static final class Change {

        final int before;
        final int after;
        final long start;
        long end;

        Change(int before, int after, long start, long end) {
            this.before = before;
            this.after = after;
            this.start = start;
            this.end = end;
        }
    }

    private final LongSupplier clock;
    private final Map<Turnout, Change> changes = new HashMap<>();
    private final Map<Turnout, Integer> settled = new HashMap<>();
    private final PropertyChangeListener turnoutListener = this::turnoutChanged;
    private final PropertyChangeListener managerListener = this::managerChanged;
    private TurnoutManager manager;

    /**
     * Follow every turnout of the default TurnoutManager, now and as they
     * are added.
     */
    TurnoutTimes() {
        this(System::nanoTime);
    }

    TurnoutTimes(@Nonnull LongSupplier clock) {
        this.clock = clock;
        manager = InstanceManager.getNullableDefault(TurnoutManager.class);
        if (manager != null) {
            manager.addPropertyChangeListener(Manager.PROPERTY_BEANS, managerListener);
            for (Turnout t : manager.getNamedBeanSet()) {
                follow(t);
            }
        }
    }

    void dispose() {
        if (manager != null) {
            manager.removePropertyChangeListener(Manager.PROPERTY_BEANS, managerListener);
        }
        for (Turnout t : settled.keySet()) {
            t.removePropertyChangeListener(turnoutListener);
        }
        settled.clear();
        changes.clear();
    }

    private void follow(Turnout t) {
        if (!settled.containsKey(t)) {
            settled.put(t, t.getKnownState());
            t.addPropertyChangeListener(turnoutListener);
        }
    }

    private void managerChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof Turnout) {
            follow((Turnout) e.getNewValue());
        } else if (e.getOldValue() instanceof Turnout) {
            Turnout t = (Turnout) e.getOldValue();
            t.removePropertyChangeListener(turnoutListener);
            settled.remove(t);
            changes.remove(t);
        } else if (manager != null) {
            // a list changed as a whole, as while a panel file loads
            for (Turnout t : manager.getNamedBeanSet()) {
                follow(t);
            }
        }
    }

    private void turnoutChanged(PropertyChangeEvent e) {
        if (!(e.getSource() instanceof Turnout) || !(e.getNewValue() instanceof Integer)) {
            return;
        }
        Turnout t = (Turnout) e.getSource();
        int state = (Integer) e.getNewValue();
        long now = clock.getAsLong();
        Change last = changes.get(t);
        if (Turnout.PROPERTY_COMMANDED_STATE.equals(e.getPropertyName())) {
            if (!isPosition(state)) {
                return;
            }
            int before = last == null ? settled.getOrDefault(t, NamedBean.UNKNOWN) : last.after;
            if (before == state && (last == null || last.end <= now)) {
                return; // already there: nothing moves
            }
            changes.put(t, new Change(before, state, now,
                    t.getFeedbackMode() == Turnout.DIRECT ? now + NO_FEEDBACK_TRAVEL_NANOS : Long.MAX_VALUE));
        } else if (NamedBean.PROPERTY_KNOWN_STATE.equals(e.getPropertyName())) {
            if (!isPosition(state)) {
                return; // moving, or not known: the change, if any, has not ended
            }
            settled.put(t, state);
            if (last != null && last.after == state) {
                if (last.end == Long.MAX_VALUE) {
                    last.end = now; // the feedback says it got there
                }
            } else {
                // moved with no command JMRI saw, as by hand, seen by its feedback
                changes.put(t, new Change(last == null ? NamedBean.UNKNOWN : last.after, state, now, now));
            }
        }
    }

    private static boolean isPosition(int state) {
        return state == Turnout.CLOSED || state == Turnout.THROWN;
    }

    /**
     * Where a bean was at a time.
     *
     * @param bean      a bean a path depends on, usually a turnout
     * @param timeNanos the time, on the {@link System#nanoTime()} scale
     * @return the turnout's position then, {@link #MOVING} if it may then
     *         have been in either, or {@link #AS_NOW} if it is not a turnout
     *         followed here, has not moved since, or the time is too long
     *         ago, or not yet, to judge
     */
    int stateAt(@CheckForNull NamedBean bean, long timeNanos) {
        if (!(bean instanceof Turnout)) {
            return AS_NOW;
        }
        Change c = changes.get(bean);
        long now = clock.getAsLong();
        if (c == null || timeNanos > now || now - timeNanos > LOOK_BACK_NANOS) {
            return AS_NOW;
        }
        if (timeNanos < c.start) {
            return c.before;
        }
        return timeNanos < c.end ? MOVING : AS_NOW;
    }

    /**
     * Where a turnout that may still have been moving at a time was going, if
     * it began to move long enough before.
     *
     * @param bean       a bean a path depends on, usually a turnout
     * @param timeNanos  the time, on the {@link System#nanoTime()} scale
     * @param sinceNanos how long before the time it must have begun to move
     * @return the position it was moving to, or null if it wasn't moving then,
     *         or began to later than that
     */
    @CheckForNull
    Integer movedTo(@CheckForNull NamedBean bean, long timeNanos, long sinceNanos) {
        if (stateAt(bean, timeNanos) != MOVING) {
            return null;
        }
        Change c = changes.get(bean);
        return timeNanos - c.start >= sinceNanos ? c.after : null;
    }
}
