package jmri.jmrix.marklin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jmri.DccLocoAddress;
import jmri.LocoAddress;
import jmri.ThrottleManager;
import jmri.jmrix.marklin.mcan.cs2.Cs2DecoderCommands;
import jmri.util.JUnitUtil;
import jmri.SpeedStepMode;

import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
@SuppressWarnings("deprecation")
public class MarklinThrottleTest extends jmri.jmrix.AbstractThrottleTest {

    @Test
    public void testCTor() {
        assertNotNull(instance, "exists");
    }

    /**
     * Test of getIsForward method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testGetIsForward() {
        boolean expResult = true;
        boolean result = instance.getIsForward();
        assertEquals(expResult, result);
    }

    /**
     * Test of getSpeedIncrement method, of class AbstractThrottle.
     */
    @Override
    @Test
    public void testGetSpeedIncrement() {
        // a short DCC address gets the 128 step mode the throttle asks for
        float expResult = 1.0F/126.0F;
        float result = instance.getSpeedIncrement();
        assertEquals(expResult, result, 0.0);
    }

    /**
     * Test of getSpeedStepMode method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testGetSpeedStepMode() {
        SpeedStepMode expResult = SpeedStepMode.NMRA_DCC_128;
        SpeedStepMode result = instance.getSpeedStepMode();
        assertEquals(expResult, result);
    }

    /**
     * Test of setF0 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF0() {
        boolean f0 = false;
        instance.setF0(f0);
    }

    /**
     * Test of setF1 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF1() {
        boolean f1 = false;
        instance.setF1(f1);
    }

    /**
     * Test of setF2 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF2() {
        boolean f2 = false;
        instance.setF2(f2);
    }

    /**
     * Test of setF3 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF3() {
        boolean f3 = false;
        instance.setF3(f3);
    }

    /**
     * Test of setF4 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF4() {
        boolean f4 = false;
        instance.setF4(f4);
    }

    /**
     * Test of setF5 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF5() {
        boolean f5 = false;
        instance.setF5(f5);
    }

    /**
     * Test of setF6 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF6() {
        boolean f6 = false;
        instance.setF6(f6);
    }

    /**
     * Test of setF7 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF7() {
        boolean f7 = false;
        instance.setF7(f7);
    }

    /**
     * Test of setF8 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF8() {
        boolean f8 = false;
        instance.setF8(f8);
    }

    /**
     * Test of setF9 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF9() {
        boolean f9 = false;
        instance.setF9(f9);
    }

    /**
     * Test of setF10 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF10() {
        boolean f10 = false;
        instance.setF10(f10);
    }

    /**
     * Test of setF11 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF11() {
        boolean f11 = false;
        instance.setF11(f11);
    }

    /**
     * Test of setF12 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF12() {
        boolean f12 = false;
        instance.setF12(f12);
    }

    /**
     * Test of setF13 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF13() {
        boolean f13 = false;
        instance.setF13(f13);
    }

    /**
     * Test of setF14 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF14() {
        boolean f14 = false;
        instance.setF14(f14);
    }

    /**
     * Test of setF15 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF15() {
        boolean f15 = false;
        instance.setF15(f15);
    }

    /**
     * Test of setF16 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF16() {
        boolean f16 = false;
        instance.setF16(f16);
    }

    /**
     * Test of setF17 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF17() {
        boolean f17 = false;
        instance.setF17(f17);
    }

    /**
     * Test of setF18 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF18() {
        boolean f18 = false;
        instance.setF18(f18);
    }

    /**
     * Test of setF19 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF19() {
        boolean f19 = false;
        instance.setF19(f19);
    }

    /**
     * Test of setF20 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF20() {
        boolean f20 = false;
        instance.setF20(f20);
    }

    /**
     * Test of setF21 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF21() {
        boolean f21 = false;
        instance.setF21(f21);
    }

    /**
     * Test of setF22 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF22() {
        boolean f22 = false;
        instance.setF22(f22);
    }

    /**
     * Test of setF23 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF23() {
        boolean f23 = false;
        instance.setF23(f23);
    }

    /**
     * Test of setF24 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF24() {
        boolean f24 = false;
        instance.setF24(f24);
    }

    /**
     * Test of setF25 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF25() {
        boolean f25 = false;
        instance.setF25(f25);
    }

    /**
     * Test of setF26 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF26() {
        boolean f26 = false;
        instance.setF26(f26);
    }

    /**
     * Test of setF27 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF27() {
        boolean f27 = false;
        instance.setF27(f27);
    }

    /**
     * Test of setF28 method, of class AbstractThrottle.
     */
    @Test
    @Override
    public void testSetF28() {
        boolean f28 = false;
        instance.setF28(f28);
    }

    /**
     * Test of sendFunctionGroup1 method, of class AbstractThrottle.
     */
    @Test
    @Override
    @Disabled("Test requires further development")
    public void testSendFunctionGroup1() {
    }

    /**
     * Test of sendFunctionGroup2 method, of class AbstractThrottle.
     */
    @Test
    @Override
    @Disabled("Test requires further development")
    public void testSendFunctionGroup2() {
    }

    /**
     * Test of sendFunctionGroup3 method, of class AbstractThrottle.
     */
    @Test
    @Override
    @Disabled("Test requires further development")
    public void testSendFunctionGroup3() {
    }

    /**
     * Test of sendFunctionGroup4 method, of class AbstractThrottle.
     */
    @Test
    @Override
    @Disabled("Test requires further development")
    public void testSendFunctionGroup4() {
    }

