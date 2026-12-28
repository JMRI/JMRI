package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Transit;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Two trains stand one behind the other in one Block. The one in front is run
 * by Dispatcher; the other is not driven at all.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}, from Line3.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class TwoTrainsInOneBlockScenarioTest {

    private DispatcherScenario s;

    @Test
    public void testTheOneThatIsDrivenIsFollowed() throws IOException, NamedBean.BadNameException {
        Transit t = s.transit("Into Main", s.section("Line3", "Line2", "Line3"), s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
        VirtualTrain front = s.place("Front", SimulationTestLayouts.Loco.DIESEL, 200, "Line3", "Line2", 800);
        s.place("Behind", SimulationTestLayouts.Loco.TANK, 200, "Line3", "Line2", 400);
        TrainRecord driven = record(SimulationTestLayouts.Loco.DIESEL);
        TrainRecord idle = record(SimulationTestLayouts.Loco.TANK);

        ActiveTrain at = s.run(s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 200, "Line3", "Main"));
        assertEquals(driven, at.getTrainRecord(), "the record placed");
        s.waitFor(() -> SimulationTestUtil.truth(front).getFrontBlock() == s.block("Main"), "into Main");
        s.waitFor(() -> driven.getBlocks().equals(List.of(s.block("Main"))), "followed to Main: " + driven.getBlocks());
        assertEquals(TrainRecord.Confidence.CONFIRMED, driven.getConfidence(), "all the way");
        assertEquals(List.of(s.block("Line3")), idle.getBlocks(), "it never moved");
    }

    private TrainRecord record(SimulationTestLayouts.Loco loco) {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        return Objects.requireNonNull(ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = manager.newRecord(loco.getId());
            r.setRosterEntries(List.of(Objects.requireNonNull(Roster.getDefault().getEntryForId(loco.getId()))));
            r.setDetection(TrainRecord.Detection.ENTIRE_TRAIN);
            r.place(List.of(s.block("Line3")), false);
            return r;
        }));
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
