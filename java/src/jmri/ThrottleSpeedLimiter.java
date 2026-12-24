package jmri;

import javax.annotation.Nonnull;

/**
 * A limit on the speed that throttles may command for a locomotive.
 * <p>
 * When one is registered as the default in the {@link InstanceManager}, every
 * throttle built on {@link jmri.jmrix.AbstractThrottle} asks it for the
 * locomotive's limit before it sends a speed command to the layout, and sends
 * no more than that limit. A stop or emergency stop is always sent unchanged.
 * When none is registered, which is the case unless something registers one,
 * speed commands are sent exactly as they are set.
 * <p>
 * Throttles call {@link #getSpeedLimit(LocoAddress)} on the thread that sets
 * the speed, which may be any thread, often while holding the throttle's own
 * lock. An implementation must therefore be thread safe, must return quickly,
 * and must not call back into a throttle.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public interface ThrottleSpeedLimiter {

    /**
     * The highest speed a throttle may command for a locomotive.
     *
     * @param address the locomotive's address
     * @return the limit, from 0 (stopped) to 1 (full speed); 1 or more, or
     *         {@link Float#NaN}, for no limit
     */
    float getSpeedLimit(@Nonnull LocoAddress address);

    /**
     * The highest speed a throttle may command for a locomotive going one
     * way. A limit can hold a locomotive back from going one way only, such
     * as towards track another train holds, and leave it free to back away.
     * Throttles built on {@link jmri.jmrix.AbstractThrottle} ask this, with
     * their direction, on the same terms as {@link #getSpeedLimit(LocoAddress)}.
     * <p>
     * This default gives the locomotive's limit whichever way it goes.
     *
     * @param address the locomotive's address
     * @param forward true for the throttle's forward direction
     * @return the limit, as {@link #getSpeedLimit(LocoAddress)} returns it
     * @since 5.19.3
     */
    default float getSpeedLimit(@Nonnull LocoAddress address, boolean forward) {
        return getSpeedLimit(address);
    }

}
