package jmri.jmrit.roster.swing.speedprofile;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class SpeedProfilePanelTest {

    private static final float STEP = 1.0f / 126.0f;

    @Test
    public void testCTor() {
        SpeedProfilePanel t = new SpeedProfilePanel();
        Assert.assertNotNull("exists",t);
    }

    private SpeedProfilePanel panel;
    private Sensor start;
    private Sensor middle;
    private Sensor finish;

    /**
     * Set up a profile of steps 1 to 2 on a debug throttle, timed over a 500
     * mm Block.
     */
    private void setUpProfile(String repeatLowest, String repeatTimes) {
        JUnitUtil.initDebugThrottleManager();
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        start = sm.provideSensor("IS1");
        middle = sm.provideSensor("IS2");
        finish = sm.provideSensor("IS3");
        RosterEntry re = new RosterEntry();
        re.setId("Profiled");
        re.setFileName("Profiled.xml");
        re.setDccAddress("1234");
        re.setProtocol(jmri.LocoAddress.Protocol.DCC_LONG);
        ThreadingUtil.runOnGUI(() -> {
            panel = new SpeedProfilePanel();
            panel.re = re;
            panel.throttleSpeedSteps = 128;
            panel.lengthField.setText("500");
            panel.sensorDelay.setText("");
            panel.sensorAPanel.setDefaultNamedBean(start);
            panel.sensorCPanel.setDefaultNamedBean(middle);
            panel.sensorBPanel.setDefaultNamedBean(finish);
            panel.speedStepFrom.setText("1");
            panel.speedStepTo.setText("2");
            panel.speedStepIncr.setText("1");
            panel.repeatLowestSteps.setText(repeatLowest);
            panel.repeatTimes.setText(repeatTimes);
        });
    }

    /**
     * Run the loco through the timed Block once, as the profiler expects:
     * the Block sensor goes active, then the finish sensor, then the Block
     * sensor goes inactive.
     *
     * @param forward the direction of the run
     * @return the throttle setting of the run
     */
    private float passThroughBlock(boolean forward) throws JmriException {
        JUnitUtil.waitFor(() -> {
            DccThrottle t = panel.t;
            return t != null && t.getIsForward() == forward && t.getSpeedSetting() > 0.0f
                    && panel.startListener != null && panel.finishSensor == (forward ? finish : start);
        }, "run " + (forward ? "forward" : "reverse") + " started");
        float speed = panel.t.getSpeedSetting();
        Sensor finishing = forward ? finish : start;
        middle.setState(Sensor.ACTIVE);
        JUnitUtil.waitFor(50);
        finishing.setState(Sensor.ACTIVE);
        middle.setState(Sensor.INACTIVE);
        finishing.setState(Sensor.INACTIVE);
        return speed;
    }

    private List<Float> runProfile(int runs) throws JmriException {
        ThreadingUtil.runOnGUI(() -> panel.profileButton.doClick());
        List<Float> settings = new ArrayList<>();
        for (int i = 0; i < runs; i++) {
            float fwd = passThroughBlock(true);
            float rev = passThroughBlock(false);
            assertEquals(fwd, rev, 1e-6f, "each run is made both ways at the same setting");
            settings.add(fwd);
        }
        JUnitUtil.waitFor(() -> panel.t == null && panel.profileButton.isEnabled(), "profile finished");
        return settings;
    }

    @Test
    public void testProfileWithoutRepeats() throws JmriException {
        setUpProfile("", "");
        List<Float> settings = runProfile(2);
        assertEquals(STEP, settings.get(0), 1e-4f);
        assertEquals(2 * STEP, settings.get(1), 1e-4f);
        assertEquals(2, panel.speeds.size(), "steps 1 and 2 measured");
        assertFalse(panel.repeats.hasRepeats());
        assertFalse(panel.viewRepeatsButton.isEnabled());
    }

    @Test
    public void testProfileRepeatsLowestStepAtEnd() throws JmriException {
        setUpProfile("1", "2");
        List<Float> settings = runProfile(4);
        assertEquals(STEP, settings.get(0), 1e-4f);
        assertEquals(2 * STEP, settings.get(1), 1e-4f);
        assertEquals(STEP, settings.get(2), 1e-4f, "step 1 repeated");
        assertEquals(STEP, settings.get(3), 1e-4f, "step 1 repeated again");

        assertTrue(panel.repeats.hasRepeats());
        assertEquals(1, panel.repeats.getRepeated().size(), "only step 1 repeated");
        SpeedStepRepeats.Entry e = panel.repeats.getRepeated().get(Math.round(STEP * 1000));
        assertNotNull(e);
        assertEquals(1, e.step);
        for (boolean forward : new boolean[]{true, false}) {
            SpeedStepRepeats.Samples s = e.get(forward);
            assertNotNull(s.getFirst(), "first run kept");
            assertEquals(2, s.getRepeats().size(), "repeated twice");
            SpeedProfilePanel.SpeedStep ss = panel.speeds.get(Math.round(STEP * 1000));
            assertEquals(s.mean(), forward ? ss.getForwardSpeed() : ss.getReverseSpeed(), 1e-4f,
                    "the profile is given the mean of the repeats");
        }
        assertTrue(panel.viewRepeatsButton.isEnabled());

        if (!GraphicsEnvironment.isHeadless()) {
            ThreadingUtil.runOnGUI(() -> panel.viewRepeats());
            assertNotNull(panel.repeatsTable);
            assertEquals(2, panel.repeatsTable.model.getRowCount());
            JUnitUtil.dispose(panel.repeatsTable);
        }

        ThreadingUtil.runOnGUI(() -> panel.clearNewData());
        assertFalse(panel.repeats.hasRepeats());
        assertFalse(panel.viewRepeatsButton.isEnabled());
    }

    @Test
    public void testTimeOutStopsTheProfile() {
        setUpProfile("", "");
        ThreadingUtil.runOnGUI(() -> {
            panel.runTimeout.setText("1");
            panel.profileButton.doClick();
        });
        JUnitUtil.waitFor(() -> panel.t != null && panel.t.getSpeedSetting() > 0.0f, "run started");
        // the loco never reaches the timed Block
        // the reason is the last thing to be set
        JUnitUtil.waitFor(() -> panel.timedOut != null, "profile stopped");
        assertNull(panel.t);
        assertTrue(panel.profileButton.isEnabled());
        assertEquals("Stopped: the loco did not reach IS2 within 1 seconds.", panel.timedOut);
        assertTrue(panel.speeds.isEmpty());
    }

    @Test
    public void testNoTimeOutByDefault() throws JmriException {
        setUpProfile("", "");
        assertEquals(2, runProfile(2).size());
        assertNull(panel.timedOut);
    }

    @Test
    public void testSpeedsNotRising() {
        java.util.TreeMap<Integer, SpeedProfilePanel.SpeedStep> measured = new java.util.TreeMap<>();
        float[][] fwdRev = {{10f, 12f}, {20f, 11f}, {20f, 30f}, {40f, 0f}};
        for (int i = 0; i < fwdRev.length; i++) {
            SpeedProfilePanel.SpeedStep ss = new SpeedProfilePanel.SpeedStep();
            ss.setForwardSpeed(fwdRev[i][0]);
            ss.setReverseSpeed(fwdRev[i][1]);
            measured.put((i + 1) * 100, ss);
        }
        assertEquals(List.of("20.0% reverse", "30.0% forward"), SpeedProfilePanel.speedsNotRising(measured),
                "a reverse speed slower than a lower step's, and a forward speed no faster; one not measured is left out");
        assertTrue(SpeedProfilePanel.speedsNotRising(new java.util.TreeMap<>()).isEmpty());
    }

    @Test
    public void testBrakingSpeeds() {
        assertEquals(List.of(0.4f, 0.7f), SpeedProfilePanel.parseBrakingSpeeds("40, 70"));
        assertEquals(List.of(0.5f), SpeedProfilePanel.parseBrakingSpeeds(" 50% "));
        assertTrue(SpeedProfilePanel.parseBrakingSpeeds("").isEmpty());
        assertTrue(SpeedProfilePanel.parseBrakingSpeeds("40, fast").isEmpty());
        assertTrue(SpeedProfilePanel.parseBrakingSpeeds("0").isEmpty());
        assertTrue(SpeedProfilePanel.parseBrakingSpeeds("120").isEmpty());
    }

    @Test
    public void testBrakingKeptInTheProfile() {
        jmri.jmrit.roster.RosterSpeedProfile sp = new jmri.jmrit.roster.RosterSpeedProfile(new RosterEntry());
        sp.setOverRunTimeReverse(100.0f);
        List<jmri.jmrit.roster.BrakingFit.Run> runs = new ArrayList<>();
        // runs at two speeds, so the delay is found too
        runs.add(new jmri.jmrit.roster.BrakingFit.Run(200.0f, 300.0f, 1.8f));
        runs.add(new jmri.jmrit.roster.BrakingFit.Run(300.0f, 300.0f, 1.1f));
        jmri.jmrit.roster.BrakingFit fit = jmri.jmrit.roster.BrakingFit.fit(runs, 0.0f);
        assertNotNull(fit);
        assertTrue(fit.delayFitted);
        SpeedProfilePanel.keepBraking(sp, fit, null);
        assertEquals(fit.decelerationMms2, sp.getBrakingDeceleration(true), 0.0001f);
        assertEquals(fit.delaySec * 1000.0f, sp.getOverRunTimeForward(), 0.01f, "delay kept as the overrun time");
        assertEquals(0.0f, sp.getBrakingDeceleration(false), 0.0001f, "reverse not measured");
        assertEquals(100.0f, sp.getOverRunTimeReverse(), 0.0001f, "left as it was");
        String text = SpeedProfilePanel.brakingResult(fit, null, 1);
        assertTrue(text.contains(Bundle.getMessage("BrakingStoppedShort", 1)), text);
    }

    @Test
    public void testParseStartDelaySeconds() {
        assertEquals(0.0f, SpeedProfilePanel.parseSeconds(""), 0.0001f, "empty is none");
        assertEquals(2.5f, SpeedProfilePanel.parseSeconds(java.text.NumberFormat.getNumberInstance().format(2.5)),
                0.0001f);
        assertEquals(-1.0f, SpeedProfilePanel.parseSeconds("soon"), 0.0001f);
        assertEquals(-1.0f, SpeedProfilePanel.parseSeconds("-2"), 0.0001f);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDefaultUserMessagePreferences();
    }

    @AfterEach
    public void tearDown() {
        if (panel != null) {
            ThreadingUtil.runOnGUI(() -> panel.cancelButton());
            panel = null;
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(SpeedProfilePanelTest.class);

}
