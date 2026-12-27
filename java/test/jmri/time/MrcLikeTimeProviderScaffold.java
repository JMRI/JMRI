package jmri.time;

import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;

import jmri.time.implementation.AbstractTimeProvider;
import jmri.time.rate.ChangeableIntegerRate;

/**
 * A test clock like the MRC fast clock, to make sure that the interfaces fit.
 * It has only hours and minutes. The rate is a whole number from 1 to 60.
 * JMRI cannot stop it, so it is not a RunSetter.
 */
public class MrcLikeTimeProviderScaffold extends AbstractTimeProvider implements TimeSetter {

    private final Rate _rate = new ChangeableIntegerRate(1) {
        @Override
        public double getMinimumRate() {
            return 1;
        }

        @Override
        public double getMaximumRate() {
            return 60;
        }
    };

    // the clock has no date, so the date part never changes
    private ZonedDateTime _time = ZonedDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    public MrcLikeTimeProviderScaffold(String systemName) {
        super(systemName);
    }

    @Override
    public boolean isSupported(ChronoField field) {
        // an MRC clock has only hours and minutes
        return field == ChronoField.HOUR_OF_DAY || field == ChronoField.MINUTE_OF_HOUR;
    }

    @Override
    public boolean canBeGenerator() {
        // the command station keeps the time
        return true;
    }

    @Override
    public boolean canBeConsumer() {
        // it can copy the time and rate of another clock
        return true;
    }

    @Override
    public boolean canBeCurrent() {
        // this test clock always has a valid time
        return true;
    }

    @Override
    public ZonedDateTime getTime() {
        return _time;
    }

    @Override
    public Rate getRate() {
        return _rate;
    }

    @Override
    public boolean isRunning() {
        return true;
    }

    @Override
    public Status getStatus() {
        return Status.RUNNING;
    }

    @Override
    public void setTime(LocalTime time) {
        ZonedDateTime oldTime = _time;
        _time = _time.withHour(time.getHour()).withMinute(time.getMinute());
        timeIsUpdated(oldTime);
    }

    @Override
    public void setDateTime(ZonedDateTime time) {
        setTime(time.toLocalTime());
    }

    @Override
    public boolean canSetTime() {
        return true;
    }

    @Override
    public boolean isSettable(ChronoField field) {
        // it can set the hours and the minutes
        return isSupported(field);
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
