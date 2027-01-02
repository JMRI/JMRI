package jmri.time.rate;

import jmri.time.RateSetter;

/**
 * A rate of integer values.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public class ChangeableIntegerRate extends IntegerRate implements RateSetter {

    public ChangeableIntegerRate(int rate) {
        super(rate);
    }

    /** {@inheritDoc} */
    @Override
    public boolean canSetRate() {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public void setRate(double rate) throws IllegalStateException {
        // a rate on its own has no event to fire
        setRateInternal(rate);
    }

    /** {@inheritDoc} */
    @Override
    public void setRateInternal(double rate) throws IllegalStateException {
        this._rate = (int) Math.round(rate);
    }

    /**
     * Set the rate of the clock.
     * @param rate the rate.
     * @throws IllegalStateException if canSetRate() returns false
     */
    public void setRate(int rate) throws IllegalStateException {
        this._rate = rate;
    }

}
