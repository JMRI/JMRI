package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.implementation.ManualTrainHolds;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Manual trains at a level crossing, with Manual Trains Hold Track as They Go
 * on: a train on one line stands over the crossing, and a manual train comes up
 * the other. The two are never in one Block, but would meet on the crossing.
 * <p>
 * Runs on {@link SimulationTestLayouts#levelCrossing()}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class ManualTrainAtACrossingScenarioTest {

    private DispatcherScenario s;
    private DccThrottle throttle;
    private VirtualTrain train;

    @Test
    public void testStoppedBeforeACrossingDispatcherHolds() throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco auto = SimulationTestLayouts.Loco.TANK;
        Section over = s.section("OverNS", "North", "OverNS");
        VirtualTrain autoTrain = s.place("Auto", auto, 250, "OverNS", "North", 280);
        TrainInfo info = s.trainInfo(s.transit("Down", over, s.section("South", "OverNS", "South")), auto, 250,
                "OverNS", "South");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(InstanceManager.getDefault(SensorManager.class).provideSensor("IS_AUTO_GO").getSystemName());
        ActiveTrain at = s.run(info);
        s.waitFor(() -> over.getState() == Section.FORWARD, "Dispatcher holds the crossing");
        // half a second after it gets its throttle; its momentum warning, which the scenario suppresses, is given then
        s.waitFor(() -> at.getMode() == ActiveTrain.AUTOMATIC, "Dispatcher's train ready to run");
        runAtTheCrossing(autoTrain, "Section OverNS");
    }

    @Test
    public void testStoppedBeforeACrossingAnotherManualTrainIsOn() throws IOException {
        VirtualTrain other = s.place("Other", SimulationTestLayouts.Loco.TANK, 250, "OverNS", "North", 280);
        placeRecord(SimulationTestLayouts.Loco.TANK, "OverNS");
        runAtTheCrossing(other, SimulationTestLayouts.Loco.TANK.getId());
    }

    /** As one an Entry/Exit route was set for, which lets go of a Block once it is occupied. */
    @Test
    public void testStoppedBeforeACrossingATrainNotKnownIsOn() throws IOException {
        VirtualTrain other = s.place("Other", SimulationTestLayouts.Loco.TANK, 250, "OverNS", "North", 280);
        s.waitFor(() -> s.block("OverNS").getState() == Block.OCCUPIED, "shown on the crossing");
        runAtTheCrossing(other, "something");
        SimulationTestUtil.layout().remove(other);
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0.0, "goes on once it is clear");
    }

    /**
     * Drive a manual train along the line from Approach at a crossing another
     * train stands over. It is seen to come into West, 1500 mm long, so its
     * place there is known, and it runs up to the crossing before it is stopped.
     */
    private void runAtTheCrossing(VirtualTrain onIt, String holder) throws IOException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.DIESEL;
        train = VirtualTrain.builder("Manual").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(loco)).length(200).build()).length(200).build();
        SimulationTestUtil.place(train, s.block("Approach"), null, 300); // from the end bumper
        JUnitUtil.waitFor(() -> s.block("Approach").getState() == Block.OCCUPIED, "shown in Approach");
        TrainRecord record = placeRecord(loco, "Approach");
        throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.6f);
        SimulationTestUtil.waitForFrontIn(train, s.block("West"));
        assertTrue(SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 100.0, "on the move into West");
        s.waitFor(() -> SimulationTestUtil.truth(train).isCrashed()
                || SimulationTestUtil.truth(train).getFrontBlock() != s.block("West")
                || SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped, or on to the crossing");
        assertFalse(SimulationTestUtil.truth(train).isCrashed() || SimulationTestUtil.truth(onIt).isCrashed(),
                "no collision: " + s.events());
        assertEquals(List.of(s.block("West")), SimulationTestUtil.truth(train).getBlocks(), "it stops before the crossing");
        assertTrue(SimulationTestUtil.truth(train).getFrontPositionMm() > 1000.0,
                "up at the crossing, not where it was refused it: " + SimulationTestUtil.truth(train).getFrontPositionMm());
        String refusal = InstanceManager.getDefault(ManualTrainHolds.class).getRefusal(record);
        assertTrue(refusal != null && refusal.startsWith("OverWE") && refusal.contains(holder)
                && refusal.endsWith("in OverNS, which crosses it"), refusal);
    }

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
        s = new DispatcherScenario(folder, SimulationTestLayouts::levelCrossing);
    }

    @AfterEach
    public void tearDown() {
        if (throttle != null) {
            throttle.setSpeedSetting(0.0f);
            InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
        }
        // the holds stop listening only when turned off
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(false);
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
