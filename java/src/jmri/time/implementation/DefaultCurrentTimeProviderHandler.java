package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.Objects;

import javax.annotation.Nonnull;

import javax.swing.event.SwingPropertyChangeSupport;

import jmri.time.TimeProvider;
import jmri.time.CurrentTimeProviderHandler;

/**
 * Default current time provider handler.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public class DefaultCurrentTimeProviderHandler
        implements CurrentTimeProviderHandler, PropertyChangeListener {

    private final SwingPropertyChangeSupport propertyChangeSupport = new SwingPropertyChangeSupport(this);

    private TimeProvider _currentTimeProvider;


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
        }
    }

}
