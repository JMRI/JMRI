package jmri.time;

import java.time.ZonedDateTime;
import java.time.LocalTime;

/**
 * Set the time of the time provider.
 * <p>
 * It extends {@link TimeProvider}, so code that has a TimeSetter does not cast.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface TimeSetter extends TimeProvider {

    /**
     * Set the time of the time provider.
     * @param time the time
     * @throws UnsupportedOperationException if the time couldn't be set
     */
    void setTime(LocalTime time) throws UnsupportedOperationException;

    /**
     * Set the time of the time provider.
     * @param time the time
     * @throws UnsupportedOperationException if the date and time couldn't be set
     */
    void setDateTime(ZonedDateTime time) throws UnsupportedOperationException;

    /**
     * Can the time be set?
     * @return true if the time can be set, false otherwise
     */
    boolean canSetTime();

}
