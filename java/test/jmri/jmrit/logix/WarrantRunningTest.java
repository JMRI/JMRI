package jmri.jmrit.logix;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.SignalHead;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static jmri.jmrit.logix.WarrantTestLine.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests of what a train does under a warrant: for the operator's controls, for
 * other trains, in blocks without detection, and with the run options.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(60)
public class WarrantRunningTest {

    private WarrantTestLine line;

    // signals and speeds

    @Test
    public void testSignalOffsetStopsTheTrainSooner() {
        // the signal is a block and more before the block it protects, so the train must stop in A
        SignalHead head = line.protect("C", SignalHead.RED);
        InstanceManager.getDefault(PortalManager.class).getPortal("BC")
                .setEntranceSpaceForBlock(line.block("C"), 800);
        Warrant w = line.warrant("ABC", "Express");
        line.enter("A");
        run(w);
        JUnitUtil.waitFor(() -> w.getRunningMessage().contains(Bundle.getMessage("Signal")), "waits for the signal");
        waitForSpeed(w, 0, "stops");
        assertEquals(0, w.getCurrentOrderIndex(), "in A");

        show(head, SignalHead.GREEN);
        waitForSpeed(w, SPEED, "goes on by itself");
    }

    @Test
    public void testNoRampChangesSpeedOnEntry() {
        line.block("C").setBlockSpeedName("Medium");
        Warrant w = line.warrant("ABCD", "Express");
        w.setNoRamp(true);
        line.enter("A");
        run(w);
        waitForSpeed(w, SPEED, "full speed in A");
        java.util.Set<Float> speeds = java.util.concurrent.ConcurrentHashMap.newKeySet();
        w.getSpeedUtil().getThrottle().addPropertyChangeListener(e -> {
            if (jmri.Throttle.SPEEDSETTING.equals(e.getPropertyName())) {
                speeds.add((Float) e.getNewValue());
            }
        });
        line.enter("B");
        line.leave("A");
        waitForSpeed(w, SPEED / 2, "slows in B, before it gets to C");
        assertEquals(1, w.getCurrentOrderIndex(), "in B");
        assertEquals(java.util.Set.of(SPEED / 2), speeds, "in one step");
    }

    // other trains

    @Test
    public void testStopsForAnotherTrainAndGoesOnWhenItLeaves() {
        Warrant w = line.warrant("ABC", "Express");
        line.enter("A");
        line.enter("B");    // a train that isn't under a warrant
        run(w);
        JUnitUtil.waitFor(() -> w.getRunningMessage().contains(Bundle.getMessage("Occupancy")), "waits for B");
        waitForSpeed(w, 0, "standing");
        assertEquals(0, w.getCurrentOrderIndex(), "in A");
        line.leave("B");
        waitForSpeed(w, SPEED, "goes on by itself");
    }

    @Test
    public void testAllocateAndSetWithoutRunning() {
        Warrant w = line.warrant("ABCD", "Express");
        line.enter("A");
        line.block("A").setValue("Express");
        assertNull(w.allocateRoute(false, null));
        assertTrue(w.isAllocated(), "allocated");
        for (String name : "ABCD".split("")) {
            assertEquals(w, line.block(name).getWarrant(), name);
        }
        assertEquals(Warrant.MODE_NONE, w.getRunMode(), "not running");
        w.deAllocate();
        for (String name : "ABCD".split("")) {
            assertNull(line.block(name).getWarrant(), name + " let go of");
        }
        ThreadingUtil.runOnLayout(() -> line.turnout.setCommandedState(jmri.Turnout.THROWN));
        assertNull(w.setRoute(false, null));
        assertTrue(w.hasRouteSet(), "route set");
        JUnitUtil.waitFor(() -> line.turnout.getKnownState() == jmri.Turnout.CLOSED, "the turnout is set");
        assertEquals(Warrant.MODE_NONE, w.getRunMode(), "not running");
    }

    // the operator's controls

    private Warrant running() {
        Warrant w = line.warrant("ABC", "Express");
        line.enter("A");
        run(w);
        waitForSpeed(w, SPEED, "running");
        return w;
    }

