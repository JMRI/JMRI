package jmri.time.implementation;

import java.util.Collections;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.InvokeOnGuiThread;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;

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
     * @param followed   the time provider to follow, or null for the main time provider
     */
    public SelectTimeProvider(String systemName, @CheckForNull TimeProvider followed) {
        super(systemName, null, mainIfNull(followed));
    }

    public SelectTimeProvider init() {
        startFollowing();
        return this;
    }

    /**
     * Set the time provider to follow.
     * @param timeProvider the time provider, or null for the main time provider
     * @throws IllegalArgumentException if there would be a loop
     */
    @InvokeOnGuiThread
    public void setFollowedTimeProvider(@CheckForNull TimeProvider timeProvider) throws IllegalArgumentException {
        TimeProvider newFollowed = mainIfNull(timeProvider);
        checkNoLoop(newFollowed);
        changeFollowed(newFollowed);
    }

    private static TimeProvider mainIfNull(TimeProvider timeProvider) {
        return timeProvider != null ? timeProvider
                : InstanceManager.getDefault(TimeProviderManager.class).getTimeProvider();
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public Set<TimeProvider> getSelectableTimeProviders() {
        return Collections.singleton(getFollowedTimeProvider());
    }

}
