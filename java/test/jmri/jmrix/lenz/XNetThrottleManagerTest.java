package jmri.jmrix.lenz;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
//import org.slf4j.Logger;
//import org.slf4j.LoggerFactory;

/**
 * Test for the jmri.jmrix.lenz.XNetThrottleManager class
 *
 * @author Paul Bender
 * @author Egbert Broerse 2021
 */
public class XNetThrottleManagerTest extends jmri.managers.AbstractThrottleManagerTestBase {

    XNetInterfaceScaffold tc;
    XNetSystemConnectionMemo memo;

    @Override
    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();

        tc = new XNetInterfaceScaffold(new LenzCommandStation());
        memo = new XNetSystemConnectionMemo(tc);
        tm = new XNetThrottleManager(memo);
    }

    private class WatchedThrottle extends XNetThrottle {
        WatchedThrottle(jmri.LocoAddress address) {
            super(memo, address, XNetThrottleManagerTest.this.tc);
        }

        boolean isActive() {
            return active;
        }
    }

    /** An old throttle let go of leaves the loco with the one in use. */
    @Test
    public void testOldThrottleReleasedLeavesTheOneInUse() {
        jmri.DccLocoAddress addr = new jmri.DccLocoAddress(1203, true);
        WatchedThrottle old = new WatchedThrottle(addr);
        WatchedThrottle inUse = new WatchedThrottle(addr);
        jmri.jmrix.AbstractThrottleManager manager = (jmri.jmrix.AbstractThrottleManager) tm;
        manager.notifyThrottleKnown(old, addr);
        manager.notifyThrottleKnown(inUse, addr);
        inUse.addPropertyChangeListener(e -> { });
        
        tm.releaseThrottle(old, org.mockito.Mockito.mock(jmri.ThrottleListener.class));
        Assertions.assertFalse(old.isActive(), "it asks for no more");
        Assertions.assertTrue(inUse.isActive());
        Assertions.assertNotNull(tm.getThrottleInfo(addr, jmri.Throttle.SPEEDSETTING), "still held");
    }

    @AfterEach
    public  void tearDown() {
        tm.dispose(); // no listeners in XNetThrottleManager
        tm = null;
        memo.dispose();
        memo = null;
        if (tc != null) {
            tc.terminateThreads();
            //log.warn("numListeners()={}", ((XNetInterfaceScaffold)tc).numListeners());
        }
        tc = null;
        JUnitUtil.tearDown();
    }

    //private static final Logger log = LoggerFactory.getLogger(XNetThrottleManager.class);

}
