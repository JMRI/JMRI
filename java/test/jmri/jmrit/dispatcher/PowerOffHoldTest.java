package jmri.jmrit.dispatcher;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.PowerManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.implementation.SignalSpeedMap;
import jmri.jmrit.logix.WarrantPreferences;
import jmri.util.FileUtil;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the Dispatcher option that holds automatic trains while track power
 * is off. Uses the same layout and train as {@link AutoTrainsFrameStopManualTest}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class PowerOffHoldTest {

    private AutoActiveTrain aat = null;

    private static final double TOLERANCE = 0.0001;

    private DispatcherFrame startTrain() throws JmriConfigureXmlException {
        jmri.configurexml.ConfigXmlManager cm = new jmri.configurexml.ConfigXmlManager() {
        };
        JUnitUtil.WAITFOR_DELAY_STEP = 20;
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
        File f = new File("java/test/jmri/jmrit/dispatcher/DispatcherSMLLayout.xml");
        assertTrue(cm.load(f));
        InstanceManager.getDefault(jmri.jmrit.display.layoutEditor.LayoutBlockManager.class).initializeLayoutBlockPaths();
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/TestTrainDispatcherOptions.xml");
        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
        new JFrameOperator(Bundle.getMessage("TitleDispatcher"));
        checkAndSetSpeedsSML();
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        JUnitUtil.setBeanStateAndWait(sm.provideSensor("Occ South Block"), Sensor.ACTIVE);
        d.loadTrainFromTrainInfo("SMLStopManualAuto.xml");
        assertEquals(1, d.getActiveTrainsList().size(), "Train loaded");
        aat = d.getActiveTrainsList().get(0).getAutoActiveTrain();
        JUnitUtil.waitFor(() -> Math.abs(aat.getThrottle().getSpeedSetting() - speedMedium) < TOLERANCE,
                "train running at Medium");
        return d;
    }

    private static void setPower(int state) {
        ThreadingUtil.runOnLayout(() -> {
            try {
                InstanceManager.getDefault(PowerManager.class).setPower(state);
            } catch (JmriException e) {
                Assertions.fail("power", e);
            }
        });
    }

    @Test
    public void testOptionSavedOnlyWhenOn(@org.junit.jupiter.api.io.TempDir File tempDir) throws Exception {
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            assertFalse(d.getHoldTrainsWhilePowerOff(), "off when the file does not say");
            assertEquals(5, d.getPowerResumeDelay(), "default delay");
            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);

            options.writeDispatcherOptions(d);
            assertFalse(Files.readString(file.toPath()).contains("holdtrainswhilepoweroff"), "not written when off");

            d.setHoldTrainsWhilePowerOff(true);
            d.setPowerResumeDelay(12);
            options.writeDispatcherOptions(d);
            d.setHoldTrainsWhilePowerOff(false);
            d.setPowerResumeDelay(5);
            options.readDispatcherOptions(d);
            assertTrue(d.getHoldTrainsWhilePowerOff(), "on when saved on");
            assertEquals(12, d.getPowerResumeDelay(), "delay read back");
            assertTrue(d.getPowerOffHold().isEnabled(), "watching power");

            new JFrameOperator(Bundle.getMessage("TitleDispatcher")).requestClose();
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @Test
    public void testOffByDefault() throws JmriConfigureXmlException {
        DispatcherFrame d = startTrain();
        assertFalse(d.getHoldTrainsWhilePowerOff(), "off by default");
        setPower(PowerManager.OFF);
        JUnitUtil.waitFor(100);
        assertEquals(speedMedium, aat.getThrottle().getSpeedSetting(), TOLERANCE, "speed kept with the option off");
        assertEquals(ActiveTrain.RUNNING, aat.getActiveTrain().getStatus());
        setPower(PowerManager.ON);
    }

    @Test
    public void testHeldWhilePowerOffAndResumed() throws JmriConfigureXmlException {
        setPower(PowerManager.ON);
        DispatcherFrame d = startTrain();
        d.setPowerResumeDelay(1);
        d.setHoldTrainsWhilePowerOff(true);
        ActiveTrain at = aat.getActiveTrain();

        setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> Math.abs(aat.getThrottle().getSpeedSetting()) < TOLERANCE, "stopped when power goes off");
        JUnitUtil.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "status STOPPED");
        JUnitUtil.waitFor(() -> d.getPowerOffHold().getHeldTrains().contains(at), "train held");

        // Resume pressed while power is still off: the train is held again
        JFrameOperator atw = new JFrameOperator(Bundle.getMessage("TitleAutoTrains"));
        new JButtonOperator(atw, Bundle.getMessage("ResumeButton")).push();
        JUnitUtil.waitFor(200);
        assertEquals(ActiveTrain.STOPPED, at.getStatus(), "held again while power is off");
        assertEquals(0.0f, aat.getThrottle().getSpeedSetting(), TOLERANCE, "no speed while power is off");

        setPower(PowerManager.ON);
        JUnitUtil.waitFor(300);
        assertEquals(ActiveTrain.STOPPED, at.getStatus(), "not resumed before the delay");
        JUnitUtil.waitFor(() -> Math.abs(aat.getThrottle().getSpeedSetting() - speedMedium) < TOLERANCE,
                "running again after the delay");
        assertEquals(ActiveTrain.RUNNING, at.getStatus());
        assertTrue(d.getPowerOffHold().getHeldTrains().isEmpty(), "none held");
    }

    @Test
    public void testPowerBackBeforeTheDelayEnds() throws JmriConfigureXmlException {
        setPower(PowerManager.ON);
        DispatcherFrame d = startTrain();
        d.setPowerResumeDelay(1);
        d.setHoldTrainsWhilePowerOff(true);
        ActiveTrain at = aat.getActiveTrain();
        setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "held");
        setPower(PowerManager.ON);
        JUnitUtil.waitFor(200);
        setPower(PowerManager.OFF);
        JUnitUtil.waitFor(1500);
        assertEquals(ActiveTrain.STOPPED, at.getStatus(), "still held: power went off again");
        setPower(PowerManager.ON);
        JUnitUtil.waitFor(() -> at.getStatus() == ActiveTrain.RUNNING, "running once power stays on");
    }

    @Test
    public void testSwitchedOffWhileHolding() throws JmriConfigureXmlException {
        setPower(PowerManager.ON);
        DispatcherFrame d = startTrain();
        d.setHoldTrainsWhilePowerOff(true);
        ActiveTrain at = aat.getActiveTrain();
        setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "held");
        d.setHoldTrainsWhilePowerOff(false);
        assertTrue(d.getPowerOffHold().getHeldTrains().isEmpty(), "nothing held once switched off");
        setPower(PowerManager.ON);
        JUnitUtil.waitFor(d.getPowerResumeDelay() * 1000 + 500);
        assertEquals(ActiveTrain.STOPPED, at.getStatus(), "left for the operator to resume");
    }

    private float speedMedium = 0.0f;
    private float speedStopping = 0.0f;
    private float speedSlow = 0.0f;
    private float speedRestrictedSlow = 0.0f;
    private float speedRestricted = 0.0f;
    private float speedNormal = 0.0f;

    private void checkAndSetSpeedsSML() {
        // Check we have got the right signal map
        speedStopping = InstanceManager.getDefault(SignalSpeedMap.class)
                .getSpeed(InstanceManager.getDefault(DispatcherFrame.class).getStoppingSpeedName())/100.0f;
        assertEquals(0.1f, speedStopping, TOLERANCE);
        speedNormal = InstanceManager.getDefault(SignalSpeedMap.class)
                .getSpeed("Normal")/100.0f;
        assertEquals(1.0f, speedNormal , TOLERANCE);
        speedMedium = InstanceManager.getDefault(SignalSpeedMap.class)
                .getSpeed("Medium")/100.0f;
        assertEquals(0.5f, speedMedium, TOLERANCE);
        speedSlow = InstanceManager.getDefault(SignalSpeedMap.class)
                .getSpeed("Slow")/100.0f;
        assertEquals(0.31f, speedSlow, TOLERANCE);
        speedRestricted = InstanceManager.getDefault(SignalSpeedMap.class)
                .getSpeed("Restricted")/100.0f;
        assertEquals(0.35f, speedRestricted, TOLERANCE);
        speedRestrictedSlow = InstanceManager.getDefault(SignalSpeedMap.class)
                .getSpeed("RestrictedSlow")/100.0f;
        assertEquals(0.1f, speedRestrictedSlow, TOLERANCE);
        assertEquals(SignalSpeedMap.PERCENT_THROTTLE, InstanceManager.getDefault(SignalSpeedMap.class)
                .getInterpretation(), TOLERANCE);
    }

    // Where in user space the "signals" file tree should live
    private static File outBaseTrainInfo = null;
    private static File outBaseSignal = null;

    // the file we create that we will delete
    private static Path outPathTrainInfo1 = null;
    private static Path outPathWarrentPreferences = null;

    @BeforeAll
    public static void doOnce() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetFileUtilSupport();
        // set up users files in temp tst area
        outBaseTrainInfo = new File(FileUtil.getUserFilesPath(), "dispatcher/traininfo");
        outBaseSignal = new File(FileUtil.getUserFilesPath(), "signal");

        FileUtil.createDirectory(outBaseTrainInfo);
        {
            Path inPath = new File(new File(FileUtil.getProgramPath(), "java/test/jmri/jmrit/dispatcher/traininfo"),
                    "SMLStopManualAuto.xml").toPath();
            outPathTrainInfo1 = new File(outBaseTrainInfo, "SMLStopManualAuto.xml").toPath();
            Files.copy(inPath, outPathTrainInfo1, StandardCopyOption.REPLACE_EXISTING);
        }
        FileUtil.createDirectory(outBaseSignal);
        {
            Path inPath = new File(new File(FileUtil.getProgramPath(), "java/test/jmri/jmrit/dispatcher/signal"),
                    "WarrantPreferences.xml").toPath();
            outPathWarrentPreferences = new File(outBaseSignal, "WarrantPreferences.xml").toPath();
            Files.copy(inPath, outPathWarrentPreferences, StandardCopyOption.REPLACE_EXISTING);
        }

    }

    @AfterAll
    public static void unDoOnce() {
        try {
            Files.delete(outPathTrainInfo1);
        } catch  (IOException e) {
            // doesnt matter its gonezo
        }
        try {
            Files.delete(outPathWarrentPreferences);
        } catch  (IOException e) {
            // doesnt matter its gonezo
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetFileUtilSupport();
        JUnitUtil.resetProfileManager();
        JUnitUtil.resetInstanceManager();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initDefaultSignalMastManager();
        JUnitUtil.initSignalMastLogicManager();
        JUnitUtil.initDebugPowerManager();

    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.clearShutDownManager();
        JUnitUtil.resetWindows(false,false);
        JUnitUtil.resetFileUtilSupport();
        JUnitUtil.tearDown();
    }
}
