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

}
