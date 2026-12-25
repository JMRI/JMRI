package jmri.jmrix;

import java.beans.PropertyChangeEvent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.LocoAddress;
import jmri.ThrottleSpeedLimiter;

/**
 * Speed limits on locomotives, set by any number of holders: each holder, such
 * as a train kept off track another train holds, sets its own limit on a
 * locomotive, with a reason, and the lowest of them is the locomotive's limit.
 * <p>
 * It registers itself as the {@link ThrottleSpeedLimiter} when the first limit
 * is set, so every throttle built on {@link AbstractThrottle} (JMRI's throttle
 * windows, WiThrottle and Engine Driver, scripts) sends no more than the limit.
 * When a limit is set or lifted, the locomotive's throttles send their speed
 * again at once, so a locomotive already running above a new limit is slowed
 * to it, and one whose limit is lifted or raised is taken back up to the speed
 * asked for in steps, full speed in 10 seconds, not in one jump. The speed
 * asked for is the last one, whether of the throttle or of another cab whose
 * command the layout has reported. A stop or emergency stop is never changed.
 * <p>
 * A limit can apply to one direction only, so that a locomotive held back from
 * going one way, such as towards track another train holds, can still be
 * driven the other way: {@link #setLimit(Object, LocoAddress, float, String, Boolean)}.
 * A throttle applies the limits for the direction it is set to, and applies
 * them again when its direction is changed.
 * <p>
 * When a locomotive's limit or its reason changes, a {@link #PROPERTY_LIMIT}
 * property change is fired, its new value the locomotive's address, so a
 * throttle window can show the limit and why. Listeners are told on the thread
 * that set or lifted the limit, after the throttles have sent their speed
 * again.
 * <p>
 * Thread safe: a throttle asks for a limit on whatever thread sets its speed.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public class ThrottleSpeedLimits extends jmri.beans.PropertyChangeSupport
        implements ThrottleSpeedLimiter, InstanceManagerAutoDefault {

    /**
     * The property fired when a locomotive's limit or its reason changes; the
     * event's new value is the locomotive's {@link LocoAddress}.
     */
    public static final String PROPERTY_LIMIT = "speedLimit"; // NOI18N

    private static final class Limit {
        final float speed;
        final String reason;
        final Boolean forward; // the throttle direction it applies to; null for both

        Limit(float speed, String reason, Boolean forward) {
            this.speed = speed;
            this.reason = reason;
            this.forward = forward;
        }

        boolean appliesTo(@CheckForNull Boolean direction) {
            return forward == null || direction == null || forward.equals(direction);
        }
    }

    // by locomotive, then by holder, in the order the holders first set one
    private final Map<LocoAddress, Map<Object, Limit>> limits = new HashMap<>();

    /**
     * Set a holder's limit on a locomotive, replacing any it set before.
     *
     * @param holder  what sets the limit; the same object clears it
     * @param address the locomotive
     * @param speed   the highest speed allowed, from 0 to 1
     * @param reason  why, as the user is to be told
     */
    public void setLimit(@Nonnull Object holder, @Nonnull LocoAddress address, float speed, @Nonnull String reason) {
        setLimit(holder, address, speed, reason, null);
    }

    /**
     * Set a holder's limit on a locomotive going one way, replacing any it
     * set before: it is held back going that way, and free going the other.
     *
     * @param holder  what sets the limit; the same object clears it
     * @param address the locomotive
     * @param speed   the highest speed allowed, from 0 to 1
     * @param reason  why, as the user is to be told
     * @param forward the throttle direction the limit applies to: true for
     *                forward, false for reverse, null for both
     * @since 5.19.3
     */
    public void setLimit(@Nonnull Object holder, @Nonnull LocoAddress address, float speed, @Nonnull String reason,
            @CheckForNull Boolean forward) {
        float clamped = Math.max(0.0f, Math.min(1.0f, speed));
        boolean changed;
        boolean shown;
        synchronized (this) {
            List<Limit> was = lowestEachWay(address);
            Map<Object, Limit> byHolder = limits.computeIfAbsent(address, a -> new LinkedHashMap<>());
            Limit before = byHolder.put(holder, new Limit(clamped, reason, forward));
            changed = before == null || Float.compare(before.speed, clamped) != 0
                    || !Objects.equals(before.forward, forward);
            shown = !sameEachWay(was, lowestEachWay(address));
        }
        register();
        if (changed) {
            AbstractThrottle.reapplySpeedLimits(address);
        }
        if (shown) {
            firePropertyChange(new PropertyChangeEvent(this, PROPERTY_LIMIT, null, address));
        }
    }

    /**
     * Lift a holder's limit on a locomotive. Nothing happens if it set none.
     *
     * @param holder  what set the limit
     * @param address the locomotive
     */
    public void clearLimit(@Nonnull Object holder, @Nonnull LocoAddress address) {
        boolean changed;
        boolean shown;
        synchronized (this) {
            List<Limit> was = lowestEachWay(address);
            Map<Object, Limit> byHolder = limits.get(address);
            changed = byHolder != null && byHolder.remove(holder) != null;
            if (byHolder != null && byHolder.isEmpty()) {
                limits.remove(address);
            }
            shown = !sameEachWay(was, lowestEachWay(address));
        }
        if (changed) {
            AbstractThrottle.reapplySpeedLimits(address);
        }
        if (shown) {
            firePropertyChange(new PropertyChangeEvent(this, PROPERTY_LIMIT, null, address));
        }
    }

    /** The limits on a locomotive: either way, forward, and reverse; null where there is none. */
    private List<Limit> lowestEachWay(LocoAddress address) {
        return Arrays.asList(lowest(address, null), lowest(address, true), lowest(address, false));
    }

    private static boolean sameEachWay(List<Limit> a, List<Limit> b) {
        for (int i = 0; i < a.size(); i++) {
            if (!same(a.get(i), b.get(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether two limits would be shown the same: the same speed and reason.
     */
    private static boolean same(@CheckForNull Limit a, @CheckForNull Limit b) {
        if (a == null || b == null) {
            return a == b;
        }
        return Float.compare(a.speed, b.speed) == 0 && Objects.equals(a.reason, b.reason)
                && Objects.equals(a.forward, b.forward);
    }

    /**
     * {@inheritDoc}
     * <p>
     * The lowest limit any holder has set on the locomotive, either way.
     */
    @Override
    public synchronized float getSpeedLimit(@Nonnull LocoAddress address) {
        Limit lowest = lowest(address, null);
        return lowest == null ? Float.NaN : lowest.speed;
    }

    /**
     * {@inheritDoc}
     * <p>
     * The lowest limit any holder has set on the locomotive for that way or
     * for both.
     */
    @Override
    public synchronized float getSpeedLimit(@Nonnull LocoAddress address, boolean forward) {
        Limit lowest = lowest(address, forward);
        return lowest == null ? Float.NaN : lowest.speed;
    }

    /**
     * Why a locomotive is limited: the reason given with its lowest limit.
     *
     * @param address the locomotive
     * @return the reason, or null if it is not limited
     */
    @CheckForNull
    public synchronized String getReason(@Nonnull LocoAddress address) {
        Limit lowest = lowest(address, null);
        return lowest == null ? null : lowest.reason;
    }

    /**
     * Why a locomotive going one way is limited: the reason given with its
     * lowest limit for that way or for both.
     *
     * @param address the locomotive
     * @param forward true for the throttle's forward direction
     * @return the reason, or null if it is not limited going that way
     * @since 5.19.3
     */
    @CheckForNull
    public synchronized String getReason(@Nonnull LocoAddress address, boolean forward) {
        Limit lowest = lowest(address, forward);
        return lowest == null ? null : lowest.reason;
    }

    /**
     * The lowest limit on a locomotive that applies to a direction.
     *
     * @param direction true or false for the throttle's forward or reverse
     *                  direction; null for any limit, whichever way
     */
    @CheckForNull
    private Limit lowest(LocoAddress address, @CheckForNull Boolean direction) {
        Map<Object, Limit> byHolder = limits.get(address);
        Limit lowest = null;
        if (byHolder != null) {
            for (Limit l : byHolder.values()) {
                if (!l.appliesTo(direction)) {
                    continue;
                }
                if (lowest == null || l.speed < lowest.speed) {
                    lowest = l;
                }
            }
        }
        return lowest;
    }

    private void register() {
        ThrottleSpeedLimiter current = InstanceManager.getNullableDefault(ThrottleSpeedLimiter.class);
        if (current == null) {
            InstanceManager.setDefault(ThrottleSpeedLimiter.class, this);
        } else if (current != this) {
            log.warn("Another speed limiter is registered, so these speed limits are not applied: {}", current);
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ThrottleSpeedLimits.class);

}
