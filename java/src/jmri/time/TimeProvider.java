package jmri.time;

import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;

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
     * @return true if running, false if stopped.
     */
    @InvokeOnGuiThread
    boolean isRunning();

    /**
     * Does this time provider have this field?
     * For example, a clock that has only hours and minutes returns false
     * for {@link ChronoField#YEAR} and {@link ChronoField#SECOND_OF_MINUTE}.
     * The fields to ask about are YEAR, MONTH_OF_YEAR, DAY_OF_MONTH,
     * DAY_OF_WEEK, HOUR_OF_DAY, MINUTE_OF_HOUR and SECOND_OF_MINUTE.
     * @param field the field
     * @return true if the time provider has the field, false otherwise
     */
    default boolean isSupported(ChronoField field) {
        return true;
    }

    /**
     * Can this time provider be the generator?
     * The generator is the time provider that leads. The consumers follow it.
     * The default is true. A time provider that can only receive the time
     * returns false.
     * @return true if it can be the generator, false otherwise
     */
    default boolean canBeGenerator() {
        return true;
    }

    /**
     * Can this time provider be a consumer?
     * A consumer follows the generator. It gets the time, the rate, and if it
     * is running or stopped, from the generator.
     * The default is false. A time provider that can follow returns true.
     * @return true if it can be a consumer, false otherwise
     */
    default boolean canBeConsumer() {
        return false;
    }

    /**
     * Can this time provider be the current time provider right now?
     * A time provider that can't, for example a hardware clock that has no
     * valid time, is refused by
     * {@link CurrentTimeProviderHandler#setCurrentTimeProvider(TimeProvider)}.
     * <p>
     * The value can change. Then the time provider fires
     * {@link #PROPERTY_CHANGE_CAN_BE_CURRENT}. If the current time provider can
     * no longer be current, the handler changes to the internal clock.
     * <p>
     * This is not the same as {@link #canBeGenerator()}. The current time
     * provider is the clock that JMRI shows. The generator leads the other
     * clocks.
     * @return true if it can be the current time provider, false otherwise
     */
    @InvokeOnGuiThread
    default boolean canBeCurrent() {
        return true;
    }

}
