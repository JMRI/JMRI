package jmri.jmrix;

import java.beans.PropertyChangeEvent;
import java.util.HashMap;
import java.util.Objects;
import java.util.LinkedHashMap;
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
 * to it, and one whose limit is lifted goes back to the speed asked for. A stop
 * or emergency stop is never changed.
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

        Limit(float speed, String reason) {
            this.speed = speed;
            this.reason = reason;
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
        float clamped = Math.max(0.0f, Math.min(1.0f, speed));
        boolean changed;
        boolean shown;
        synchronized (this) {
            Limit was = lowest(address);
            Map<Object, Limit> byHolder = limits.computeIfAbsent(address, a -> new LinkedHashMap<>());
            Limit before = byHolder.put(holder, new Limit(clamped, reason));
            changed = before == null || Float.compare(before.speed, clamped) != 0;
            shown = !same(was, lowest(address));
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
            Limit was = lowest(address);
            Map<Object, Limit> byHolder = limits.get(address);
            changed = byHolder != null && byHolder.remove(holder) != null;
            if (byHolder != null && byHolder.isEmpty()) {
                limits.remove(address);
            }
            shown = !same(was, lowest(address));
        }
        if (changed) {
            AbstractThrottle.reapplySpeedLimits(address);
        }
        if (shown) {
            firePropertyChange(new PropertyChangeEvent(this, PROPERTY_LIMIT, null, address));
        }
    }

    /**
     * Whether two limits would be shown the same: the same speed and reason.
     */
    private static boolean same(@CheckForNull Limit a, @CheckForNull Limit b) {
        if (a == null || b == null) {
            return a == b;
        }
        return Float.compare(a.speed, b.speed) == 0 && Objects.equals(a.reason, b.reason);
    }

    /**
     * {@inheritDoc}
     * <p>
     * The lowest limit any holder has set on the locomotive.
     */
    @Override
    public synchronized float getSpeedLimit(@Nonnull LocoAddress address) {
        Limit lowest = lowest(address);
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
        Limit lowest = lowest(address);
        return lowest == null ? null : lowest.reason;
    }

    @CheckForNull
    private Limit lowest(LocoAddress address) {
        Map<Object, Limit> byHolder = limits.get(address);
        Limit lowest = null;
        if (byHolder != null) {
            for (Limit l : byHolder.values()) {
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
