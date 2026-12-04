package jmri.time;

import java.time.ZonedDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoField;

/**
 * Set the time of the time provider.
 * <p>
 * It extends {@link TimeProvider}, so a cast to TimeProvider is not necessary.
 * <p>
 * The new time can arrive later, for example when hardware replies.
 * Until then, getTime() returns the old time. The new time comes with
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
     * The time provider sets the fields that it can set, and ignores the
     * other fields. For example, a clock that has only hours and minutes
     * ignores the date. See {@link #isSettable(ChronoField)}.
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
     * A window can use it to show only the fields that the user can set.
     * It does not check {@link #canSetTime()}.
     * The default is the same as {@link #isSupported(ChronoField)}.
     * @param field the field
     * @return true if the time provider can set the field, false otherwise
     */
    default boolean isSettable(ChronoField field) {
        return isSupported(field);
    }

}
