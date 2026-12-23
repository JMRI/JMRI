package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Sensor;
import jmri.Transit;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.implementation.DefaultSection;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests that a Section's actions are kept while its detection drops out with
 * the head of the train in it, and go once the train has left it; and that an
 * action for when the train stops waits until the train is seen in its
 * Section.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoActiveTrainSectionDropOutTest {

    private DispatcherFrame dispatcher;
    private Transit transit;
    private ActiveTrain at;
    private final List<AllocatedSection> sections = new ArrayList<>();
    private Sensor exitSensor;

    /** A train with only its Section tracking: no signals, no Block tracking. */
    private static class SectionTrackingTrain extends AutoActiveTrain {

        SectionTrackingTrain(ActiveTrain at) {
            super(at);
        }

        @Override
        protected synchronized void setupNewCurrentSignal(AllocatedSection as, boolean forceSpeedChange) {
            // no signals in this test
        }

        @Override
        protected void handleBlockStateChange(AllocatedSection as, Block b, int state) {
            // only the Sections' occupancy is tested
        }
    }

    private Block block(String name) {
        Block b = new Block("IB" + name, name);
        b.setState(Block.UNOCCUPIED);
        return b;
    }

    private Section section(String name, Block b) {
        Section s = new DefaultSection(name);
        s.addBlock(b);
        s.setState(Section.FORWARD);
        return s;
    }

    private AllocatedSection allocate(Section s, int seq, Section next, int nextSeq) {
        AllocatedSection as = new AllocatedSection(s, at, seq, next, nextSeq);
        at.addAllocatedSection(as);
        sections.add(as);
        return as;
    }

    private void waitForQueue() {
        JUnitUtil.waitFor(() -> at.isBlockStateChangeQueueIdle(), "Block changes handled");
    }

    /**
     * Two Sections, S1 then S2, each one Block; leaving S1 sets IS1 active.
     * The head is in S1, and S2 is the next Section.
     */
    private Block[] trainInS1() throws ReflectiveOperationException {
        Block b1 = block("B1");
        Block b2 = block("B2");
        Section s1 = section("S1", b1);
        Section s2 = section("S2", b2);
        TransitSection ts1 = new TransitSection(s1, 1, Section.FORWARD);
        ts1.addAction(new TransitSectionAction(TransitSectionAction.EXIT,
                TransitSectionAction.SETSENSORACTIVE, 0, 0, 0, "", "IS1"));
        transit.addTransitSection(ts1);
        transit.addTransitSection(new TransitSection(s2, 2, Section.FORWARD));

        SectionTrackingTrain aat = new SectionTrackingTrain(at);
        Field next = AutoActiveTrain.class.getDeclaredField("_nextSection");
        next.setAccessible(true);
        next.set(aat, s1);
        allocate(s1, 1, s2, 2);
        allocate(s2, 2, null, 0);

        b1.setState(Block.OCCUPIED);   // the head comes into S1
        waitForQueue();
        assertEquals(s1, aat.getCurrentAllocatedSection().getSection(), "head in S1");
        return new Block[]{b1, b2};
    }

    @Test
    public void testDropOutInTheHeadsSectionKeepsItsActions() throws ReflectiveOperationException {
        Block[] b = trainInS1();

        b[0].setState(Block.UNOCCUPIED);   // detection drops out
        waitForQueue();
        assertNotEquals(Sensor.ACTIVE, exitSensor.getKnownState(), "S1 not taken as left on a drop-out");

        b[0].setState(Block.OCCUPIED);     // seen again
        b[1].setState(Block.OCCUPIED);     // the head goes on into S2
        waitForQueue();
        assertNotEquals(Sensor.ACTIVE, exitSensor.getKnownState(), "S1 not left while its tail is in it");

        b[0].setState(Block.UNOCCUPIED);   // the tail leaves S1
        waitForQueue();
        assertEquals(Sensor.ACTIVE, exitSensor.getKnownState(), "S1 left as the tail clears it");
    }

    @Test
    public void testSectionLeftDuringADropOutIsLeftWhenSeenInTheNext() throws ReflectiveOperationException {
        Block[] b = trainInS1();

        b[0].setState(Block.UNOCCUPIED);   // detection drops out
        waitForQueue();
        assertNotEquals(Sensor.ACTIVE, exitSensor.getKnownState(), "S1 not taken as left on a drop-out");

        b[1].setState(Block.OCCUPIED);     // next seen in S2: it had left S1
        waitForQueue();
        assertEquals(Sensor.ACTIVE, exitSensor.getKnownState(), "S1 left once the train is seen in S2");
    }

    /** An action for when the train stops in S1, setting IS2, on a train already stopped. */
    private TransitSection stopActionOnStoppedTrain(Section s1) {
        AutoActiveTrain.AutoEngineer engineer = mock(AutoActiveTrain.AutoEngineer.class);
        when(engineer.isStopped()).thenReturn(true);
        AutoActiveTrain aat = mock(AutoActiveTrain.class);
        when(aat.getActiveTrain()).thenReturn(at);
        when(aat.getAutoEngineer()).thenReturn(engineer);
        AutoTrainAction action = new AutoTrainAction(aat);
        TransitSection ts1 = new TransitSection(s1, 1, Section.FORWARD);
        ts1.addAction(new TransitSectionAction(TransitSectionAction.TRAINSTOP,
                TransitSectionAction.SETSENSORACTIVE, 0, 0, 0, "", "IS2"));
        action.addTransitSection(ts1);
        return ts1;
    }

    @Test
    public void testStopActionWaitsUntilTheTrainIsSeen() throws InterruptedException {
        when(dispatcher.getHasOccupancyDetection()).thenReturn(true);
        Sensor stopSensor = InstanceManager.sensorManagerInstance().provideSensor("IS2");
        Block b1 = block("B1");
        Section s1 = section("S1", b1);   // shows unoccupied: the train's detection has dropped out

        TransitSection ts1 = stopActionOnStoppedTrain(s1);
        Thread.sleep(300);
        assertNotEquals(Sensor.ACTIVE, stopSensor.getKnownState(), "not run while the train can't be seen");

        b1.setState(Block.OCCUPIED);
        JUnitUtil.waitFor(() -> stopSensor.getKnownState() == Sensor.ACTIVE, "run once the train is seen");
        JUnitUtil.waitFor(() -> !ts1.getTransitSectionActionList().get(0).getWaitingThread().isAlive(),
                "waiting thread ended");
    }

    @Test
    public void testStopActionWithoutDetectionRunsAtOnce() {
        when(dispatcher.getHasOccupancyDetection()).thenReturn(false);
        Sensor stopSensor = InstanceManager.sensorManagerInstance().provideSensor("IS2");
        Section s1 = section("S1", block("B1"));

        stopActionOnStoppedTrain(s1);
        JUnitUtil.waitFor(() -> stopSensor.getKnownState() == Sensor.ACTIVE, "run with no detection to wait for");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        dispatcher = mock(DispatcherFrame.class);
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        transit = new jmri.implementation.DefaultTransit("TT1");
        at = new ActiveTrain(transit, "Train", ActiveTrain.USER);
        at.setDispatcher(dispatcher);
        exitSensor = InstanceManager.sensorManagerInstance().provideSensor("IS1");
    }

    @AfterEach
    public void tearDown() {
        waitForQueue();
        for (AllocatedSection as : sections) {
            as.dispose();
        }
        sections.clear();
        at.dispose();
        JUnitUtil.tearDown();
    }

}