    /**
     * Test of sendFunctionGroup5 method, of class AbstractThrottle.
     */
    @Test
    @Override
    @Disabled("Test requires further development")
    public void testSendFunctionGroup5() {
    }

    private boolean sentSpeedSteps(MarklinThrottle throttle, int step) {
        String expected = MarklinMessage.setLocoSpeedSteps(throttle.getCANAddress(), step).toString();
        return ((MarklinTrafficControlScaffold) memo.getTrafficController()).getSentMessages().stream()
                .anyMatch(m -> m.toString().equals(expected));
    }

    @Test
    public void testShortDccAddressSpeedSteps() {
        MarklinThrottle t = new MarklinThrottle(memo, new DccLocoAddress(3, LocoAddress.Protocol.DCC_SHORT));
        assertEquals(SpeedStepMode.NMRA_DCC_128, t.getSpeedStepMode(), "128 steps");
        assertTrue(sentSpeedSteps(t, MarklinConstants.STEPSHORT128), "short 128 step mode sent");

        t.setSpeedStepMode(SpeedStepMode.NMRA_DCC_28);
        assertEquals(SpeedStepMode.NMRA_DCC_28, t.getSpeedStepMode(), "28 steps");
        assertTrue(sentSpeedSteps(t, MarklinConstants.STEPSHORT28), "short 28 step mode sent");
    }

    @Test
    public void testLongDccAddressSpeedSteps() {
        // a long address below 100 is still long: the address says so
        MarklinThrottle t = new MarklinThrottle(memo, new DccLocoAddress(50, LocoAddress.Protocol.DCC_LONG));
        assertEquals(SpeedStepMode.NMRA_DCC_128, t.getSpeedStepMode(), "128 steps");
        assertTrue(sentSpeedSteps(t, MarklinConstants.STEPLONG128), "long 128 step mode sent");

        t.setSpeedStepMode(SpeedStepMode.NMRA_DCC_28);
        assertEquals(SpeedStepMode.NMRA_DCC_28, t.getSpeedStepMode(), "28 steps");
        assertTrue(sentSpeedSteps(t, MarklinConstants.STEPLONG28), "long 28 step mode sent");
    }

    @Test
    public void testPlainDccAddressSpeedSteps() {
        // a plain DCC address is long from 100, as before
        MarklinThrottle shortT = new MarklinThrottle(memo, new DccLocoAddress(50, LocoAddress.Protocol.DCC));
        assertTrue(sentSpeedSteps(shortT, MarklinConstants.STEPSHORT128), "short 128 step mode sent");
        MarklinThrottle longT = new MarklinThrottle(memo, new DccLocoAddress(150, LocoAddress.Protocol.DCC));
        assertTrue(sentSpeedSteps(longT, MarklinConstants.STEPLONG128), "long 128 step mode sent");
    }

    @Test
    public void testMotorolaSpeedStepsUnchanged() {
        MarklinThrottle t = new MarklinThrottle(memo, new DccLocoAddress(3, LocoAddress.Protocol.MOTOROLA));
        assertEquals(SpeedStepMode.NMRA_DCC_28, t.getSpeedStepMode(), "28 steps, as before");
    }

    /**
     * The control unit stops a locomotive when a cab changes its direction,
     * and reports the direction. The throttle tells of the stop, and the
     * locomotive stays stopped when a speed limit on it is set and lifted.
     */
    @Test
    public void testDirectionChangedByAnotherCabStops() {
        MarklinThrottle t = (MarklinThrottle) instance;
        t.setIsForward(true);
        t.setSpeedSetting(0.5f);
        java.util.List<Object> speeds = new java.util.ArrayList<>();
        t.addPropertyChangeListener(jmri.Throttle.SPEEDSETTING, e -> speeds.add(e.getNewValue()));

        t.reply(new MarklinReply(Cs2DecoderCommands.buildLocoDirectionReply(t.getCANAddress(), 2)));
        assertEquals(java.util.List.of(0.0f), speeds, "listeners told of the stop");
        assertEquals(0.0f, t.getSpeedSetting(), 0.0f, "stopped");

        jmri.jmrix.ThrottleSpeedLimits limits = new jmri.jmrix.ThrottleSpeedLimits();
        limits.setLimit(this, t.getLocoAddress(), 0.4f, "held");
        limits.clearLimit(this, t.getLocoAddress());
        JUnitUtil.waitFor(1750); // longer than it takes to be sure the stop isn't an old report
        assertEquals(0.0f, t.getSpeedSetting(), 0.0f, "still stopped");
    }

    private MarklinSystemConnectionMemo memo = null;

    @BeforeEach
    @Override
    public void setUp() {
        JUnitUtil.setUp();
        MarklinTrafficControlScaffold tc = new MarklinTrafficControlScaffold();
        memo = new MarklinSystemConnectionMemo(tc);
        memo.store(new MarklinThrottleManager(memo), ThrottleManager.class);
        jmri.InstanceManager.setDefault(jmri.ThrottleManager.class, memo.get(ThrottleManager.class));

        instance = new MarklinThrottle(memo, new jmri.DccLocoAddress(42,false));
    }

    @AfterEach
    @Override
    public void tearDown() {
        // no need to dispose of instance
        memo.getThrottleManager().dispose();
        memo.getTrafficController().terminateThreads();
        memo.dispose();
        memo = null;
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(MarklinThrottleTest.class);

}
