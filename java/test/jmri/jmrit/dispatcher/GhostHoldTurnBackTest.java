package jmri.jmrit.dispatcher;

import jmri.Block;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * A train that goes through a ghost Block into the Block after it, stops
 * there and turns back into the ghost keeps the ghost occupied while it is
 * on it, and the ghost is cleared once it has gone on through it the other
 * way.
 * <p>
 * The Blocks are Yard - Ghost - Table, as a turntable road behind a ghost
 * Block.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class GhostHoldTurnBackTest {

    private Block yard;
    private Block ghost;
    private Block table;
    private Sensor ghostSensor;

    private static void set(Block b, int state) {
        b.setState(state);
    }

    @Test
    public void testTurningBackKeepsTheGhostOccupied() throws JmriException {
        // out: Yard - Ghost - Table
        set(yard, Block.OCCUPIED);
        new AutoActiveTrain.GhostHold(ghost, yard, table, true).start();
        Assertions.assertEquals(Sensor.ACTIVE, ghostSensor.getKnownState(), "set as the train comes in");
        set(table, Block.OCCUPIED);
        set(yard, Block.UNOCCUPIED);
        Assertions.assertEquals(Sensor.ACTIVE, ghostSensor.getKnownState(), "held: the train is still on it");

        // the train stops on the table and reverses, its route the three Blocks
        AutoActiveTrain.GhostHold.turnBack(java.util.List.of(yard, ghost, table));
        set(table, Block.UNOCCUPIED);
        Assertions.assertEquals(Sensor.ACTIVE, ghostSensor.getKnownState(),
                "the train has left the table for the ghost: still on it");

        // back: Table - Ghost - Yard
        set(yard, Block.OCCUPIED);
        Assertions.assertEquals(Sensor.ACTIVE, ghostSensor.getKnownState(), "its tail is still on the ghost");
        set(yard, Block.UNOCCUPIED);
        Assertions.assertEquals(Sensor.INACTIVE, ghostSensor.getKnownState(), "the train has gone through it");
        Assertions.assertFalse(AutoActiveTrain.GhostHold.isHeld(ghost));
    }

    /**
     * The train stands on the table after reversing; another train goes into
     * and out of the yard beyond the ghost; then the train leaves the table
     * for the ghost. The other train in the yard is not this one going
     * through the ghost, so the ghost stays held.
     */
    @Test
    public void testAnotherTrainInTheBlockAfterDoesNotReleaseTheGhost() throws JmriException {
        ActiveTrain at = org.mockito.Mockito.mock(ActiveTrain.class);
        org.mockito.Mockito.when(at.getTrainName()).thenReturn("Goods");
        java.util.List<Block> route = new java.util.ArrayList<>(java.util.List.of(yard, ghost, table));
        org.mockito.Mockito.when(at.getBlockList()).thenAnswer(i -> new java.util.ArrayList<>(route));
        set(yard, Block.OCCUPIED);
        new AutoActiveTrain.GhostHold(ghost, yard, table, true, at).start();
        set(table, Block.OCCUPIED);
        set(yard, Block.UNOCCUPIED);
        // past the yard, its Section released; it stops on the table and reverses
        route.remove(yard);
        AutoActiveTrain.GhostHold.turnBack(java.util.List.of(ghost, table));

        // another train goes into the yard and out again, while this one stands on the table
        set(yard, Block.OCCUPIED);
        set(yard, Block.UNOCCUPIED);
        // this train leaves the table for the ghost
        set(table, Block.UNOCCUPIED);
        Assertions.assertEquals(Sensor.ACTIVE, ghostSensor.getKnownState(), "still held: the train is on the ghost");

        // its route back into the yard allocated, it goes into the yard and on out of it
        route.add(yard);
        set(yard, Block.OCCUPIED);
        set(yard, Block.UNOCCUPIED);
        Assertions.assertEquals(Sensor.INACTIVE, ghostSensor.getKnownState(), "the train has gone through it");
    }

    @Test
    public void testGoingOnThroughStillClearsTheGhost() throws JmriException {
        set(yard, Block.OCCUPIED);
        new AutoActiveTrain.GhostHold(ghost, yard, table, true).start();
        set(table, Block.OCCUPIED);
        set(yard, Block.UNOCCUPIED);
        set(table, Block.UNOCCUPIED);
        Assertions.assertEquals(Sensor.INACTIVE, ghostSensor.getKnownState(), "cleared as before");
        Assertions.assertFalse(AutoActiveTrain.GhostHold.isHeld(ghost));
    }

    @Test
    public void testReversingBeforeReachingTheBlockAfterLeavesTheHold() throws JmriException {
        set(yard, Block.OCCUPIED);
        new AutoActiveTrain.GhostHold(ghost, yard, table, true).start();
        // the train reverses before its front has reached the table: nothing to turn round
        AutoActiveTrain.GhostHold.turnBack(java.util.List.of(yard, ghost, table));
        set(table, Block.OCCUPIED);
        set(yard, Block.UNOCCUPIED);
        set(table, Block.UNOCCUPIED);
        Assertions.assertEquals(Sensor.INACTIVE, ghostSensor.getKnownState(), "cleared as for one pass");
    }

    @BeforeEach
    public void setUp() throws JmriException {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        yard = new Block("IB1", "Yard");
        ghost = new Block("IB2", "Ghost");
        table = new Block("IB3", "Table");
        ghostSensor = InstanceManager.getDefault(SensorManager.class).provideSensor("IS1606");
        ghostSensor.setKnownState(Sensor.INACTIVE);
        ghost.setSensor("IS1606");
        ghost.setLength(254.0f);
        ghost.setIsGhost(true);
        // the ghost joins the yard and the table, as on the layout
        ghost.addPath(new Path(yard, Path.EAST, Path.WEST));
        ghost.addPath(new Path(table, Path.WEST, Path.EAST));
        set(yard, Block.UNOCCUPIED);
        set(table, Block.UNOCCUPIED);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
