package jmri.time;

import java.beans.PropertyChangeListener;
import java.beans.VetoableChangeListener;

import javax.annotation.Nonnull;

import jmri.InvokeOnGuiThread;

/**
 * Handle the current time provider in JMRI.
 *
 * The current time provider is the time provider that is currently shown by JMRI
 * unless a specific time provider is configured to use another time provider. The
 * benefit with this interface is that it allows the user to quickly switch
 * between different time providers, for example a fast time provider and the
 * computer time provider. Any time provider that
 * {@link TimeProvider#canBeCurrent() can be current} may be selected.
 * <p>
 * There is always a current time provider. At startup, it is the internal
 * time provider. If the current time provider can no longer be current, or is
 * deleted, the handler changes to the internal time provider. The internal
 * time provider cannot be deleted. The handler listens to the time provider
 * managers for deletes.
 *
 * <p>
 * If a lost time provider becomes available again, the handler does not
 * automatically change back to it. The internal time provider stays current
 * until the user selects another time provider.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface CurrentTimeProviderHandler extends VetoableChangeListener {

    /** The property name of the event fired when the current time provider changes. */
    String PROPERTY_CHANGE_CURRENT_TIME_PROVIDER = "currentTimeProvider";

    /**
     * Fired when the current time provider can no longer be current, or is
     * deleted, and the handler changes to the internal clock. The old value is
     * the lost time provider; the new value is the internal clock.
     */
    String PROPERTY_CHANGE_CURRENT_TIME_PROVIDER_LOST = "currentTimeProviderLost";

    /**
     * Get the current time provider.
     * @return the time provider, never null after the time provider manager
     *         is initialized
     */
    @Nonnull
    TimeProvider getCurrentTimeProvider();

    /**
     * Set the current time provider.
     * The property change event {@link #PROPERTY_CHANGE_CURRENT_TIME_PROVIDER}
     * is fired if the current time provider changes.
     * @param timeProvider the time provider
     * @throws IllegalStateException if the time provider can't be the current
     *         time provider, see {@link TimeProvider#canBeCurrent()}
     */
    @InvokeOnGuiThread
    void setCurrentTimeProvider(@Nonnull TimeProvider timeProvider);

    /**
     * Request a call-back when a bound property changes. Bound properties are
     * the known state, commanded state, user and system names.
     *
     * @param listener    The listener. This may change in the future to be a
     *                        subclass of NamedProprtyChangeListener that
     *                        carries the name and listenerRef values internally
     */
    void addPropertyChangeListener(PropertyChangeListener listener);

    /**
     * Request a call-back when a bound property changes. Bound properties are
     * the known state, commanded state, user and system names.
     *
     * @param propertyName The name of the property to listen to
     * @param listener     The listener. This may change in the future to be a
     *                         subclass of NamedProprtyChangeListener that
     *                         carries the name and listenerRef values
     *                         internally
     */
    void addPropertyChangeListener(String propertyName, PropertyChangeListener listener);

    /**
     * Remove the specified listener from this object.
     *
     * @param listener The {@link java.beans.PropertyChangeListener} to remove.
     */
    void removePropertyChangeListener(PropertyChangeListener listener);

    /**
     * Remove the specified listener of the specified property from this object.
     *
     * @param propertyName The name of the property to stop listening to.
     * @param listener     The {@link java.beans.PropertyChangeListener} to
     *                     remove.
     */
    void removePropertyChangeListener(String propertyName,
            PropertyChangeListener listener);

    /**
     * Get all {@link java.beans.PropertyChangeListener}s currently listening.
     *
     * @return an array of PropertyChangeListeners
     */
    @Nonnull
    PropertyChangeListener[] getPropertyChangeListeners();

    /**
     * Get all {@link java.beans.PropertyChangeListener}s currently listening to
     * changes to the specified property.
     *
     * @param propertyName the name of the property of interest
     * @return an array of PropertyChangeListeners
     */
    @Nonnull
    PropertyChangeListener[] getPropertyChangeListeners(String propertyName);

}
