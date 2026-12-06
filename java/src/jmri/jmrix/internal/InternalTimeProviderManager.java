package jmri.jmrix.internal;

import jmri.time.implementation.DefaultCurrentTimeProviderHandler;
import jmri.managers.AbstractTimeProviderManager;
import jmri.time.CurrentTimeProviderHandler;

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


//    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(InternalClockManager.class);

}
