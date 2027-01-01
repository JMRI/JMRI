package jmri.jmrix.internal;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyVetoException;

import javax.annotation.Nonnull;

import jmri.time.implementation.InternalTimeProvider;
import jmri.time.implementation.SelectTimeProvider;
import jmri.managers.AbstractTimeProviderManager;
import jmri.time.TimeProvider;

/**
 * Implement a time provider manager for "Internal" time providers.
 *
 * @author Bob Jacobsen Copyright (C) 2006
 */
public class InternalTimeProviderManager extends AbstractTimeProviderManager {

    // kept, so that it is also available after dispose()
    private volatile SelectTimeProvider _mainTimeProvider;

    public InternalTimeProviderManager(InternalSystemConnectionMemo memo) {
        super(memo);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public SelectTimeProvider getTimeProvider() {
        SelectTimeProvider main = _mainTimeProvider;
        if (main == null) {
            // ProxyTimeProviderManager registers it
            main = (SelectTimeProvider) getBySystemName(makeSystemName(SelectTimeProvider.MAIN_NAME));
            if (main == null) {
                throw new IllegalStateException("There is no main time provider");
            }
            _mainTimeProvider = main;
        }
        return main;
    }

    /**
     * {@inheritDoc}
     * The internal time provider and the main time provider can't be deleted.
     */
    @Override
    public void deleteBean(@Nonnull TimeProvider bean, @Nonnull String property) throws PropertyVetoException {
        if (isInternalTimeProvider(bean)) {
            throw new PropertyVetoException(Bundle.getMessage("InternalTimeProviderCantBeDeleted"),
                    new PropertyChangeEvent(this, PROPERTY_DO_NOT_DELETE, bean, null));
        }
        if (isMainTimeProvider(bean)) {
            throw new PropertyVetoException(Bundle.getMessage("MainTimeProviderCantBeDeleted"),
                    new PropertyChangeEvent(this, PROPERTY_DO_NOT_DELETE, bean, null));
        }
        super.deleteBean(bean, property);
    }

    /**
     * {@inheritDoc}
     * The internal time provider and the main time provider can't be deregistered.
     * @throws IllegalArgumentException if the bean is one of them, or if another
     *         time provider follows the bean or can change to it
     */
    @Override
    public void deregister(@Nonnull TimeProvider bean) {
        if (isInternalTimeProvider(bean)) {
            throw new IllegalArgumentException("The internal time provider can't be deregistered");
        }
        if (isMainTimeProvider(bean)) {
            throw new IllegalArgumentException("The main time provider can't be deregistered");
        }
        super.deregister(bean);
    }

    private boolean isMainTimeProvider(@Nonnull TimeProvider bean) {
        return bean.getSystemName().equals(makeSystemName(SelectTimeProvider.MAIN_NAME));
    }

    private boolean isInternalTimeProvider(@Nonnull TimeProvider bean) {
        return bean.getSystemName().equals(makeSystemName(InternalTimeProvider.DEFAULT_NAME));
    }

}
