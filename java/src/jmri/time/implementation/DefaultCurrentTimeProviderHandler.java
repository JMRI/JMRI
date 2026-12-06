package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.Objects;

import javax.annotation.Nonnull;

import javax.swing.event.SwingPropertyChangeSupport;

import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.CurrentTimeProviderHandler;
import jmri.util.ThreadingUtil;

/**
 * Default current time provider handler.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public class DefaultCurrentTimeProviderHandler
        implements CurrentTimeProviderHandler, PropertyChangeListener {

    private final SwingPropertyChangeSupport propertyChangeSupport = new SwingPropertyChangeSupport(this);

    // a hardware clock's thread reads it in propertyChange()
    private volatile TimeProvider _currentTimeProvider;

    // the manager that has the internal clock, which can always be current
    private final TimeProviderManager _internalManager;

    /**
     * Create a handler.
     * @param internalManager the manager that has the internal clock. The
     *        handler changes to that clock when the current time provider can
     *        no longer be current.
     */
    public DefaultCurrentTimeProviderHandler(@Nonnull TimeProviderManager internalManager) {
        _internalManager = Objects.requireNonNull(internalManager);
    }


    /** {@inheritDoc} */
    @Override
    public TimeProvider getCurrentTimeProvider() {
        return _currentTimeProvider;
    }

    /** {@inheritDoc} */
    @Override
    public void setCurrentTimeProvider(@Nonnull TimeProvider timeProvider) {
        Objects.requireNonNull(timeProvider);
        if (timeProvider == _currentTimeProvider) {
            return;
        }
        if (!timeProvider.canBeCurrent()) {
            throw new IllegalStateException(
                    Bundle.getMessage("TimeProviderCantBeCurrent", timeProvider.getDisplayName()));
        }
        TimeProvider old = _currentTimeProvider;
        if (old != null) {
            old.removePropertyChangeListener(this);
        }
        _currentTimeProvider = timeProvider;
        timeProvider.addPropertyChangeListener(this);
        propertyChangeSupport.firePropertyChange(PROPERTY_CHANGE_CURRENT_TIME_PROVIDER, old, timeProvider);
        if (!timeProvider.canBeCurrent()) {
            // the value changed before the listener was added, so no event comes
            ThreadingUtil.runOnGUIEventually(this::changeToInternalIfCurrentIsLost);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void addPropertyChangeListener(PropertyChangeListener listener) {
        propertyChangeSupport.addPropertyChangeListener(listener);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void addPropertyChangeListener(String propertyName, PropertyChangeListener listener) {
        propertyChangeSupport.addPropertyChangeListener(propertyName, listener);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public PropertyChangeListener[] getPropertyChangeListeners() {
        return propertyChangeSupport.getPropertyChangeListeners();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public PropertyChangeListener[] getPropertyChangeListeners(String propertyName) {
        return propertyChangeSupport.getPropertyChangeListeners(propertyName);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void removePropertyChangeListener(PropertyChangeListener listener) {
        propertyChangeSupport.removePropertyChangeListener(listener);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void removePropertyChangeListener(String propertyName, PropertyChangeListener listener) {
        propertyChangeSupport.removePropertyChangeListener(propertyName, listener);
    }

    @Override
    public void propertyChange(PropertyChangeEvent evt) {
        // Only fire events from the current time provider
        if (evt.getSource() == this.getCurrentTimeProvider()) {
            propertyChangeSupport.firePropertyChange(evt);
            if (TimeProvider.PROPERTY_CHANGE_CAN_BE_CURRENT.equals(evt.getPropertyName())) {
                // a hardware clock can send the event from another thread
                ThreadingUtil.runOnGUIEventually(this::changeToInternalIfCurrentIsLost);
            }
        }
    }

    // The current time provider can no longer be current. Change to the internal
    // clock. Do not change back when the old one can be current again: the user
    // did not ask for that, and a slow hardware clock would jump two times.
    private void changeToInternalIfCurrentIsLost() {
        TimeProvider lost = _currentTimeProvider;
        if (lost == null || lost.canBeCurrent()) {
            return;
        }
        TimeProvider internal = getInternalTimeProvider();
        if (internal == null || internal == lost || !internal.canBeCurrent()) {
            log.error("{} can no longer be the current time provider, and there is no internal clock to change to",
                    lost.getDisplayName());
            return;
        }
        log.warn("{} can no longer be the current time provider. The current time provider is now {}.",
                lost.getDisplayName(), internal.getDisplayName());
        setCurrentTimeProvider(internal);
        propertyChangeSupport.firePropertyChange(PROPERTY_CHANGE_CURRENT_TIME_PROVIDER_LOST, lost, internal);
    }

    private TimeProvider getInternalTimeProvider() {
        // not the proxy manager: its makeSystemName() uses the default connection
        return _internalManager.getBySystemName(_internalManager.makeSystemName(InternalTimeProvider.DEFAULT_NAME));
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DefaultCurrentTimeProviderHandler.class);

}
