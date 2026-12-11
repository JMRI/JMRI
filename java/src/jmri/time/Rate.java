package jmri.time;

import jmri.InvokeOnGuiThread;

/**
 * The rate.
 *
 * <p>
 * Use it on the GUI thread, as with SimpleTimebase; see
 * <a href="https://www.jmri.org/help/en/html/doc/Technical/Threads.shtml">JMRI threading</a>.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface Rate {

    /**
     * Get the rate.
     * @return the rate
     */
    @InvokeOnGuiThread
    double getRate();

    /**
     * Return the rate as a formatted string.
     *
     * @return the rate as a string
     */
    @InvokeOnGuiThread
    String getRateString();

    /**
     * Get the lowest rate this clock accepts.
     * @return the lowest rate; the default is the same as SimpleTimebase
     */
    @InvokeOnGuiThread
    default double getMinimumRate() {
        return 0.1;
    }

    /**
     * Get the highest rate this clock accepts.
     * @return the highest rate; the default is the same as SimpleTimebase
     */
    @InvokeOnGuiThread
    default double getMaximumRate() {
        return 100;
    }

    /**
     * Check a rate against this clock's limits.
     * @param rate the rate to check
     * @return true if the rate is from getMinimumRate() to getMaximumRate()
     */
    @InvokeOnGuiThread
    default boolean isRateInRange(double rate) {
        // written this way so NaN is out of range too
        return rate >= getMinimumRate() && rate <= getMaximumRate();
    }

}
