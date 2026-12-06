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
     * Get the current time provider.
     * @return the time provider, never null after the time provider manager
     *         is initialized
     */
    @Nonnull
    TimeProvider getCurrentTimeProvider();

    /**
     * Get the current time provider handler.
     * @return the current time provider handler.
     */
    CurrentTimeProviderHandler getCurrentTimeProviderHandler();

}
