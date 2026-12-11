package jmri.jmrix.can.cbus;

import jmri.CabSignal;
import jmri.DccLocoAddress;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.TrafficControllerScaffold;
import jmri.util.JUnitUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 * @author Paul Bender Copyright (C) 2019
 */
public class CbusCabSignalManagerTest {

    @Test
    public void testCtor() {
        
        CanSystemConnectionMemo memo = new CanSystemConnectionMemo();
        CbusCabSignalManager t = new CbusCabSignalManager(memo);
        Assert.assertNotNull("exists",t);
    }

    @Test
    public void testResendCabSignals() {
        CanSystemConnectionMemo memo = new CanSystemConnectionMemo();
        TrafficControllerScaffold tc = new TrafficControllerScaffold();
        memo.setTrafficController(tc);
        CbusCabSignalManager t = new CbusCabSignalManager(memo);
        CabSignal active = t.getCabSignal(new DccLocoAddress(1234, true));
        CabSignal inactive = t.getCabSignal(new DccLocoAddress(3, false));
        active.setCabSignalActive(true);
        inactive.setCabSignalActive(false);
        int before = tc.outbound.size();

        t.resendCabSignals();
        Assertions.assertEquals(before + 1, tc.outbound.size(), "only the active cab signal sends");
        Assertions.assertEquals(CbusConstants.CBUS_CABDAT, tc.outbound.get(before).getElement(0));
        Assertions.assertEquals(0xC4, tc.outbound.get(before).getElement(1), "loco 1234, long address: 0xC000 set");
        Assertions.assertEquals(0xD2, tc.outbound.get(before).getElement(2), "loco 1234, low byte");

        active.setMasterCabSigPauseActive(true);
        int paused = tc.outbound.size();
        t.resendCabSignals();
        Assertions.assertEquals(paused, tc.outbound.size(), "a paused cab signal sends nothing");

        t.dispose();
        tc.terminateThreads();
        memo.dispose();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initMemoryManager();
        jmri.InstanceManager.setDefault(jmri.BlockManager.class, new jmri.BlockManager());
        JUnitUtil.initLayoutBlockManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(CbusCabSignalManagerTest.class);

}
