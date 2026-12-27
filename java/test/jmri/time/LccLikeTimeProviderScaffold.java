package jmri.time;

import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;

import jmri.time.implementation.AbstractTimeProvider;
import jmri.time.rate.ChangeableDoubleRate;
import jmri.time.rate.DoubleRate;

/**
 * A test clock like the LCC fast clock, to make sure that the interfaces fit.
 * It has a full date. The rate has quarter steps, from -512 to 511.75.
 * A change does not occur immediately. It occurs when the network replies,
 * which a test does with {@link #receive()}. Then the clock sends the event.
 */
public class LccLikeTimeProviderScaffold extends AbstractTimeProvider implements TimeSetter, RunSetter {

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

    private static final Rate ERROR_RATE = new DoubleRate(0);
    private String _error; // null if there is no error

    // the values that the network has not replied to yet
    private ZonedDateTime _sentTime;
    private Boolean _sentRunning;

    public LccLikeTimeProviderScaffold(String systemName) {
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
            boolean oldRunning = isRunning();
            Status oldStatus = getStatus();
            _isRunning = _sentRunning;
            _sentRunning = null;
            firePropertyChange(PROPERTY_CHANGE_RUN, oldRunning, isRunning());
            firePropertyChange(PROPERTY_CHANGE_STATUS, oldStatus, getStatus());
        }
    }

    /**
     * The network fails. The time provider keeps its last time.
     * @param message the message to show
     */
    public void setError(String message) {
        changeError(message);
    }

    /**
     * The network works again.
     */
    public void clearError() {
        changeError(null);
    }

    private void changeError(String error) {
        double oldRate = getRate().getRate();
        boolean oldRunning = isRunning();
        Status oldStatus = getStatus();
        String oldMessage = getMessage();
        _error = error;
        firePropertyChange(PROPERTY_CHANGE_RATE, oldRate, getRate().getRate());
        firePropertyChange(PROPERTY_CHANGE_RUN, oldRunning, isRunning());
        firePropertyChange(PROPERTY_CHANGE_STATUS, oldStatus, getStatus());
        firePropertyChange(PROPERTY_CHANGE_MESSAGE, oldMessage, getMessage());
    }

    @Override
    public boolean isSupported(ChronoField field) {
        // an LCC clock has a full date and time
        return true;
    }

    @Override
    public boolean canBeGenerator() {
        // an LCC clock has its own time
        return true;
    }

    @Override
    public boolean canBeConsumer() {
        // it can copy the time, rate and run state of another clock
        return true;
    }

    @Override
    public boolean canBeCurrent() {
        // this test clock never loses the network
        return true;
    }

    @Override
    public ZonedDateTime getTime() {
        return _time;
    }

    @Override
    public Rate getRate() {
        return _error != null ? ERROR_RATE : _rate;
    }

    @Override
    public boolean isRunning() {
        return _isRunning && _error == null;
    }

    @Override
    public Status getStatus() {
        if (_error != null) {
            return Status.ERROR;
        }
        return _isRunning ? Status.RUNNING : Status.STOPPED;
    }

    @Override
    public String getMessage() {
        return _error;
    }

    @Override
    public void setTime(LocalTime time) {
        // build on a time that waits for the reply, so its date is kept
        _sentTime = (_sentTime != null ? _sentTime : _time).with(time);
    }

    @Override
    public void setDateTime(ZonedDateTime time) {
        _sentTime = time;
    }

    @Override
    public boolean canSetTime() {
        return true;
    }

    @Override
    public boolean isSettable(ChronoField field) {
        // it can set all the fields that it has
        return true;
    }

    @Override
    public void start() {
        _sentRunning = true;
    }

    @Override
    public void stop() {
        _sentRunning = false;
    }

    @Override
    public boolean canSetRun() {
        return true;
    }

    @Override
    public boolean hasStartTime() {
        // the hardware has the time at start
        return false;
    }

    @Override
    public ZonedDateTime getStartTime() {
        throw new UnsupportedOperationException("This time provider has no start time");
    }

    @Override
    public void setStartTime(ZonedDateTime time) {
        throw new UnsupportedOperationException("This time provider has no start time");
    }

    @Override
    public boolean isSetStartTime() {
        return false;
    }

    @Override
    public void setSetStartTime(boolean set) {
        throw new UnsupportedOperationException("This time provider has no start time");
    }

}
