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
     * @throws IllegalStateException if canSetTime() returns false
     */
    void setTime(LocalTime time) throws IllegalStateException;

    /**
     * Set the time of the time provider.
     * @param time the time
     * @throws IllegalStateException if canSetTime() returns false
     */
    void setDateTime(ZonedDateTime time) throws IllegalStateException;

    /**
     * Can the time be set?
     * @return true if the time can be set, false otherwise
     */
    boolean canSetTime();

}
