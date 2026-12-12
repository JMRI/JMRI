package jmri.jmrix.can.cbus.swing;

import java.io.File;
import java.io.IOException;

import jmri.CabSignal;
import jmri.CabSignalManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.ConfigurationManager;
import jmri.jmrix.can.TrafficControllerScaffold;
import jmri.jmrix.can.cbus.CbusConstants;
import jmri.jmrix.can.cbus.CbusPreferences;
import jmri.profile.NullProfile;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the menu item that switches on, for one CBUS connection, cab
 * signals sending aspects of any signal system.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class CbusCabSignalAspectMenuItemTest {

    @TempDir
    File tempDir;

    private CanSystemConnectionMemo memo;
    private TrafficControllerScaffold tc;

    @Test
    @jmri.util.junit.annotations.DisabledIfHeadless
    public void testSwitchesOnForTheConnectionAndResends() {
        CabSignal cabSignal = memo.get(CabSignalManager.class).getCabSignal(new DccLocoAddress(1234, true));
        cabSignal.setCabSignalActive(true);
        CbusCabSignalAspectMenuItem item = new CbusCabSignalAspectMenuItem(memo);
        Assertions.assertTrue(item.isEnabled());
        Assertions.assertFalse(item.isSelected(), "off unless switched on");

        int before = tc.outbound.size();
        item.doClick();
        Assertions.assertTrue(item.isSelected());
        Assertions.assertTrue(memo.get(CbusPreferences.class).getCabSignalAspectFromSpeed(memo.getSystemPrefix()),
                "switched on for this connection");
        Assertions.assertFalse(memo.get(CbusPreferences.class).getCabSignalAspectFromSpeed("M2"),
                "not for another");
        Assertions.assertEquals(before + 1, tc.outbound.size(), "the cab signal sent again");
        Assertions.assertEquals(CbusConstants.CBUS_CABDAT, tc.outbound.get(before).getElement(0));

        Assertions.assertTrue(new CbusCabSignalAspectMenuItem(memo).isSelected(), "a new menu shows it on");

        item.doClick();
        Assertions.assertFalse(memo.get(CbusPreferences.class).getCabSignalAspectFromSpeed(memo.getSystemPrefix()),
                "switched off");
    }

    @Test
    @jmri.util.junit.annotations.DisabledIfHeadless
    public void testNoCabSignalManagerYet() {
        CbusCabSignalAspectMenuItem item = new CbusCabSignalAspectMenuItem(memo);
        item.doClick();
        Assertions.assertTrue(memo.get(CbusPreferences.class).getCabSignalAspectFromSpeed(memo.getSystemPrefix()));
        Assertions.assertNull(memo.getFromMap(CabSignalManager.class), "no manager made just to send nothing");
        Assertions.assertEquals(0, tc.outbound.size(), "nothing sent");
    }

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new NullProfile(tempDir));
        JUnitUtil.initConfigureManager();
        JUnitUtil.initMemoryManager();
        InstanceManager.setDefault(jmri.BlockManager.class, new jmri.BlockManager());
        JUnitUtil.initLayoutBlockManager();
        memo = new CanSystemConnectionMemo();
        memo.setProtocol(ConfigurationManager.MERGCBUS);
        tc = new TrafficControllerScaffold();
        memo.setTrafficController(tc);
    }

    @AfterEach
    public void tearDown() {
        tc.terminateThreads();
        memo.dispose();
        memo = null;
        tc = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
