package jmri.jmrix.internal;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyVetoException;

import javax.annotation.Nonnull;

import jmri.time.implementation.DefaultCurrentTimeProviderHandler;
import jmri.time.implementation.InternalTimeProvider;
import jmri.managers.AbstractTimeProviderManager;
import jmri.time.CurrentTimeProviderHandler;
import jmri.time.TimeProvider;

/**
 * Implement a time provider manager for "Internal" time providers.
 *
 * @author Bob Jacobsen Copyright (C) 2006
 */
public class InternalTimeProviderManager extends AbstractTimeProviderManager {

    private final CurrentTimeProviderHandler _currentTimeProviderHandler;

    public InternalTimeProviderManager(InternalSystemConnectionMemo memo) {
        super(memo);
        _currentTimeProviderHandler = new DefaultCurrentTimeProviderHandler(this);
    }

    @Override
    public CurrentTimeProviderHandler getCurrentTimeProviderHandler() {
        return _currentTimeProviderHandler;
    }

    /**
     * {@inheritDoc}
     * The internal time provider can't be deleted. It is the fallback when the
     * current time provider is lost.
     */
    @Override
    public void deleteBean(@Nonnull TimeProvider bean, @Nonnull String property) throws PropertyVetoException {
        if (isInternalTimeProvider(bean)) {
            throw new PropertyVetoException(Bundle.getMessage("InternalTimeProviderCantBeDeleted"),
                    new PropertyChangeEvent(this, PROPERTY_DO_NOT_DELETE, bean, null));
        }
        super.deleteBean(bean, property);
    }

    /**
     * {@inheritDoc}
     * The internal time provider can't be deregistered.
     */
    @Override
    public void deregister(@Nonnull TimeProvider bean) {
        if (isInternalTimeProvider(bean)) {
            log.error("The internal time provider can't be deregistered", new Exception("traceback"));
            return;
        }
        super.deregister(bean);
    }

    private boolean isInternalTimeProvider(@Nonnull TimeProvider bean) {
        return bean.getSystemName().equals(makeSystemName(InternalTimeProvider.DEFAULT_NAME));
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(InternalTimeProviderManager.class);

}
