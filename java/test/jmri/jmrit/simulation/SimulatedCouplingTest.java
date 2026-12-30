package jmri.jmrit.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import jmri.BeanSetting;
import jmri.Block;
import jmri.BlockManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.SpeedStepMode;
import jmri.TrackPosition;
import jmri.Turnout;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests of simulated trains that uncouple and couple, on plain Blocks with
 * internal sensors, run step by step on a manual clock. A loco at step 100
 * runs at 100 mm/s, forward towards F.
 * <p>
 * A - W - Platform - E - F, with a loop road beside the platform, between the
 * points in W and those in E.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SimulatedCouplingTest {

    private SimulatedLayout layout;
    private InMemorySpeedSource throttle;
    private Block a;
    private Block w;
    private Block platform;
    private Block loop;
    private Block e;
    private Block f;

    @Test
    public void testUncoupleAndCoupleAtTheFront() {
        VirtualTrain t = place(Detection.entireTrain());
        VirtualTrain stock = layout.uncouple(t, 100.0);
        assertTrue(stock.isStock());
        assertEquals("T (rear)", stock.getName());
        drive(true);
        until(() -> front(t) >= 600.0, "the loco draws away");
        assertEquals(400.0, front(stock), 1e-6, "the stock stays where it was left");

        layout.coupleWhenTouching(t, stock);
        drive(false);
        until(() -> layout.getTruth().getTrain(stock) == null, "coupled again");
        assertEquals(500.0, front(t), 1e-6, "where they came together");
        until(() -> front(t) <= 450.0, "backs away as one train");
        drive(true);
        until(() -> truth(t).getBlocks().equals(List.of(f, e, platform)), "and forward");
        until(() -> truth(t).getBlocks().equals(List.of(f)), "all 300 mm of it");
        assertTrue(layout.getTruth().getCollisions().isEmpty());
        assertShown(false, true);
    }

    /** The loco runs round its train, and draws it back the way it came. */
    @Test
    public void testRunRound() throws JmriException {
        VirtualTrain t = place(Detection.headOnly());
        VirtualTrain stock = layout.uncouple(t, 100.0);
        assertShown(true, false);
        runRound(t);
        layout.coupleWhenTouching(stock, t); // either way round
        until(() -> layout.getTruth().getTrain(stock) == null, "coupled");
        assertEquals(List.of(platform), truth(t).getBlocks());
        assertEquals(400.0, front(t), 1e-6, "its front is the stock's, which hasn't moved");
        drive(false);
        until(() -> truth(t).getFrontBlock() == a, "drawn back to A");
        assertShown(false, false);
        flush();
        assertEquals(Sensor.ACTIVE, Objects.requireNonNull(a.getSensor()).getKnownState(), "its loco, at the rear, is seen there");
        assertTrue(layout.getTruth().getCollisions().isEmpty());

        // and uncoupled there, the loco goes on without it
        assertThrows(IllegalArgumentException.class, () -> layout.uncouple(t, 250.0), "not through the loco");
        VirtualTrain left = layout.uncouple(t, 200.0);
        assertTrue(left.isStock());
        assertEquals("T (front)", left.getName());
        double at = front(left);
        layout.runFor(1.0);
        assertEquals(at - 200.0 - 100.0, front(t), 5.0, "the loco draws on");
    }

    /** Not asked to couple: they collide, as ever. */
    @Test
    public void testCollidesUnlessToCouple() {
        VirtualTrain t = place(Detection.entireTrain());
        VirtualTrain stock = layout.uncouple(t, 100.0);
        drive(true);
        until(() -> front(t) >= 600.0, "the loco draws away");
        drive(false);
        until(() -> truth(t).isCrashed(), "runs back into it");
        JUnitAppender.assertWarnMessage("Simulated trains \"T\" and \"T (rear)\" have collided in \"Platform\".");
        assertEquals(1, layout.getTruth().getCollisions().size());
        assertFalse(layout.getTruth().getTrain(stock) == null);
    }

    @Test
    public void testOnlyATrainAndStockCouple() {
        VirtualTrain t = place(Detection.entireTrain());
        VirtualTrain other = train("U", 4, Detection.entireTrain());
        assertThrows(IllegalStateException.class, () -> layout.coupleWhenTouching(t, other), "not placed");
        layout.place(other, a, null, 400.0);
        assertThrows(IllegalArgumentException.class, () -> layout.coupleWhenTouching(t, other), "both with locos");
    }

    /** A sensor at a point in the platform is active while either part is over it, and once they are one. */
    @Test
    public void testSensorAtAPoint() {
        Sensor point = InstanceManager.getDefault(SensorManager.class).provideSensor("ISPOINT");
        new TrackPosition(platform, w, 450.0).setOn(point);
        VirtualTrain t = place(Detection.entireTrain());
        layout.runFor(0.1);
        assertPoint(Sensor.ACTIVE, point, "the loco is over it");
        VirtualTrain stock = layout.uncouple(t, 100.0);
        drive(true);
        until(() -> front(t) >= 600.0, "the loco draws away");
        assertPoint(Sensor.INACTIVE, point, "the stock is short of it");
        layout.coupleWhenTouching(t, stock);
        drive(false);
        until(() -> layout.getTruth().getTrain(stock) == null, "coupled again");
        assertPoint(Sensor.ACTIVE, point, "the loco is over it again");
        drive(true);
        until(() -> truth(t).getBlocks().equals(List.of(f)), "all of it in F");
        assertPoint(Sensor.INACTIVE, point, "gone");
    }

    /** A train that backs out over points goes the other way once they are changed. */
    @Test
    public void testBacksOutAndGoesTheOtherWay() throws JmriException {
        VirtualTrain t = place(Detection.entireTrain());
        drive(false);
        until(() -> truth(t).getBlocks().equals(List.of(a)), "backs out to A");
        points(Turnout.THROWN);
        drive(true);
        until(() -> truth(t).getFrontBlock() == loop, "and goes to the loop road");
    }

    private void assertPoint(int state, Sensor point, String why) {
        flush();
        assertEquals(state, point.getKnownState(), why);
    }

    /** From the platform forward to F, back by the loop road to A, and forward to the platform again. */
    private void runRound(VirtualTrain t) throws JmriException {
        drive(true);
        until(() -> truth(t).getBlocks().equals(List.of(f)), "clear of the points");
        points(Turnout.THROWN);
        drive(false);
        until(() -> truth(t).getBlocks().equals(List.of(a)), "by the loop road to A");
        points(Turnout.CLOSED);
        drive(true);
    }

    private void points(int state) throws JmriException {
        InstanceManager.turnoutManagerInstance().provideTurnout("IT1").setCommandedState(state);
        InstanceManager.turnoutManagerInstance().provideTurnout("IT2").setCommandedState(state);
        flush(); // the layout has been told
    }

    /** A loco of 100 mm with 200 mm of stock, its front 500 mm into the platform. */
    private VirtualTrain place(Detection detection) {
        VirtualTrain t = train("T", 3, detection);
        layout.place(t, platform, w, 500.0);
        return t;
    }

    private static VirtualTrain train(String name, int address, Detection detection) {
        return VirtualTrain.builder(name)
                .loco(SimulatedLoco.builder(new DccLocoAddress(address, false)).length(100).fullSpeed(126).build())
                .length(300.0).detection(detection).build();
    }

    private void drive(boolean forward) {
        throttle.setSpeed(new DccLocoAddress(3, false), 100, SpeedStepMode.NMRA_DCC_128, forward, layout.now());
    }

    /** Run for up to a minute, in steps, until something is so. */
    private void until(BooleanSupplier so, String what) {
        for (int i = 0; i < 1200 && !so.getAsBoolean(); i++) {
            layout.runFor(0.05);
        }
        assertTrue(so.getAsBoolean(), () -> what + ": " + layout.getTruth().getTrains().stream()
                .map(t -> t.getTrain().getName() + " " + Math.round(t.getFrontPositionMm()) + " mm into " + t.getFrontBlock()
                        .getDisplayName() + " " + t.getBlocks().size()).collect(java.util.stream.Collectors.joining(", ")));
    }

    private SimulationTruth.TrainTruth truth(VirtualTrain t) {
        return Objects.requireNonNull(layout.getTruth().getTrain(t), t.getName() + " placed");
    }

    private double front(VirtualTrain t) {
        SimulationTruth.TrainTruth at = truth(t);
        // along the line, from the start of the platform
        return at.getFrontPositionMm() + (at.getFrontBlock() == platform || at.getFrontBlock() == a ? 0.0
                : at.getFrontBlock() == e ? 600.0 : 750.0);
    }

    /** Check whether the platform's sensor, and F's, show occupied. */
    private void assertShown(boolean inPlatform, boolean inF) {
        flush();
        assertEquals(inPlatform ? Sensor.ACTIVE : Sensor.INACTIVE,
                Objects.requireNonNull(platform.getSensor()).getKnownState(), "platform");
        assertEquals(inF ? Sensor.ACTIVE : Sensor.INACTIVE, Objects.requireNonNull(f.getSensor()).getKnownState(), "F");
    }

    private void flush() {
        ThreadingUtil.runOnGUI(() -> { });
    }

    private static Block block(String name, double length) throws JmriException {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        b.setUserName(name);
        b.setLength((float) length);
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + name);
        s.setKnownState(Sensor.INACTIVE);
        b.setSensor(s.getSystemName());
        return b;
    }

    /** Points in a Block, set one way for the platform and the other for the loop road. */
    private void pointsTo(Block points, String turnout) {
        Turnout to = InstanceManager.turnoutManagerInstance().provideTurnout(turnout);
        for (Block road : List.of(platform, loop)) {
            Path p = new Path(road, 0, 0);
            p.addSetting(new BeanSetting(to, road == platform ? Turnout.CLOSED : Turnout.THROWN));
            points.addPath(p);
            road.addPath(new Path(points, 0, 0));
        }
    }

    private static void join(Block one, Block other) {
        one.addPath(new Path(other, 0, 0));
        other.addPath(new Path(one, 0, 0));
    }

    @BeforeEach
    public void setUp() throws JmriException {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initConnectionConfigManager();
        a = block("A", 450);
        w = block("W", 100);
        platform = block("Platform", 600);
        loop = block("Loop", 600);
        e = block("E", 150);
        f = block("F", 450);
        join(a, w);
        pointsTo(w, "IT1");
        pointsTo(e, "IT2");
        join(e, f);
        points(Turnout.CLOSED);
        layout = new SimulatedLayout(true);
        throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
    }

    @AfterEach
    public void tearDown() {
        layout.dispose();
        layout = null;
        throttle = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
