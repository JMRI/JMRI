package jmri.time;

import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InvokeOnGuiThread;

/**
 * A time provider that can follow another time provider.
 * <p>
 * A time provider that follows gives the time of the time provider that it
 * follows. Other time providers can follow it too. The time provider at the end,
 * which makes its own time, is the generator.
 * <p>
 * There must be no loop. If time provider A follows B, and B follows A, there is
 * no generator.
 *
 * @since 5.19.2
 */
public interface TimeConsumer extends TimeProvider {

    /**
     * Property Change sent when it changes to another time provider.
     * The values are the old and the new time provider that it follows.
     */
    String PROPERTY_CHANGE_FOLLOWED = "followedTimeProvider";

    /**
     * Get the time provider that this time provider follows now.
     * @return the time provider, or null if this time provider makes its own
     *         time now
     */
    @CheckForNull
    @InvokeOnGuiThread
    TimeProvider getFollowedTimeProvider();

    /**
     * Get all time providers that this time provider can follow with its present
     * configuration, also those that it does not follow now. The check for loops
     * uses them all.
     * @return the time providers
     */
    @Nonnull
    @InvokeOnGuiThread
    Set<TimeProvider> getSelectableTimeProviders();

}
