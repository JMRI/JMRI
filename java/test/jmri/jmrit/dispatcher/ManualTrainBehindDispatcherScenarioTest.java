package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Transit;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A manual train, placed by train tracking and driven with a throttle, behind
 * an automatic train that Dispatcher runs, on one track. With Manual Trains
 * Hold Track as They Go on, the manual train is refused the Block Dispatcher
 * holds, stopped by a speed limit before it, and goes on by itself once
 * Dispatcher lets the Block go.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}: the automatic
 * train stands in Line3, the manual train comes up from Line1 behind it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class ManualTrainBehindDispatcherScenarioTest {

    private DispatcherScenario s;

    @Test
    public void testStoppedBeforeDispatchersTrackThenGoesOn() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);

        // the automatic train: allocated Line3 at once, waiting for its start sensor
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.DIESEL;
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Up", line3, line4, west, main);
        VirtualTrain autoTrain = s.place("Auto", auto, 200, "Line3", "Line2", 600);
        Sensor go = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_AUTO_GO");
        TrainInfo info = s.trainInfo(t, auto, 200, "Line3", "Main");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(go.getSystemName());
        ActiveTrain at = s.run(info);
        s.waitFor(() -> line3.getState() == Section.FORWARD, "Dispatcher holds Line3");

        // the manual train: placed by train tracking in Line1, driven up the line behind
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.TANK;
        VirtualTrain manualTrain = s.place("Manual", manual, 150, "Line1", "East", 300);
        placeRecord(manual, "Line1");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.5f);

        // refused Line3, it stops in Line2
        SimulationTestUtil.waitForFrontIn(manualTrain, s.block("Line2"));
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        s.waitFor(() -> limits.getSpeedLimit(manual.getAddress()) == 0.0f, "the manual train limited to 0");
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "the manual train stopped");
        assertFalse(SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line3")),
                "stopped before Line3: " + SimulationTestUtil.truth(manualTrain).getBlocks());
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.001f, "the speed sent is the limit");
        // its place in Line2 is known from its speed profile, so it was taken up close to Line3, not stopped as
        // it came into Line2, 700 mm back: here 126 mm short of Line3
        double shortOfLine3 = 700.0 - SimulationTestUtil.truth(manualTrain).getFrontPositionMm();
        assertTrue(shortOfLine3 > 0.0 && shortOfLine3 < 300.0, "stopped close to Line3, not where it was when it "
                + "was refused: " + shortOfLine3 + " mm short");

        // the automatic train goes; once Dispatcher lets Line3 go, the manual train goes on by itself
        // Dispatcher sets the start sensor back as the train starts, so it isn't waited for
        ThreadingUtil.runOnLayout(() -> go.setCommandedState(Sensor.ACTIVE));
        s.waitFor(() -> SimulationTestUtil.truth(autoTrain).getBlocks().contains(s.block("West")),
                "the automatic train leaves Line3");
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line3")),
                "the manual train goes on into Line3");
        // it may be refused Line4 for a moment, until the automatic train is clear of that too
        s.waitFor(() -> Float.isNaN(limits.getSpeedLimit(manual.getAddress()))
                || limits.getSpeedLimit(manual.getAddress()) > 0.0f, "the limit lifted");
        // taken back up in steps from where it stood, close to Line3
        s.waitFor(() -> Math.abs(throttle.getSpeedSetting() - 0.5f) < 0.001f,
                "the driver's speed back, the throttle untouched: " + throttle.getSpeedSetting());
        throttle.setSpeedSetting(0.0f);
        s.waitForStop(at, autoTrain);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * A manual train stopped before track Dispatcher holds can be driven back
     * the way it came: it is held back only going towards that track.
     */
    @Test
    public void testBacksAwayFromTrackItIsRefused() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.DIESEL;
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        Transit t = s.transit("Up", line3, line4);
        s.place("Auto", auto, 200, "Line3", "Line2", 600);
        Sensor go = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_AUTO_GO");
        TrainInfo info = s.trainInfo(t, auto, 200, "Line3", "Line4");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(go.getSystemName());
        s.run(info);
        s.waitFor(() -> line3.getState() == Section.FORWARD, "Dispatcher holds Line3");

        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.TANK;
        VirtualTrain manualTrain = s.place("Manual", manual, 150, "Line1", "East", 300);
        placeRecord(manual, "Line1");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.5f);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        SimulationTestUtil.waitForFrontIn(manualTrain, s.block("Line2"));
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "stopped before Line3");
        assertEquals(0.0f, limits.getSpeedLimit(manual.getAddress(), true), 0.0001f, "held back going forward");
        assertTrue(Float.isNaN(limits.getSpeedLimit(manual.getAddress(), false)), "free in reverse");

        // driven back: it goes, back the way it came
        throttle.setIsForward(false);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() != 0.0, "it backs away");
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line1")),
                "back into Line1");
        assertFalse(SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line3")),
                "never into Line3: " + SimulationTestUtil.truth(manualTrain).getBlocks());
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * A manual train driven rear first towards track Dispatcher holds is
     * stopped before it too: the Block beyond its rear is the one it is
     * refused, and its loco is held back in reverse only.
     */
    @Test
    public void testDrivenRearFirstIsStoppedBeforeDispatchersTrack() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.DIESEL;
        Section line1 = s.section("Line1", "East", "Line1");
        Section line2 = s.section("Line2", "Line1", "Line2");
        Transit t = s.transit("Up", line1, line2);
        s.place("Auto", auto, 200, "Line1", "East", 400);
        Sensor go = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_AUTO_GO");
        TrainInfo info = s.trainInfo(t, auto, 200, "Line1", "Line2");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(go.getSystemName());
        s.run(info);
        s.waitFor(() -> line1.getState() == Section.FORWARD, "Dispatcher holds Line1");

        // the manual train stands in Line3, its front towards Line4, and is driven back towards Line1
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.TANK;
        VirtualTrain manualTrain = s.place("Manual", manual, 150, "Line3", "Line2", 300);
        placeRecord(manual, "Line3");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(false);
        throttle.setSpeedSetting(0.5f);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line2")),
                "backs into Line2");
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0
                && limits.getSpeedLimit(manual.getAddress(), false) == 0.0f, "stopped, held back in reverse");
        assertFalse(SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line1")),
                "stopped before Line1: " + SimulationTestUtil.truth(manualTrain).getBlocks());
        assertTrue(Float.isNaN(limits.getSpeedLimit(manual.getAddress(), true)), "free going forward");
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * A manual train that has run front first into Line3 is driven back again,
     * at first with all of itself in Line2, the Block it had come from: it is
     * stopped, rear first, before Line1, which Dispatcher holds, and can go
     * forward again.
     */
    @Test
    public void testBackedWhollyIntoOneBlockIsStoppedBeforeDispatchersTrack()
            throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.DIESEL;
        Section line1 = s.section("Line1", "East", "Line1");
        Transit t = s.transit("Up", line1, s.section("Line2", "Line1", "Line2"));
        VirtualTrain autoTrain = s.place("Auto", auto, 200, "Line1", "East", 800);
        TrainInfo info = s.trainInfo(t, auto, 200, "Line1", "Line2");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(InstanceManager.getDefault(SensorManager.class).provideSensor("IS_AUTO_GO").getSystemName());
        s.run(info);
        s.waitFor(() -> line1.getState() == Section.FORWARD, "Dispatcher holds Line1");

        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.TANK;
        VirtualTrain manualTrain = s.place("Manual", manual, 150, "Line2", "Line1", 500);
        TrainRecord record = placeRecord(manual, "Line2");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.5f);
        s.waitFor(() -> record.getBlocks().equals(List.of(s.block("Line3"))), "all of it into Line3");
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "stopped there");
        throttle.setIsForward(false);
        throttle.setSpeedSetting(0.5f);
        s.waitFor(() -> record.getBlocks().equals(List.of(s.block("Line2"))), "backed into Line2, all of it");
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).isCrashed()
                || SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "stopped");
        assertFalse(SimulationTestUtil.truth(manualTrain).isCrashed(), "no collision: " + s.events());
        assertFalse(SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line1")),
                "stopped before Line1: " + SimulationTestUtil.truth(manualTrain).getBlocks());
        assertTrue(apart(manualTrain, autoTrain));
        assertEquals(0.0f, limits.getSpeedLimit(manual.getAddress(), false), 0.0001f, "held back in reverse");
        assertTrue(Float.isNaN(limits.getSpeedLimit(manual.getAddress(), true)), "free going forward");
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * A manual train driven fast at track Dispatcher holds, with only a
     * short Block before it: Line4, then West, 250 mm long, then Main, where
     * Dispatcher's train stands. At 80% the diesel needs over half a metre to
     * stop, so stopped only once it was refused the next Block, on entering
     * West, it would run well into Main. It finds Main refused while still in
     * Line4, and is stopped short of Main, close to it.
     */
    @Test
    public void testAFastTrainIsStoppedShortOfTrackBeyondAShortBlock() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        dispatcherHoldsMain();
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain manualTrain = s.place("Manual", manual, 200, "Line3", "Line2", 300);
        placeRecord(manual, "Line3");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        SettingOff off = new SettingOff("Line4", 600.0);
        throttle.setSpeedSetting(0.8f);
        // it needs about 620 mm to stop from this speed: here it stopped 187 mm short of Main
        double shortOfMain = runAtMainUntilStopped(manualTrain);
        assertTrue(off.getMms() > 140.0, "it came fast: " + off.getMms());
        assertTrue(shortOfMain > 0.0 && shortOfMain < 350.0, "brought up close to Main: " + shortOfMain + " mm short");
        assertEquals(0.0f, InstanceManager.getDefault(ThrottleSpeedLimits.class).getSpeedLimit(
                manual.getAddress(), true), 0.0001f, "held there");
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.001f, "the speed sent is the limit");
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * The same with a loco that has no speed profile, so that where it is in
     * its Block, and how fast it goes, aren't known: it is kept to a speed it
     * can stop from in West before it gets there.
     */
    @Test
    public void testAFastTrainWithNoSpeedProfileIsStoppedShortToo() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        dispatcherHoldsMain();
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain manualTrain = s.place("Manual", manual, 200, "Line3", "Line2", 300);
        jmri.jmrit.roster.RosterEntry entry = Roster.getDefault().getEntryForId(manual.getId());
        entry.setSpeedProfile(new jmri.jmrit.roster.RosterSpeedProfile(entry)); // none, but the simulated loco has its own
        placeRecord(manual, "Line3");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        SettingOff off = new SettingOff("Line4", 600.0);
        throttle.setSpeedSetting(0.8f);
        // stopped as it goes into West, 250 mm long, from the speed it was kept to
        double shortOfMain = runAtMainUntilStopped(manualTrain);
        assertTrue(off.getMms() > 140.0, "it came fast: " + off.getMms());
        assertTrue(shortOfMain > 0.0 && shortOfMain < 250.0, "stopped in West: " + shortOfMain + " mm short");
        assertEquals(0.0f, InstanceManager.getDefault(ThrottleSpeedLimits.class).getSpeedLimit(
                manual.getAddress(), true), 0.0001f, "held there");
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * The same at full speed with a loco that has no momentum: it stops as
     * soon as it is told, so it is told later, and stops as close.
     */
    @Test
    public void testFullSpeedWithNoMomentumIsStoppedShortToo() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        dispatcherHoldsMain();
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.SHUNTER;
        VirtualTrain manualTrain = s.place("Manual", manual, 120, "Line3", "Line2", 300);
        placeRecord(manual, "Line3");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        SettingOff off = new SettingOff("Line4", 600.0);
        throttle.setSpeedSetting(1.0f);
        // here it stopped 122 mm short of Main
        double shortOfMain = runAtMainUntilStopped(manualTrain);
        assertTrue(off.getMms() > 125.0, "it came fast: " + off.getMms());
        assertTrue(shortOfMain > 0.0 && shortOfMain < 300.0, "brought up close to Main: " + shortOfMain + " mm short");
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * A train standing 800 mm from track Dispatcher holds is limited to the
     * speed it could stop from in that distance, not held where it stands.
     * Asked for full speed it is sent no more than that, draws up, and is
     * stopped short of Main.
     */
    @Test
    public void testOpeningUpAgainCloseToRefusedTrackIsHeldToWhatItCanStopFrom() throws IOException,
            NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        dispatcherHoldsMain();
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain manualTrain = s.place("Manual", manual, 200, "Line3", "Line2", 300);
        placeRecord(manual, "Line3");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.3f);
        // stopped by its driver 150 mm into Line4, 800 mm from Main
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getFrontBlock() == s.block("Line4")
                && SimulationTestUtil.truth(manualTrain).getFrontPositionMm() > 100.0, "into Line4");
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "stopped by its driver");
        assertFalse(SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("West")), "still in Line4");
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        s.waitFor(() -> limits.getSpeedLimit(manual.getAddress(), true) > 0.0f
                && limits.getSpeedLimit(manual.getAddress(), true) < 1.0f,
                "standing, it is limited to the speed it could stop from short of Main");
        float standing = limits.getSpeedLimit(manual.getAddress(), true);
        // full speed asked for: it gets no more than the limit, and is stopped short of Main
        throttle.setSpeedSetting(1.0f);
        assertTrue(throttle.getSpeedSetting() <= standing + 0.0001f, "sent no more than the limit: "
                + throttle.getSpeedSetting() + " of " + standing);
        // here it stopped 100 mm short of Main
        double shortOfMain = runAtMainUntilStopped(manualTrain);
        assertTrue(shortOfMain > 0.0 && shortOfMain < 300.0, "brought up close to Main: " + shortOfMain + " mm short");
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * On the move a manual train holds ahead as far as it needs to stop, not
     * only the next Block: at 80% in Line4 the diesel holds West and Main
     * too. Standing, before and after, it holds only the track it is on.
     */
    @Test
    public void testHoldsAheadAsFarAsItNeedsToStop() throws IOException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain manualTrain = s.place("Manual", manual, 200, "Line3", "Line2", 300);
        TrainRecord record = placeRecord(manual, "Line3");
        jmri.implementation.ManualTrainHolds holds =
                InstanceManager.getDefault(jmri.implementation.ManualTrainHolds.class);
        s.waitFor(() -> holds.getHeld(record).equals(Set.of(s.block("Line3"))), "standing, it holds the Block it is in");

        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.8f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getFrontBlock() == s.block("Line4"), "into Line4");
        s.waitFor(() -> holds.getHeld(record).contains(s.block("West"))
                && holds.getHeld(record).contains(s.block("Main")), "at speed it holds West and Main too: "
                + holds.getHeld(record));
        assertTrue(Float.isNaN(InstanceManager.getDefault(ThrottleSpeedLimits.class).getSpeedLimit(
                manual.getAddress(), true)), "with nothing in its way it isn't limited");
        assertFalse(holds.getHeld(record).contains(s.block("East")), "not the whole line: " + holds.getHeld(record));

        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "stopped");
        s.waitFor(() -> holds.getHeld(record).equals(Set.copyOf(SimulationTestUtil.truth(manualTrain).getBlocks())),
                "standing, it holds the Blocks it is in: " + holds.getHeld(record));
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * Driven fast rear first at track Dispatcher holds: Line2, then Line1,
     * where Dispatcher's train stands. The loco at its front is held back in
     * reverse, and the train is stopped with its rear short of Line1.
     */
    @Test
    public void testAFastTrainDrivenRearFirstIsStoppedShort() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.TANK;
        Section line1 = s.section("Line1", "East", "Line1");
        Section line2 = s.section("Line2", "Line1", "Line2");
        Transit t = s.transit("Up", line1, line2);
        s.place("Auto", auto, 200, "Line1", "East", 400);
        Sensor go = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_AUTO_GO");
        TrainInfo info = s.trainInfo(t, auto, 200, "Line1", "Line2");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(go.getSystemName());
        s.run(info);
        s.waitFor(() -> line1.getState() == Section.FORWARD, "Dispatcher holds Line1");

        // the manual train stands in Line4, its front towards West, and is driven back through Line3 and Line2
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain manualTrain = s.place("Manual", manual, 200, "Line4", "Line3", 400);
        placeRecord(manual, "Line4");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(false);
        SettingOff off = new SettingOff("Line2", 1100.0);
        throttle.setSpeedSetting(0.8f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line2")), "backs into Line2");
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0
                && limits.getSpeedLimit(manual.getAddress(), false) == 0.0f, "stopped, held back in reverse");
        assertTrue(off.getMms() > 180.0, "it came fast: " + off.getMms());
        SimulationTruth.TrainTruth stopped = SimulationTestUtil.truth(manualTrain);
        assertFalse(stopped.getBlocks().contains(s.block("Line1")), "stopped before Line1: " + stopped.getBlocks());
        assertEquals(s.block("Line2"), stopped.getBlocks().get(stopped.getBlocks().size() - 1),
                "its rear in Line2, the Block before Line1: " + stopped.getBlocks());
        // all of it in Line2, its front measured from the Line1 end, 200 mm long: here its rear 161 mm short of Line1
        double rearShortOfLine1 = stopped.getFrontPositionMm() - 200.0;
        assertTrue(stopped.getBlocks().size() == 1 && rearShortOfLine1 > 0.0 && rearShortOfLine1 < 350.0,
                "its rear brought up close to Line1: " + rearShortOfLine1 + " mm short, in " + stopped.getBlocks());
        assertTrue(Float.isNaN(limits.getSpeedLimit(manual.getAddress(), true)), "free going forward");
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * Dispatcher's train stands in Main, allocated to it, waiting for its
     * start sensor.
     */
    private void dispatcherHoldsMain() throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.TANK;
        Section main = s.section("Main", "West", "Main");
        Section east = s.section("East", "Main", "East");
        Transit t = s.transit("Up", main, east);
        s.place("Auto", auto, 200, "Main", "West", 900);
        Sensor go = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_AUTO_GO");
        TrainInfo info = s.trainInfo(t, auto, 200, "Main", "East");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(go.getSystemName());
        s.run(info);
        s.waitFor(() -> main.getState() == Section.FORWARD, "Dispatcher holds Main");
    }

    /**
     * How fast a train goes, on average, from setting off to where a detector
     * first sees it in a Block, by the time that is reported with. Looked at
     * now and then instead, on a computer busy with other tests, a train could
     * be past its highest speed, and slowing, by the next look. The diesel,
     * which has momentum, gets up to twice this.
     */
    private final class SettingOff {

        private final double mm;
        private final long fromNanos = System.nanoTime();
        private final AtomicLong seenNanos = new AtomicLong(0);

        /**
         * Make this just before the train is told to go.
         *
         * @param to the Block's name
         * @param mm how far the train has to go to it
         */
        SettingOff(String to, double mm) {
            this.mm = mm;
            Objects.requireNonNull(s.block(to).getSensor()).addRawStateListener((sensor, was, now, timeNanos) -> {
                if (now == Sensor.ACTIVE) {
                    seenNanos.compareAndSet(0, timeNanos);
                }
            });
        }

        double getMms() {
            s.waitFor(() -> seenNanos.get() != 0, "seen in the Block");
            return mm / ((seenNanos.get() - fromNanos) / 1.0e9);
        }
    }

    /**
     * Wait for a train running front first through Line4 and West at Main
     * to stop.
     *
     * @return how far short of Main its front has stopped, mm; negative if
     *         it is in Main
     */
    private double runAtMainUntilStopped(VirtualTrain train) {
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4")
                && SimulationTestUtil.truth(train).getFrontPositionMm() > 200.0, "the manual train well into Line4");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0
                && InstanceManager.getDefault(ThrottleSpeedLimits.class).getSpeedLimit(
                        train.getLocos().get(0).getAddress(), true) == 0.0f,
                "the manual train stopped and held");
        SimulationTruth.TrainTruth stopped = SimulationTestUtil.truth(train);
        assertFalse(stopped.getBlocks().contains(s.block("Main")), "stopped short of Main: " + stopped.getBlocks()
                + " " + stopped.getFrontPositionMm());
        // Line4 is 700 mm and West 250
        return stopped.getFrontBlock() == s.block("West") ? 250.0 - stopped.getFrontPositionMm()
                : 950.0 - stopped.getFrontPositionMm();
    }

    /**
     * A manual train that has run on into a Block Dispatcher holds is held
     * there, short of Dispatcher's train: opened up again, it doesn't go on,
     * and it can be backed out. Here it was coming up at speed when the option
     * was turned on, too late to stop short of Main.
     */
    @Test
    public void testRunOnIntoDispatchersTrackItIsHeldThere() throws IOException, NamedBean.BadNameException {
        dispatcherHoldsMain();
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain manualTrain = s.place("Manual", manual, 200, "Line3", "Line2", 300);
        placeRecord(manual, "Line3");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.6f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getFrontBlock() == s.block("West")
                && SimulationTestUtil.truth(manualTrain).getFrontPositionMm() > 50.0, "into West at speed");
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "stopped");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(manualTrain).getFrontBlock(), "run on into Main");
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);

        // opened up again, by a driver who hasn't seen why it stopped
        double stoppedAt = SimulationTestUtil.truth(manualTrain).getFrontPositionMm();
        throttle.setSpeedSetting(0.0f);
        throttle.setSpeedSetting(0.6f);
        JUnitUtil.waitFor(3000);
        assertFalse(SimulationTestUtil.truth(manualTrain).isCrashed(), "no collision: " + s.events());
        assertEquals(stoppedAt, SimulationTestUtil.truth(manualTrain).getFrontPositionMm(), 1.0, "it stands there");
        assertEquals(0.0f, limits.getSpeedLimit(manual.getAddress(), true), 0.0001f, "held back going forward");
        assertTrue(Float.isNaN(limits.getSpeedLimit(manual.getAddress(), false)), "free in reverse");

        throttle.setIsForward(false);
        s.waitFor(() -> !SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Main")), "backed out");
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * A train is put on the track in Line3 when a manual train coming up
     * through Line2 has taken Line3 already: Line3 is no longer that train's
     * own, and it is stopped short of it.
     */
    @Test
    public void testATrainPutIntoTheBlockAheadStopsIt() throws IOException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco coming = SimulationTestLayouts.Loco.TANK;
        VirtualTrain comingTrain = s.place("Coming", coming, 150, "Line1", "East", 600);
        TrainRecord record = placeRecord(coming, "Line1");
        DccThrottle throttle = SimulationTestUtil.throttle(coming.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.4f);
        jmri.implementation.ManualTrainHolds holds =
                InstanceManager.getDefault(jmri.implementation.ManualTrainHolds.class);
        s.waitFor(() -> SimulationTestUtil.truth(comingTrain).getFrontBlock() == s.block("Line2")
                && holds.getHeld(record).contains(s.block("Line3")), "in Line2, it holds Line3");

        SimulationTestLayouts.Loco put = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain putTrain = s.place("Put", put, 200, "Line3", "Line2", 400);
        placeRecord(put, "Line3");
        s.waitFor(() -> SimulationTestUtil.truth(comingTrain).isCrashed()
                || SimulationTestUtil.truth(comingTrain).getSpeedMmPerSecond() == 0.0, "it stops");
        assertFalse(SimulationTestUtil.truth(comingTrain).isCrashed(), "no collision: " + s.events());
        assertTrue(apart(comingTrain, putTrain), "short of Line3: " + SimulationTestUtil.truth(comingTrain).getBlocks());
        assertEquals(0.0f, InstanceManager.getDefault(ThrottleSpeedLimits.class).getSpeedLimit(coming.getAddress(),
                true), 0.0001f, "held there");
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * Two manual trains on one track. The one ahead stands in Line3, and the
     * one behind is stopped in Line2, before it. Once the one ahead moves off,
     * the one behind follows, a Block behind it.
     */
    @Test
    public void testTwoManualTrainsTheFirstHasTheBlock() throws IOException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco aheadLoco = SimulationTestLayouts.Loco.DIESEL;
        SimulationTestLayouts.Loco behindLoco = SimulationTestLayouts.Loco.TANK;
        VirtualTrain ahead = s.place("Ahead", aheadLoco, 200, "Line3", "Line2", 600);
        placeRecord(aheadLoco, "Line3");
        VirtualTrain behind = s.place("Behind", behindLoco, 150, "Line1", "East", 300);
        placeRecord(behindLoco, "Line1");

        DccThrottle behindThrottle = SimulationTestUtil.throttle(behindLoco.getAddress().getNumber());
        behindThrottle.setIsForward(true);
        behindThrottle.setSpeedSetting(0.5f);
        SimulationTestUtil.waitForFrontIn(behind, s.block("Line2"));
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        s.waitFor(() -> limits.getSpeedLimit(behindLoco.getAddress()) == 0.0f, "the train behind limited to 0");
        s.waitFor(() -> SimulationTestUtil.truth(behind).getSpeedMmPerSecond() == 0.0, "the train behind stopped");
        assertFalse(SimulationTestUtil.truth(behind).getBlocks().contains(s.block("Line3")),
                "stopped before Line3, where the train ahead stands: " + SimulationTestUtil.truth(behind).getBlocks());

        // the train ahead is driven on, out of Line3: the train behind goes on by itself
        DccThrottle aheadThrottle = SimulationTestUtil.throttle(aheadLoco.getAddress().getNumber());
        aheadThrottle.setIsForward(true);
        aheadThrottle.setSpeedSetting(0.5f);
        s.waitFor(() -> !SimulationTestUtil.truth(ahead).getBlocks().contains(s.block("Line3")),
                "the train ahead leaves Line3");
        s.waitFor(() -> SimulationTestUtil.truth(behind).getBlocks().contains(s.block("Line3")),
                "the train behind goes on into Line3");
        aheadThrottle.setSpeedSetting(0.0f);
        behindThrottle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(aheadThrottle, null);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(behindThrottle, null);
    }

    /**
     * A train Dispatcher has in manual mode, driven by a person through the
     * Sections allocated to it, is not stopped by its own Sections.
     */
    @Test
    public void testDispatchersManualModeTrainIsNotStoppedByItsOwnSections()
            throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.TANK;
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Up", line3, line4, west, main);
        VirtualTrain train = s.place("Driven", loco, 150, "Line3", "Line2", 600);
        TrainInfo info = s.trainInfo(t, loco, 150, "Line3", "Main");
        info.setAutoRun(false); // Dispatcher's manual mode: a person drives it
        ActiveTrain at = s.run(info);
        s.waitFor(() -> line4.getState() == Section.FORWARD, "Dispatcher allocates the train's Sections ahead");
        s.waitFor(() -> at.getTrainRecord() != null && at.getTrainRecord().isPlaced(), "train tracking follows it");

        DccThrottle throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.5f);
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("West")),
                "driven on through its own Sections to West");
        assertTrue(Float.isNaN(InstanceManager.getDefault(ThrottleSpeedLimits.class).getSpeedLimit(loco.getAddress())),
                "never limited by its own Sections");
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * The other way about: an automatic train behind a manual train. While
     * the manual train stands in Line3, Dispatcher's train is given the track
     * as far as Line2, and waits there. As the manual train is driven on, the
     * automatic train is given the track behind it, and follows it to the end
     * of its own Transit. At no time are the two in one Block.
     */
    @Test
    public void testDispatchersTrainWaitsBehindAManualTrain() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain manualTrain = s.place("Manual", manual, 150, "Line3", "Line2", 600);
        placeRecord(manual, "Line3");

        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.TANK;
        Section line1 = s.section("Line1", "East", "Line1");
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        Transit t = s.transit("Up", line1, line2, line3, line4);
        VirtualTrain autoTrain = s.place("Auto", auto, 200, "Line1", "East", 400);
        ActiveTrain at = s.run(s.trainInfo(t, auto, 200, "Line1", "Line4"));

        s.waitFor(() -> SimulationTestUtil.truth(autoTrain).getFrontBlock() == s.block("Line2")
                && SimulationTestUtil.truth(autoTrain).getSpeedMmPerSecond() == 0.0, "the automatic train up to Line2");
        assertEquals(Section.FREE, line3.getState(), "Line3 is not given to it: " + s.events());
        assertTrue(apart(manualTrain, autoTrain), "it waits in Line2");

        // driven on round to Main, the manual train lets the track behind it go, and the automatic train follows
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.5f);
        s.waitFor(() -> apart(manualTrain, autoTrain)
                && SimulationTestUtil.truth(manualTrain).getFrontBlock() == s.block("Main"), "the manual train into Main");
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> apart(manualTrain, autoTrain)
                && SimulationTestUtil.truth(autoTrain).getFrontBlock() == s.block("Line4"),
                "the automatic train follows to Line4");
        s.waitForStop(at, autoTrain);
        assertTrue(apart(manualTrain, autoTrain), "never in one Block");
        assertFalse(SimulationTestUtil.truth(autoTrain).isCrashed());
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * A manual train stands in Loop, the turnout at the end of Loop set for
     * it. It holds Loop, and not the track past it: Dispatcher's train runs by
     * through Main and East.
     */
    @Test
    public void testAParkedTrainDoesNotKeepOthersOffTheWayPastIt() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        JUnitUtil.setBeanStateAndWait(s.layout().turnout("East"), jmri.Turnout.THROWN);
        SimulationTestLayouts.Loco parked = SimulationTestLayouts.Loco.TANK;
        VirtualTrain parkedTrain = s.place("Parked", parked, 200, "Loop", "West", 600);
        placeRecord(parked, "Loop");
        jmri.BlockHolders holders = InstanceManager.getDefault(jmri.BlockHolders.class);
        s.waitFor(() -> !holders.getHoldings(s.block("Loop")).isEmpty(), "it holds Loop");

        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.DIESEL;
        Transit t = s.transit("Up", s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"), s.section("East", "Main|Loop", "East"),
                s.section("Line1", "East", "Line1"));
        VirtualTrain autoTrain = s.place("Auto", auto, 200, "Line4", "Line3", 400);
        ActiveTrain at = s.run(s.trainInfo(t, auto, 200, "Line4", "Line1"));
        s.waitFor(() -> SimulationTestUtil.truth(autoTrain).getFrontBlock() == s.block("Line1"),
                "Dispatcher's train past it, into Line1");
        s.waitForStop(at, autoTrain);
        assertFalse(SimulationTestUtil.truth(autoTrain).isCrashed() || SimulationTestUtil.truth(parkedTrain).isCrashed(),
                "no collision: " + s.events());
    }

    /**
     * A train of Dispatcher's that a person drives runs on past the end of its
     * Transit, in Line2, towards Line3, which it takes, as no one holds it.
     * Dispatcher doesn't then give Line3 to another of its trains, coming the
     * other way from Line4: that one waits, and the one driven by hand is
     * stopped before it.
     */
    @Test
    public void testDispatchersOwnTrainDrivenByHandIsKeptOffToo() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco driven = SimulationTestLayouts.Loco.DIESEL;
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        Transit up = s.transit("Up", s.section("Line1", "East", "Line1"), line2);
        VirtualTrain drivenTrain = s.place("Driven", driven, 200, "Line1", "East", 400);
        TrainInfo info = s.trainInfo(up, driven, 200, "Line1", "Line2");
        info.setAutoRun(false); // Dispatcher's manual mode
        ActiveTrain at1 = s.run(info);
        s.waitFor(() -> line2.getState() == Section.FORWARD, "Dispatcher allocates Line2 to it");
        s.waitFor(() -> at1.getTrainRecord() != null && at1.getTrainRecord().isPlaced(), "train tracking follows it");
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.TANK;
        Transit down = s.transit("Down", new int[]{Section.REVERSE, Section.REVERSE}, line4, line3);
        VirtualTrain autoTrain = s.place("Auto", auto, 200, "Line4", "West", 300);

        DccThrottle throttle = SimulationTestUtil.throttle(driven.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.8f);
        jmri.implementation.ManualTrainHolds holds =
                InstanceManager.getDefault(jmri.implementation.ManualTrainHolds.class);
        s.waitFor(() -> holds.getHeld(at1.getTrainRecord()).contains(s.block("Line3")), "driven on, it takes Line3");
        s.run(s.trainInfo(down, auto, 200, "Line4", "Line3"));
        s.waitFor(() -> SimulationTestUtil.truth(drivenTrain).isCrashed() || (SimulationTestUtil.truth(drivenTrain)
                .getFrontBlock() == s.block("Line3") && SimulationTestUtil.truth(drivenTrain).getSpeedMmPerSecond() == 0.0),
                "the train driven by hand into Line3, and stopped");
        assertFalse(SimulationTestUtil.truth(drivenTrain).isCrashed(), "no collision: " + s.events());
        assertEquals(Section.FREE, line3.getState(), "Line3 was not given to the other");
        assertTrue(apart(drivenTrain, autoTrain), "which waits in Line4: " + SimulationTestUtil.truth(autoTrain).getBlocks());
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
        // Dispatcher says so of any train of its own that has run on past its Transit
        JUnitAppender.suppressWarnMessageStartsWith("[SimDiesel / Up]:CheckAutoRelease release section [Line2] failed");
    }

    /**
     * A train Dispatcher runs is terminated at speed, with another waiting for
     * the Section ahead of it. Its loco takes a while to stop, so it holds
     * that track until it has: it isn't given to the other meanwhile.
     */
    @Test
    public void testATrainTerminatedOnTheMoveKeepsTheTrackItNeeds() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco first = SimulationTestLayouts.Loco.DIESEL;
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Transit up = s.transit("Up", s.section("Line1", "East", "Line1"), line2);
        VirtualTrain firstTrain = s.place("First", first, 200, "Line1", "East", 250);
        ActiveTrain at1 = s.run(s.trainInfo(up, first, 200, "Line1", "Line2"));
        s.waitFor(() -> line2.getState() == Section.FORWARD, "Dispatcher allocates Line2 to it");
        SimulationTestLayouts.Loco second = SimulationTestLayouts.Loco.TANK;
        Transit down = s.transit("Down", new int[]{Section.REVERSE, Section.REVERSE}, line3, line2);
        VirtualTrain secondTrain = s.place("Second", second, 200, "Line3", "Line4", 300);
        ActiveTrain at2 = s.run(s.trainInfo(down, second, 200, "Line3", "Line2"));
        s.waitFor(() -> SimulationTestUtil.truth(firstTrain).getSpeedMmPerSecond() > 150.0
                && at2.getAllocatedSectionList().size() == 1, "the first at speed, the second waiting");
        assertEquals(List.of(s.block("Line1")), SimulationTestUtil.truth(firstTrain).getBlocks(), "still in Line1");

        ThreadingUtil.runOnGUI(() -> s.dispatcher().terminateActiveTrain(at1, true, false));
        boolean[] given = {false};
        s.waitFor(() -> {
            boolean moving = SimulationTestUtil.truth(firstTrain).getSpeedMmPerSecond() > 0.0;
            given[0] |= moving && line2.getAllocatedTo() == at2;
            return !moving;
        }, "the first stopped");
        assertFalse(given[0], "Line2 given to the second with the first still on the move: " + s.events());
        assertTrue(apart(firstTrain, secondTrain), "in one Block: " + s.events());
        assertFalse(SimulationTestUtil.truth(firstTrain).isCrashed(), "no collision: " + s.events());
    }

    /**
     * A running train is put in manual mode by the Transit action Go to Manual
     * Mode, stops, and is resumed with Resume Auto Running. Another of
     * Dispatcher's trains wants Line2, ahead of it, and isn't given it at any
     * time: the first runs on into it.
     */
    @Test
    public void testManualModeAndResumeWithAnotherTrainWaiting() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco first = SimulationTestLayouts.Loco.TANK;
        Section line2 = s.section("Line2", "Line1", "Line2");
        Transit up = s.transit("Up", s.section("Line1", "East", "Line1"), line2);
        VirtualTrain firstTrain = s.place("First", first, 200, "Line1", "East", 250);
        ActiveTrain at1 = s.run(s.trainInfo(up, first, 200, "Line1", "Line2"));
        s.waitFor(() -> line2.getAllocatedTo() == at1, "Line2 is the first's");
        SimulationTestLayouts.Loco second = SimulationTestLayouts.Loco.DIESEL;
        Transit down = s.transit("Down", new int[]{Section.REVERSE, Section.REVERSE},
                s.section("Line3", "Line2", "Line3"), line2);
        VirtualTrain secondTrain = s.place("Second", second, 200, "Line3", "Line4", 300);
        ActiveTrain at2 = s.run(s.trainInfo(down, second, 200, "Line3", "Line2"));
        java.util.concurrent.atomic.AtomicBoolean given = new java.util.concurrent.atomic.AtomicBoolean();
        line2.addPropertyChangeListener(e -> {
            if (line2.getAllocatedTo() == at2) {
                given.set(true);
            }
        });
        s.waitFor(() -> SimulationTestUtil.truth(firstTrain).getSpeedMmPerSecond() > 100.0, "the first at speed");

        AutoActiveTrain aat = java.util.Objects.requireNonNull(at1.getAutoActiveTrain());
        ThreadingUtil.newThread(aat::initiateWorking, "Go to Manual Mode").start(); // as the action does
        s.waitFor(() -> at1.getStatus() == ActiveTrain.WORKING && aat.getThrottle() == null, "in manual mode");
        s.waitFor(() -> SimulationTestUtil.truth(firstTrain).getSpeedMmPerSecond() == 0.0, "stopped");
        assertEquals(List.of(s.block("Line1")), SimulationTestUtil.truth(firstTrain).getBlocks());
        assertFalse(at1.getTrainRecord().isKeptToReservedBlocks(), "a manual train");
        s.waitFor(() -> InstanceManager.getDefault(jmri.implementation.ManualTrainHolds.class)
                .getHeld(at1.getTrainRecord()).equals(java.util.Set.of(s.block("Line1"))), "standing in Line1");
        ThreadingUtil.runOnGUI(aat::resumeAutomaticRunning);
        s.waitFor(() -> SimulationTestUtil.truth(firstTrain).getFrontBlock() == s.block("Line2"), "on into Line2");
        s.waitForStop(at1, firstTrain);
        // Line2's value: its trains' names could come from either side
        JUnitAppender.suppressMessagesContaining("count of 2 ACTIVE neighbors");
        assertFalse(given.get(), "Line2 was never the second's: " + s.events());
        assertTrue(apart(firstTrain, secondTrain), "in one Block: " + s.events());
        assertFalse(SimulationTestUtil.truth(firstTrain).isCrashed(), "no collision: " + s.events());
    }

    /**
     * Driven on in manual mode and resumed at speed, a train can't stop before
     * track beyond its Transit that another wants.
     */
    @Test
    public void testManualModeAndResumeAtSpeedWithAnotherTrainWaiting() throws IOException,
            NamedBean.BadNameException {
        toManualModeAndBack(false);
    }

    /** As that, with To Manual and To Auto in the Auto Trains window. */
    @Test
    public void testToManualAndToAutoAtSpeedWithAnotherTrainWaiting() throws IOException, NamedBean.BadNameException {
        toManualModeAndBack(true);
    }

    /**
     * The diesel's Transit is Line1 and Line2. It is put in manual mode at
     * speed in Line1 and driven on into Line2, taking Line3, which it isn't
     * allocated. The tank waits for Line3, coming the other way from Line4.
     *
     * @param window true to use the Auto Trains window's buttons
     */
    private void toManualModeAndBack(boolean window) throws IOException,
            NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco first = SimulationTestLayouts.Loco.DIESEL;
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Transit up = s.transit("Up", s.section("Line1", "East", "Line1"), line2);
        VirtualTrain firstTrain = s.place("First", first, 200, "Line1", "East", 250);
        ActiveTrain at1 = s.run(s.trainInfo(up, first, 200, "Line1", "Line2"));
        s.waitFor(() -> SimulationTestUtil.truth(firstTrain).getSpeedMmPerSecond() > 100.0, "the first at speed");

        AutoActiveTrain aat = java.util.Objects.requireNonNull(at1.getAutoActiveTrain());
        if (window) {
            press("ToManualButton");
            assertEquals(ActiveTrain.MANUAL, at1.getMode());
        } else {
            ThreadingUtil.newThread(aat::initiateWorking, "Go to Manual Mode").start(); // as the action does
            s.waitFor(() -> at1.getStatus() == ActiveTrain.WORKING && aat.getThrottle() == null, "in manual mode");
        }
        DccThrottle throttle = SimulationTestUtil.throttle(first.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.6f);
        jmri.implementation.ManualTrainHolds holds =
                InstanceManager.getDefault(jmri.implementation.ManualTrainHolds.class);
        s.waitFor(() -> holds.getHeld(at1.getTrainRecord()).contains(s.block("Line3")), "driven on, it takes Line3");
        SimulationTestLayouts.Loco second = SimulationTestLayouts.Loco.TANK;
        Transit down = s.transit("Down", new int[]{Section.REVERSE, Section.REVERSE},
                s.section("Line4", "Line3", "Line4"), line3);
        VirtualTrain secondTrain = s.place("Second", second, 200, "Line4", "West", 300);
        ActiveTrain at2 = s.run(s.trainInfo(down, second, 200, "Line4", "Line3"));
        s.waitFor(() -> SimulationTestUtil.truth(firstTrain).getFrontBlock() == s.block("Line2")
                && SimulationTestUtil.truth(firstTrain).getFrontPositionMm() > 300.0, "the first into Line2");
        assertEquals(Section.FREE, line3.getState(), "Line3 is the first's");
        // from 60% it needs about 370 mm to stop, so it runs on past the end of Line2, 700 mm long, into Line3
        if (window) {
            press("ToAutoButton");
        } else {
            ThreadingUtil.runOnGUI(aat::resumeAutomaticRunning);
            s.waitFor(() -> at1.getMode() == ActiveTrain.AUTOMATIC, "resumed");
        }
        boolean[] given = {false};
        long[] stood = {0};
        s.waitFor(() -> {
            boolean moving = SimulationTestUtil.truth(firstTrain).getSpeedMmPerSecond() > 0.0;
            given[0] |= moving && line3.getAllocatedTo() == at2;
            stood[0] = moving ? 0 : stood[0] == 0 ? System.nanoTime() : stood[0];
            return stood[0] != 0 && System.nanoTime() - stood[0] > 3_000_000_000L; // it isn't started again
        }, "the first stopped by Dispatcher");
        assertFalse(given[0], "Line3 given to the second with the first running on towards it: " + s.events());
        assertFalse(SimulationTestUtil.truth(firstTrain).isCrashed(), "no collision: " + s.events());
        assertTrue(apart(firstTrain, secondTrain), "in one Block: " + s.events());
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
        // Dispatcher says so if it has run right out of its Sections
        JUnitAppender.suppressMessagesContaining("current block has gone inactive", "Train has no occupied section",
                "train has no occupied section");
    }

    /** Press a train's button in the Auto Trains window. */
    private static void press(String key) {
        new org.netbeans.jemmy.operators.JButtonOperator(new org.netbeans.jemmy.operators.JFrameOperator(
                Bundle.getMessage("TitleAutoTrains")), Bundle.getMessage(key)).push();
    }

    /**
     * With Prevent Deadlock, Dispatcher's train is given its way through West,
     * too short to stop in, only with Main beyond, which is kept for it until
     * it is allocated: Main isn't then a manual train's to take, coming the
     * other way.
     */
    @Test
    public void testTheRestOfARunIsKeptFromAManualTrain() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.TANK;
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Up", s.section("Line4", "Line3", "Line4"), west, main);
        VirtualTrain autoTrain = s.place("Auto", auto, 300, "Line4", "Line3", 310);
        s.dispatcher().setPreventDeadlock(true);
        TrainInfo info = s.trainInfo(t, auto, 300, "Line4", "Main");
        info.setAllocationMethod(1); // West only, until the train is in it
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain manualTrain = s.place("Manual", manual, 200, "Line1", "Line2", 800); // its front towards East
        TrainRecord record = placeRecord(manual, "Line1");

        List<Integer> mainAsWestGiven = new CopyOnWriteArrayList<>();
        west.addPropertyChangeListener(e -> {
            if (west.getState() == Section.FORWARD) {
                mainAsWestGiven.add(main.getState());
            }
        });
        ActiveTrain at = s.run(info);
        s.waitFor(() -> !mainAsWestGiven.isEmpty(), "Dispatcher gives its train West");
        assertEquals(Section.FREE, mainAsWestGiven.get(0), "and Main later");
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.6f);
        jmri.implementation.ManualTrainHolds holds =
                InstanceManager.getDefault(jmri.implementation.ManualTrainHolds.class);
        s.waitFor(() -> holds.getRefusal(record) != null || holds.getHeld(record).contains(s.block("Main")),
                "the manual train up to Main");
        assertFalse(holds.getHeld(record).contains(s.block("Main")), "which it isn't given");
        s.waitFor(() -> SimulationTestUtil.truth(autoTrain).getBlocks().equals(List.of(s.block("Main"))),
                "Dispatcher's train into Main");
        s.waitForStop(at, autoTrain);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "the manual train stopped");
        assertFalse(SimulationTestUtil.truth(autoTrain).isCrashed(), "no collision: " + s.events());
        assertTrue(apart(manualTrain, autoTrain), "" + SimulationTestUtil.truth(manualTrain).getBlocks());
        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /**
     * A manual train 500 mm long, of which detection sees only the loco at
     * its head. Driven from Line2 into Line3 and stopped with its head
     * 250 mm in, half of it still stands in Line2, which reads empty. It
     * holds Line2, so Dispatcher's train, waiting in Line1, is not sent into
     * the back of it. Once it has been driven clear, Dispatcher's train
     * comes on.
     */
    @Test
    public void testDispatchersTrainIsNotSentIntoStockDetectionCannotSee() throws IOException,
            NamedBean.BadNameException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco manual = SimulationTestLayouts.Loco.TANK;
        VirtualTrain manualTrain = VirtualTrain.builder("Manual")
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(manual)).length(120).build())
                .length(500).detection(Detection.headOnly()).build();
        SimulationTestUtil.place(manualTrain, s.block("Line2"), s.block("Line1"), 600);
        JUnitUtil.waitFor(() -> s.block("Line2").getState() == jmri.Block.OCCUPIED, "the manual train shown in Line2");
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord(manual.getId());
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(manual.getId())));
            record.setDetection(TrainRecord.Detection.HEAD_ONLY);
            record.setLength(TrainRecord.LengthSource.ENTERED, 500.0);
            record.place(List.of(s.block("Line2")), true);
        });
        DccThrottle throttle = SimulationTestUtil.throttle(manual.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.4f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getFrontBlock() == s.block("Line3")
                && SimulationTestUtil.truth(manualTrain).getFrontPositionMm() >= 230.0, "the manual train's head into Line3");
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getSpeedMmPerSecond() == 0.0, "the manual train stopped");
        assertTrue(SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Line2")),
                "its stock still in Line2: " + SimulationTestUtil.truth(manualTrain).getBlocks());
        s.waitFor(() -> s.block("Line2").getState() == jmri.Block.UNOCCUPIED, "Line2 reads empty");

        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.DIESEL;
        Section line1 = s.section("Line1", "East", "Line1");
        Section line2 = s.section("Line2", "Line1", "Line2");
        Transit t = s.transit("Up", line1, line2);
        VirtualTrain autoTrain = s.place("Auto", auto, 200, "Line1", "East", 400);
        ActiveTrain at = s.run(s.trainInfo(t, auto, 200, "Line1", "Line2"));
        JUnitUtil.waitFor(2500);
        assertEquals(Section.FREE, line2.getState(), "Line2 is not given to Dispatcher's train: " + s.events());
        assertEquals(0.0, SimulationTestUtil.truth(autoTrain).getSpeedMmPerSecond(), 0.0001, "which waits in Line1");

        // driven clear of Line2, and on into Line4, the manual train lets it go
        throttle.setSpeedSetting(0.4f);
        s.waitFor(() -> SimulationTestUtil.truth(manualTrain).getFrontBlock() == s.block("Line4")
                && SimulationTestUtil.truth(manualTrain).getFrontPositionMm() >= 300.0, "the manual train on into Line4");
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(autoTrain).getFrontBlock() == s.block("Line2"),
                "Dispatcher's train comes on into Line2");
        s.waitForStop(at, autoTrain);
        assertTrue(apart(manualTrain, autoTrain), "never in one Block");
        assertFalse(SimulationTestUtil.truth(autoTrain).isCrashed());
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    /** @return true if no Block has a part of both trains in it, as the simulator has them */
    private static boolean apart(VirtualTrain one, VirtualTrain other) {
        List<jmri.Block> blocks = SimulationTestUtil.truth(one).getBlocks();
        for (jmri.Block b : SimulationTestUtil.truth(other).getBlocks()) {
            if (blocks.contains(b)) {
                return false;
            }
        }
        return true;
    }

    /** Make a record for a loco's train and place it, front known, as dropping its marker does. */
    private TrainRecord placeRecord(SimulationTestLayouts.Loco loco, String block) {
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord(loco.getId());
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            record.place(List.of(s.block(block)), true);
        });
        return record;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        // the holds stop listening only when turned off
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(false);
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
