package jmri.time;

import java.time.ZonedDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoField;

/**
 * Set the time of the time provider.
 * <p>
 * The new time can arrive later, for example after hardware replies. Until
 * then, getTime() returns the old time. Listen for
 * {@link TimeProvider#PROPERTY_CHANGE_DATETIME}.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface TimeSetter {

    /**
     * Set the time of the time provider.
     * @param time the time
     * @throws IllegalStateException if canSetTime() returns false
     */
    void setTime(LocalTime time) throws IllegalStateException;

    /**
     * Set the time of the time provider.
     * The time provider sets the fields that it has, and ignores the others.
     * For example, a time provider with only hours and minutes ignores the date.
     * @param time the time
     * @throws IllegalStateException if canSetTime() returns false
     */
    void setDateTime(ZonedDateTime time) throws IllegalStateException;

    /**
     * Can the time be set?
     * @return true if the time can be set, false otherwise
     */
    boolean canSetTime();

    /**
     * Can the time provider set this field?
     * This does not check {@link #canSetTime()}.
     * @param field the field to check, for example {@link ChronoField#YEAR}
     * @return true if the time provider can set the field, false otherwise
     */
    boolean isSettable(ChronoField field);

    /**
     * Can this time provider have a start time?
     * @return true if the time provider has a start time, false otherwise
     */
    boolean hasStartTime();

    /**
     * Get the start time.
     * @return the start time
     * @throws UnsupportedOperationException if hasStartTime() returns false
     */
    ZonedDateTime getStartTime() throws UnsupportedOperationException;

    /**
     * Set the start time.
     * @param time the start time
     * @throws UnsupportedOperationException if hasStartTime() returns false
     */
    void setStartTime(ZonedDateTime time) throws UnsupportedOperationException;

    /**
     * Is the time set to the start time when the panel file is loaded?
     * @return true if the time is set at start, false otherwise
     */
    boolean isSetStartTime();

    /**
     * Set if the time is set to the start time when the panel file is loaded.
     * @param set true to set the time at start, false otherwise
     * @throws UnsupportedOperationException if hasStartTime() returns false
     */
    void setSetStartTime(boolean set) throws UnsupportedOperationException;

}
