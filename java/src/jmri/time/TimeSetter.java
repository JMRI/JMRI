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
public interface TimeSetter extends TimeProvider {

    /**
     * Set the time of the time provider.
     * @param time the time
     * @throws IllegalStateException if canSetTime() returns false
     */
    void setTime(LocalTime time) throws IllegalStateException;

    /**
     * Set the time of the time provider.
     * The time provider sets the fields that it has, and ignores the others.
     * For example, a clock with only hours and minutes ignores the date.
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
     * Can the time provider set this field? This does not check
     * {@link #canSetTime()}. The default is {@link #isSupported(ChronoField)}.
     * @param field the field
     * @return true if the time provider can set the field, false otherwise
     */
    default boolean isSettable(ChronoField field) {
        return isSupported(field);
    }

}
