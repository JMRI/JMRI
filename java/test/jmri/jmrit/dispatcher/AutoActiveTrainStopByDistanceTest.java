package jmri.jmrit.dispatcher;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jmri.Block;
import jmri.BlockManager;
import jmri.EntryPoint;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.jmrit.logix.WarrantPreferences;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.util.FileUtil;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Stop by distance with a speed profile and a stopping sensor ("combined
 * mode"): the train slows to its minimum reliable operating speed over the
 * distance, then stops when the stopping sensor goes active.
 * <p>
 * The train runs Block 1 to Block 7 on the MultiBlockStop layout. The final
 * Section, B5-7, has three Blocks; its forward stopping sensor is set by the
 * test, which also adds a Block 8 beyond Block 7, so that a train overrunning
 * its stop has somewhere to go.
 */
@DisabledIfHeadless
public class AutoActiveTrainStopByDistanceTest {

    private static final double TOLERANCE = 0.0001;
    private static final float MIN_RELIABLE = 0.2f;
    private static final long SHORT_TRAIN_MM = 20;

    private DispatcherFrame dispatcher;
    private JFrameOperator dispatcherWindow;
    private AutoActiveTrain aat;
    private Sensor[] blockSensor;
    private Sensor stopSensor;
    private Sensor block8Sensor;
    private Section finalSection;

    /**
     * Load the layout, give Section B5-7 a forward stopping sensor, and start a
     * roster train with a speed profile and a stop distance of 500 mm.
     */
    private void startTrain() {
        startTrain(500.0f, null);
    }

    /**
     * Load the layout and start the train.
     *
     * @param stopDistanceMm the train's stop distance; 0 for none
     * @param stoppingSensorName the forward stopping sensor of Section B5-7,
     *                           or null for a sensor of its own
     */
    private void startTrain(float stopDistanceMm, String stoppingSensorName) {
        startTrain(stopDistanceMm, stoppingSensorName, 0.0f);
    }

    /**
     * Load the layout and start the train.
     *
     * @param stopDistanceMm     the train's stop distance; 0 for none
     * @param stoppingSensorName the forward stopping sensor of Section B5-7,
     *                           null for a sensor of its own, or empty for none
     * @param stopPointMm        the forward stop point of Section B5-7; 0 for
     *                           none
     */
    private void startTrain(float stopDistanceMm, String stoppingSensorName, float stopPointMm) {
        startTrain(stopDistanceMm, stoppingSensorName, stopPointMm, false);
    }

    /**
     * Load the panel, add Block 8, set the final Section's stopping sensor and
     * stop point, and open Dispatcher.
     *
     * @param stoppingSensorName as for startTrain
     * @param stopPointMm        the final Section's forward stop point
     */
    private void setUpLayout(String stoppingSensorName, float stopPointMm) {
        jmri.configurexml.ConfigXmlManager cm = new jmri.configurexml.ConfigXmlManager() {
        };
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
        File f = new File("java/test/jmri/jmrit/dispatcher/MultiBlockStop.xml");
        Assertions.assertTrue(Assertions.assertDoesNotThrow(() -> cm.load(f)));
        InstanceManager.getDefault(jmri.jmrit.display.layoutEditor.LayoutBlockManager.class).initializeLayoutBlockPaths();

        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        blockSensor = new Sensor[8];
        for (int i = 1; i <= 7; i++) {
            blockSensor[i] = sm.getSensor("Block " + i);
            assertNotNull(blockSensor[i]);
        }
        // Block 8, beyond Block 7: a train would enter Section B5-7 from it travelling in reverse
        block8Sensor = sm.provideSensor("IS_BLOCK8");
        JUnitUtil.setBeanStateAndWait(block8Sensor, Sensor.INACTIVE);

        finalSection = InstanceManager.getDefault(SectionManager.class).getSection("Section B5-7");
        assertNotNull(finalSection);
        if (stoppingSensorName == null || !stoppingSensorName.isEmpty()) {
            stopSensor = sm.provideSensor(stoppingSensorName == null ? "IS_STOP_B7" : stoppingSensorName);
            JUnitUtil.setBeanStateAndWait(stopSensor, Sensor.INACTIVE);
            finalSection.setForwardStoppingSensorName(stopSensor.getSystemName());
        }
        finalSection.setStopPointMm(Section.FORWARD, stopPointMm);

        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        Block block8 = bm.provideBlock("IB_BLOCK8");
        block8.setUserName("Block8");
        block8.setSensor(block8Sensor.getSystemName());
        block8.setLength(279.4f);
        Block block7 = bm.getBlock("Block7");
        assertNotNull(block7);
        block7.addPath(new jmri.Path(block8, jmri.Path.EAST, jmri.Path.WEST));
        block8.addPath(new jmri.Path(block7, jmri.Path.WEST, jmri.Path.EAST));
        EntryPoint fromBlock8 = new EntryPoint(block7, block8, "West");
        fromBlock8.setTypeReverse();
        finalSection.addToReverseList(fromBlock8);

        RosterEntry entry = new RosterEntry();
        entry.setId("StopByDistance");
        entry.setDccAddress("3");
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        for (int step = 1; step <= 10; step++) {
            float throttle = step / 10.0f;
            profile.setForwardSpeed(throttle, throttle * 200.0f);  // 200 mm/s at full throttle
            profile.setReverseSpeed(throttle, throttle * 200.0f);
        }
        entry.setSpeedProfile(profile);
        Roster.getDefault().addEntry(entry);

        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/MultiBlockStopdispatcheroptions.xml");
        dispatcher = InstanceManager.getDefault(DispatcherFrame.class);
        dispatcherWindow = new JFrameOperator(Bundle.getMessage("TitleDispatcher"));
    }

    /**
     * A stop point beyond the end of its Section is found when the train is
     * started, which is refused, as for any other Section that doesn't
     * validate.
     */
    @Test
    public void testNotStartedWithAStopPointBeyondItsSection() {
        setUpLayout("", 1000.0f); // Section B5-7 is 3 x 279.4 mm
        JUnitUtil.setBeanStateAndWait(blockSensor[1], Sensor.ACTIVE);
        Thread error = jmri.util.swing.JemmyUtil.createModalDialogOperatorThread(
                Bundle.getMessage("ErrorTitle"), Bundle.getMessage("ButtonOK"));
        dispatcher.loadTrainFromTrainInfo("FWDREV40.xml", DispatcherFrame.OVERRIDETYPE_ROSTER, "StopByDistance");
        JUnitUtil.waitFor(() -> !error.isAlive(), "error shown");
        assertEquals(0, dispatcher.getActiveTrainsList().size(), "not started");
        jmri.util.JUnitAppender.assertErrorMessage(
                "Forward stop point 1000mm is beyond the end of Section Section B5-7 (IY:AUTO:0003), whose Blocks are 838mm long.");
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("failed to create Active Train");
        dispatcherWindow.requestClose();
        JUnitUtil.dispose(dispatcher);
        InstanceManager.getDefault(jmri.SignalMastManager.class).dispose();
        InstanceManager.getDefault(jmri.SignalMastLogicManager.class).dispose();
    }

    /**
     * Load the layout and start the train.
     *
     * @param stopDistanceMm     the train's stop distance; 0 for none
     * @param stoppingSensorName the forward stopping sensor of Section B5-7,
     *                           null for a sensor of its own, or empty for none
     * @param stopPointMm        the forward stop point of Section B5-7; 0 for
     *                           none
     * @param block5Occupied     true to have Block 5 occupied, so that Section
     *                           B5-7 cannot be allocated and the train must
     *                           stop in Section B4
     */
    private void startTrain(float stopDistanceMm, String stoppingSensorName, float stopPointMm,
            boolean block5Occupied) {
        setUpLayout(stoppingSensorName, stopPointMm);

        JUnitUtil.setBeanStateAndWait(blockSensor[1], Sensor.ACTIVE);
        if (block5Occupied) {
            JUnitUtil.setBeanStateAndWait(blockSensor[5], Sensor.ACTIVE);
        }
        dispatcher.loadTrainFromTrainInfo("FWDREV40.xml", DispatcherFrame.OVERRIDETYPE_ROSTER, "StopByDistance");
        assertEquals(1, dispatcher.getActiveTrainsList().size(), "Train loaded");
        ActiveTrain at = dispatcher.getActiveTrainsList().get(0);
        aat = at.getAutoActiveTrain();
        assertNotNull(at.getRosterEntry(), "roster entry");
        aat.setSpeedFactor(speedFactor);
        aat.setMinReliableOperatingSpeed(MIN_RELIABLE); // also gives the engineer the speed factor
        aat.setStopByDistanceMm(stopDistanceMm);
        // The test sets each Block's sensor without the train moving, so its tail leaves a Block as soon as its
        // head enters the next: a train of 20 mm, so that train tracking, which places the head from when it
        // entered its Block, agrees with where a tail leaving a Block puts it.
        at.setMaxTrainLengthMM(SHORT_TRAIN_MM);
        aat.setMaxTrainLength(SHORT_TRAIN_MM / 1000.0, 1.0);

        int sections = block5Occupied ? 2 : 3;
        JUnitUtil.waitFor(() -> dispatcher.getAllocatedSectionsList().size() == sections,
                "Allocated sections should be " + sections);
        JUnitUtil.waitFor(() -> aat.getThrottle() != null && aat.getThrottle().getSpeedSetting() > 0.0f,
                "Failed to start");
    }

    /** The train's speed factor, set when it is started. */
    private float speedFactor = 1.0f;

    /**
     * A train with a speed factor slows to its minimum reliable speed, not to
     * that speed divided by the factor: the stop is planned in the throttle's
     * actual settings, against the speed profile.
     */
    @Test
    public void testSlowsToMinimumWithASpeedFactor() {
        speedFactor = 1.5f;
        startTrain();
        runToFinalSection();
        // without the fix it holds MIN_RELIABLE / 1.5, below the minimum reliable speed
        JUnitUtil.waitFor(() -> speed() < MIN_RELIABLE + 0.01f, () -> "did not slow to a crawl, speed " + speed());
        JUnitUtil.waitFor(500);
        assertEquals(MIN_RELIABLE, speed(), 0.01f, "keeps the minimum reliable speed, whatever the speed factor");
        JUnitUtil.setBeanStateAndWait(stopSensor, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop on the sensor, speed " + speed());
        finish();
    }

    private void set(int block, int state) {
        JUnitUtil.setBeanStateAndWait(blockSensor[block], state);
    }

    /** Move the head into a Block and wait for the train to register it. */
    private void headInto(int block) {
        set(block, Sensor.ACTIVE);
        Sensor sensor = blockSensor[block];
        JUnitUtil.waitFor(() -> aat.getCurrentBlock() != null && aat.getCurrentBlock().getSensor() == sensor,
                "train did not register its head in Block " + block);
    }

    /** Run the train from Block 1 until its head is in Block 5, the entry to the final Section. */
    private void runToFinalSection() {
        headInto(2);
        set(1, Sensor.INACTIVE);
        headInto(3);
        set(2, Sensor.INACTIVE);
        headInto(4);
        set(3, Sensor.INACTIVE);
        headInto(5);
        set(4, Sensor.INACTIVE);
    }

    private float speed() {
        return aat.getThrottle().getSpeedSetting();
    }

    private void finish() {
        JUnitUtil.waitFor(200);
        new JButtonOperator(dispatcherWindow, Bundle.getMessage("TerminateTrain")).push();
        JUnitUtil.waitFor(() -> dispatcher.getActiveTrainsList().isEmpty(), "All trains terminated");
        new JFrameOperator("AutoTrains").requestClose();
        dispatcherWindow.requestClose();
        JUnitUtil.dispose(dispatcher);
        InstanceManager.getDefault(jmri.SignalMastManager.class).dispose();
        InstanceManager.getDefault(jmri.SignalMastLogicManager.class).dispose();
    }

    /**
     * The train slows to its minimum reliable speed, keeps that speed, and
     * stops when the stopping sensor goes active.
     */
    @Test
    public void testSlowsToMinimumThenStopsOnSensor() {
        startTrain();
        runToFinalSection();
        JUnitUtil.waitFor(() -> Math.abs(speed() - MIN_RELIABLE) < 0.01f,
                () -> "did not slow to the minimum reliable speed, speed " + speed());
        JUnitUtil.waitFor(500);
        assertEquals(MIN_RELIABLE, speed(), 0.01f, "keeps the minimum reliable speed until the sensor");
        JUnitUtil.setBeanStateAndWait(stopSensor, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop on the sensor, speed " + speed());
        finish();
    }

    /**
     * With Dispatcher's option, the train stops when its stopping sensor
     * first reports, not when the sensor's debounce delay going active has
     * passed: here a delay of 2 s.
     */
    @Test
    public void testStopsAsTheStoppingSensorFirstReports() {
        startTrain();
        jmri.util.ThreadingUtil.runOnGUI(() -> dispatcher.setStopSensorsAtFirstReport(true));
        stopSensor.setUseDefaultTimerSettings(false);
        stopSensor.setSensorDebounceGoingActiveTimer(2000);
        runToFinalSection();
        JUnitUtil.waitFor(() -> Math.abs(speed() - MIN_RELIABLE) < 0.01f,
                () -> "did not slow to the minimum reliable speed, speed " + speed());
        jmri.util.ThreadingUtil.runOnLayout(() -> {
            try {
                stopSensor.setKnownState(Sensor.ACTIVE);
            } catch (jmri.JmriException ex) {
                throw new IllegalStateException(ex);
            }
        });
        // the sensor goes active 2 s after it first reports, so 300 ms tells the two apart
        JUnitUtil.waitFor(300);
        assertEquals(Sensor.INACTIVE, stopSensor.getKnownState(), "the sensor's delay has not passed");
        assertEquals(0.0f, speed(), TOLERANCE, "stopped at the sensor's first report");
        JUnitUtil.waitFor(() -> stopSensor.getKnownState() == Sensor.ACTIVE, "the sensor went active");
        finish();
    }

    /**
     * While the train approaches its stop, it keeps following its own Blocks:
     * each Block its head enters in the final Section is registered.
     */
    @Test
    public void testFollowsBlocksDuringTheApproach() {
        startTrain();
        runToFinalSection();
        headInto(6);
        set(5, Sensor.INACTIVE);
        headInto(7);
        set(6, Sensor.INACTIVE);
        JUnitUtil.setBeanStateAndWait(stopSensor, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop on the sensor, speed " + speed());
        finish();
    }

    /**
     * The stopping sensor fails and the train runs on into Block 8, beyond its
     * Section, which was free: it must stop there and then.
     */
    @Test
    public void testStopsWhenItEntersAFreeBlockBeyondItsSection() {
        startTrain();
        java.util.List<Float> speeds = speedsGiven();
        runToFinalSection();
        JUnitUtil.waitFor(() -> Math.abs(speed() - MIN_RELIABLE) < 0.01f,
                () -> "did not slow to the minimum reliable speed, speed " + speed());
        headInto(6);
        set(5, Sensor.INACTIVE);
        headInto(7);
        set(6, Sensor.INACTIVE);
        JUnitUtil.setBeanStateAndWait(block8Sensor, Sensor.ACTIVE);  // stopping sensor never fired
        JUnitUtil.waitFor(() -> speed() < TOLERANCE,
                () -> "did not stop on entering the Block beyond its Section, speed " + speed());
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("AAA: stopping sensor IS_STOP_B7 has not stopped the train");
        Assertions.assertFalse(speeds.stream().anyMatch(s -> s < 0), "no emergency stop without the option: " + speeds);
        finish();
    }

    /**
     * As above with Dispatcher's option for an emergency stop: the train is
     * given an emergency stop, then speed zero. Without the option (above) it
     * is given no emergency stop.
     */
    @Test
    public void testEmergencyStopWhenItEntersAFreeBlockBeyondItsSection() {
        startTrain();
        jmri.util.ThreadingUtil.runOnGUI(() -> dispatcher.setEmergencyStopPastStoppingSensor(true));
        java.util.List<Float> speeds = speedsGiven();
        runToFinalSection();
        JUnitUtil.waitFor(() -> Math.abs(speed() - MIN_RELIABLE) < 0.01f,
                () -> "did not slow to the minimum reliable speed, speed " + speed());
        headInto(6);
        set(5, Sensor.INACTIVE);
        headInto(7);
        set(6, Sensor.INACTIVE);
        Assertions.assertFalse(speeds.stream().anyMatch(s -> s < 0), "no emergency stop on the way: " + speeds);
        JUnitUtil.setBeanStateAndWait(block8Sensor, Sensor.ACTIVE);  // stopping sensor never fired
        JUnitUtil.waitFor(() -> speeds.stream().anyMatch(s -> s < 0),
                () -> "no emergency stop on entering the Block beyond its Section, speeds " + speeds);
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("AAA: stopping sensor IS_STOP_B7 has not stopped the train");
        finish();
    }

    /** The speed settings the train's throttle is given from now on, in order. */
    private java.util.List<Float> speedsGiven() {
        java.util.List<Float> speeds = new java.util.concurrent.CopyOnWriteArrayList<>();
        aat.getThrottle().addPropertyChangeListener(e -> {
            if (jmri.Throttle.SPEEDSETTING.equals(e.getPropertyName())) {
                speeds.add(((Number) e.getNewValue()).floatValue());
            }
        });
        return speeds;
    }

    /**
     * The stopping sensor fails and the Block beyond the Section is already
     * occupied, so the train entering it cannot be seen: by reckoning from its
     * speed, the train must stop at the end of its Section.
     */
    @Test
    public void testStopsByReckoningWhenTheBlockBeyondIsOccupied() {
        // the train crawls through Block 7 (279.4 mm) at 40 mm/s, about 7 s: allow nearly three times that
        JUnitUtil.WAITFOR_MAX_DELAY = 20000;
        startTrain();
        JUnitUtil.setBeanStateAndWait(block8Sensor, Sensor.ACTIVE);  // a train standing in Block 8
        runToFinalSection();
        JUnitUtil.waitFor(() -> Math.abs(speed() - MIN_RELIABLE) < 0.01f,
                () -> "did not slow to the minimum reliable speed, speed " + speed());
        headInto(6);
        set(5, Sensor.INACTIVE);
        headInto(7);
        set(6, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE,
                () -> "did not stop by reckoning at the end of its Section, speed " + speed());
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("AAA: stopping sensor IS_STOP_B7 has not stopped the train");
        finish();
    }

    /**
     * Without a stop distance the train stops at its stopping sensor in the
     * usual way, and the Block beyond its Section is watched just the same.
     */
    @Test
    public void testWithoutStopDistanceStopsWhenItEntersAFreeBlockBeyondItsSection() {
        startTrain(0.0f, null);
        runToFinalSection();
        headInto(6);
        set(5, Sensor.INACTIVE);
        headInto(7);
        set(6, Sensor.INACTIVE);
        Assertions.assertTrue(speed() > TOLERANCE, "still running, waiting for the stopping sensor");
        JUnitUtil.setBeanStateAndWait(block8Sensor, Sensor.ACTIVE);  // stopping sensor never fired
        JUnitUtil.waitFor(() -> speed() < TOLERANCE,
                () -> "did not stop on entering the Block beyond its Section, speed " + speed());
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("AAA: stopping sensor IS_STOP_B7 has not stopped the train");
        finish();
    }

    /**
     * The stopping sensor stops the train, but it is too near the end of the
     * Section for the train to stop in, and the train runs on into Block 8:
     * that is reported, with the sensor and the Section, so that the cause is
     * clear.
     */
    @Test
    public void testRunningPastTheSectionAfterTheSensorIsReported() {
        startTrain(0.0f, null);
        runToFinalSection();
        headInto(6);
        set(5, Sensor.INACTIVE);
        headInto(7);
        set(6, Sensor.INACTIVE);
        JUnitUtil.setBeanStateAndWait(stopSensor, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop on the sensor, speed " + speed());
        JUnitUtil.setBeanStateAndWait(block8Sensor, Sensor.ACTIVE);  // the train coasted on past its Section
        jmri.util.JUnitAppender.assertWarnMessageStartsWith(
                "AAA: stopping sensor IS_STOP_B7 stopped the train, but it ran on past the end of Section");
        finish();
    }

    /**
     * Where the stopping sensor is the detection sensor of the Block beyond
     * the Section, the train is meant to enter that Block: it stops on the
     * sensor, and nothing is reported.
     */
    @Test
    public void testStoppingSensorOfTheBlockBeyondIsNotABackstop() {
        startTrain(500.0f, "IS_BLOCK8");
        runToFinalSection();
        JUnitUtil.waitFor(() -> Math.abs(speed() - MIN_RELIABLE) < 0.01f,
                () -> "did not slow to the minimum reliable speed, speed " + speed());
        headInto(6);
        set(5, Sensor.INACTIVE);
        headInto(7);
        set(6, Sensor.INACTIVE);
        JUnitUtil.waitFor(1000);
        assertEquals(MIN_RELIABLE, speed(), 0.01f, "keeps going to the stopping sensor in Block 8");
        JUnitUtil.setBeanStateAndWait(block8Sensor, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop on the sensor, speed " + speed());
        finish();
    }

    /**
     * Without a stop distance of its own, the train stops at its destination
     * Section's stop point: it slows to its minimum reliable speed, keeps that
     * speed, and stops when the stopping sensor goes active.
     */
    @Test
    public void testStopsAtTheSectionStopPoint() {
        startTrain(0.0f, null, 500.0f);
        runToFinalSection();
        JUnitUtil.waitFor(() -> Math.abs(speed() - MIN_RELIABLE) < 0.01f,
                () -> "did not slow to the minimum reliable speed, speed " + speed());
        JUnitUtil.waitFor(500);
        assertEquals(MIN_RELIABLE, speed(), 0.01f, "keeps the minimum reliable speed until the sensor");
        JUnitUtil.setBeanStateAndWait(stopSensor, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop on the sensor, speed " + speed());
        finish();
    }

    /**
     * Each Block the head enters is a fix: with no stopping sensor, a stop
     * point 500 mm into the Section is in Block 6, so the head entering
     * Block 7 is past it, and the train stops at once rather than finishing
     * the slowing it planned when it entered the Section.
     */
    @Test
    public void testHeadEnteringABlockIsAFix() {
        startTrain(0.0f, "", 500.0f);
        // The train stops, then at once sets off back the way it came (the train reverses at the end), so its
        // speed and its Block are not looked at after the event: a listener counts the steps of slowing the
        // train is given from its head entering Block 7 until it is first told to stop. The listener is there
        // from the start, as the train slows in real time and a slow computer could miss the stop.
        AtomicBoolean inBlock7 = new AtomicBoolean();
        AtomicBoolean stoppedBefore = new AtomicBoolean();
        AtomicInteger slowingSteps = new AtomicInteger();
        AtomicBoolean stopped = new AtomicBoolean();
        aat.getThrottle().addPropertyChangeListener(e -> {
            if (jmri.Throttle.SPEEDSETTING.equals(e.getPropertyName())) {
                if (((Number) e.getNewValue()).floatValue() < TOLERANCE) {
                    (inBlock7.get() ? stopped : stoppedBefore).set(true);
                } else if (inBlock7.get() && !stopped.get()) {
                    slowingSteps.incrementAndGet();
                }
            }
        });
        runToFinalSection();
        // the tail stays in Block 5, so that only the head gives fixes
        headInto(6);
        jmri.util.ThreadingUtil.runOnLayout(() -> inBlock7.set(true));
        // it takes about 2.5 s to stop by itself: with the head not in Block 7 by then, there is nothing to see
        Assumptions.assumeFalse(stoppedBefore.get(), "this computer was too slow to put the head in Block 7 in time");
        set(7, Sensor.ACTIVE);
        JUnitUtil.waitFor(stopped::get, "train did not stop with its head in Block 7");
        // Finishing the slowing it planned takes 5 more steps, one each half second, before the stop. Stopping
        // at once takes none; one is allowed, for a step already on its way as the head entered Block 7.
        Assertions.assertTrue(slowingSteps.get() <= 1, "stops at once on passing the stop point; slowed "
                + slowingSteps.get() + " more steps first");
        finish();
    }

    /**
     * With Reckon Position in Block, the head is where train tracking puts
     * it: counted from when the Block's sensor first reported, which a
     * debounced sensor does well before Dispatcher hears of it. Block 5's
     * sensor takes 2 s to report, so by the loco's speed profile the head is
     * past the stop point 100 mm in when Dispatcher is told, and the train
     * stops at once. Reckoned from when Dispatcher is told, the head would
     * be at the start of the Block, and the train would slow over the 100 mm.
     */
    @Test
    public void testReckoningIsTrainTrackings() {
        startTrain(0.0f, "", 100.0f);
        aat.setReckonInBlock(true);
        headInto(2);
        set(1, Sensor.INACTIVE);
        headInto(3);
        set(2, Sensor.INACTIVE);
        headInto(4);
        set(3, Sensor.INACTIVE);
        Assertions.assertTrue(speed() > 0.4f, "running at speed, setting " + speed());
        blockSensor[5].setUseDefaultTimerSettings(false);
        blockSensor[5].setSensorDebounceGoingActiveTimer(2000);
        // The train stops, then at once sets off back the way it came (the train reverses at the end), so its
        // speed and its Block are not looked at after the event: listeners time when Dispatcher is told of
        // Block 5 and when the train is first told to stop.
        java.util.concurrent.atomic.AtomicLong toldNanos = new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.atomic.AtomicLong stoppedNanos = new java.util.concurrent.atomic.AtomicLong();
        blockSensor[5].addPropertyChangeListener(e -> {
            if ("KnownState".equals(e.getPropertyName()) && Integer.valueOf(Sensor.ACTIVE).equals(e.getNewValue())) {
                toldNanos.compareAndSet(0, System.nanoTime());
            }
        });
        aat.getThrottle().addPropertyChangeListener(e -> {
            if (jmri.Throttle.SPEEDSETTING.equals(e.getPropertyName())
                    && ((Number) e.getNewValue()).floatValue() < TOLERANCE) {
                stoppedNanos.compareAndSet(0, System.nanoTime());
            }
        });
        set(5, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> toldNanos.get() != 0 && stoppedNanos.get() != 0, "train did not stop in Block 5");
        long afterMs = (stoppedNanos.get() - toldNanos.get()) / 1_000_000L;
        // Slowing over the 100 mm takes 2 s; stopping at once took under 100 ms in 20 runs on a loaded machine.
        // Half way between, at 1 s, tells the two apart with a wide margin either side.
        Assertions.assertTrue(afterMs < 1000, "stops at once: train tracking has the head past the stop point; took "
                + afterMs + " ms");
        finish();
    }

    /**
     * Use the train's speed profile, and stop by speed profile with the given
     * percentage of the Section.
     */
    private void stopBySpeedProfile(float adjust) throws IOException {
        String x = new String(Files.readAllBytes(outPathTrainInfo), java.nio.charset.StandardCharsets.UTF_8);
        String y = x.replace("usespeedprofile=\"no\"", "usespeedprofile=\"yes\"")
                .replace("stopbyspeedprofile=\"no\"", "stopbyspeedprofile=\"yes\"")
                .replace("stopbyspeedprofileadjust=\"1.0\"", "stopbyspeedprofileadjust=\"" + adjust + "\"");
        Assertions.assertNotEquals(x, y, "train info changed");
        Files.write(outPathTrainInfo, y.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * With Reckon Position in Block, a stop by speed profile to the end of the
     * Section is planned as a stop by distance to the same place, so each
     * Block the head enters is a fix. Half the Section, 419 mm, is in Block 6
     * (with a Response Time of 0), so the head entering Block 7 is past it and
     * the train stops at once.
     */
    @Test
    public void testReckoningStopBySpeedProfileHeadEnteringABlockIsAFix() throws IOException {
        stopBySpeedProfile(0.5f);
        startTrain(0.0f, "", 0.0f);
        Assertions.assertTrue(aat.getStopBySpeedProfile(), "stops by speed profile");
        dispatcher.setStopResponseTime(0); // so the place is half the Section, not 1.5 s of running short of it
        aat.setReckonInBlock(true);
        runToFinalSection();
        Assertions.assertTrue(speed() > TOLERANCE, "slowing, not stopped");
        headInto(6);
        Assertions.assertTrue(speed() > TOLERANCE, "still slowing in Block 6");
        // not headInto(): the train stops at once, then turns round, and its head is in Block 5 from then on
        long entered = System.nanoTime();
        set(7, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop, speed " + speed());
        long ms = (System.nanoTime() - entered) / 1_000_000L;
        // left to itself, it slows for about 3 s from Block 6
        Assertions.assertTrue(ms < 1500, "stops at once on passing where it was to stop, not after " + ms + " ms");
        finish();
    }

    /**
     * Without Reckon Position in Block, a stop by speed profile is planned once,
     * as the head enters the Section, as in earlier versions: the head entering
     * Block 7 doesn't change it.
     */
    @Test
    public void testStopBySpeedProfileWithoutReckoningIsPlannedOnce() throws IOException {
        stopBySpeedProfile(0.5f);
        startTrain(0.0f, "", 0.0f);
        dispatcher.setStopResponseTime(0);
        runToFinalSection();
        Assertions.assertTrue(speed() > TOLERANCE, "slowing, not stopped");
        headInto(6);
        headInto(7);
        JUnitUtil.waitFor(200);
        Assertions.assertTrue(speed() > TOLERANCE, "still slowing as planned, speed " + speed());
        finish();
    }

    /**
     * Where the tail is detected, the tail leaving a Block is a fix: the head is
     * then the train's length beyond the end of that Block. With the stop
     * point just beyond where that puts the head, the train stops when the
     * tail leaves Block 5.
     */
    @Test
    public void testTailLeavingABlockIsAFix() {
        startTrain(0.0f, "", 0.0f);
        assertEquals(ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN,
                aat.getActiveTrain().getTrainDetection(), "tail detected");
        float trainMm = aat.getMaxTrainLengthMM();
        Assertions.assertTrue(trainMm > 0.0f && trainMm < 270.0f, "train fits in Block 6, length " + trainMm);
        finalSection.setStopPointMm(Section.FORWARD, 279.4f + trainMm + 5.0f);
        runToFinalSection();
        headInto(6);
        Assertions.assertTrue(speed() > TOLERANCE, "slowing, not stopped");
        set(5, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop 5 mm after the tail fix, speed " + speed());
        finish();
    }

    /**
     * The tail leaving the Section behind is a fix too, and still is when
     * Dispatcher has released that Section before the train deals with its
     * Block going unoccupied: both follow from the Block emptying, on
     * different threads, in either order. Here the release always comes
     * first. The fix puts the head 5 mm past the stop point, so the train
     * stops at once; without the fix it goes on slowing to the stop point.
     */
    @Test
    public void testTailLeavingASectionReleasedSinceIsAFix() {
        startTrain(0.0f, "", 0.0f);
        ActiveTrain at = aat.getActiveTrain();
        float trainMm = aat.getMaxTrainLengthMM();
        Assertions.assertTrue(trainMm > 10.0f && trainMm < 270.0f, "train fits in Block 5, length " + trainMm);
        finalSection.setStopPointMm(Section.FORWARD, trainMm - 5.0f);
        headInto(2);
        set(1, Sensor.INACTIVE);
        headInto(3);
        set(2, Sensor.INACTIVE);
        headInto(4);
        set(3, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> at.getAllocatedSectionList().size() == 2, "Section B1-3 released");
        headInto(5);
        Assertions.assertTrue(speed() > TOLERANCE, "slowing, not stopped");

        AllocatedSection behind = at.getAllocatedSectionList().get(0);
        assertEquals("Section B4", behind.getSection().getUserName());
        Block block4 = InstanceManager.getDefault(BlockManager.class).getBlock("Block4");
        assertNotNull(block4);
        dispatcher.releaseAllocatedSection(behind, true);
        JUnitUtil.waitFor(() -> !at.getAllocatedSectionList().contains(behind), "Section B4 released");
        set(4, Sensor.INACTIVE);
        aat.handleBlockStateChange(behind, block4, Block.UNOCCUPIED); // as the train's queue of Block changes does
        // without the fix the train slows for about 4.5 s more, so 200 ms tells the two apart
        JUnitUtil.waitFor(200);
        assertEquals(0.0f, speed(), TOLERANCE, "stops at once on the tail fix");
        finish();
    }

    /**
     * A stop that is not the end of the trip, here for want of the next
     * Section, uses the stop point of the Section the train stops in: the
     * train slows to its minimum reliable speed, keeps that speed, and stops
     * on the stopping sensor.
     */
    @Test
    public void testStopsOnTheSensorWhenTheNextSectionIsNotAllocated() {
        startTrain(0.0f, "", 0.0f, true);
        Section b4 = InstanceManager.getDefault(SectionManager.class).getSection("Section B4");
        assertNotNull(b4);
        Sensor b4Stop = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_STOP_B4");
        JUnitUtil.setBeanStateAndWait(b4Stop, Sensor.INACTIVE);
        b4.setForwardStoppingSensorName(b4Stop.getSystemName());
        b4.setStopPointMm(Section.FORWARD, 600.0f);
        headInto(2);
        set(1, Sensor.INACTIVE);
        headInto(3);
        set(2, Sensor.INACTIVE);
        headInto(4);
        set(3, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> Math.abs(speed() - MIN_RELIABLE) < 0.01f,
                () -> "did not slow to the minimum reliable speed, speed " + speed());
        JUnitUtil.waitFor(500);
        assertEquals(MIN_RELIABLE, speed(), 0.01f, "keeps the minimum reliable speed until the sensor");
        JUnitUtil.setBeanStateAndWait(b4Stop, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop on the sensor, speed " + speed());
        finish();
    }

    /**
     * As above, with no stopping sensor: without a stop point the train would
     * stop as soon as its tail left Block 3; with one it slows to a stop at
     * the stop point.
     */
    @Test
    public void testStopsByDistanceWhenTheNextSectionIsNotAllocated() {
        // the last of the slowing is at the minimum reliable speed, 40 mm/s
        JUnitUtil.WAITFOR_MAX_DELAY = 20000;
        startTrain(0.0f, "", 0.0f, true);
        Section b4 = InstanceManager.getDefault(SectionManager.class).getSection("Section B4");
        assertNotNull(b4);
        b4.setStopPointMm(Section.FORWARD, 400.0f);
        headInto(2);
        set(1, Sensor.INACTIVE);
        headInto(3);
        set(2, Sensor.INACTIVE);
        headInto(4);
        set(3, Sensor.INACTIVE);
        JUnitUtil.waitFor(300);
        Assertions.assertTrue(speed() > TOLERANCE, "slowing to the stop point, not stopped at once");
        JUnitUtil.waitFor(() -> speed() < TOLERANCE, () -> "did not stop at the stop point, speed " + speed());
        finish();
    }

    private Path outPathTrainInfo;
    private Path outPathWarrantPreferences;

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetFileUtilSupport();
        File outBaseTrainInfo = new File(FileUtil.getUserFilesPath(), "dispatcher/traininfo");
        File outBaseSignal = new File(FileUtil.getUserFilesPath(), "signal");
        FileUtil.createDirectory(outBaseTrainInfo);
        outPathTrainInfo = new File(outBaseTrainInfo, "FWDREV40.xml").toPath();
        Files.copy(new File(new File(FileUtil.getProgramPath(), "java/test/jmri/jmrit/dispatcher/traininfo"),
                "FWDREV40.xml").toPath(), outPathTrainInfo, StandardCopyOption.REPLACE_EXISTING);
        FileUtil.createDirectory(outBaseSignal);
        outPathWarrantPreferences = new File(outBaseSignal, "WarrantPreferences.xml").toPath();
        Files.copy(new File(new File(FileUtil.getProgramPath(), "java/test/jmri/jmrit/dispatcher/signal"),
                "WarrantPreferences.xml").toPath(), outPathWarrantPreferences, StandardCopyOption.REPLACE_EXISTING);
        JUnitUtil.resetProfileManager();
        JUnitUtil.resetInstanceManager();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugThrottleManager();
    }

    @AfterEach
    public void tearDown() throws IOException {
        JUnitUtil.clearShutDownManager();
        JUnitUtil.resetWindows(false, false);
        Files.deleteIfExists(outPathTrainInfo);
        Files.deleteIfExists(outPathWarrantPreferences);
        JUnitUtil.resetFileUtilSupport();
        JUnitUtil.tearDown();
    }
}
