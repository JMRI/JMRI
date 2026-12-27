package jmri.time;

import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InvokeOnGuiThread;
import jmri.NamedBean;

/**
 * A time provider.
 *
 * <p>
 * Use it on the GUI thread, as with SimpleTimebase; see
 * <a href="https://www.jmri.org/help/en/html/doc/Technical/Threads.shtml">JMRI threading</a>.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface TimeProvider extends NamedBean {

    /**
     * The status of a time provider.
     */
    enum Status {
        /** The time provider is running. */
        RUNNING,
        /** The time provider is stopped. */
        STOPPED,
        /** The time provider has an error, for example no connection to its hardware. */
        ERROR
    }

    /**
     * Property Change sent when the second value changes.
     * The values are the number of seconds since epoch.
     */
    String PROPERTY_CHANGE_SECONDS = "seconds";

    /**
     * Property Change sent when the minute value changes.
     * The values are the number of minutes since epoch.
     */
    String PROPERTY_CHANGE_MINUTES = "minutes";

    /**
     * Property Change sent when the rate value changes.
     */
    String PROPERTY_CHANGE_RATE = "rate";

    /**
     * Property Change sent when the run status changes.
     */
    String PROPERTY_CHANGE_RUN = "run";

    /**
     * Property Change sent when the status changes.
     * The values are {@link Status}.
     */
    String PROPERTY_CHANGE_STATUS = "status";

    /**
     * Property Change sent when the message changes.
     * The values are strings, or null if there is no message.
     */
    String PROPERTY_CHANGE_MESSAGE = "message";

    /**
     * Property Change sent when the second value changes.
     * The values are {@link ZonedDateTime}.
     */
    String PROPERTY_CHANGE_DATETIME = "datetime";

    /**
     * Property Change sent when the value of {@link #canBeCurrent()} changes.
     * The values are booleans.
     */
    String PROPERTY_CHANGE_CAN_BE_CURRENT = "canBeCurrent";

    /**
     * Get the time object of this time provider. If the time provider implements the
     * {@code DateSupport} interface, this method will also return some kind
     * of date.
     * @return the time and possibly date.
     */
    @InvokeOnGuiThread
    ZonedDateTime getTime();

    /**
     * Get the rate object of this time provider.
     * @return the Rate object.
     */
    @InvokeOnGuiThread
    Rate getRate();

    /**
     * Is the time provider running?
     * @return true if the status is {@link Status#RUNNING}, false otherwise
     */
    @InvokeOnGuiThread
    boolean isRunning();

    /**
     * Get the status of this time provider.
     * A time provider with the status {@link Status#ERROR} keeps its last time,
     * and its rate is 0.
     * @return the status
     */
    @Nonnull
    @InvokeOnGuiThread
    Status getStatus();

    /**
     * Get the message of this time provider, for example the cause of an error.
     * @return the message, or null if there is no message
     */
    @CheckForNull
    @InvokeOnGuiThread
    String getMessage();

    /**
     * Does this time provider have this field?
     * For example, a time provider with only hours and minutes returns false for YEAR.
     * It is used with YEAR, MONTH_OF_YEAR, DAY_OF_MONTH, DAY_OF_WEEK,
     * HOUR_OF_DAY, MINUTE_OF_HOUR and SECOND_OF_MINUTE.
     * @param field the field to check, for example {@link ChronoField#YEAR}
     * @return true if the time provider has the field, false otherwise
     */
    boolean isSupported(ChronoField field);

    /**
     * Can this time provider be the generator, the one that the others follow?
     * A time provider that has no time of its own returns false.
     * @return true if it can be the generator, false otherwise
     */
    boolean canBeGenerator();

    /**
     * Can this time provider be a consumer, one that follows the generator?
     * A consumer copies the time and the rate of the generator. It also copies
     * the run state, if it can stop.
     * @return true if it can be a consumer, false otherwise
     */
    boolean canBeConsumer();

    /**
     * Can this time provider be the current time provider right now?
     * A time provider that can't, for example one that has no valid time from
     * its hardware, is refused by
     * {@link CurrentTimeProviderHandler#setCurrentTimeProvider(TimeProvider)}.
     * When the value changes, the time provider fires
     * {@link #PROPERTY_CHANGE_CAN_BE_CURRENT}. For example, when its
     * connection closes, a time provider might return false and fire the event.
     * It does this before its manager deregisters it.
     * <p>
     * Change the value and fire the event only on the GUI thread. A time
     * provider for a hardware clock moves the change from its connection thread
     * to the GUI thread.
     * @return true if it can be the current time provider, false otherwise
     */
    @InvokeOnGuiThread
    boolean canBeCurrent();

}
