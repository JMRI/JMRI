package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.Section;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.implementation.DefaultSection;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.mockito.Mockito;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class AutoTrainActionTest {

    @Test
    public void testCTor() {

        DispatcherFrame df = Mockito.mock(DispatcherFrame.class);
        InstanceManager.setDefault(DispatcherFrame.class,df);

        jmri.Transit transit = new jmri.implementation.DefaultTransit("TT1");
        ActiveTrain at = new ActiveTrain(transit,"Train",ActiveTrain.USER);
        AutoActiveTrain aat = new AutoActiveTrain(at);
        AutoTrainAction t = new AutoTrainAction(aat);
        Assertions.assertNotNull(t, "exists");
    }

    private AutoTrainAction newAction() {
        DispatcherFrame df = Mockito.mock(DispatcherFrame.class);
        InstanceManager.setDefault(DispatcherFrame.class, df);
        jmri.Transit transit = new jmri.implementation.DefaultTransit("TT1");
        ActiveTrain at = new ActiveTrain(transit, "Train", ActiveTrain.USER);
        return new AutoActiveTrain(at).getAutoTrainAction();
    }

    // A Section entry action that sets sensor IS1 active after a delay.
    private TransitSection sectionWithDelayedSensorSet(int delay) {
        Section section = new DefaultSection("TS1");
        TransitSection ts = new TransitSection(section, 1, Section.FORWARD);
        ts.addAction(new TransitSectionAction(TransitSectionAction.ENTRY,
                TransitSectionAction.SETSENSORACTIVE, delay, 0, 0, "", "IS1"));
        return ts;
    }

    @Test
    public void testDelayedActionRunsOnLayoutThread() {
        Sensor sensor = InstanceManager.sensorManagerInstance().provideSensor("IS1");
        List<Boolean> setOnLayoutThread = Collections.synchronizedList(new ArrayList<>());
        sensor.addPropertyChangeListener("KnownState",
                e -> setOnLayoutThread.add(ThreadingUtil.isLayoutThread()));

        newAction().addTransitSection(sectionWithDelayedSensorSet(20));

        // A sensor stores its new state before it tells its listeners, so wait for the listener
        // to hear of the change, then let the layout thread finish handling it, before looking.
        JUnitUtil.waitFor(() -> sensor.getKnownState() == Sensor.ACTIVE && !setOnLayoutThread.isEmpty(),
                "sensor set by the action");
        ThreadingUtil.runOnLayout(() -> { });
        Assertions.assertEquals(List.of(true), setOnLayoutThread,
                "the delayed action set the sensor on the layout thread");
    }

    // Each delay is counted down by a thread of its own, and threads given the same delay wake in any order.
    @Test
    public void testActionsWithTheSameDelayRunInTheOrderListed() {
        TransitSection ts = new TransitSection(new DefaultSection("TS1"), 1, Section.FORWARD);
        List<String> listed = new ArrayList<>();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());
        for (int i = 1; i <= 20; i++) {
            Sensor sensor = InstanceManager.sensorManagerInstance().provideSensor("IS" + i);
            sensor.addPropertyChangeListener("KnownState", e -> ran.add(sensor.getSystemName()));
            listed.add(sensor.getSystemName());
            ts.addAction(new TransitSectionAction(TransitSectionAction.ENTRY,
                    TransitSectionAction.SETSENSORACTIVE, 50, 0, 0, "", sensor.getSystemName()));
        }

        newAction().addTransitSection(ts);

        JUnitUtil.waitFor(() -> ran.size() >= listed.size(), "all the actions run");
        Assertions.assertEquals(listed, new ArrayList<>(ran), "in the order the Transit lists them");
    }

    @Test
    public void testActionClearedWhileWaitingToContinueDoesNotRun() throws InterruptedException {
        Sensor sensor = InstanceManager.sensorManagerInstance().provideSensor("IS1");
        AutoTrainAction action = newAction();

        // Hold the layout thread until the delay is over and the action has been cleared,
        // as when the train is terminated while the layout thread is busy.
        CountDownLatch layoutBusy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ThreadingUtil.runOnLayoutEventually(() -> {
            layoutBusy.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Assertions.assertTrue(layoutBusy.await(10, TimeUnit.SECONDS));

        TransitSection ts = sectionWithDelayedSensorSet(20);
        action.addTransitSection(ts);
        Thread waiting = ts.getTransitSectionActionList().get(0).getWaitingThread();
        Assertions.assertNotNull(waiting, "the action waits on a thread of its own");
        JUnitUtil.waitFor(() -> !waiting.isAlive(), "the delay is over");
        action.clearRemainingActions();
        release.countDown();

        ThreadingUtil.runOnLayout(() -> { }); // let anything queued behind the hold run
        Assertions.assertNotEquals(Sensor.ACTIVE, sensor.getKnownState(),
                "an action cleared before it continued is not run");
    }

    // A pre-start action with no delay runs at once and removes itself from the train's
    // list of actions while isDelayedStart is still walking that list.
    // An action that sets sensor IS1 active when sensor IS2 goes active, or when it goes inactive.
    private TransitSection sectionWithSensorAction(boolean whenActive) {
        TransitSection ts = new TransitSection(new DefaultSection("TS1"), 1, Section.FORWARD);
        ts.addAction(new TransitSectionAction(
                whenActive ? TransitSectionAction.SENSORACTIVE : TransitSectionAction.SENSORINACTIVE,
                TransitSectionAction.SETSENSORACTIVE, 0, 0, 0, "IS2", "IS1"));
        return ts;
    }

    /**
     * An action for a sensor's state, waiting because that state wasn't known
     * as the train entered the Section, doesn't run when the sensor comes to
     * its other state. It waits on, and runs at its own.
     */
    @ParameterizedTest(name = "from UNKNOWN: {0}, action for ACTIVE: {1}")
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    public void testSensorActionRunsOnlyAtItsState(boolean unknown, boolean whenActive) throws JmriException {
        Sensor trigger = InstanceManager.sensorManagerInstance().provideSensor("IS2");
        trigger.setKnownState(unknown ? Sensor.UNKNOWN : Sensor.INCONSISTENT);
        Sensor run = InstanceManager.sensorManagerInstance().provideSensor("IS1");
        run.setKnownState(Sensor.INACTIVE);

        newAction().addTransitSection(sectionWithSensorAction(whenActive));
        Assertions.assertEquals(Sensor.INACTIVE, run.getKnownState(), "waits for the sensor");
        trigger.setKnownState(whenActive ? Sensor.INACTIVE : Sensor.ACTIVE);
        Assertions.assertEquals(Sensor.INACTIVE, run.getKnownState(), "not run at the other state");
        trigger.setKnownState(whenActive ? Sensor.ACTIVE : Sensor.INACTIVE);
        Assertions.assertEquals(Sensor.ACTIVE, run.getKnownState(), "run at its state");
    }

    /**
     * A train that leaves a Section with an action still waiting for a sensor
     * stops listening to the sensor.
     */
    @Test
    public void testLeavingTheSectionStopsListeningToTheSensor() throws JmriException {
        Sensor trigger = InstanceManager.sensorManagerInstance().provideSensor("IS2");
        trigger.setKnownState(Sensor.INACTIVE);
        int listeners = trigger.getNumPropertyChangeListeners();
        TransitSection ts = sectionWithSensorAction(true);
        AutoTrainAction action = newAction();

        action.addTransitSection(ts);
        Assertions.assertEquals(listeners + 1, trigger.getNumPropertyChangeListeners(), "listens");
        action.removeTransitSection(ts);
        Assertions.assertEquals(listeners, trigger.getNumPropertyChangeListeners(), "no longer listens");
    }

    @Test
    public void testPrestartActionsWithNoDelay() {
        DispatcherFrame df = Mockito.mock(DispatcherFrame.class);
        InstanceManager.setDefault(DispatcherFrame.class, df);
        ActiveTrain at = new ActiveTrain(new jmri.implementation.DefaultTransit("TT1"), "Train", ActiveTrain.USER);

        Section section = new DefaultSection("TS1");
        AllocatedSection as = Mockito.mock(AllocatedSection.class);
        Mockito.when(as.getSection()).thenReturn(section);
        AutoActiveTrain.AutoEngineer engineer = Mockito.mock(AutoActiveTrain.AutoEngineer.class);
        AutoActiveTrain aat = Mockito.mock(AutoActiveTrain.class);
        Mockito.when(aat.getActiveTrain()).thenReturn(at);
        Mockito.when(aat.getCurrentAllocatedSection()).thenReturn(as);
        Mockito.when(aat.getAutoEngineer()).thenReturn(engineer);
        AutoTrainAction action = new AutoTrainAction(aat);

        TransitSection ts = new TransitSection(section, 1, Section.FORWARD);
        ts.addAction(new TransitSectionAction(TransitSectionAction.PRESTARTDELAY,
                TransitSectionAction.PRESTARTRESUME, 10000, 0, 0, "", ""));
        ts.addAction(new TransitSectionAction(TransitSectionAction.PRESTARTACTION,
                TransitSectionAction.LOCOFUNCTION, 0, 1, 0, "", "On"));
        ts.addAction(new TransitSectionAction(TransitSectionAction.PRESTARTACTION,
                TransitSectionAction.LOCOFUNCTION, 0, 2, 0, "", "On"));
        ts.addAction(new TransitSectionAction(TransitSectionAction.PRESTARTACTION,
                TransitSectionAction.LOCOFUNCTION, 0, 3, 0, "", "On"));
        action.addTransitSection(ts);

        try {
            Assertions.assertTrue(action.isDelayedStart(-1.0f, 0.5f), "the start is held for the pre-start delay");
            Mockito.verify(engineer).setFunction(1, true);
            Mockito.verify(engineer).setFunction(2, true);
            Mockito.verify(engineer).setFunction(3, true);
        } finally {
            action.clearRemainingActions(); // ends the pre-start delay's thread
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(AutoTrainActionTest.class);

}
