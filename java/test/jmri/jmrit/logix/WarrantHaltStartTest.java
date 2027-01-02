package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import jmri.ConfigureManager;
import jmri.InstanceManager;
import jmri.jmrit.logix.configurexml.WarrantManagerXml;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * "Halt start at Origin Block" of a warrant, and that it is kept in the panel
 * file.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class WarrantHaltStartTest {

    private Warrant warrant;

    @Test
    public void testLoadedFromAPanelFile() throws Exception {
        assertTrue(InstanceManager.getDefault(ConfigureManager.class)
                .load(new File("java/test/jmri/jmrit/logix/valid/HaltStartTest.xml")));
        WarrantManager wm = InstanceManager.getDefault(WarrantManager.class);
        assertTrue(wm.getWarrant("Chosen").getHaltStart(), "chosen");
        assertFalse(wm.getWarrant("As before").getHaltStart(), "a file from an earlier version has nothing to say");
    }

    @Test
    public void testStoredOnlyWhenChosen() {
        warrant = warrant(true);
        assertNull(storedHaltStart(), "not chosen: the file is as before");
        warrant.setHaltStart(true);
        assertEquals("true", storedHaltStart());
    }

    /**
     * A warrant whose first block is dark waits for Resume at each run, which
     * is not the user's choice: it is neither stored nor shown as chosen.
     */
    @Test
    public void testADarkFirstBlockIsNotTheUsersChoice() {
        warrant = warrant(false);
        run();
        JUnitUtil.waitFor(this::isHalted, "waits for Resume in its dark block");
        assertFalse(warrant.getHaltStart(), "the user has not chosen it");
        assertNull(storedHaltStart());
    }

    @Test
    public void testWaitsOnlyWhenChosen() {
        warrant = warrant(true);
        warrant.setHaltStart(true);
        run();
        JUnitUtil.waitFor(this::isHalted, "waits for Resume");
        warrant.stopWarrant(true, true);
        JUnitUtil.waitFor(() -> warrant.getRunMode() == Warrant.MODE_NONE, "ended");

        warrant.setHaltStart(false);
        run();
        JUnitUtil.waitFor(() -> warrant.getSpeedUtil().getThrottle() != null
                && warrant.getSpeedUtil().getThrottle().getSpeedSetting() > 0.3f, "starts by itself");
    }

    /** The trace can be turned on for warrants made already. */
    @Test
    public void testTraceTakesEffectAtOnce() {
        boolean before = Warrant._trace;
        try {
            Warrant.setTrace(true);
            assertTrue(Warrant._trace);
        } finally {
            Warrant.setTrace(before);
        }
    }

    private boolean isHalted() {
        return Bundle.getMessage("RampHalt", "Express", "A").equals(warrant.getRunningMessage());
    }

    private void run() {
        String msg = jmri.util.ThreadingUtil.runOnGUIwithReturn(
                () -> warrant.setRunMode(Warrant.MODE_RUN, null, null, null, false));
        assertNull(msg, msg);
    }

    private String storedHaltStart() {
        Element all = new WarrantManagerXml().store(InstanceManager.getDefault(WarrantManager.class));
        return all.getChild("warrant").getChild("train").getAttributeValue("haltStart");
    }

    /** A warrant over the blocks A and B; A may have a sensor, which shows the train there. */
    private Warrant warrant(boolean detected) {
        OBlockManager blocks = InstanceManager.getDefault(OBlockManager.class);
        OBlock a = blocks.createNewOBlock("OB1", "A");
        OBlock b = blocks.createNewOBlock("OB2", "B");
        InstanceManager.sensorManagerInstance().provideSensor("IS2");
        b.setSensor("IS2");
        JUnitUtil.setBeanStateAndWait(b.getSensor(), jmri.Sensor.INACTIVE);
        if (detected) {
            InstanceManager.sensorManagerInstance().provideSensor("IS1");
            a.setSensor("IS1");
            JUnitUtil.setBeanStateAndWait(a.getSensor(), jmri.Sensor.ACTIVE);
        }
        Portal p = InstanceManager.getDefault(PortalManager.class).createNewPortal("AB");
        p.setFromBlock(a, false);
        p.setToBlock(b, false);
        a.addPath(new OPath("through", a, null, p, new ArrayList<>()));
        b.addPath(new OPath("through", b, p, null, new ArrayList<>()));
        a.setLength(1000);
        b.setLength(1000);
        Warrant w = InstanceManager.getDefault(WarrantManager.class).createNewWarrant("IW1", "W", false, 0);
        w.setBlockOrders(List.of(new BlockOrder(a, "through", null, "AB"), new BlockOrder(b, "through", "AB", null)));
        w.setTrainName("Express");
        w.getSpeedUtil().setAddress("99(L)");
        w.setThrottleCommands(new ArrayList<>());
        w.addThrottleCommand(new ThrottleSetting(0, "Speed", "0.4", "A"));
        w.addThrottleCommand(new ThrottleSetting(60000, "NoOp", "Enter Block", "B"));
        w.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.0", "B"));
        return w;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initConfigureManager();
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initRosterConfigManager();
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
    }

    @AfterEach
    public void tearDown() {
        if (warrant != null) {
            warrant.stopWarrant(true, true);
        }
        InstanceManager.getDefault(WarrantManager.class).dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
