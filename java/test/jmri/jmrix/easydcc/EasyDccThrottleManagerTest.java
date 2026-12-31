package jmri.jmrix.easydcc;

import jmri.util.JUnitUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class EasyDccThrottleManagerTest extends jmri.managers.AbstractThrottleManagerTestBase {

    private EasyDccTrafficControlScaffold tc = null;
    private EasyDccSystemConnectionMemo memo = null;

    @Test
    public void testCTor() {
        // infrastructure objects
        Assert.assertNotNull("exists",tm);
    }

    /** An old throttle let go of leaves the loco with the one in use. */
    @Test
    public void testOldThrottleReleasedLeavesTheOneInUse() {
        jmri.DccLocoAddress addr = new jmri.DccLocoAddress(1203, true);
        EasyDccThrottle old = new EasyDccThrottle(memo, addr);
        EasyDccThrottle inUse = new EasyDccThrottle(memo, addr);
        jmri.jmrix.AbstractThrottleManager manager = (jmri.jmrix.AbstractThrottleManager) tm;
        manager.notifyThrottleKnown(old, addr);
        manager.notifyThrottleKnown(inUse, addr);
        inUse.addPropertyChangeListener(e -> { });
        tc.outbound.clear();
        tm.releaseThrottle(old, org.mockito.Mockito.mock(jmri.ThrottleListener.class));
        Assertions.assertEquals(0, tc.outbound.size(), "the loco isn't taken off the queue");
        Assertions.assertNotNull(tm.getThrottleInfo(addr, jmri.Throttle.SPEEDSETTING), "still held");
    }

    @BeforeEach
    @Override
    public void setUp() {
        JUnitUtil.setUp();
        tc = new EasyDccTrafficControlScaffold(null);
        memo = new EasyDccSystemConnectionMemo(tc);
        tm = new EasyDccThrottleManager(memo);
    }

    @AfterEach
    public void tearDown() {
        tm.dispose();
        tm = null;
        memo.dispose();
        memo = null;
        tc.terminateThreads();
        tc = null;
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(EasyDccThrottleManagerTest.class);

}
