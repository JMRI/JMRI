package jmri.time;

import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import jmri.time.implementation.AbstractTimeProvider;
import jmri.time.rate.ChangeableDoubleRate;

/**
 * A test clock like the LCC fast clock, to make sure that the interfaces fit.
 * It has a full date. The rate has quarter steps, from -512 to 511.75.
 * A change does not occur immediately. It occurs when the network replies,
 * which a test does with {@link #receive()}. Then the clock sends the event.
 */
public class LccLikeTimeProvider extends AbstractTimeProvider implements TimeSetter, RunSetter {

    private final Rate _rate = new ChangeableDoubleRate(1) {
        @Override
        public void setRateInternal(double rate) {
            super.setRateInternal(Math.round(rate * 4) / 4.0);
        }

        @Override
        public double getMinimumRate() {
            return -512;
        }

        @Override
        public double getMaximumRate() {
            return 511.75;
        }
    };

    private ZonedDateTime _time = ZonedDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private boolean _isRunning = true;

    // the values that the network has not replied to yet
    private ZonedDateTime _sentTime;
    private Boolean _sentRunning;

    public LccLikeTimeProvider(String systemName) {
        super(systemName);
    }

    /**
     * The network replies. The values that were sent are now the clock's values.
     */
    public void receive() {
        if (_sentTime != null) {
            ZonedDateTime oldTime = _time;
            _time = _sentTime;
            _sentTime = null;
            timeIsUpdated(oldTime);
        }
        if (_sentRunning != null) {
            boolean oldRunning = _isRunning;
            _isRunning = _sentRunning;
            _sentRunning = null;
            firePropertyChange(PROPERTY_CHANGE_RUN, oldRunning, _isRunning);
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean canBeConsumer() {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public ZonedDateTime getTime() {
        return _time;
    }

    /** {@inheritDoc} */
    @Override
    public Rate getRate() {
        return _rate;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isRunning() {
        return _isRunning;
    }

    /** {@inheritDoc} */
    @Override
    public void setTime(LocalTime time) {
        // build on a time that waits for the reply, so its date is kept
        _sentTime = (_sentTime != null ? _sentTime : _time).with(time);
    }

    /** {@inheritDoc} */
    @Override
    public void setDateTime(ZonedDateTime time) {
        _sentTime = time;
    }

    /** {@inheritDoc} */
    @Override
    public boolean canSetTime() {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public void start() {
        _sentRunning = true;
    }

    /** {@inheritDoc} */
    @Override
    public void stop() {
        _sentRunning = false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean canSetRun() {
        return true;
    }

}
