package jmri.managers;

import jmri.time.TimeProvider;

import javax.annotation.Nonnull;

import jmri.*;
import jmri.time.CurrentTimeProviderHandler;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.time.implementation.ComputerTimeProvider;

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
        InternalTimeProvider internalTimeProvider = new InternalTimeProvider(internalManager.makeSystemName(InternalTimeProvider.DEFAULT_NAME)).init();
        // a new fast clock runs, as SimpleTimebase does; a panel file's isRunning is applied after this
        internalTimeProvider.start();
        register(internalTimeProvider);
        TimeProvider systemClock = new ComputerTimeProvider(internalManager.makeSystemName("SystemClock")).init();
        register(systemClock);
        getCurrentTimeProviderHandler().setCurrentTimeProvider(internalTimeProvider);
        // the handler warns before the current clock is deleted, and then changes to the internal clock
        addVetoableChangeListener(getCurrentTimeProviderHandler());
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

    @Override
    public CurrentTimeProviderHandler getCurrentTimeProviderHandler() {
        return makeInternalManager().getCurrentTimeProviderHandler();
    }

    @Override
    public final TimeProvider getCurrentTimeProvider() {
        return getCurrentTimeProviderHandler().getCurrentTimeProvider();
    }

    // initialize logging
//    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ProxyClockManager.class);

}
