package jmri.time;

import javax.annotation.Nonnull;

import jmri.Manager;

/**
 * Manager of time providers.
 *
 * The type letter for TimeProvider is 'U', Uhr in German.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface TimeProviderManager extends Manager<TimeProvider> {

    /**
     * Get the main time provider.
     * It is always the same object. It follows the time provider that the user
     * selects, so a listener does not need to know when the user selects another one.
     * @return the main time provider
     */
    @Nonnull
    TimeProvider getTimeProvider();

}