    @Test
    public void testHaltAndResume() {
        Warrant w = running();
        assertTrue(control(w, Warrant.HALT));
        waitForSpeed(w, 0, "halted");
        JUnitUtil.waitFor(() -> Bundle.getMessage("RampHalt", "Express", "A").equals(w.getRunningMessage()), "says so");
        assertEquals(Warrant.MODE_RUN, w.getRunMode(), "the warrant stays in effect");
        assertTrue(control(w, Warrant.RESUME));
        waitForSpeed(w, SPEED, "running again");
    }

    @Test
    public void testStopAndResume() {
        Warrant w = running();
        assertTrue(control(w, Warrant.STOP));
        assertEquals(0, speed(w), 0.001f, "stopped at once");
        assertEquals(Warrant.MODE_RUN, w.getRunMode(), "the warrant stays in effect");
        assertTrue(control(w, Warrant.RESUME));
        waitForSpeed(w, SPEED, "running again");
    }

    @Test
    public void testEmergencyStop() {
        Warrant w = running();
        java.util.List<Float> speeds = new java.util.concurrent.CopyOnWriteArrayList<>();
        w.getSpeedUtil().getThrottle().addPropertyChangeListener(e -> {
            if (jmri.Throttle.SPEEDSETTING.equals(e.getPropertyName())) {
                speeds.add((Float) e.getNewValue());
            }
        });
        assertTrue(control(w, Warrant.ESTOP));
        assertTrue(speeds.get(0) < 0, "an emergency stop is sent: " + speeds);
        assertEquals(0, speed(w), 0.001f, "stopped at once");
        assertEquals(Warrant.MODE_RUN, w.getRunMode(), "the warrant stays in effect");
        assertTrue(control(w, Warrant.RESUME));
        waitForSpeed(w, SPEED, "running again");
    }

    @Test
    public void testIncreaseSpeed() {
        Warrant w = running();
        w.getSpeedUtil().setRampThrottleIncrement(0.1f);
        assertTrue(control(w, Warrant.SPEED_UP));
        assertEquals(SPEED + 0.1f, speed(w), 0.01f, "one ramp step faster");
    }

    @Test
    public void testMoveIntoNextBlock() {
        Warrant w = line.warrant("ABC", "Express");
        line.enter("A");
        run(w);
        waitForSpeed(w, SPEED, "running");
        // B went occupied unseen by the warrant, as when a sensor change is missed
        line.block("B").deAllocate(w);
        line.enter("B");
        assertEquals(0, w.getCurrentOrderIndex(), "B's occupancy was missed");
        assertTrue(control(w, Warrant.RETRY_FWD));
        assertEquals(1, w.getCurrentOrderIndex(), "taken to be in B");
        assertEquals(w, line.block("B").getWarrant(), "B is its own again");
    }

    @Test
    public void testAbort() {
        Warrant w = running();
        assertTrue(control(w, Warrant.ABORT));
        JUnitUtil.waitFor(() -> w.getRunMode() == Warrant.MODE_NONE, "ended");
        assertEquals(0, speed(w), 0.001f, "stopped");
        for (String name : "ABC".split("")) {
            JUnitUtil.waitFor(() -> line.block(name).getWarrant() == null, name + " let go of");
        }
    }

    // starting, and synchronising the script

    @Test
    public void testWaitsForItsTrainToArrive() {
        Warrant w = line.warrant("ABC", "Express");
        run(w);
        assertEquals(Bundle.getMessage("waitForDelayStart", "Express", "A"), w.getRunningMessage());
        assertNull(w.getSpeedUtil().getThrottle(), "no throttle yet");
        line.enter("A");
        JUnitUtil.waitFor(() -> Bundle.getMessage("RampHalt", "Express", "A").equals(w.getRunningMessage()),
                "waits for Resume");
        assertEquals(0, speed(w), 0.001f, "standing");
        assertTrue(control(w, Warrant.RESUME));
        waitForSpeed(w, SPEED, "runs");
    }

    @Test
    public void testScriptWaitsForTheBlock() {
        Warrant w = line.warrant("ABC", "Express");
        w.getThrottleCommands().add(4, new ThrottleSetting(0, "Speed", "0.4", "B"));
        w.getThrottleCommands().get(2).setTime(300);
        line.enter("A");
        run(w);
        // the script has got to the entry to B, and the train hasn't
        JUnitUtil.waitFor(() -> w.getRunningMessage().equals(Bundle.getMessage("WaitForTrain", 3, "B",
                "Normal at 100% of recorded speed")) || w.getRunningMessage().contains("Cmd #3"), "at command 3");
        assertEquals(SPEED, speed(w), 0.01f, "runs on at its speed until then");
        line.enter("B");
        JUnitUtil.waitFor(() -> w.getRunningMessage().contains("Cmd #4"), "goes on with the script");
    }

