package jmri.jmrix.can.cbus.swing;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.ConfigurationManager;
import jmri.jmrix.can.TrafficControllerScaffold;
import jmri.jmrix.can.cbus.CbusCabSpeedLimiter;
import jmri.jmrix.can.cbus.CbusCabSpeedLimiter.Mode;
import jmri.jmrix.can.cbus.CbusPreferences;
import jmri.profile.NullProfile;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of {@link CbusCabSpeedLimitMenu}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class CbusCabSpeedLimitMenuTest {

    @TempDir
    File tempDir;

    private CanSystemConnectionMemo memo;
    private TrafficControllerScaffold tc;

    @Test
    @jmri.util.junit.annotations.DisabledIfHeadless
    public void testChoosesForTheConnection() {
        CbusPreferences preferences = memo.get(CbusPreferences.class);
        CbusCabSpeedLimitMenu menu = new CbusCabSpeedLimitMenu(memo);
        Assertions.assertTrue(menu.isEnabled());
        Assertions.assertEquals(3, menu.getItemCount());
        Assertions.assertTrue(menu.getItem(0).isSelected(), "off unless chosen");
        Assertions.assertNull(memo.getFromMap(CbusCabSpeedLimiter.class), "nothing made");

        ThreadingUtil.runOnGUI(() -> menu.getItem(2).doClick());
        Assertions.assertEquals(Mode.STEAL, preferences.getCabSpeedLimits(memo.getSystemPrefix()));
        Assertions.assertEquals(Mode.OFF, preferences.getCabSpeedLimits("M2"), "not for another");
        Assertions.assertNotNull(memo.getFromMap(CbusCabSpeedLimiter.class));
        Assertions.assertTrue(new CbusCabSpeedLimitMenu(memo).getItem(2).isSelected(), "a new menu shows it");

        ThreadingUtil.runOnGUI(() -> menu.getItem(0).doClick());
        Assertions.assertEquals(Mode.OFF, preferences.getCabSpeedLimits(memo.getSystemPrefix()));
        Assertions.assertNull(memo.getFromMap(CbusCabSpeedLimiter.class), "none now");
        Assertions.assertEquals(0, tc.outbound.size(), "nothing sent");
    }

    /** What is chosen is there when JMRI next starts, for that connection only. */
    @Test
    public void testChoiceIsKeptAtTheNextStart() {
        memo.get(CbusPreferences.class).setCabSpeedLimits("M2", Mode.STEAL);
        JUnitUtil.resetPreferencesProviders(); // so that it is read from the profile, as when JMRI starts
        Assertions.assertEquals(Mode.STEAL, new CbusPreferences().getCabSpeedLimits("M2"), "kept");
        Assertions.assertEquals(Mode.OFF, new CbusPreferences().getCabSpeedLimits("M"), "the other connection's");
    }

    /** Disposing of the connection disposes of its limiter: nothing is left for shut down. */
    @Test
    public void testDisposedOfWithTheConnection() {
        int before = InstanceManager.getDefault(jmri.ShutDownManager.class).getRunnables().size();
        CbusCabSpeedLimiter.setMode(memo, Mode.SHARE);
        JUnitUtil.waitFor(() -> memo.getFromMap(CbusCabSpeedLimiter.class) != null, "made");
        Assertions.assertEquals(before + 1, InstanceManager.getDefault(jmri.ShutDownManager.class).getRunnables().size());
        memo.dispose();
        Assertions.assertFalse(InstanceManager.getDefault(jmri.ShutDownManager.class).getRunnables().stream()
                .anyMatch(x -> x.getClass().getName().startsWith(CbusCabSpeedLimiter.class.getName())));
    }

    /** So does disposing of a connection that is disabled, whose memo no longer gives what it has. */
    @Test
    public void testDisposedOfWithADisabledConnection() {
        CbusCabSpeedLimiter.setMode(memo, Mode.SHARE);
        JUnitUtil.waitFor(() -> memo.getFromMap(CbusCabSpeedLimiter.class) != null, "made");
        memo.setDisabled(true);
        memo.dispose();
        Assertions.assertFalse(InstanceManager.getDefault(jmri.ShutDownManager.class).getRunnables().stream()
                .anyMatch(x -> x.getClass().getName().startsWith(CbusCabSpeedLimiter.class.getName())));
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
        // the profile outlasts this class: a later test's connection would start a limiter too
        new CbusPreferences().setCabSpeedLimits(memo.getSystemPrefix(), Mode.OFF);
        tc.terminateThreads();
        memo.dispose();
        memo = null;
        tc = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
