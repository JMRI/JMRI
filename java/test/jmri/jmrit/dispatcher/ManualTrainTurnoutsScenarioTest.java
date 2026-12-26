package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Transit;
import jmri.Turnout;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * With Manual Trains Hold Track as They Go on, the turnouts on a manual
 * train's way are held under it, and ahead of it once it can't stop short of
 * them; until then its driver sets the road he likes.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}: a manual train
 * comes up Line4 to turnout West, closed for Main and thrown for Loop, where a
 * train of Dispatcher's stands.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class ManualTrainTurnoutsScenarioTest {

    private DispatcherScenario s;
    private Turnout west;
    private DccThrottle throttle;

    /**
     * The turnout is thrown when the manual train, at 80%, is 250 mm from it
     * and needs over half a metre to stop. It would take the train into the
     * one that stands in Loop.
     */
    @Test
    public void testNotThrownAheadOfATrainThatCannotStopShort() throws IOException, NamedBean.BadNameException {
        VirtualTrain dispatched = dispatcherHoldsLoop();
        VirtualTrain manual = drive(SimulationTestLayouts.Loco.DIESEL, 200, "Line3", "Line2", 0.8f);
        s.waitFor(() -> SimulationTestUtil.truth(manual).getFrontBlock() == s.block("Line4")
                && SimulationTestUtil.truth(manual).getFrontPositionMm() >= 450.0, "250 mm from the turnout");
        ThreadingUtil.runOnLayout(() -> west.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.CLOSED, west.getKnownState(), "held for the train");
        assertWarned("Turnout ITWest not set");

        s.waitFor(() -> SimulationTestUtil.truth(manual).getBlocks().equals(List.of(s.block("Main"))),
                "the train goes on into Main: " + SimulationTestUtil.truth(manual).getBlocks());
        assertNoneHurt(manual, dispatched);
        // the turnout behind it is let go of
        s.waitFor(() -> west.getLockHolders().isEmpty(), "let go of");
        ThreadingUtil.runOnLayout(() -> west.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.THROWN, west.getKnownState());
    }

    /**
     * The same, but the turnout is thrown from outside JMRI, as from a cab: it
     * is put back before the train is there.
     */
    @Test
    public void testPutBackAheadOfATrainThatCannotStopShort() throws IOException, NamedBean.BadNameException {
        VirtualTrain dispatched = dispatcherHoldsLoop();
        VirtualTrain manual = drive(SimulationTestLayouts.Loco.DIESEL, 200, "Line3", "Line2", 0.8f);
        s.waitFor(() -> SimulationTestUtil.truth(manual).getFrontBlock() == s.block("Line4")
                && SimulationTestUtil.truth(manual).getFrontPositionMm() >= 450.0, "250 mm from the turnout");
        // as its feedback has it when it is changed by a cab, a push button or by hand
        ThreadingUtil.runOnLayout(() -> ((jmri.implementation.AbstractTurnout) west).newKnownState(Turnout.THROWN));
        s.waitFor(() -> west.getKnownState() == Turnout.CLOSED, "put back");
        s.waitFor(() -> SimulationTestUtil.truth(manual).getBlocks().equals(List.of(s.block("Main"))),
                "the train goes on into Main: " + SimulationTestUtil.truth(manual).getBlocks());
        assertNoneHurt(manual, dispatched);
        assertWarned("Turnout ITWest was set");
    }

    /** The turnout isn't thrown under a train that is on it, standing or on the move. */
    @Test
    public void testNotThrownUnderATrain() throws IOException {
        // 700 mm long, so that it stands right across West, 250 mm long
        VirtualTrain manual = drive(SimulationTestLayouts.Loco.TANK, 700, "Line4", "Line3", 0.8f);
        s.waitFor(() -> SimulationTestUtil.truth(manual).getFrontBlock() == s.block("Main")
                && SimulationTestUtil.truth(manual).getFrontPositionMm() >= 50.0, "across the turnout");
        ThreadingUtil.runOnLayout(() -> west.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.CLOSED, west.getKnownState(), "held under it on the move");
        assertWarned("Turnout ITWest not set");

        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(manual).getSpeedMmPerSecond() == 0.0, "stopped across it");
        assertEquals(3, SimulationTestUtil.truth(manual).getBlocks().size(), "in Main, West and Line4: "
                + SimulationTestUtil.truth(manual).getBlocks());
        JUnitUtil.waitFor(4000); // longer than its decoder takes to stop it, so it is known to stand
        ThreadingUtil.runOnLayout(() -> west.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.CLOSED, west.getKnownState(), "and standing");
        assertWarned("Turnout ITWest not set");
        assertFalse(SimulationTestUtil.truth(manual).isDerailed(), "nothing thrown under it");
    }

    /**
     * The driver sets his road. On the move, further from the turnout than he
     * needs to stop, he can change it; so he can standing in its Block, short
     * of the Block beyond.
     */
    @Test
    public void testTheDriverSetsTheRoadAhead() throws IOException {
        VirtualTrain manual = drive(SimulationTestLayouts.Loco.TANK, 150, "Line3", "Line2", 0.5f);
        s.waitFor(() -> SimulationTestUtil.truth(manual).getFrontBlock() == s.block("Line4"), "into Line4, 700 mm long");
        ThreadingUtil.runOnLayout(() -> west.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.THROWN, west.getKnownState(), "set for Loop on the move");

        s.waitFor(() -> SimulationTestUtil.truth(manual).getFrontBlock() == s.block("West"), "up to the turnout");
        throttle.setSpeedSetting(-1.0f);
        s.waitFor(() -> SimulationTestUtil.truth(manual).getSpeedMmPerSecond() == 0.0, "stopped in the turnout's Block");
        assertFalse(SimulationTestUtil.truth(manual).getBlocks().contains(s.block("Loop")), "short of Loop");
        s.waitFor(() -> west.getLockHolders().isEmpty(), "standing, it is let go of");
        s.dispose(); // the simulated train would derail: the simulator takes it to be on the points in their Block
        s = null;
        ThreadingUtil.runOnLayout(() -> west.setCommandedState(Turnout.CLOSED));
        assertEquals(Turnout.CLOSED, west.getKnownState(), "set for Main, standing before it");
    }

    private static void assertWarned(String start) {
        // Dispatcher's of its own train, which never runs its trip here
        JUnitAppender.suppressMessagesContaining("may carry it past the end of Section");
        JUnitAppender.assertWarnMessageStartsWith(start);
    }

    private void assertNoneHurt(VirtualTrain... trains) {
        for (VirtualTrain t : trains) {
            assertFalse(SimulationTestUtil.truth(t).isCrashed(), t.getName() + " crashed: " + s.events());
            assertFalse(SimulationTestUtil.truth(t).isDerailed(), t.getName() + " derailed: " + s.events());
        }
    }

    /** Place a manual train and drive it off at a speed. */
    private VirtualTrain drive(SimulationTestLayouts.Loco loco, double lengthMm, String block, String from, float speed)
            throws IOException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        VirtualTrain train = s.place("Manual", loco, lengthMm, block, from, 300);
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord(loco.getId());
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            record.place(List.of(s.block(block)), true);
        });
        throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(speed);
        return train;
    }

    /** Dispatcher's train stands in Loop, allocated to it, waiting for its start sensor. */
    private VirtualTrain dispatcherHoldsLoop() throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.TANK;
        Section loop = s.section("Loop", "West", "Loop");
        Section line1 = s.section("Line1", "East", "Line1");
        Transit t = s.transit("Up", loop, s.section("East", "Main|Loop", "East"), line1);
        VirtualTrain train = s.place("Auto", auto, 300, "Loop", "West", 350);
        Sensor go = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_AUTO_GO");
        TrainInfo info = s.trainInfo(t, auto, 300, "Loop", "Line1");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(go.getSystemName());
        s.run(info);
        s.waitFor(() -> loop.getState() == Section.FORWARD, "Dispatcher holds Loop");
        return train;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        west = s.layout().turnout("West");
    }

    @AfterEach
    public void tearDown() {
        if (throttle != null) {
            throttle.setSpeedSetting(0.0f);
            InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
        }
        // the holds stop listening only when turned off
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(false);
        if (s != null) {
            s.dispose();
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
