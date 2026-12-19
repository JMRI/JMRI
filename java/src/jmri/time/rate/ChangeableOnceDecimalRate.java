package jmri.time.rate;

import jmri.time.RateSetter;

/**
 * A rate of integer values.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public class ChangeableOnceDecimalRate extends OnceDecimalRate
        implements RateSetter {

    public ChangeableOnceDecimalRate(int rateTimesTen) {
        super(rateTimesTen);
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
        this._rateTimesTen = (int) Math.round(rate * 10);
    }

    /**
     * Set the rate of the clock.
     * @param rateTimesTen the rate times ten. If this number is 23, the rate is 2.3
     * @throws IllegalStateException if canSetRate() returns false
     */
    public void setRate(int rateTimesTen) throws IllegalStateException {
        this._rateTimesTen = rateTimesTen;
    }

}
