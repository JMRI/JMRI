package jmri;

import javax.annotation.Nonnull;

/**
 * Something that sees the speed and direction commanded for locos, by loco
 * address, as they change, and when a loco address is released.
 * <p>
 * It reports what was commanded, not what the loco does: a decoder's momentum
 * and the loco's speed for each setting are the roster's business. It is
 * keyed by loco address, not by throttle or session, so that whoever follows
 * a loco can follow it when one throttle releases it and another takes it.
 * <p>
 * Every throttle manager derived from
 * {@link jmri.jmrix.AbstractThrottleManager} is a source for the throttles
 * JMRI holds: its own throttle windows, Dispatcher, Warrants, scripts, and the
 * WiThrottle and JSON servers' clients. A connection whose throttles' commands
 * can be seen on its bus may add a source for the commands of throttles JMRI
 * doesn't hold.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
public interface LocoSpeedSource {

    /**
     * Told of each change of a loco address's commanded speed or direction,
     * and when the address is released.
     * <p>
     * A listener is told on the thread that made the change, which may be any
     * thread, so it should hand the work on rather than do it there. It must
     * not throw: a source catches and logs anything thrown, and goes on to
     * tell its other listeners.
     */
    interface Listener {

        /**
         * The speed or direction commanded for a loco address has changed.
         *
         * @param address   the loco address
         * @param speed     the speed setting sent, 0 to 1, or less than 0
         *                  for an emergency stop: what the loco was told,
         *                  rounded to its speed steps as its throttle sends
         *                  it (see {@link SpeedStepMode#quantise(float)}),
         *                  not the setting a throttle was asked for
         * @param forward   true if the direction is forward
         * @param timeNanos when the source was told of the change, on the
         *                  {@link System#nanoTime()} scale
         */
        void speedCommanded(@Nonnull LocoAddress address, float speed, boolean forward, long timeNanos);

        /**
         * A loco address has been released: the source no longer has a
         * throttle or session for it, and will not report it until one is
         * made again. The loco may still be moving, at the last speed
         * commanded.
         *
         * @param address   the loco address
         * @param timeNanos when it was released, on the {@link System#nanoTime()}
         *                  scale
         */
        void released(@Nonnull LocoAddress address, long timeNanos);

        /**
         * A function of a loco address has been turned on or off. Functions
         * can change how a loco moves (momentum off, a brake, shunting at
         * half speed, holding its speed), so whoever follows a loco may need
         * them. Does nothing unless a listener wants functions.
         *
         * @param address   the loco address
         * @param function  the function number, 0 or more
         * @param on        true if it is now on
         * @param timeNanos when the source was told of the change, on the
         *                  {@link System#nanoTime()} scale
         * @since 5.19.3
         */
        default void functionChanged(@Nonnull LocoAddress address, int function, boolean on, long timeNanos) {
        }
    }

    /**
     * Add a listener. Adding one already added does nothing.
     *
     * @param listener the listener
     */
    void addLocoSpeedListener(@Nonnull Listener listener);

    /**
     * Remove a listener. Removing one not added does nothing.
     *
     * @param listener the listener
     */
    void removeLocoSpeedListener(@Nonnull Listener listener);

    /**
     * Tell a listener the speed and direction now in force for a loco
     * address, as its last command left them, with the time now; nothing if
     * this source has no throttle or session for it. For a listener that
     * starts following a loco that may already be running, as it is
     * otherwise told only of changes. Does nothing by default.
     *
     * @param address  the loco address
     * @param listener the listener to tell
     * @since 5.19.3
     */
    default void reportSpeedNow(@Nonnull LocoAddress address, @Nonnull Listener listener) {
    }

    /**
     * Whether this source sees every command to a loco, whichever cab sends
     * it, so that once a loco has been released nothing can move it without
     * this source reporting it. A source for the throttles JMRI holds sees
     * only those, unless there are no others; a source for the commands
     * crossing a command station's bus sees every cab on that bus.
     *
     * @param address the loco address
     * @return true if every command to that loco is seen; false by default
     * @since 5.19.2
     */
    default boolean hearsEveryCab(@Nonnull LocoAddress address) {
        return false;
    }
}
