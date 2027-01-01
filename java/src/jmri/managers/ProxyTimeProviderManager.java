package jmri.managers;

import jmri.time.TimeProvider;

import javax.annotation.Nonnull;

import jmri.*;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.time.implementation.ComputerTimeProvider;
import jmri.time.implementation.SelectTimeProvider;

/**
 * Implementation of a TimeProviderManager that can serve as a proxy for multiple
 * system-specific implementations.
 *
 * @author Bob Jacobsen Copyright (C) 2003, 2010
 */
public class ProxyTimeProviderManager extends AbstractProxyManager<TimeProvider>
        implements TimeProviderManager, InstanceManagerAutoInitialize {

    private volatile TimeProviderManager _internalManager;

    @Override
    public void initialize() {
        // the internal manager's prefix, so the clocks are on the internal connection
        Manager<TimeProvider> internalManager = getInternalManager();
        // InternalSystemConnectionMemo.getTimeProviderManager() adds its manager
        // to the proxy only on the call that makes the manager. If the memo
        // made the manager before this proxy, the proxy does not get it, and
        // register() below fails. This occurs in tests when a task on the GUI
        // thread asks for this manager while InstanceManager is cleared.
        addManager(internalManager);
        // in that case the manager can already have the time providers, and to
        // register them again fails, so use the time providers that are there
        String internalName = internalManager.makeSystemName(InternalTimeProvider.DEFAULT_NAME);
        TimeProvider internalTimeProvider = internalManager.getBySystemName(internalName);
        if (internalTimeProvider == null) {
            InternalTimeProvider newInternalTimeProvider = new InternalTimeProvider(internalName).init();
            // a new fast clock runs, as SimpleTimebase does; a panel file's isRunning is applied after this
            newInternalTimeProvider.start();
            register(newInternalTimeProvider);
            internalTimeProvider = newInternalTimeProvider;
        }
        String systemClockName = internalManager.makeSystemName("SystemClock");
        if (internalManager.getBySystemName(systemClockName) == null) {
            register(new ComputerTimeProvider(systemClockName).init());
        }
        String mainName = internalManager.makeSystemName(SelectTimeProvider.MAIN_NAME);
        if (internalManager.getBySystemName(mainName) == null) {
            register(new SelectTimeProvider(mainName, internalTimeProvider).init());
        }
    }

    /**
     * {@inheritDoc}
     * A manager that is already present is ignored without a warning.
     */
    @Override
    public void addManager(@Nonnull Manager<TimeProvider> m) {
        // If InternalSystemConnectionMemo.getTimeProviderManager() is called before
        // there is a proxy, initialize() adds the internal manager, and then the
        // memo adds it again.
        if (!getManagerList().contains(m)) {
            super.addManager(m);
        }
    }

    @Override
    public void dispose() {
        // stop the clocks' timers, which would otherwise keep running
        getNamedBeanSet().forEach(TimeProvider::dispose);
        super.dispose();
    }

    @Override
    protected TimeProviderManager makeInternalManager() {
        // It has been observed on GitHub CI tests that the internal manager
        // has been created twice. We want to prevent that.
        if (_internalManager == null) {
            synchronized(this) {
                if (_internalManager == null) {
                    _internalManager = jmri.InstanceManager.getDefault(jmri.jmrix.internal.InternalSystemConnectionMemo.class).getTimeProviderManager();
                }
            }
        }
        return _internalManager;
    }

    /** {@inheritDoc} */
    @Override
    public final int getXMLOrder() {
        return Manager.TIMEPROVIDERS;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Nonnull
    public final String getBeanTypeHandled(boolean plural) {
        return Bundle.getMessage(plural ? "BeanNameTimeProviders" : "BeanNameTimeProvider");
    }

    /** {@inheritDoc} */
    @Override
    public final Class<TimeProvider> getNamedBeanClass() {
        return TimeProvider.class;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public final TimeProvider getTimeProvider() {
        return makeInternalManager().getTimeProvider();
    }

    // initialize logging
//    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ProxyClockManager.class);

}