    @Test
    public void testScriptCatchesUpWithAnEarlyTrain() {
        Warrant w = line.warrant("ABC", "Express");
        // B is wanted only after an hour, but the train gets there now
        w.getThrottleCommands().get(3).setTime(3600000);
        w.getThrottleCommands().add(3, new ThrottleSetting(0, "Speed", "0.4", "B"));
        line.enter("A");
        run(w);
        waitForSpeed(w, SPEED, "running");
        line.enter("B");
        line.leave("A");
        waitForSpeed(w, 0.4f, "B's command is given once the train is there");
    }

    // blocks without detection

    @Test
    public void testRunsThroughADarkBlock() {
        line.block("B").setSensor(null);
        Warrant w = line.warrant("ABC", "Express");
        line.enter("A");
        run(w);
        waitForSpeed(w, SPEED, "running");
        line.leave("A");    // the tail has gone into B
        assertEquals(1, w.getCurrentOrderIndex(), "in B");
        assertEquals("Express", line.block("B").getValue(), "shown there");
        line.enter("C");
        assertEquals(2, w.getCurrentOrderIndex(), "in C");
        JUnitUtil.waitFor(() -> w.getRunMode() == Warrant.MODE_NONE, "run to the end");
    }

    @Test
    public void testStartsFromADarkBlockOnResume() {
        line.block("A").setSensor(null);
        Warrant w = line.warrant("ABC", "Express");
        run(w);
        JUnitUtil.waitFor(() -> Bundle.getMessage("RampHalt", "Express", "A").equals(w.getRunningMessage()),
                "waits for Resume");
        assertTrue(control(w, Warrant.RESUME));
        waitForSpeed(w, SPEED, "runs");
    }

    @Test
    public void testElapsedTimeOnly() {
        for (String name : BLOCKS.split("")) {
            line.block(name).setSensor(null);
        }
        Warrant w = line.warrant("ABC", "Express");
        w.setRunBlind(true);
        for (int i = 2; i < 5; i++) {
            w.getThrottleCommands().get(i).setTime(300);
        }
        run(w);
        JUnitUtil.waitFor(() -> Bundle.getMessage("RampHalt", "Express", "A").equals(w.getRunningMessage()),
                "waits for Resume");
        assertTrue(control(w, Warrant.RESUME));
        waitForSpeed(w, SPEED, "runs");
        JUnitUtil.waitFor(() -> w.getRunMode() == Warrant.MODE_NONE, "ends by itself");
        assertEquals(0, speed(w), 0.001f, "stopped");
    }

    // sharing a route

    @Test
    public void testSecondTrainFollowsTheFirst() {
        Warrant first = line.warrant("CDE", "First");
        Warrant second = line.warrant("ABCDE", "Second");
        first.setShareRoute(true);
        second.setShareRoute(true);
        line.enter("C");
        run(first);
        waitForSpeed(first, SPEED, "the first runs");
        line.enter("A");
        run(second);
        assertEquals(second, line.block("B").getWarrant(), "the second has the block behind it");
        assertEquals(first, line.block("C").getWarrant(), "but not the first's");

        line.enter("D");
        line.leave("C");
        JUnitUtil.waitFor(() -> second.equals(line.block("C").getWarrant()) || line.block("C").getWarrant() == null,
                "the first lets go of C");
        line.enter("B");
        line.leave("A");
        assertEquals(1, second.getCurrentOrderIndex(), "the second follows into B");
        JUnitUtil.waitFor(() -> second.equals(line.block("C").getWarrant()), "and is given C");
        assertEquals(first, line.block("D").getWarrant(), "D is still the first's");
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        line = new WarrantTestLine(tempDir);
    }

    @AfterEach
    public void tearDown() {
        // short blocks leave little room for speed changes, which is said but is not what is tested here
        JUnitAppender.suppressWarnMessageStartsWith("No room for train");
        line.dispose();
        line = null;
        JUnitUtil.tearDown();
    }

}
