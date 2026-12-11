package jmri.jmrix.can.cbus;

import jmri.CabSignal;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.LocoAddress;
import jmri.managers.AbstractCabSignalManager;

// import org.slf4j.Logger;
// import org.slf4j.LoggerFactory;

/**
 * CBUS implementation of the {@link jmri.CabSignalManager} interface.
 *
 * <hr>
 * This file is part of JMRI.
 * <p>
 * JMRI is free software; you can redistribute it and/or modify it under the
 * terms of version 2 of the GNU General Public License as published by the Free
 * Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Paul Bender Copyright (C) 2019
 * @author Steve Young Copyright (C) 2019 
 */
public class CbusCabSignalManager extends AbstractCabSignalManager {

    private final CanSystemConnectionMemo _memo;

    public CbusCabSignalManager(CanSystemConnectionMemo memo){
        super();
        _memo = memo;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    protected CabSignal createCabSignal(LocoAddress address){
           return new CbusCabSignal(_memo,address);
    }

    /**
     * Send every cab signal's aspect again, as when a setting that changes what
     * is sent has been changed. Cab signals that are not active, or are paused,
     * send nothing.
     * @since 5.19.2
     */
    public void resendCabSignals() {
        for (CabSignal cabSignal : getCabSignalArray()) {
            cabSignal.forwardCabSignalToLayout();
        }
    }

    // private static final Logger log = LoggerFactory.getLogger(CbusCabSignalManager.class);
}
