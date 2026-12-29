package jmri.jmrit.dispatcher;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.function.LongSupplier;

import jmri.DccThrottle;
import jmri.Throttle;
import jmri.jmrit.roster.RosterSpeedProfile;

/**
 * Follows a loco's decoder through the speeds its throttle is sent, to say
 * what speed setting the decoder is at now. With momentum that is not the
 * setting last sent: a loco sent a lower speed goes on slowing to it for a
 * time, and one sent a higher speed goes on speeding up
 * ({@link RosterSpeedProfile#getDecoderSettingAfter}). A plan made for a
 * loco that is still changing speed has to start from the speed it is at.
 * <p>
 * It listens to the throttle from when it is made until {@link #dispose()}.
 * It has its own lock, and calls nothing that takes another while holding
 * it: speeds are sent by threads that hold other locks.
 *
 * @since 5.19.4
 */
final class DecoderFollower implements PropertyChangeListener {

    private final DccThrottle throttle;
    private final RosterSpeedProfile profile;
    private final LongSupplier nanoTime;
    // the setting the decoder was taken to be at, when that was worked out, and the setting it had been sent by then
    private float setting;
    private float sent;
    private long atNanos;

    /**
     * Follow a throttle's decoder from now on. It is taken to be at the
     * speed the throttle is set to as this begins.
     *
     * @param throttle the loco's throttle
     * @param profile  the loco's speed profile, which has its decoder's
     *                 momentum
     */
    DecoderFollower(DccThrottle throttle, RosterSpeedProfile profile) {
        this(throttle, profile, System::nanoTime);
    }

    /**
     * As {@link #DecoderFollower(DccThrottle, RosterSpeedProfile)}, by a
     * clock of the caller's.
     *
     * @param throttle the loco's throttle
     * @param profile  the loco's speed profile
     * @param nanoTime the time, in nanoseconds, as {@link System#nanoTime()}
     */
    DecoderFollower(DccThrottle throttle, RosterSpeedProfile profile, LongSupplier nanoTime) {
        this.throttle = throttle;
        this.profile = profile;
        this.nanoTime = nanoTime;
        sent = Math.max(0.0f, throttle.getSpeedSetting());
        setting = sent;
        atNanos = nanoTime.getAsLong();
        throttle.addPropertyChangeListener(this);
    }

    /**
     * @return the speed setting the decoder is taken to be at now, 0 to 1
     */
    synchronized float getSetting() {
        follow();
        return setting;
    }

    /**
     * Stop listening to the throttle.
     */
    void dispose() {
        throttle.removePropertyChangeListener(this);
    }

    @Override
    public synchronized void propertyChange(PropertyChangeEvent e) {
        if (!Throttle.SPEEDSETTING.equals(e.getPropertyName()) || !(e.getNewValue() instanceof Float)) {
            return;
        }
        follow();
        float now = (Float) e.getNewValue();
        if (now < 0.0f) {
            // an emergency stop: the decoder stops the loco without its momentum
            setting = 0.0f;
            sent = 0.0f;
        } else {
            sent = now;
        }
    }

    /** Bring the setting the decoder is taken to be at up to now. */
    private void follow() {
        long now = nanoTime.getAsLong();
        float seconds = (now - atNanos) / 1.0e9f;
        if (seconds > 0.0f) {
            setting = profile.getDecoderSettingAfter(throttle, setting, sent, seconds);
            atNanos = now;
        }
    }
}
