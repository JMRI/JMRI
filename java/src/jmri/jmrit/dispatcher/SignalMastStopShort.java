package jmri.jmrit.dispatcher;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.SignalMast;

/**
 * How far short of a Signal Mast a train run by Dispatcher stops when the
 * mast shows Stop. It is kept as a property of the mast, in millimetres, and
 * is set in the Signal Mast table.
 * <p>
 * A mast without it is stopped at as before. With it, a train that has a
 * speed profile and is stopping for the mast stops by distance this far short
 * of the mast, or at the Section's stop point if that is nearer.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class SignalMastStopShort {

    /** Key of the Signal Mast property holding the distance, in millimetres. */
    public static final String PROPERTY = "StopShortByMm"; // NOI18N

    private SignalMastStopShort() {
    }

    /**
     * @param mast the Signal Mast
     * @return how far short of the mast to stop, in millimetres, or null if
     *         the mast has no such setting or it is not a distance of 0 or more
     */
    @CheckForNull
    public static Float get(@Nonnull SignalMast mast) {
        Object value = mast.getProperty(PROPERTY);
        if (value == null) {
            return null;
        }
        try {
            float mm = Float.parseFloat(value.toString());
            return (mm >= 0.0f && !Float.isInfinite(mm)) ? mm : null;
        } catch (NumberFormatException ex) {
            log.warn("Signal Mast {} has {} \"{}\", which is not a distance; it is not used",
                    mast.getDisplayName(), PROPERTY, value);
            return null;
        }
    }

    /**
     * @param mast the Signal Mast
     * @param mm   how far short of the mast to stop, in millimetres; null to
     *             stop at the mast as before
     */
    public static void set(@Nonnull SignalMast mast, @CheckForNull Float mm) {
        if (mm == null) {
            mast.removeProperty(PROPERTY);
        } else {
            mast.setProperty(PROPERTY, Float.toString(Math.max(0.0f, mm)));
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SignalMastStopShort.class);

}
