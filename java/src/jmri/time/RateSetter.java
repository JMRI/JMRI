package jmri.time;

/**
 * Set the rate of the time provider.
 * <p>
 * A time provider that hands out a RateSetter from {@link TimeProvider#getRate()}
 * should catch up its time before the rate changes, so the clock doesn't jump.
 * A rate object on its own has no event to fire, so its two setters do the same.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface RateSetter {

    /**
     * Can the rate be set?
     * @return true if the rate can be set, false otherwise
     */
    boolean canSetRate();

    /**
     * Set the rate of the time provider and fire the rate event.
     * @param rate the rate
     * @throws UnsupportedOperationException if the rate couldn't be set
     */
    void setRate(double rate) throws UnsupportedOperationException;

    /**
     * Set the rate of the time provider without firing the rate event.
     * Only intended for internal use in the {@code jmri.time.**} packages.
     * @param rate the rate
     * @throws UnsupportedOperationException if the rate couldn't be set
     */
    void setRateInternal(double rate) throws UnsupportedOperationException;

}
