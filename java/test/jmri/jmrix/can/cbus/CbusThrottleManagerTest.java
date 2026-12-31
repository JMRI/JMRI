package jmri.jmrix.can.cbus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.util.List;
import java.util.stream.Collectors;

import javax.annotation.Nonnull;

import jmri.*;
import jmri.jmrit.throttle.preferences.ThrottlesPreferences;
import jmri.jmrix.can.*;
import jmri.jmrix.can.cbus.node.CbusNode;
import jmri.jmrix.can.cbus.node.CbusNodeTableDataModel;

import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class CbusThrottleManagerTest extends jmri.managers.AbstractThrottleManagerTestBase {

    @Test
    public void testCbusThrottleManagerCTor() {
        assertNotNull( tm, "exists");
    }

    @Test
    public void testIncomingFunctions() {
        assumeFalse( Boolean.getBoolean("jmri.skipTestsRequiringSeparateRunning"), "Ignoring intermittent test");

        // CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        assertNotNull( tm, "exists");
        DccLocoAddress addr = new DccLocoAddress(1234,true);

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();
        tm.requestThrottle(addr,throtListen,true);

        assertEquals( "[78] 40 C4 D2",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        // Allocate engine session 1 with all functions set to 0
        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0xc4, 0xd2, 0,0,0 },0x12 );
        ((CbusThrottleManager)tm).reply(r);

        JUnitUtil.waitFor(()-> (tm.getThrottleUsageCount(addr)>0), "throttle didn't create");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(0)), "F0 init");

        r = new CanReply( new int[]{CbusConstants.CBUS_DFUN, 1, 0x00, 0x00 },0x12 );
        ((CbusThrottleManager)tm).reply(r);

        r.setElement(2, 1);
        r.setElement(3, 0x1f);
        ((CbusThrottleManager)tm).reply(r);
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(0)), "F0 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(1)), "F1 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(2)), "F2 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(3)), "F3 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(4)), "F4 on");
        r.setElement(3, 0x00);
        ((CbusThrottleManager)tm).reply(r);
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(0)), "F0 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(1)), "F1 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(2)), "F2 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(3)), "F3 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(4)), "F4 off");
        r.setElement(2, 2);
        r.setElement(3, 0x0f);
        ((CbusThrottleManager)tm).reply(r);
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(5)), "F5 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(6)), "F6 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(7)), "F7 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(8)), "F8 on");
        r.setElement(3, 0x00);
        ((CbusThrottleManager)tm).reply(r);
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(5)), "F5 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(6)), "F6 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(7)), "F7 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(8)), "F8 off");

        r.setElement(2, 3);
        r.setElement(3, 0x0f);
        ((CbusThrottleManager)tm).reply(r);
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(9)), "F9 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(10)), "F10 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(11)), "F11 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(12)), "F12 on");
        r.setElement(3, 0x00);
        ((CbusThrottleManager)tm).reply(r);
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(9)), "F9 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(10)), "F10 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(11)), "F11  off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(12)), "F12  off");

        r.setElement(2, 4);
        r.setElement(3, 0xff);
        ((CbusThrottleManager)tm).reply(r);
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(13)), "F13 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(14)), "F14 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(15)), "F15 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(16)), "F16 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(17)), "F17 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(18)), "F18 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(19)), "F19 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(20)), "F20 on");

        r.setElement(3, 0x00);
        ((CbusThrottleManager)tm).reply(r);
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(13)), "F13 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(14)), "F14 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(15)), "F15 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(16)), "F16 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(17)), "F17 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(18)), "F18 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(19)), "F19 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(20)), "F20 off");

        r.setElement(2, 5);
        r.setElement(3, 0xff);
        ((CbusThrottleManager)tm).reply(r);
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(21)), "F21 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(22)), "F22 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(23)), "F23 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(24)), "F24 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(25)), "F25 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(26)), "F26 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(27)), "F27 on");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(28)), "F28 on");
        r.setElement(3, 0x00);
        ((CbusThrottleManager)tm).reply(r);
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(21)), "F21 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(22)), "F22 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(23)), "F23 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(24)), "F24 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(25)), "F25 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(26)), "F26 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(27)), "F27 off");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.getFunctionString(28)), "F28 off");

    }

    @Test
    public void testIncomingFunctionsDecimal() {

        assertNotNull( tm, "exists");
        DccLocoAddress addr = new DccLocoAddress(221,true);

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();
        tm.requestThrottle(addr,throtListen,true);

        assertEquals( "[78] 40 C0 DD",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        // Allocate engine session 1 with all functions set to 0
        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0xc0, 0xdd, 0,0,0 },0x12 );
        ((CbusThrottleManager)tm).reply(r);

        JUnitUtil.waitFor(()->{ return(tm.getThrottleInfo(addr,"F0")!=null); }, "throttle not created");
        r = new CanReply( new int[]{CbusConstants.CBUS_DFNON, 1, 0 },0x12 );
        r.setElement(2, 0xff);
        ((CbusThrottleManager)tm).reply(r);
        JUnitAppender.assertWarnMessageStartingWith("Unhandled update function number: 255");

        for ( int i=0 ; (i < 29 ) ; i++){
            String _f = "F" + i;
            r.setElement(0, CbusConstants.CBUS_DFNON);
            r.setElement(2, i);
            ((CbusThrottleManager)tm).reply(r);
            JUnitUtil.waitFor(()->{ return(tm.getThrottleInfo(addr,_f).equals(true)); }, "Function loop on " + i);
            // Assert.assertEquals("Function loop on " + i,true,cbtmb.getThrottleInfo(addr,_f));
            r.setElement(0, CbusConstants.CBUS_DFNOF);
            ((CbusThrottleManager)tm).reply(r);
            JUnitUtil.waitFor(()->{ return(tm.getThrottleInfo(addr,_f).equals(false)); }, "Function loop off " + i);
        }

    }

    @Test
    public void testIncomingSpeedDirection() {
        assumeFalse( Boolean.getBoolean("jmri.skipTestsRequiringSeparateRunning"), "Ignoring intermittent test");

        CbusThrottleManager cbtmb = (CbusThrottleManager) tm;
        assertNotNull( cbtmb, "exists");
        DccLocoAddress addr = new DccLocoAddress(422,true);

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();
        cbtmb.requestThrottle(addr,throtListen,true);

        assertEquals( "[78] 40 C1 A6",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        // Allocate engine session 1 with all functions set to 0
        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0xc1, 0xa6, 0,0,0 },0x12 );
        ((CbusThrottleManager)tm).reply(r);

        JUnitUtil.waitFor(()->{ return(cbtmb.getThrottleInfo(addr,"F0")!=null); }, "reply didn't arrive");

        assertEquals( 0f, (float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting");
        assertEquals( (1.0f/126.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDINCREMENT),0.1f, "speed increment");
        assertEquals( SpeedStepMode.NMRA_DCC_128,cbtmb.getThrottleInfo(addr,Throttle.SPEEDSTEPMODE),
            "speed step mode");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 0 },0x12 );
        cbtmb.reply(r);
        assertEquals( 0.0f, (float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f,
            "speed setting 0");

        JUnitUtil.waitFor(()->{ return(cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD).equals(false)); }, "Throttle didn't update");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 0");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 77, 77 },0x12 );
        cbtmb.reply(r);
        assertEquals( 0.0f, (float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f,
            "different session speed unchanged");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 1 },0x12 );
        cbtmb.reply(r);
        assertEquals( -1.0f, (float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting 1");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 1");

        r.setElement(2, 2);
        cbtmb.reply(r);
        assertEquals( (1.0f/126.0f), (float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "speed setting 2");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 2");

        r.setElement(2, 77);
        cbtmb.reply(r);
        assertEquals( (76.0f/126.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "speed setting 77");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 77");

        r.setElement(2, 126);
        cbtmb.reply(r);
        assertEquals( (125.0f/126.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "speed setting 126");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 126");

        r.setElement(2, 127);
        cbtmb.reply(r);
        assertEquals( (1.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting 127");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 127");

        r.setElement(2, 128);
        cbtmb.reply(r);
        assertEquals( (0.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting 128");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 128");

        r.setElement(2, 129);
        cbtmb.reply(r);
        assertEquals( -1.0f, (float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting 129");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 129");

        r.setElement(2, 130);
        cbtmb.reply(r);
        assertEquals( (1.0f/126.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "speed setting 130");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 130");

        r.setElement(2, 211);
        cbtmb.reply(r);
        assertEquals( (82.0f/126.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "speed setting 211");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 211");

        r.setElement(2, 254);
        cbtmb.reply(r);
        assertEquals( (125.0f/126.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "speed setting 254");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 254");

        r.setElement(2, 255);
        cbtmb.reply(r);
        assertEquals( (1.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting 255");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 255");

        r = new CanReply( new int[]{CbusConstants.CBUS_ESTOP },0x12 );
        cbtmb.reply(r);
        assertEquals( (-1.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting estop");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "estop forward");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 77 },0x12 );
        cbtmb.reply(r);
        assertEquals( (76.0f/126.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting before reverse estop 77");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward b4 estop 77");
        r = new CanReply( new int[]{CbusConstants.CBUS_ESTOP },0x12 );
        cbtmb.reply(r);
        assertEquals( (-1.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "speed setting estop");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "estop reverse");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 255 },0x12 );
        cbtmb.reply(r);
        assertEquals( (1.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting 255");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward 255");

        r = new CanReply( new int[]{CbusConstants.CBUS_RESTP },0x12 );
        cbtmb.reply(r);
        assertEquals( (-1.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting r estop");
        assertTrue( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "restop forward");


        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 77 },0x12 );
        cbtmb.reply(r);
        assertEquals( (76.0f/126.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting before reverse restop 77");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward b4 restop 77");
        r = new CanReply( new int[]{CbusConstants.CBUS_RESTP },0x12 );
        cbtmb.reply(r);
        assertEquals( (-1.0f),(float) cbtmb.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "speed setting restop");
        assertFalse( (boolean) cbtmb.getThrottleInfo(addr,Throttle.ISFORWARD), "restop reverse");

    }

    @Test
    public void testMessage() {
        assumeFalse( Boolean.getBoolean("jmri.skipTestsRequiringSeparateRunning"), "Ignoring intermittent test");

        assertNotNull( tm, "exists");
        DccLocoAddress addr = new DccLocoAddress(1234,true);

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();
        tm.requestThrottle(addr,throtListen,true);

        assertEquals( "[78] 40 C4 D2",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        // Allocate engine session 1 with all functions set to 0
        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0xc4, 0xd2, 0,0,0 },0x12 );
        ((CbusThrottleManager)tm).reply(r);

        JUnitUtil.waitFor(()->{ return(tm.getThrottleInfo(addr,"F0")!=null); }, "Throttle didn't create");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 88 },0x12 );
        r.setExtended(true);
        ((CbusThrottleManager)tm).reply(r);
        assertEquals( 0f, (float)tm.getThrottleInfo(addr,Throttle.SPEEDSETTING));

        r.setExtended(false);
        r.setRtr(true);
        ((CbusThrottleManager)tm).reply(r);
        assertEquals( 0f, (float)tm.getThrottleInfo(addr,Throttle.SPEEDSETTING));

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 77 },0x12 );
        // rtr and extended both false by default

        ((CbusThrottleManager)tm).reply(r);

        JUnitUtil.waitFor(()->{ return(((float)tm.getThrottleInfo(addr,Throttle.SPEEDSETTING))!=0f); }, "Speed command not received");
        assertEquals( (76.0f/126.0f), (float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "msg speed setting before reverse estop 77");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.ISFORWARD), "msg is forward b4 estop 77");
        CanMessage m = new CanMessage( new int[]{CbusConstants.CBUS_RESTP },0x12 );
        ((CbusThrottleManager)tm).message(m);
        assertEquals( (-1.0f),(float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "msg speed setting estop");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.ISFORWARD), "msg estop reverse");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 44, 77 },0x12 );
        ((CbusThrottleManager)tm).reply(r);
        assertEquals( -1.0f, (float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "msg speed setting unchanged wrong address");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 77 },0x12 );
        ((CbusThrottleManager)tm).reply(r);
        assertEquals( (76.0f/126.0f),(float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "msg speed setting before reverse estop 77");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.ISFORWARD), "msg is forward b4 estop 77");
        m = new CanMessage( new int[]{CbusConstants.CBUS_ESTOP },0x12 );

        m.setExtended(true);
        ((CbusThrottleManager)tm).message(m);
        assertEquals( (76.0f/126.0f),(float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "msg speed setting Extended CAN ignored");

        m.setExtended(false);
        m.setRtr(true);
        ((CbusThrottleManager)tm).message(m);
        assertEquals( (76.0f/126.0f),(float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "msg speed setting Rtr CAN ignored");

        m.setRtr(false);
        ((CbusThrottleManager)tm).message(m);

        assertEquals( (-1.0f),(float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.01f, "msg speed setting estop");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.ISFORWARD), "msg estop reverse");

        r = new CanReply( new int[]{CbusConstants.CBUS_DSPD, 1, 77 },0x12 );
        ((CbusThrottleManager)tm).reply(r);
        assertEquals( (76.0f/126.0f),(float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "msg speed setting before reverse estop 77");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.ISFORWARD), "msg is forward b4 estop 77");
        m = new CanMessage( new int[]{CbusConstants.CBUS_DSPD, 1, 99 },0x12 );
        ((CbusThrottleManager)tm).message(m);
        assertEquals( (76.0f/126.0f),(float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "msg speed does not change");
        assertFalse( (boolean)tm.getThrottleInfo(addr,Throttle.ISFORWARD), "msg estop reverse");

        m.setElement(2, 1);
        ((CbusThrottleManager)tm).message(m);
        assertEquals( -1.0f, (float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "msg speed change estop");
        assertFalse( (boolean) tm.getThrottleInfo(addr,Throttle.ISFORWARD), "msg estop reverse");

        m.setElement(2, 129);
        ((CbusThrottleManager)tm).message(m);
        assertEquals( -1.0f, (float) tm.getThrottleInfo(addr,Throttle.SPEEDSETTING),0.1f, "msg speed change estop");
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.ISFORWARD), "msg estop reverse");

        m = new CanMessage( new int[]{CbusConstants.CBUS_KLOC, 22 },0x12 );
        ((CbusThrottleManager)tm).message(m);
        assertTrue( (boolean) tm.getThrottleInfo(addr,Throttle.ISFORWARD), "addr unchanged as no session number match");

        m = new CanMessage( new int[]{CbusConstants.CBUS_KLOC, 1 },0x12 );
        ((CbusThrottleManager)tm).message(m);

        assertNull( tm.getThrottleInfo(addr,Throttle.SPEEDSETTING), "session cancelled");

    }

    @Test
    public void testCbdispose() {

        DccLocoAddress addr = new DccLocoAddress(555,true);
        assertEquals( 0, tm.getThrottleUsageCount(addr), "throttle use 0");
        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();
        tm.requestThrottle(addr,throtListen,true);

        assertEquals( "[78] 40 C2 2B",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        // Allocate engine session 1 with all functions set to 0
        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0xc2, 0x2b, 0,0,0 },0x12 );
        ((CbusThrottleManager)tm).reply(r);

        CbusThrottle cbt = new CbusThrottle(memo,addr,1);
        JUnitUtil.waitFor(()-> tm.getThrottleUsageCount(addr)>0, "Throttle count did not increase");
        assertEquals( 1, tm.getThrottleUsageCount(addr), "throttle use 1");

        assertTrue( tm.disposeThrottle(cbt,throtListen));
        JUnitUtil.waitFor(()->{ return(tm.getThrottleUsageCount(addr)==0); },
            "Throttle Count did not go 0 on dispose, add retry rule for this if regular?");
        assertEquals( 0, tm.getThrottleUsageCount(addr), "disposed throttle use 0");
        assertNull( tm.getThrottleInfo(addr,Throttle.getFunctionString(28)), "NULL");

        assertFalse(tm.disposeThrottle(null,throtListen));

    }

    private class CancelRequestThrottleListen implements ThrottleListener {

        private boolean failedRequest;
        String lastNotification = "";

        @Override
        public void notifyThrottleFound(DccThrottle t){
            throttle = t;
            lastNotification = "created a throttle";
        }

        @Override
        public void notifyFailedThrottleRequest(LocoAddress address, String reason){
            failedRequest = true;
            lastNotification = "Throttle request failed for " + address + " because " + reason;
        }

        @Override
        public void notifyDecisionRequired(LocoAddress address, DecisionType question) {
            // this is a never-stealing impelementation.
            if ( question == DecisionType.STEAL ){
                InstanceManager.throttleManagerInstance().cancelThrottleRequest(address, this);
                lastNotification = "1: Got a Steal question "+ address;
            }
            if ( question == DecisionType.SHARE ){
                InstanceManager.throttleManagerInstance().cancelThrottleRequest(address, this);
                lastNotification = "1: Got a Share question "+ address;
            }
            if ( question == DecisionType.STEAL_OR_SHARE ){
                InstanceManager.throttleManagerInstance().cancelThrottleRequest(address, this);
                lastNotification = "1: Got a Steal OR Share question "+ address;
            }
        }

        boolean getFailedRequest() {
            return failedRequest;
        }

        @Nonnull
        String getLastNotification() {
            return lastNotification;
        }

    }

    private class StealRequestThrottleListen extends CancelRequestThrottleListen{
        @Override
        public void notifyDecisionRequired(LocoAddress address, DecisionType question) {

            if ( question == DecisionType.STEAL ){
                InstanceManager.throttleManagerInstance().responseThrottleDecision(address, null, DecisionType.STEAL );
                lastNotification = "2: Got a Steal question " + address;
            }
            if ( question == DecisionType.SHARE ){
                InstanceManager.throttleManagerInstance().cancelThrottleRequest(address, this);
                lastNotification = "2: Got a Share question " + address;
            }
            if ( question == DecisionType.STEAL_OR_SHARE ){
                InstanceManager.throttleManagerInstance().responseThrottleDecision(address, null, DecisionType.STEAL );
                lastNotification = "2: Got a steal OR share question " + address;
            }
        }
    }

    // Failed Throttle request when unable to steal / share the session
    // as no command station reporting as a node
    @Test
    public void testCreateCbusThrottleStealScenario1() {

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();

        memo.setDisabled(true); // disable access to memo.get(CommandStation.class);

        tm.requestThrottle(129, throtListen, true);
        assertEquals( "[78] 40 C0 81",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");
        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x81, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);
        assertEquals( "Throttle request failed for 129(L) because Loco address 129 taken",
            throtListen.getLastNotification());
        assertTrue( throtListen.getFailedRequest(), "No steal or share request");
    }

    @Test
    public void testCreateCbusThrottleStealScenario2() {

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();

        CbusNodeTableDataModel nodemodel = memo.get(CbusConfigurationManager.class)
            .provide(CbusNodeTableDataModel.class);

        // register a command station in the node table so can be found by the Command Station
        CbusNode cs = nodemodel.provideNodeByNodeNum(65534);
        cs.setCsNum(0); // Command Station 0 is master command station
        cs.getNodeParamManager().setParameters(new int[]{7,165,4,10,0,0,255,4}); // in this test we emaulate a CANCMD v4
        cs.getNodeNvManager().setNV(2, 0b00000110); // steal + share enabled

        tm.requestThrottle(141, throtListen, true);
        assertEquals( "[78] 40 C0 8D",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertEquals("1: Got a Steal OR Share question 141(L)",
            throtListen.getLastNotification());
        // which was cancelled by the throttlelistener

        cs.getNodeNvManager().setNV(2, 0b00000010); // steal only enabled


        tm.requestThrottle(141, throtListen, true);
        assertEquals( "[78] 40 C0 8D",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 2, tc.outbound.size(), "count is correct");

        r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertEquals("1: Got a Steal question 141(L)",
            throtListen.getLastNotification());
        // which was cancelled by the throttlelistener

        cs.getNodeNvManager().setNV(2, 0b00000100); // share only enabled

        tm.requestThrottle(141, throtListen, true);
        assertEquals( "[78] 40 C0 8D",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x61 RLOC Request Loco");
        assertEquals( 3, tc.outbound.size(), "count is correct");

        r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertEquals("1: Got a Share question 141(L)",
            throtListen.getLastNotification());
        // which was cancelled by the throttlelistener

        nodemodel.dispose();
    }

    // test default share attempt when no options checked
    @Test
    public void testCreateCbusThrottleDefaultShareScenario() {

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();

        CbusNodeTableDataModel nodemodel = memo.get(CbusConfigurationManager.class)
            .provide(CbusNodeTableDataModel.class);

        // register a command station in the node table so can be found by the Command Station
        CbusNode cs = nodemodel.provideNodeByNodeNum(65534);
        cs.setCsNum(0); // Command Station 0 is master command station
        cs.getNodeParamManager().setParameters(new int[]{7,165,4,10,0,0,255,4}); // in this test we emaulate a CANCMD v4
        cs.getNodeNvManager().setNV(2, 0b00000110); // steal + share enabled

        ((CbusThrottleManager)tm).requestThrottle(141, throtListen, false);
        assertEquals( "[78] 40 C0 8D",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco"); //
        assertEquals( 1, tc.outbound.size(), "count is correct");

        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertEquals( "[78] 61 C0 8D 02",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 GLOC Request Share Loco");
        assertEquals( 2, tc.outbound.size(), "count is correct");
        assertFalse( throtListen.getFailedRequest(), "not yet failed");

        r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertTrue( throtListen.getFailedRequest(), "Failed on 2nd attempt");
        assertEquals("Throttle request failed for 141(L) because Loco address 141 taken",
            throtListen.getLastNotification());

        nodemodel.dispose();
    }

    // test steal attempt when silent steal checked
    @Test
    public void testCreateCbusThrottleSilentStealCheckedScenario() {

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();

        CbusNodeTableDataModel nodemodel = memo.get(CbusConfigurationManager.class)
            .provide(CbusNodeTableDataModel.class);

        // register a command station in the node table so can be found by the Command Station
        CbusNode cs = new CbusNode(memo, 65534);
        cs.setCsNum(0); // Command Station 0 is master command station
        // in this test we emulate a CANCMD v4 but with just 10 NVs
        cs.getNodeParamManager().setParameters(new int[]{7,165,4,10,0,0,10,4});

        // NV2 = steal + share enabled
        // set all NVs so Node Manager does not request them from the Node.
        int[] nVs = {10,1,0b00000110,3,4,5,6,7,8,9,10};
        cs.getNodeNvManager().setNVs(nVs);
        nodemodel.addNode(cs);

        // set ThrottlesPreferences to steal enabled
        InstanceManager.getDefault(ThrottlesPreferences.class).setSilentSteal(true);

        tm.requestThrottle(141, throtListen, false);
        assertEquals( "[78] 40 C0 8D",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), () -> "count is correct "+tc.outbound);

        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        JUnitUtil.waitFor(()-> tc.outbound.size()>1 , "gloc to request ");
        assertEquals( "[78] 61 C0 8D 01",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 GLOC Request Steal Loco");
        assertEquals( 2, tc.outbound.size(), "count is correct");
        assertFalse( throtListen.getFailedRequest(), "not yet failed");

        r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertTrue( throtListen.getFailedRequest(), "Failed on 2nd attempt");
        assertEquals("Throttle request failed for 141(L) because Loco address 141 taken",
            throtListen.getLastNotification());

        nodemodel.dispose();
    }

    // test default steal attempt when no options checked
    @Test
    public void testCreateCbusThrottleDefaultNoShareavailableScenario() {

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();

        CbusNodeTableDataModel nodemodel = memo.get(CbusConfigurationManager.class)
            .provide(CbusNodeTableDataModel.class);

        // register a command station in the node table so can be found by the Command Station
        CbusNode cs = nodemodel.provideNodeByNodeNum(65534);
        cs.setCsNum(0); // Command Station 0 is master command station
        cs.getNodeParamManager().setParameters(new int[]{7,165,4,10,0,0,255,4}); // in this test we emaulate a CANCMD v4
        cs.getNodeNvManager().setNV(2, 0b00000100); // steal enabled

        tm.requestThrottle(141, throtListen, false);
        assertEquals( "[78] 40 C0 8D",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertEquals( "[78] 61 C0 8D 02",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x61 GLOC Request Share Loco");
        assertEquals( 2, tc.outbound.size(), () -> "count is correct " + tc.outbound.toString());
        assertFalse( throtListen.getFailedRequest(), "not yet failed");

        r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertTrue( throtListen.getFailedRequest(), "Failed on 2nd attempt");
        assertEquals("Throttle request failed for 141(L) because Loco address 141 taken",
            throtListen.getLastNotification());

        nodemodel.dispose();
    }

    // throttle acquired after 2nd level response
    @Test
    public void testCreateCbusThrottleSteal() {

        StealRequestThrottleListen throtListen = new StealRequestThrottleListen();

        CbusNodeTableDataModel nodemodel = memo.get(CbusConfigurationManager.class)
            .provide(CbusNodeTableDataModel.class);

        // register a command station in the node table so can be found by the Command Station
        CbusNode cs = nodemodel.provideNodeByNodeNum(65534);
        cs.setCsNum(0); // Command Station 0 is master command station
        cs.getNodeParamManager().setParameters(new int[]{7,165,4,10,0,0,255,4}); // in this test we emaulate a CANCMD v4
        cs.getNodeNvManager().setNV(2, 0b00000010); // steal enabled

        tm.requestThrottle(141, throtListen, true);
        assertEquals( "[78] 40 C0 8D",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, 0x02 },0x12 ); // Loco address taken
        ((CbusThrottleManager)tm).reply(r);

        assertEquals("2: Got a Steal question 141(L)",
            throtListen.getLastNotification());
        // which was confirmed please steal by the throttlelistener

        assertEquals( "[78] 61 C0 8D 01",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "steal request message OPC 0x61 GLOC Request Steal Loco");
        assertEquals( 2, tc.outbound.size(), "count is correct");
        assertFalse( throtListen.getFailedRequest(), "not yet failed");

        r = new CanReply();
        r.setHeader(tc.getCanid());
        r.setNumDataElements(8);
        r.setElement(0, CbusConstants.CBUS_PLOC);
        r.setElement(1, 0x01); // session 1
        r.setElement(2, 0xc0); // dcc ms byte
        r.setElement(3, 0x8d); // dcc ls byte
        r.setElement(4, 0xa7); // speed direction
        r.setElement(5, 0xa2); // function f0 to f4
        r.setElement(6, 0x7b); // function f5 to f8
        r.setElement(7, 0x00); // function f9 to f12
        ((CbusThrottleManager)tm).reply(r);

        assertEquals("created a throttle",
            throtListen.getLastNotification());
        assertNotNull(throttle);

        throttle.dispose(throtListen);

        nodemodel.dispose();
    }

    @Test
    public void testStealShareOptionsEnabled() {
        assertTrue( tm.enablePrefSilentStealOption(), "Can Silent Steal");
        assertTrue( tm.enablePrefSilentShareOption(), "Can Silent Share");
    }

    @Test
    public void testIsLongAddress() {

        assertFalse( CbusThrottleManager.isLongAddress(1), "local isLong 1");
        assertFalse( CbusThrottleManager.isLongAddress(127), "local isLong 127");
        assertTrue( CbusThrottleManager.isLongAddress(128), "local isLong 128");
        assertTrue( CbusThrottleManager.isLongAddress(129), "local isLong 129");

        assertFalse( tm.canBeLongAddress(0), "can be long 0");
        assertTrue( tm.canBeLongAddress(1), "can be long 1");

    }

    @Test
    public void testNotADccLocoAddress() {
        CbusThrottleManager cbtmb = (CbusThrottleManager)tm;

        cbtmb.responseThrottleDecision(null,null,null);
        JUnitAppender.assertErrorMessageStartsWith("null is not a DccLocoAddress");
    }

    @Test
    @DisabledIfHeadless
    public void testCanErrorsReceived() {
        CbusThrottleManager  ncbtm = (CbusThrottleManager)tm;
        CanReply r = new CanReply(
            new int[]{CbusConstants.CBUS_ERR, 0x00, 0x00, CbusConstants.ERR_CAN_BUS_ERROR },0x11 );

        Thread t1 = new Thread(() -> {
            JemmyUtil.pressDialogButton(Bundle.getMessage("CBUS_ERROR"), Bundle.getMessage("ButtonOK"));
        });

        // pass the message
        ncbtm.reply(r);
        JUnitUtil.waitFor(()-> !t1.isAlive(), "checkCanErrorDialog finished");
        JUnitAppender.assertErrorMessageStartsWith(Bundle.getMessage("ERR_CAN_BUS_ERROR"));
        JUnitUtil.resetWindows(false, false); // nameless invisible frame created by creating a dialog with a null parent
    }

    @Test
    @DisabledIfHeadless
    public void testInvalidRequestErrorsReceived() {
        CbusThrottleManager  ncbtm = (CbusThrottleManager)tm;
        CanReply r = new CanReply(
            new int[]{CbusConstants.CBUS_ERR, 0x00, 0x00, CbusConstants.ERR_INVALID_REQUEST },0x11 );

        Thread t1 = new Thread(() -> {
            JemmyUtil.pressDialogButton(Bundle.getMessage("CBUS_ERROR"), Bundle.getMessage("ButtonOK"));
        });

        // pass the message
        ncbtm.reply(r);
        JUnitUtil.waitFor(()-> !t1.isAlive(), "checkCbusInvalidRequestDialog finished");
        JUnitAppender.assertErrorMessageStartsWith(Bundle.getMessage("ERR_INVALID_REQUEST"));
        JUnitUtil.resetWindows(false, false); // nameless invisible frame created by creating a dialog with a null parent
    }

    @Test
    @Override
    public void testGetThrottleInfo() {
        DccLocoAddress addr = new DccLocoAddress(42, false);
        assertEquals( 0, tm.getThrottleUsageCount(addr), "throttle use 0");
        assertEquals( 0, tm.getThrottleUsageCount(42, false), "throttle use 0");
        assertNull( tm.getThrottleInfo(addr, Throttle.getFunctionString(28)), "NULL");
        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();
        tm.requestThrottle(addr, throtListen, true);

        assertEquals( "[78] 40 00 2A",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");

        // Allocate engine session 1 with all functions set to 0
        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0x00, 0x2a, 0,0,0 },0x12 );
        ((CbusThrottleManager)tm).reply(r);


        JUnitUtil.waitFor(()->{ return(tm.getThrottleInfo(addr,Throttle.ISFORWARD)!=null); }, "reply didn't arrive");

        assertNotNull( tm.getThrottleInfo(addr,Throttle.ISFORWARD), "is forward");
        assertNotNull( tm.getThrottleInfo(addr,Throttle.SPEEDSETTING), "speed setting");
        assertNotNull( tm.getThrottleInfo(addr,Throttle.SPEEDINCREMENT), "speed increment");
        assertNotNull( tm.getThrottleInfo(addr,Throttle.SPEEDSTEPMODE), "speed step mode");
        for ( int i = 0; i<29; i++) {
            assertNotNull( tm.getThrottleInfo(addr,Throttle.getFunctionString(i)),
                Throttle.getFunctionString(i));
        }
        assertNull( tm.getThrottleInfo(addr,"NOT A VARIABLE"), "NULL");
        // Usage-count tracking is updated in the same deferred callback as
        // throttle acquisition (see AbstractThrottleManager), so it can
        // still be 0 for a moment after getThrottleInfo() is populated.
        JUnitUtil.waitFor(() -> tm.getThrottleUsageCount(addr) == 1, "wait for throttle usage count");
        assertEquals( 1, tm.getThrottleUsageCount(addr), "throttle use 1 addr");
        assertEquals( 1, tm.getThrottleUsageCount(42,false), "throttle use 1 int b");
        assertEquals( 0, tm.getThrottleUsageCount(77,true), "throttle use 0");
    }

    @Test
    public void testThrottleAddress10239() {
        CbusThrottleManager cbtmb = (CbusThrottleManager) tm;
        assertNotNull(cbtmb);
        DccLocoAddress addr = new DccLocoAddress(10239,true);

        CancelRequestThrottleListen throtListen = new CancelRequestThrottleListen();
        cbtmb.requestThrottle(addr,throtListen,true);

        assertEquals( "[78] 40 E7 FF",
            tc.outbound.elementAt(tc.outbound.size() - 1).toString(),
            "address request message OPC 0x40 RLOC Request Loco");
        assertEquals( 1, tc.outbound.size(), "count is correct");
    }

    /**
     * ThrottleListener which keeps a reference to the Throttle it is given.
     */
    private class CaptureThrottleListen extends CancelRequestThrottleListen {

        private DccThrottle found;

        @Override
        public void notifyThrottleFound(DccThrottle t){
            found = t;
            super.notifyThrottleFound(t);
        }
    }

    /**
     * Request a Throttle and reply with the PLOC session allocation from the command station.
     * @param addr the loco address
     * @param session the session handle allocated
     * @param listen the ThrottleListener to use
     * @return the CbusThrottle created
     */
    private CbusThrottle acquireThrottle(DccLocoAddress addr, int session, CaptureThrottleListen listen) {
        int intAddr = addr.getNumber() | ( addr.isLongAddress() ? 0xC000 : 0 );
        tm.requestThrottle(addr, listen, true);
        CanReply r = new CanReply( new int[]{CbusConstants.CBUS_PLOC, session, intAddr / 256, intAddr & 0xff, 0, 0, 0, 0 }, 0x12 );
        ((CbusThrottleManager)tm).reply(r);
        JUnitUtil.waitFor(() -> listen.found != null, "throttle not created for " + addr);
        assertTrue( listen.found instanceof CbusThrottle);
        return (CbusThrottle) listen.found;
    }

    // A KLOC for one session must remove that Throttle from the managed list,
    // the Throttle must never send anything further to the layout,
    // and ESTOP / RESTP must still reach the other managed Throttles without throwing.
    @Test
    public void testKlocDisposesThrottleAndEstopReachesRemainingThrottles() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        DccLocoAddress addrA = new DccLocoAddress(1234, true);
        DccLocoAddress addrB = new DccLocoAddress(4321, true);
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        CaptureThrottleListen listenB = new CaptureThrottleListen();

        CbusThrottle throttleA = acquireThrottle(addrA, 1, listenA);
        CbusThrottle throttleB = acquireThrottle(addrB, 2, listenB);
        assertEquals( 2, cbtm.getManagedThrottleCount(), "2 throttles managed");
        assertEquals( 1, throttleA.getHandle(), "A session 1");
        assertEquals( 2, throttleB.getHandle(), "B session 2");

        java.util.List<java.beans.PropertyChangeEvent> eventsA = new java.util.ArrayList<>();
        java.beans.PropertyChangeListener pclA = eventsA::add;
        throttleA.addPropertyChangeListener(pclA);

        // session 1 killed, as echoed back from the traffic controller as an outgoing message
        CanMessage m = new CanMessage( new int[]{CbusConstants.CBUS_KLOC, 1 }, 0x12 );
        cbtm.message(m);

        assertEquals( -1, throttleA.getHandle(), "throttle A disposed");
        assertEquals( 1, cbtm.getManagedThrottleCount(), "throttle A removed from managed list");
        assertNull( tm.getThrottleInfo(addrA, Throttle.SPEEDSETTING), "A no longer known to manager");
        assertTrue( eventsA.stream().anyMatch( e -> Throttle.CONNECTED.equals(e.getPropertyName())
            && Boolean.FALSE.equals(e.getNewValue())), "A notified of disconnect");
        assertNotNull( tm.getThrottleInfo(addrB, Throttle.SPEEDSETTING), "B still known to manager");
        throttleA.removePropertyChangeListener(pclA);

        // a further KLOC for the same handle is harmless
        cbtm.message(m);
        assertEquals( 1, cbtm.getManagedThrottleCount(), "still 1 managed throttle");

        // B moving, ESTOP from another CAB must stop it and not throw
        throttleB.setSpeedSetting(0.5f);
        assertEquals( 0.5f, throttleB.getSpeedSetting(), 0.001f);
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ESTOP }, 0x12 ) );
        assertEquals( -1.0f, throttleB.getSpeedSetting(), 0.001f, "B stopped by incoming ESTOP");

        throttleB.setSpeedSetting(0.5f);
        cbtm.message( new CanMessage( new int[]{CbusConstants.CBUS_RESTP }, 0x12 ) );
        assertEquals( -1.0f, throttleB.getSpeedSetting(), 0.001f, "B stopped by outgoing RESTP");

        // the disposed Throttle must not send anything to the layout, nor throw
        int sent = tc.outbound.size();
        throttleA.setSpeedSetting(0.3f);
        throttleA.setIsForward(false);
        throttleA.setFunction(0, true);
        throttleA.setSpeedStepMode(SpeedStepMode.NMRA_DCC_28);
        assertEquals( sent, tc.outbound.size(), "disposed throttle sends nothing to layout");

        // normal release of B sends a KLOC and removes it from the managed list
        assertTrue( tm.disposeThrottle(throttleB, listenB), "B disposed");
        assertEquals( CbusConstants.CBUS_KLOC, tc.outbound.lastElement().getElement(0), "KLOC sent for B");
        assertEquals( 2, tc.outbound.lastElement().getElement(1), "KLOC for session 2");
        assertEquals( 0, cbtm.getManagedThrottleCount(), "no managed throttles after release");

        // the KLOC echo for B arrives after the handle has been cleared, must not throw
        cbtm.message( new CanMessage( new int[]{CbusConstants.CBUS_KLOC, 2 }, 0x12 ) );
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ESTOP }, 0x12 ) );
        assertEquals( 0, cbtm.getManagedThrottleCount(), "no managed throttles");
    }

    // After an external steal of 2 sessions, a PLOC session allocation must re-bind
    // only the stolen Throttle for that loco address, not the first stolen Throttle found.
    @Test
    public void testPlocRebindsOnlyStolenThrottleWithMatchingAddress() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        // silent steal so that stolen throttles await session recovery
        InstanceManager.getDefault(ThrottlesPreferences.class).setSilentSteal(true);

        DccLocoAddress addrA = new DccLocoAddress(1234, true);
        DccLocoAddress addrB = new DccLocoAddress(4321, true);
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        CaptureThrottleListen listenB = new CaptureThrottleListen();

        CbusThrottle throttleA = acquireThrottle(addrA, 1, listenA);
        CbusThrottle throttleB = acquireThrottle(addrB, 2, listenB);
        assertEquals( 2, tc.outbound.size(), "2 RLOC sent");

        // command station cancels session 1, external steal of A
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ERR, 1, 0, CbusConstants.ERR_SESSION_CANCELLED }, 0x12 ) );
        JUnitAppender.assertWarnMessageStartingWith("External Steal / Cancel for loco 1234(L) Session 1");
        assertTrue( throttleA.isStolen(), "A stolen");
        assertEquals( -1, throttleA.getHandle(), "A handle cleared");
        assertFalse( throttleB.isStolen(), "B not stolen");

        // silent steal request for A goes out after a delay
        JUnitUtil.waitFor(() -> tc.outbound.size() >= 3, "GLOC steal request sent for A");
        assertEquals( "[78] 61 C4 D2 01", tc.outbound.lastElement().toString(), "GLOC steal A");

        // command station cancels session 2, external steal of B
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ERR, 2, 0, CbusConstants.ERR_SESSION_CANCELLED }, 0x12 ) );
        JUnitAppender.assertWarnMessageStartingWith("External Steal / Cancel for loco 4321(L) Session 2");
        assertTrue( throttleB.isStolen(), "B stolen");
        assertEquals( -1, throttleB.getHandle(), "B handle cleared");

        JUnitUtil.waitFor(() -> tc.outbound.size() >= 4, "GLOC steal request sent for B");
        assertEquals( "[78] 61 D0 E1 01", tc.outbound.lastElement().toString(), "GLOC steal B");
        assertEquals( 2, cbtm.getManagedThrottleCount(), "both throttles still managed while recovering");

        // command station allocates session 3 to loco B, speed 0 forwards
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_PLOC, 3, 0xd0, 0xe1, 0x80, 0, 0, 0 }, 0x12 ) );

        assertFalse( throttleB.isStolen(), "B recovered");
        assertEquals( 3, throttleB.getHandle(), "B re-bound to session 3");
        assertTrue( throttleA.isStolen(), "A must not be re-bound by PLOC for B");
        assertEquals( -1, throttleA.getHandle(), "A still awaiting recovery");
        assertEquals( 2, cbtm.getManagedThrottleCount(), "both throttles still managed");

        // an incoming speed change for session 3 must reach B only
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_DSPD, 3, 0x50 }, 0x12 ) );
        assertEquals( 79.0f/126.0f, throttleB.getSpeedSetting(), 0.001f, "B updated from session 3");
        assertEquals( 0.0f, throttleA.getSpeedSetting(), 0.001f, "A unchanged");

        // B can send to the layout again, using the new session handle
        int sent = tc.outbound.size();
        throttleB.setSpeedSetting(0.5f);
        assertEquals( sent + 1, tc.outbound.size(), "B sent speed to layout");
        assertEquals( CbusConstants.CBUS_DSPD, tc.outbound.lastElement().getElement(0), "DSPD sent");
        assertEquals( 3, tc.outbound.lastElement().getElement(1), "DSPD uses session 3");

        // A, still stolen, must not send to the layout
        sent = tc.outbound.size();
        throttleA.setSpeedSetting(0.5f);
        assertEquals( sent, tc.outbound.size(), "stolen throttle sends nothing to layout");

        assertTrue( tm.disposeThrottle(throttleB, listenB), "B disposed");
        assertTrue( tm.disposeThrottle(throttleA, listenA), "A disposed");
        assertEquals( 0, cbtm.getManagedThrottleCount(), "no managed throttles");
    }

    // Requests for two locos sent before either is answered: each answer must reach its own request,
    // in whichever order the command station sends them.
    @Test
    public void testTwoRequestsOutstandingBothAnswered() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        DccLocoAddress addrA = new DccLocoAddress(1234, true);
        DccLocoAddress addrB = new DccLocoAddress(4321, true);
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        CaptureThrottleListen listenB = new CaptureThrottleListen();

        tm.requestThrottle(addrA, listenA, true);
        tm.requestThrottle(addrB, listenB, true);
        assertEquals( 2, tc.outbound.size(), "2 RLOC sent");
        assertEquals( "[78] 40 C4 D2", tc.outbound.elementAt(0).toString(), "RLOC A");
        assertEquals( "[78] 40 D0 E1", tc.outbound.elementAt(1).toString(), "RLOC B");
        assertEquals( 2, cbtm.getPendingRequestCount(), "both requests waiting");

        // B answered first
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_PLOC, 2, 0xd0, 0xe1, 0, 0, 0, 0 }, 0x12 ) );
        JUnitUtil.waitFor(() -> listenB.found != null, "throttle for B");
        assertNull( listenA.found, "A still waiting");
        assertEquals( 1, cbtm.getPendingRequestCount(), "A still waiting");

        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0xc4, 0xd2, 0, 0, 0, 0 }, 0x12 ) );
        JUnitUtil.waitFor(() -> listenA.found != null, "throttle for A");
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting");

        assertEquals( addrA, listenA.found.getLocoAddress(), "A's throttle is for A");
        assertEquals( addrB, listenB.found.getLocoAddress(), "B's throttle is for B");
        assertEquals( 1, ((CbusThrottle) listenA.found).getHandle(), "A session 1");
        assertEquals( 2, ((CbusThrottle) listenB.found).getHandle(), "B session 2");
        assertEquals( 2, cbtm.getManagedThrottleCount(), "2 throttles managed");
        assertFalse( listenA.getFailedRequest(), "A not failed");
        assertFalse( listenB.getFailedRequest(), "B not failed");

        assertTrue( tm.disposeThrottle(listenA.found, listenA));
        assertTrue( tm.disposeThrottle(listenB.found, listenB));
    }

    // A request that is never answered times out on its own; an answered one is unaffected.
    @Test
    public void testUnansweredRequestTimesOutAlone() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        cbtm.THROTTLE_TIMEOUT = 100;
        DccLocoAddress addrA = new DccLocoAddress(1234, true);
        DccLocoAddress addrB = new DccLocoAddress(4321, true);
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        CaptureThrottleListen listenB = new CaptureThrottleListen();

        tm.requestThrottle(addrA, listenA, true);
        tm.requestThrottle(addrB, listenB, true);
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_PLOC, 2, 0xd0, 0xe1, 0, 0, 0, 0 }, 0x12 ) );
        JUnitUtil.waitFor(() -> listenB.found != null, "throttle for B");

        JUnitUtil.waitFor(() -> listenA.getFailedRequest(), "A timed out");
        assertEquals( "Throttle request failed for 1234(L) because " + Bundle.getMessage("ERR_THROTTLE_TIMEOUT"),
            listenA.getLastNotification());
        assertNull( listenA.found, "no throttle for A");
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting");
        assertFalse( listenB.getFailedRequest(), "B not failed");
        assertNotNull( tm.getThrottleInfo(addrB, Throttle.SPEEDSETTING), "B still known to manager");

        // a late answer for A is ignored
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0xc4, 0xd2, 0, 0, 0, 0 }, 0x12 ) );
        assertNull( listenA.found, "no throttle for A from a late answer");
        assertEquals( 1, cbtm.getManagedThrottleCount(), "only B managed");

        assertTrue( tm.disposeThrottle(listenB.found, listenB));
    }

    // An error for one of two outstanding requests concerns that request only.
    @Test
    public void testErrorForOneOfTwoOutstandingRequests() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        memo.setDisabled(true); // no command station, so no steal or share: the request fails
        DccLocoAddress addrA = new DccLocoAddress(1234, true);
        DccLocoAddress addrB = new DccLocoAddress(4321, true);
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        CaptureThrottleListen listenB = new CaptureThrottleListen();

        tm.requestThrottle(addrA, listenA, true);
        tm.requestThrottle(addrB, listenB, true);

        // A taken
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc4, 0xd2, CbusConstants.ERR_LOCO_ADDRESS_TAKEN }, 0x12 ) );
        assertTrue( listenA.getFailedRequest(), "A failed");
        assertFalse( listenB.getFailedRequest(), "B not failed");
        assertEquals( 1, cbtm.getPendingRequestCount(), "B still waiting");

        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_PLOC, 2, 0xd0, 0xe1, 0, 0, 0, 0 }, 0x12 ) );
        JUnitUtil.waitFor(() -> listenB.found != null, "throttle for B");
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting");
        assertTrue( tm.disposeThrottle(listenB.found, listenB));
    }

    // A steal request (second level) that is refused fails the request, with no further question.
    @Test
    public void testRefusedStealFailsRequest() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        StealRequestThrottleListen listen = new StealRequestThrottleListen();
        CbusNodeTableDataModel nodemodel = memo.get(CbusConfigurationManager.class)
            .provide(CbusNodeTableDataModel.class);
        CbusNode cs = nodemodel.provideNodeByNodeNum(65534);
        cs.setCsNum(0);
        cs.getNodeParamManager().setParameters(new int[]{7,165,4,10,0,0,255,4});
        cs.getNodeNvManager().setNV(2, 0b00000010); // steal only enabled

        tm.requestThrottle(141, listen, true);
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, CbusConstants.ERR_LOCO_ADDRESS_TAKEN }, 0x12 ) );
        assertEquals( "2: Got a Steal question 141(L)", listen.getLastNotification());
        assertEquals( "[78] 61 C0 8D 01", tc.outbound.lastElement().toString(), "GLOC steal sent");
        assertEquals( 1, cbtm.getPendingRequestCount(), "steal waiting");

        // the steal is refused too
        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ERR, 0xc0, 0x8d, CbusConstants.ERR_LOCO_ADDRESS_TAKEN }, 0x12 ) );
        assertTrue( listen.getFailedRequest(), "request failed");
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting");
        nodemodel.dispose();
    }

    // Recovery of a stolen throttle that gets no answer gives the throttle up, and only that one.
    @Test
    public void testRecoveryWithNoAnswerGivesUpThatThrottle() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        InstanceManager.getDefault(ThrottlesPreferences.class).setSilentSteal(true);
        DccLocoAddress addrA = new DccLocoAddress(1234, true);
        DccLocoAddress addrB = new DccLocoAddress(4321, true);
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        CaptureThrottleListen listenB = new CaptureThrottleListen();
        CbusThrottle throttleA = acquireThrottle(addrA, 1, listenA);
        CbusThrottle throttleB = acquireThrottle(addrB, 2, listenB);
        cbtm.THROTTLE_TIMEOUT = 100;

        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ERR, 1, 0, CbusConstants.ERR_SESSION_CANCELLED }, 0x12 ) );
        JUnitAppender.assertWarnMessageStartingWith("External Steal / Cancel for loco 1234(L) Session 1");
        JUnitUtil.waitFor(() -> tc.outbound.size() >= 3, "GLOC steal request sent for A");

        JUnitUtil.waitFor(() -> cbtm.getManagedThrottleCount() == 1, "A given up");
        JUnitAppender.assertWarnMessage("Session recovery not possible for 1234(L)");
        assertEquals( -1, throttleA.getHandle(), "A disposed");
        assertEquals( 2, throttleB.getHandle(), "B keeps session 2");
        assertNull( tm.getThrottleInfo(addrA, Throttle.SPEEDSETTING), "A no longer known to manager");
        assertNotNull( tm.getThrottleInfo(addrB, Throttle.SPEEDSETTING), "B still known to manager");
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting");
        assertTrue( tm.disposeThrottle(throttleB, listenB));
    }

    // Recovery by silent share asks the command station to share the session.
    @Test
    public void testRecoveryBySilentShare() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        InstanceManager.getDefault(ThrottlesPreferences.class).setSilentShare(true);
        DccLocoAddress addrA = new DccLocoAddress(1234, true);
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        CbusThrottle throttleA = acquireThrottle(addrA, 1, listenA);

        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_ERR, 1, 0, CbusConstants.ERR_SESSION_CANCELLED }, 0x12 ) );
        JUnitAppender.assertWarnMessageStartingWith("External Steal / Cancel for loco 1234(L) Session 1");
        JUnitUtil.waitFor(() -> tc.outbound.size() >= 2, "GLOC share request sent for A");
        assertEquals( "[78] 61 C4 D2 02", tc.outbound.lastElement().toString(), "GLOC share A");
        assertEquals( 1, cbtm.getPendingRequestCount(), "recovery waiting");

        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_PLOC, 3, 0xc4, 0xd2, 0x80, 0, 0, 0 }, 0x12 ) );
        assertFalse( throttleA.isStolen(), "A recovered");
        assertEquals( 3, throttleA.getHandle(), "A re-bound to session 3");
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting");
        assertTrue( tm.disposeThrottle(throttleA, listenA));
    }

    // A second request for a loco still waiting replaces the first: only the second can time out.
    @Test
    public void testLaterRequestForSameLocoReplacesEarlier() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        DccLocoAddress addrA = new DccLocoAddress(1234, true);
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        tm.requestThrottle(addrA, listenA, true);
        assertEquals( 1, cbtm.getPendingRequestCount(), "RLOC waiting");

        tm.responseThrottleDecision(addrA, listenA, ThrottleListener.DecisionType.STEAL);
        assertEquals( "[78] 61 C4 D2 01", tc.outbound.lastElement().toString(), "GLOC steal A");
        assertEquals( 1, cbtm.getPendingRequestCount(), "one request waiting for A");

        cbtm.reply( new CanReply( new int[]{CbusConstants.CBUS_PLOC, 1, 0xc4, 0xd2, 0, 0, 0, 0 }, 0x12 ) );
        JUnitUtil.waitFor(() -> listenA.found != null, "throttle for A");
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting");
        assertFalse( listenA.getFailedRequest(), "not failed");
        assertTrue( tm.disposeThrottle(listenA.found, listenA));
    }

    /** What was sent since outbound was last cleared, without the CAN header. */
    private List<String> sent() {
        return tc.outbound.stream().map(m -> m.toString().substring(5)).collect(Collectors.toList());
    }

    private void layoutSays(int... frame) {
        ((CbusThrottleManager) tm).reply(new CanReply(frame, 0x12));
    }

    // Once a lost connection is back, a loco found moving gets the speed and functions JMRI has now.
    @Test
    public void testConnectionRestoredSendsPresentSpeedToMovingLoco() {
        CbusThrottle t = acquireThrottle(new DccLocoAddress(1234, true), 1, new CaptureThrottleListen());
        t.setSpeedSetting(0.5f);
        tc.outbound.clear();
        lost = true;
        t.setSpeedSetting(0.9f);
        t.setSpeedSetting(0.0f);
        t.setFunction(1, true);
        assertEquals( List.of(), sent(), "nothing left to be sent late");

        layoutBack();
        assertEquals( List.of("22 01"), sent(), "asks for the session, and sends nothing to it yet");
        layoutSays(CbusConstants.CBUS_PLOC, 1, 0xc4, 0xd2, 0xc0, 0, 0, 0);
        assertEquals( List.of("22 01", "44 01 00", "47 01 00", "60 01 01 01"), sent());
        assertEquals( 0.0f, t.getSpeedSetting());
        layoutSays(CbusConstants.CBUS_PLOC, 1, 0xc4, 0xd2, 0xc0, 0, 0, 0);
        assertEquals( 4, tc.outbound.size(), "sent once");
    }

    // A loco stopped by hand or by the command station meanwhile is not started again.
    @Test
    public void testConnectionRestoredDoesNotStartStandingLoco() {
        CbusThrottle t = acquireThrottle(new DccLocoAddress(1234, true), 1, new CaptureThrottleListen());
        t.setSpeedSetting(0.5f);
        layoutBack();
        layoutSays(CbusConstants.CBUS_PLOC, 1, 0xc4, 0xd2, 0x81, 0, 0, 0);
        JUnitAppender.assertWarnMessageStartingWith("Loco 1234(L) found standing");
        assertEquals( -1.0f, t.getSpeedSetting(), "JMRI shows it");
        assertEquals( "47 01 01", sent().get(sent().size() - 1));
        t.setSpeedSetting(0.5f);
        assertEquals( "47 01 40", sent().get(sent().size() - 1), "started again when asked");
    }

    // A command station that doesn't answer is sent the present speeds.
    @Test
    public void testConnectionRestoredWithNoAnswer() {
        CbusThrottle t = acquireThrottle(new DccLocoAddress(1234, true), 1, new CaptureThrottleListen());
        t.setSpeedSetting(0.0f);
        layoutBack();
        JUnitUtil.waitFor(() -> sent().contains("47 01 00"), "stop sent");
        JUnitAppender.assertWarnMessageStartingWith("No answer about the session of loco 1234(L)");
    }

    // The sessions ended meanwhile: each loco gets another, whichever number that has.
    @Test
    public void testConnectionRestoredSessionsEnded() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        CbusThrottle a = acquireThrottle(new DccLocoAddress(1234, true), 1, new CaptureThrottleListen());
        CbusThrottle b = acquireThrottle(new DccLocoAddress(4321, true), 2, new CaptureThrottleListen());
        a.setSpeedSetting(0.5f);
        b.setSpeedSetting(0.0f);
        layoutBack();
        assertEquals( List.of("22 02", "22 01"), sent(), "stopped loco first");
        layoutSays(CbusConstants.CBUS_ERR, 2, 0, CbusConstants.ERR_SESSION_NOT_PRESENT);
        // session 1 is now another cab's, for loco 7
        layoutSays(CbusConstants.CBUS_PLOC, 1, 0, 7, 0xc0, 0, 0, 0);
        assertEquals( List.of("22 02", "22 01", "40 D0 E1", "40 C4 D2"), sent(), "nothing sent to loco 7");
        JUnitAppender.assertWarnMessageStartingWith("Session 2");

        tc.outbound.clear();
        layoutSays(CbusConstants.CBUS_PLOC, 3, 0xd0, 0xe1, 0xc0, 0, 0, 0); // B still runs
        layoutSays(CbusConstants.CBUS_PLOC, 2, 0xc4, 0xd2, 0xc0, 0, 0, 0); // and A
        assertEquals( List.of("44 03 00", "47 03 00", "44 02 00", "47 02 40"), sent());
        assertEquals( 2, cbtm.getManagedThrottleCount(), "both kept");
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting");
        assertFalse( a.isStolen() || b.isStolen());
    }

    // Another cab has the loco now: shared if that is preferred, and its speed is left alone.
    @Test
    public void testConnectionRestoredLocoTaken() {
        InstanceManager.getDefault(ThrottlesPreferences.class).setSilentShare(true);
        CbusThrottle t = acquireThrottle(new DccLocoAddress(1234, true), 1, new CaptureThrottleListen());
        t.setSpeedSetting(0.0f);
        layoutBack();
        layoutSays(CbusConstants.CBUS_ERR, 1, 0, CbusConstants.ERR_SESSION_NOT_PRESENT);
        JUnitAppender.assertWarnMessageStartingWith("Session 1");
        layoutSays(CbusConstants.CBUS_ERR, 0xc4, 0xd2, CbusConstants.ERR_LOCO_ADDRESS_TAKEN);
        JUnitUtil.waitFor(() -> sent().contains("61 C4 D2 02"), "share asked for");
        tc.outbound.clear();
        layoutSays(CbusConstants.CBUS_PLOC, 5, 0xc4, 0xd2, 0xc0, 0, 0, 0);
        assertEquals( List.of(), sent());
        assertEquals( 5, t.getHandle());
        assertTrue( t.getSpeedSetting() > 0.4f, "as the other cab drives it");
    }

    private boolean lost = false;

    private void layoutBack() {
        tc.outbound.clear();
        lost = false;
        ((CbusThrottleManager) tm).connectionRestored();
    }

    // Disposing of the manager stops the timers of requests still waiting.
    @Test
    public void testDisposeStopsWaitingRequests() {
        CbusThrottleManager cbtm = (CbusThrottleManager) tm;
        cbtm.THROTTLE_TIMEOUT = 50;
        CaptureThrottleListen listenA = new CaptureThrottleListen();
        tm.requestThrottle(new DccLocoAddress(1234, true), listenA, true);
        assertEquals( 1, cbtm.getPendingRequestCount(), "waiting");
        tm.dispose();
        assertEquals( 0, cbtm.getPendingRequestCount(), "nothing waiting after dispose");
        // longer than the timeout: nothing must fail the request now
        JUnitUtil.waitFor(200);
        assertFalse( listenA.getFailedRequest(), "no timeout after dispose");
    }

    private CanSystemConnectionMemo memo;
    private DccThrottle throttle;
    private TrafficControllerScaffold tc;

    @BeforeEach
    @Override
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetInstanceManager();

        tc = new TrafficControllerScaffold() {
            @Override
            public boolean isConnectionLost() {
                return lost;
            }
        };
        memo = new CanSystemConnectionMemo();
        memo.setProtocol(jmri.jmrix.can.CanConfigurationManager.SPROGCBUS);
        memo.setTrafficController(tc);
        memo.configureManagers();
        // No background fetch of node details, so the only messages sent are the throttle requests
        memo.get(CbusPreferences.class).setNodeBackgroundFetchDelay(0);
        tm = memo.get(ThrottleManager.class);

    }

    @AfterEach
    public void tearDown() {
        tm.dispose();
        tm = null;
        memo.dispose();
        memo = null;
        tc.terminateThreads();
        tc = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

    // private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CbusThrottleManagerTest.class);

}
