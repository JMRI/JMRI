package jmri.time.implementation;

import java.time.*;
import java.time.temporal.*;
import java.util.TimerTask;

import jmri.time.*;
import jmri.time.rate.ChangeableDoubleRate;
import jmri.util.TimerUtil;

/**
 * The system date and time.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public class InternalTimeProvider extends AbstractTimeProvider
        implements TimeSetter, DateProvider, RunSetter {

    private static final int _100_MILLISECONDS = 100;

    // We cannot have _time synchronized with _lock since that could lead to deadlock.
    // So _time is volatile instead. This works since ZonedDateTime is immutable.
    private volatile ZonedDateTime _time = ZonedDateTime.now();

    // changing the rate catches up the time first, so the clock doesn't jump
    private final ChangeableDoubleRate _rate = new ChangeableDoubleRate(1.0) {
        @Override
        public void setRate(double rate) {
            double oldRate;
            double newRate;
            synchronized(_lock) {
                oldRate = getRate();
                setRateInternal(rate);
                newRate = getRate();
            }
            // fire outside the lock, as start() and stop() do
            InternalTimeProvider.this.firePropertyChange(PROPERTY_CHANGE_RATE, oldRate, newRate);
        }

        @Override
        public void setRateInternal(double rate) {
            synchronized(_lock) {
                // catch up at the old rate, then count at the new one from here
                _time = currentTime();
                resetLast();
                super.setRateInternal(rate);
            }
        }
    };
    private boolean _isRunning;
    private boolean _isLockedFromRunning;
    private final TimerTask _timerTask;
    private ZonedDateTime _lastDateTime;
    private ZonedDateTime _lastUpdatedDateTime;
    private long _lastSec;
    private long _lastMin;
    private long _startTimeMillisec;
    private final Object _lock = new Object();
    private boolean _isTimerTaskStarted;
    private TimerTask _scheduledTask = null;


    private TimerTask getTimerTask() {
        /*
        Lägg till starta/stoppa klockan.
        Lägg till ändra hastighet (rate) på klockan.
        */

        return new TimerTask() {
            @Override
            public void run() {
                tick();
            }
        };
    }

    // package-private so tests can drive the clock without waiting
    void tick() {
        long oldSec;
        long newSec;
        long oldMin;
        long newMin;
        ZonedDateTime oldDateTime;
        ZonedDateTime newDateTime;
        synchronized(_lock) {
            if (!_isRunning || _isLockedFromRunning) return;
            if (_rate.getRate() < 0.0001) return;   // We don't want to divide by zero later

            long time = now() - _startTimeMillisec;
            long diff = Math.round(time * _rate.getRate());
            _time = _lastDateTime.plus(diff, ChronoUnit.MILLIS);
            // count from the epoch, as timeIsUpdated() does, so a tick exactly 60 s later still fires
            long sec = _time.toEpochSecond();
            if (sec == _lastSec) return;
            oldSec = _lastSec;
            newSec = sec;
            oldMin = _lastMin;
            newMin = sec / 60;
            oldDateTime = _lastUpdatedDateTime;
            newDateTime = _time;
            _lastSec = newSec;
            _lastMin = newMin;
            _lastUpdatedDateTime = newDateTime;
        }
        // fire outside the lock, as start(), stop() and setRate() do
        firePropertyChange(PROPERTY_CHANGE_SECONDS, oldSec, newSec);
        if (newMin != oldMin) {
            firePropertyChange(PROPERTY_CHANGE_MINUTES, oldMin, newMin);
        }
        firePropertyChange(PROPERTY_CHANGE_DATETIME, oldDateTime, newDateTime);
    }

    // the wall clock in milliseconds; tests override it
    long now() {
        return System.currentTimeMillis();
    }

    /**
     * Creates an instance of InternalTimeProvider.
     * the caller must call {@link #init()} afterwards.
     * @param systemName the system name
     */
    public InternalTimeProvider(String systemName) {
        super(systemName);
        _timerTask = getTimerTask();
    }

    /**
     * Creates an instance of InternalTimeProvider.
     * the caller must call {@link #init()} afterwards.
     * @param systemName  the system name
     * @param userName    the user name
     */
    public InternalTimeProvider(String systemName, String userName) {
        super(systemName, userName);
        _timerTask = getTimerTask();
    }

    public InternalTimeProvider init() {
        return this;
    }

    /**
     * Lock the clock from running.
     * Used by LoadAndStore tests.
     */
    public void lockFromRunning() {
        synchronized(_lock) {
            _isLockedFromRunning = true;
        }
    }

    // the time the tick would show right now; call with _lock held
    private ZonedDateTime currentTime() {
        if (!_isRunning || _isLockedFromRunning || _rate.getRate() < 0.0001) return _time;
        long diff = Math.round((now() - _startTimeMillisec) * _rate.getRate());
        return _lastDateTime.plus(diff, ChronoUnit.MILLIS);
    }

    private void resetLast() {
        // count from _time starting now, so setting the time, rate or run doesn't make the clock jump
        _startTimeMillisec = now();
        _lastDateTime = _time;
        _lastUpdatedDateTime = _time;
        _lastSec = _lastDateTime.toEpochSecond();
        _lastMin = _lastSec / 60;
    }

    /** {@inheritDoc} */
    @Override
    public ZonedDateTime getTime() {
        return _time;
    }

    /** {@inheritDoc} */
    @Override
    public Rate getRate() {
        synchronized(_lock) {
            return _rate;
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean isRunning() {
        synchronized(_lock) {
            return _isRunning;
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasWeekday() {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasDayOfMonth() {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasMonth() {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasYear() {
        return true;
    }

    @Override
    public void start() throws UnsupportedOperationException {
        boolean oldRunning;
        synchronized(_lock) {
            oldRunning = _isRunning;
            if (!_isTimerTaskStarted && !_isLockedFromRunning) {
                // _time starts as now, so keep any time set before the first start
                resetLast();
                // tick on the GUI thread, as SimpleTimebase does, so listeners and panels update there
                _scheduledTask = TimerUtil.scheduleOnGUIThread(_timerTask, _100_MILLISECONDS, _100_MILLISECONDS);
               _isTimerTaskStarted = true;
            } else if (!_isRunning) {
                // resume from the time it stopped at
                resetLast();
            }
            _isRunning = true;
        }
        // fire outside the lock, so a listener can't deadlock with a caller of isRunning()
        firePropertyChange(PROPERTY_CHANGE_RUN, oldRunning, true);
    }

    @Override
    public void stop() throws UnsupportedOperationException {
        boolean oldRunning;
        synchronized(_lock) {
            oldRunning = _isRunning;
            // keep the time it had when stopped, not the last tick's
            _time = currentTime();
            resetLast();
            _isRunning = false;
        }
        firePropertyChange(PROPERTY_CHANGE_RUN, oldRunning, false);
    }

    @Override
    public boolean canSetRun() {
        return true;
    }

    @Override
    public void setTime(LocalTime time) throws UnsupportedOperationException {
        ZonedDateTime oldTime;
        synchronized(_lock) {
            oldTime = this._time;
            // keep the clock's own zone, as the other setters do
            _time = ZonedDateTime.of(_time.toLocalDate(), time, _time.getZone());
            resetLast();
        }
        timeIsUpdated(oldTime);
    }

    @Override
    public void setDateTime(ZonedDateTime time) throws UnsupportedOperationException {
        ZonedDateTime oldTime;
        synchronized(_lock) {
            oldTime = this._time;
            this._time = time;
            resetLast();
        }
        timeIsUpdated(oldTime);
    }

    @Override
    public void dispose() {
        super.dispose();
        // cancel the GUI wrapper; canceling _timerTask alone wouldn't stop it
        if (_scheduledTask != null) _scheduledTask.cancel();
    }

    @Override
    public boolean canSetTime() {
        return true;
    }

}
