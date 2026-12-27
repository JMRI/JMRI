package jmri.time.implementation;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;

import javax.annotation.Nonnull;

import jmri.InvokeOnGuiThread;
import jmri.time.TimeProvider;

/**
 * A TimeProvider that has one or more timeproviders to select between.
 *
 * @author Daniel Bergqvist (C) 2026
 */
public class SelectTimeProvider extends AbstractTimeConsumer {

    /** The name, without the system prefix, of the main time provider. */
    public static final String MAIN_NAME = "MainTimeProvider";

    /**
     * Creates an instance of SelectTimeProvider.
     * The caller must call {@link #init()} afterwards.
     * @param systemName the system name
     * @param followed   the time provider to follow
     */
    public SelectTimeProvider(String systemName, @Nonnull TimeProvider followed) {
        super(systemName, null, followed);
    }

    public SelectTimeProvider init() {
        startFollowing();
        return this;
    }

    /**
     * Set the time provider to follow.
     * @param timeProvider the time provider
     * @throws IllegalArgumentException if there would be a loop
     */
    @InvokeOnGuiThread
    public void setFollowedTimeProvider(@Nonnull TimeProvider timeProvider) throws IllegalArgumentException {
        Objects.requireNonNull(timeProvider);
        checkNoLoop(timeProvider);
        changeFollowed(timeProvider);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public Set<TimeProvider> getSelectableTimeProviders() {
        return Collections.singleton(getFollowedTimeProvider());
    }

}
