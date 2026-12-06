package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.beans.PropertyVetoException;
import java.util.Objects;

import javax.annotation.Nonnull;

import javax.swing.event.SwingPropertyChangeSupport;

import jmri.Manager;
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

    private final TimeProviderManager _internalManager;

    /**
     * Create a handler.
     * @param internalManager the manager that has the internal clock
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
            if (TimeProvider.PROPERTY_CHANGE_CAN_BE_CURRENT.equals(evt.getPropertyName())
                    && Boolean.FALSE.equals(evt.getNewValue())) {
                // a hardware clock can send the event from another thread
                ThreadingUtil.runOnGUIEventually(this::changeToInternalIfCurrentIsLost);
            }
        }
    }

    // Do not change back when the old clock can be current again: the user did
    // not ask for that, and a slow hardware clock would jump two times.
    private void changeToInternalIfCurrentIsLost() {
        TimeProvider lost = _currentTimeProvider;
        if (lost == null) {
            log.error("There is no current time provider", new Exception("traceback"));
            return;
        }
        if (lost.canBeCurrent()) {
            return;
        }
        changeToInternal(lost);
    }

    private void changeToInternal(@Nonnull TimeProvider lost) {
        TimeProvider internal = getInternalTimeProvider();
        if (internal == null) {
            log.error("There is no internal time provider", new Exception("traceback"));
            return;
        }
        if (internal == lost) {
            log.error("The internal time provider was lost", new Exception("traceback"));
            return;
        }
        log.warn("{} can no longer be the current time provider. The current time provider is now {}.",
                lost.getDisplayName(), internal.getDisplayName());
        setCurrentTimeProvider(internal);
        propertyChangeSupport.firePropertyChange(PROPERTY_CHANGE_CURRENT_TIME_PROVIDER_LOST, lost, internal);
    }

    /** {@inheritDoc} */
    @Override
    public void vetoableChange(PropertyChangeEvent evt) throws PropertyVetoException {
        Object bean = evt.getOldValue();
        if (bean == null) {
            return;
        }
        if (Manager.PROPERTY_CAN_DELETE.equals(evt.getPropertyName()) && bean == _currentTimeProvider) {
            // a warning that the user sees before the delete
            throw new PropertyVetoException(Bundle.getMessage("CurrentTimeProviderIsDeleted"), evt);
        } else if (Manager.PROPERTY_DO_DELETE.equals(evt.getPropertyName()) && bean == _currentTimeProvider) {
            // runOnGUI() waits, so the change occurs before the manager disposes the clock
            ThreadingUtil.runOnGUI(() -> changeToInternal(_currentTimeProvider));
        }
    }

    private TimeProvider getInternalTimeProvider() {
        // not the proxy manager: its makeSystemName() uses the default connection
        return _internalManager.getBySystemName(_internalManager.makeSystemName(InternalTimeProvider.DEFAULT_NAME));
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DefaultCurrentTimeProviderHandler.class);

}
