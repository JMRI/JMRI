package jmri.jmrit.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jmri.Block;
import jmri.BlockManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Path;
import jmri.ReporterManager;
import jmri.SpeedStepMode;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Simulated trains with ID tags on a loop with a Reporter in each Block and no
 * detectors: train tracking has each where the simulator does, round the loop
 * and back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainsReportedSimulatedTest {

    private SimulatedLayout layout;
    private InMemorySpeedSource throttle;
    private TrainRecordManager manager;

    private static VirtualTrain train(String name, int address) {
        InstanceManager.getDefault(jmri.IdTagManager.class).provideIdTag("AAAAAAAA0" + address).setUserName(name);
        return VirtualTrain.builder(name)
                .loco(SimulatedLoco.builder(new DccLocoAddress(address, false)).length(100).fullSpeed(126).build())
                .length(150).idTag("AAAAAAAA0" + address).build();
    }

    private void speed(int address, boolean forward) {
        throttle.setSpeed(new DccLocoAddress(address, false), 100, SpeedStepMode.NMRA_DCC_128, forward, layout.now());
    }

    private void check(VirtualTrain t) {
        ThreadingUtil.runOnGUI(() -> {
        });
        TrainRecord r = Objects.requireNonNull(manager.getByName(t.getName()));
        Block front = Objects.requireNonNull(layout.getTruth().getTrain(t)).getFrontBlock();
        assertTrue(r.getBlocks().contains(front),
                () -> t.getName() + " in " + front.getDisplayName() + ", tracked in " + r.getBlocks());
        assertEquals(1, r.getBlocks().size(), "with one tag, it is in one Block");
        assertEquals(TrainRecord.Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testTwoTrainsRoundALoop() {
        Block[] b = new Block[6];
        for (int i = 0; i < b.length; i++) {
            b[i] = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + i);
            b[i].setLength(450f);
            b[i].setReporter(InstanceManager.getDefault(ReporterManager.class).provideReporter("IR" + i));
        }
        for (int i = 0; i < b.length; i++) {
            Block next = b[(i + 1) % b.length];
            b[i].addPath(new Path(next, Path.EAST, Path.WEST));
            next.addPath(new Path(b[i], Path.WEST, Path.EAST));
        }
        VirtualTrain t = train("Express", 3);
        VirtualTrain u = train("Goods", 4);
        ThreadingUtil.runOnLayout(() -> List.of("Express", "Goods").forEach(manager::newRecord));
        layout.place(t, b[0], b[5], 200.0);
        layout.place(u, b[3], b[2], 300.0);
        speed(3, true);
        speed(4, true);
        Set<Block> visited = new HashSet<>();
        for (int i = 0; i < 80; i++) { // 80 s at 100 mm/s: three times round
            layout.runFor(1.0);
            check(t);
            check(u);
            visited.add(Objects.requireNonNull(layout.getTruth().getTrain(t)).getFrontBlock());
        }
        assertEquals(6, visited.size(), "all the way round");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initReporterManager();
        JUnitUtil.initIdTagManager();
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initDefaultUserMessagePreferences();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
        ThreadingUtil.runOnLayout(() -> manager.setReportersUsed(true));
        layout = new SimulatedLayout(true);
        throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
    }

    @AfterEach
    public void tearDown() {
        layout.dispose();
        layout = null;
        throttle = null;
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
