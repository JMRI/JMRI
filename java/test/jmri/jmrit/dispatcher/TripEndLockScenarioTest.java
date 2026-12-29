package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.SectionManager;
import jmri.Transit;
import jmri.TransitManager;
import jmri.TransitSectionAction;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A train ends its trip on the thread that handles its Block changes, holding
 * a lock of the train, just as the layout thread (Swing thread) comes to need
 * that lock. If ending the trip then waited for the layout thread, neither
 * could go on, and JMRI would stand still for good. Each test puts the two
 * threads in those places. Run on the simulated loop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class TripEndLockScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;

    // the thread that ends the trip, once the layout thread waits for its lock
    private volatile Thread tripEnder = null;
    private Thread layoutThread;
    private final CountDownLatch layoutThreadHadLock = new CountDownLatch(1);

    /**
     * Called holding a lock: have the layout thread wait for it, and return
     * once it does. It may be waiting already, to run the train's stop tasks.
     */
    private void haveLayoutThreadWaitFor(Object lock) {
        ThreadingUtil.runOnLayoutEventually(() -> {
            synchronized (lock) {
                layoutThreadHadLock.countDown();
            }
        });
        if (JUnitUtil.waitFor(() -> isWaitingFor(layoutThread, lock))) {
            tripEnder = Thread.currentThread();
        }
    }

    private static boolean isWaitingFor(Thread t, Object lock) {
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(t.getId());
        if (info == null || info.getThreadState() != Thread.State.BLOCKED) {
            return false;
        }
        LockInfo waitedFor = info.getLockInfo();
        return waitedFor != null && waitedFor.getIdentityHashCode() == System.identityHashCode(lock);
    }

    /**
     * As the train's status becomes Done, on the thread that handles its Block
     * changes, have the layout thread wait for the train's lock.
     */
    private void meetAsTripEnds(ActiveTrain at) {
        AtomicBoolean first = new AtomicBoolean(true);
        at.addPropertyChangeListener(ActiveTrain.PROPERTY_STATUS, e -> {
            if (at.getStatus() == ActiveTrain.DONE && !ThreadingUtil.isLayoutThread()
                    && Thread.holdsLock(at.getAutoActiveTrain()) && first.getAndSet(false)) {
                haveLayoutThreadWaitFor(at.getAutoActiveTrain());
            }
        });
    }

    /** The layout thread, waiting for the train's lock as its trip ends, soon has it. */
    private void assertLayoutThreadGoesOn() throws InterruptedException {
        s.waitFor(() -> tripEnder != null, "trip ends with the layout thread waiting for the train");
        boolean goesOn = layoutThreadHadLock.await(10, TimeUnit.SECONDS);
        if (!goesOn) {
            // part the two threads, or every test after this one would stand still too
            tripEnder.interrupt();
            layoutThreadHadLock.await(10, TimeUnit.SECONDS);
        }
        assertTrue(goesOn, "the layout thread and the end of the trip don't wait for each other");
    }

    private Block front() {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    private static Set<NamedBean> transitsAndSections() {
        Set<NamedBean> all = new HashSet<>(InstanceManager.getDefault(TransitManager.class).getNamedBeanSet());
        all.addAll(InstanceManager.getDefault(SectionManager.class).getNamedBeanSet());
        return all;
    }

    /**
     * An Ad Hoc Transit: Dispatcher makes a Transit and its Sections between
     * two Blocks by way of a third, runs the train over it with No Signals,
     * and takes them away again as the train ends its trip.
     */
    @Test
    public void testAdHocTransit() throws Exception {
        InstanceManager.getDefault(LayoutBlockManager.class).enableAdvancedRouting(true);
        train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 650);
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALMAST);
        TrainInfo info = s.trainInfo(s.transit("Not used", s.section("Main", "West", "Main"),
                s.section("East", "Main|Loop", "East")), DIESEL, 300, "Line2", "Line4");
        Set<NamedBean> before = transitsAndSections();
        info.setDynamicTransit(true);
        info.setViaBlockName("Line3");
        info.setTerminateWhenDone(true);
        s.waitFor(() -> InstanceManager.getDefault(LayoutBlockManager.class).routingStablised(), "routes worked out");
        ActiveTrain at = s.run(info);
        meetAsTripEnds(at);
        assertEquals(DispatcherFrame.SECTIONSALLOCATED, at.getSignalType(), "runs with No Signals");
        s.waitFor(() -> front() == s.block("Line4"), "through Line3 to Line4");

        assertLayoutThreadGoesOn();
        s.waitFor(() -> s.dispatcher().getActiveTrainsList().isEmpty(), "terminated");
        s.waitFor(() -> transitsAndSections().equals(before), "its Transit and Sections taken away");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stands");
        assertEquals(s.block("Line4"), front(), "in Line4");
    }

    /** Load a train with Auto Allocate off, and allocate its Sections, Line2 and Line3, by hand. */
    private ActiveTrain runAllocatedByHand(boolean terminateWhenDone) throws Exception {
        Transit t = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"));
        train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 650);
        s.dispatcher().setAutoAllocate(false);
        s.dispatcher().setAutoRelease(false);
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line2", "Line3");
        info.setTerminateWhenDone(terminateWhenDone);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getAutoActiveTrain().getAutoEngineer() != null, "has its throttle");
        meetAsTripEnds(at);
        ThreadingUtil.runOnGUI(() -> {
            for (int i = 0; i < 2; i++) {
                s.dispatcher().activeTrainsTableModel.setValueAt(null, 0,
                        DispatcherFrame.ActiveTrainsTableModel.ALLOCATEBUTTON_COLUMN);
            }
        });
        return at;
    }

    /**
     * With Auto Allocate off, the Sections a train has are released as its trip
     * ends: all of them if it is terminated then, or else those it has left.
     */
    @ParameterizedTest(name = "Terminate when Done: {0}")
    @ValueSource(booleans = {true, false})
    public void testAutoAllocateOff(boolean terminateWhenDone) throws Exception {
        ActiveTrain at = runAllocatedByHand(terminateWhenDone);

        assertLayoutThreadGoesOn();
        s.waitFor(() -> s.dispatcher().getAllocatedSectionsList().size() == (terminateWhenDone ? 0 : 1),
                "Sections released");
        assertEquals(terminateWhenDone, s.dispatcher().getActiveTrainsList().isEmpty(), "terminated");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stands");
        assertEquals(s.block("Line3"), front(), "in Line3");
        assertEquals(ActiveTrain.DONE, at.getStatus(), "status");
    }

    /**
     * The same for a Terminate Train action, which is run holding the lock of
     * the train's actions.
     */
    @Test
    public void testTerminateTrainAction() throws Exception {
        ActiveTrain at = runAllocatedByHand(false);
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0.0, "under way");
        AutoTrainAction actions = at.getAutoActiveTrain().getAutoTrainAction();
        TransitSectionAction terminate = new TransitSectionAction(TransitSectionAction.BLOCKENTRY,
                TransitSectionAction.TERMINATETRAIN);
        terminate.setTargetTransitSection(at.getTransit().getTransitSectionList().get(1));
        Thread blockChange = new Thread(() -> {
            synchronized (actions) {
                haveLayoutThreadWaitFor(actions);
                actions.executeAction(terminate);
            }
        }, "Block change stand-in");
        blockChange.start();

        assertLayoutThreadGoesOn();
        blockChange.join(10000);
        s.waitFor(() -> s.dispatcher().getActiveTrainsList().isEmpty(), "terminated");
        s.waitFor(() -> s.dispatcher().getAllocatedSectionsList().isEmpty(), "Sections released");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stands");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        layoutThread = ThreadingUtil.runOnGUIwithReturn(Thread::currentThread);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
