package jmri.jmrit.dispatcher;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Set;

import jmri.Block;
import jmri.BlockHolders;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.implementation.TrainHoldsBlockAhead;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A train driven by hand on a simulated layout holds the Block it is really
 * about to enter, driven forward and then backed up the way it came.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class TrainHoldsBlockAheadScenarioTest {

    private DispatcherScenario s;

    @Test
    public void testDrivenForwardThenBackedUp() throws IOException {
        InstanceManager.getDefault(TrainHoldsBlockAhead.class).start();
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.TANK;
        VirtualTrain train = s.place("Driven", loco, 150, "Line2", "Line1", 300);
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord(loco.getId());
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(
                    List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            record.place(List.of(s.block("Line2")), true);
        });
        DccThrottle throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.5f);

        waitForOnly(train, record, "Line3");
        assertEquals(Set.of(s.block("Line4")), held(record), "in Line3, going forward");

        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped in Line3");
        assertEquals(Set.of(), held(record), "standing");

        throttle.setIsForward(false);
        throttle.setSpeedSetting(0.5f);
        // each is checked as the train gets there: the line is a loop, so a wait for the Block held could be met later
        s.waitFor(() -> record.getLastCommand().getSpeedSetting() > 0.0f, "told to back up");
        assertEquals(List.of(s.block("Line3")), record.getBlocks(), "not yet out of Line3");
        assertEquals(Set.of(s.block("Line2")), held(record), "in Line3, backing: the way it came");

        s.waitFor(() -> record.getBlocks().size() == 2, "seen across a boundary");
        assertEquals(Set.of(s.block("Line3"), s.block("Line2")), Set.copyOf(record.getBlocks()), "back into Line2");
        assertEquals(Set.of(s.block("Line1")), held(record), "across the boundary, backing");

        waitForOnly(train, record, "Line2");
        assertEquals(Set.of(s.block("Line1")), held(record), "wholly in Line2, backing");
        s.waitFor(() -> record.getBlocks().size() == 2, "seen across the next boundary");
        assertTrue(record.getBlocks().contains(s.block("Line1")), "into the Block it held: " + record.getBlocks());

        throttle.setSpeedSetting(0.0f);
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    private void waitForOnly(VirtualTrain train, TrainRecord record, String block) {
        s.waitFor(() -> record.getBlocks().equals(List.of(s.block(block)))
                && SimulationTestUtil.truth(train).getBlocks().equals(List.of(s.block(block))), "only in " + block);
    }

    /** What other systems are told the train holds. */
    private Set<Block> held(TrainRecord record) {
        Set<Block> found = new java.util.HashSet<>();
        for (String name : List.of("Main", "East", "Line1", "Line2", "Line3", "Line4", "West")) {
            Block b = s.block(name);
            if (InstanceManager.getDefault(BlockHolders.class).getHolding(b, h -> h.getHolder() == record) != null) {
                found.add(b);
            }
        }
        return found;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        InstanceManager.getDefault(TrainHoldsBlockAhead.class).stop();
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
