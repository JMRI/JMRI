package jmri.jmrit.roster.swing.speedprofile;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import jmri.AddressedProgrammerManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrix.bachrus.speedmatcher.StartingMomentum;
import jmri.progdebugger.DebugProgrammerManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The Match area working in the Speed Profiling window: started, stopped and
 * the window closed.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class SpeedMatchInWindowTest {

    private SpeedProfileFrame frame;
    private SpeedProfilePanel panel;
    private RosterEntry re;
    private final List<String> refused = new ArrayList<>();
    private final Map<Integer, Integer> cvs = new ConcurrentHashMap<>();

    private void startMatch() {
        ThreadingUtil.runOnGUI(() -> panel.matchPanel.matchButton.doClick());
        assertTrue(refused.isEmpty(), refused.toString());
    }

    @Test
    public void testStopPutsMomentumBack() {
        startMatch();
        assertFalse(panel.profileButton.isEnabled(), "nothing else meanwhile");
        JUnitUtil.waitFor(() -> panel.speedMatch != null, "under way");
        JUnitUtil.waitFor(() -> Integer.valueOf(0).equals(cvs.get(3)), "momentum taken off");
        ThreadingUtil.runOnGUI(() -> panel.matchPanel.stopButton.doClick());
        assertFalse(panel.matchPanel.matchButton.isEnabled(), "not until its momentum is back");
        assertNull(panel.t, "its throttle is let go of");
        JUnitUtil.waitFor(() -> panel.speedMatch == null, "over");
        assertEquals(6, cvs.get(3));
        assertEquals(4, cvs.get(4));
        ThreadingUtil.runOnGUI(() -> assertTrue(panel.matchPanel.matchButton.isEnabled()
                && panel.profileButton.isEnabled() && !panel.matchPanel.stopButton.isEnabled()));
    }

    @Test
    public void testClosingTheWindowPutsMomentumBack() {
        startMatch();
        JUnitUtil.waitFor(() -> Integer.valueOf(0).equals(cvs.get(4)), "momentum taken off");
        ThreadingUtil.runOnGUI(() -> frame.windowClosingEvent());
        JUnitUtil.waitFor(() -> Integer.valueOf(4).equals(cvs.get(4)), "momentum back");
        assertEquals(6, cvs.get(3));
        JUnitUtil.waitFor(() -> panel.speedMatch == null, "over");
    }

    @Test
    public void testStoppedBeforeItHasAThrottle() {
        ThreadingUtil.runOnGUI(() -> {
            panel.matchPanel.matchButton.doClick();
            panel.cancelButton();
        });
        JUnitUtil.waitFor(1500); // its throttle is looked for once a second
        assertNull(panel.speedMatch);
        assertNull(panel.t);
        assertTrue(cvs.isEmpty(), "nothing written");
        ThreadingUtil.runOnGUI(() -> assertTrue(panel.matchPanel.matchButton.isEnabled()));
    }

    @Test
    public void testNoProgrammingOnTheMain() {
        InstanceManager.reset(AddressedProgrammerManager.class);
        startMatch();
        JUnitUtil.waitFor(() -> !refused.isEmpty(), "refused");
        assertTrue(refused.get(0).contains("can't program on the main"), refused.toString());
        ThreadingUtil.runOnGUI(() -> assertTrue(panel.matchPanel.matchButton.isEnabled()));
    }

    /** A setting that is wrong stops the match, and a profile started next is a profile. */
    @Test
    public void testWrongLength() {
        ThreadingUtil.runOnGUI(() -> panel.lengthField.setText("long"));
        Thread ok = jmri.util.swing.JemmyUtil.createModalDialogOperatorThread("Message", "OK");
        startMatch();
        JUnitUtil.waitFor(() -> !ok.isAlive(), "told");
        assertFalse(panel.matching);
        assertNull(panel.speedMatch);
    }

    /** The new speeds replace the old ones; what else the profile holds stays. */
    @Test
    public void testKeepMatchedProfile() {
        RosterSpeedProfile sp = re.getSpeedProfile();
        sp.setOverRunTimeForward(123);
        assertFalse(sp.getProfileSpeeds().isEmpty());
        TreeMap<Integer, float[]> measured = new TreeMap<>(Map.of(500, new float[]{100, 90}, 1000, new float[]{200, 180}));
        ThreadingUtil.runOnGUI(() -> SpeedProfilePanel.keepMatchedProfile(re, measured));
        assertEquals(java.util.Set.of(500, 1000), re.getSpeedProfile().getProfileSpeeds().keySet());
        assertEquals(150, re.getSpeedProfile().getForwardSpeed(0.75f), 0.1);
        assertEquals(180, re.getSpeedProfile().getReverseSpeed(1f), 0.1);
        assertEquals(123, re.getSpeedProfile().getOverRunTimeForward());
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException, JmriException {
        JUnitUtil.setUp();
        SimulationTestLayouts.setUpProfile(folder);
        DebugProgrammerManager programmers = new DebugProgrammerManager();
        InstanceManager.store(programmers, AddressedProgrammerManager.class);
        programmers.addAddressedWriteListener((isLong, address, cv, value) -> cvs.put(cv, value));
        re = SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.DIESEL);
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Sensor[] s = {sm.provideSensor("IS1"), sm.provideSensor("IS2"), sm.provideSensor("IS3")};
        s[0].setKnownState(Sensor.ACTIVE);
        s[1].setKnownState(Sensor.INACTIVE);
        s[2].setKnownState(Sensor.INACTIVE);
        ThreadingUtil.runOnGUI(() -> {
            frame = new SpeedProfileFrame();
            frame.initComponents();
            panel = frame.spPanel;
            panel.lengthField.setText("500");
            panel.sensorAPanel.setDefaultNamedBean(s[0]);
            panel.sensorCPanel.setDefaultNamedBean(s[1]);
            panel.sensorBPanel.setDefaultNamedBean(s[2]);
            panel.matchPanel.questions = new SpeedMatchPanel.Questions() {
                @Override
                public void refuse(String message) {
                    refused.add(message);
                }

                @Override
                public boolean goOn(String message) {
                    return true;
                }

                @Override
                public StartingMomentum askMomentum(String loco) {
                    throw new AssertionError("its roster entry gives it");
                }
            };
            panel.reBox.setSelectedItem(re);
        });
        JUnitUtil.waitFor(() -> panel.throttleSpeedSteps > 0 && panel.t == null, "its speed steps found");
    }

    @AfterEach
    public void tearDown() {
        ThreadingUtil.runOnGUI(() -> panel.cancelButton());
        JUnitUtil.waitFor(() -> panel.speedMatch == null, "over");
        JUnitUtil.dispose(frame);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
