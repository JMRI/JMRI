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
public class MrcLikeTimeProvider extends AbstractTimeProvider implements TimeSetter {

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

    public MrcLikeTimeProvider(String systemName) {
        super(systemName);
    }

    /** {@inheritDoc} */
    @Override
    public boolean isSupported(ChronoField field) {
        return field == ChronoField.HOUR_OF_DAY || field == ChronoField.MINUTE_OF_HOUR;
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
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public void setTime(LocalTime time) {
        ZonedDateTime oldTime = _time;
        _time = _time.withHour(time.getHour()).withMinute(time.getMinute());
        timeIsUpdated(oldTime);
    }

    /** {@inheritDoc} */
    @Override
    public void setDateTime(ZonedDateTime time) {
        // set the hours and minutes, and ignore the other fields
        setTime(time.toLocalTime());
    }

    /** {@inheritDoc} */
    @Override
    public boolean canSetTime() {
        return true;
    }

}
