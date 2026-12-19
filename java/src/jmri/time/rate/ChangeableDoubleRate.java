package jmri.time.rate;

import jmri.time.RateSetter;

/**
 * A changeable rate of double values.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public class ChangeableDoubleRate extends DoubleRate implements RateSetter {

    public ChangeableDoubleRate(double rate) {
        super(rate);
    }

    /** {@inheritDoc} */
    @Override
    public boolean canSetRate() {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public void setRate(double rate) {
        // a rate on its own has no event to fire
        setRateInternal(rate);
    }

    /** {@inheritDoc} */
    @Override
    public void setRateInternal(double rate) {
        this._rate = rate;
    }

}
