package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Section;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.implementation.DefaultSection;
import jmri.implementation.DefaultTransit;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

/**
 * The speeds Transit actions set: what is set on the throttle, and when a
 * speed is not set because Dispatcher, or the operator, has the train stopped
 * or stopping.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoTrainActionSpeedTest {

    private static final int SET = TransitSectionAction.SETCURRENTSPEED;
    private static final int RAMP = TransitSectionAction.RAMPTRAINSPEED;
    private static final int ESTOP = TransitSectionAction.ESTOP;

    private ActiveTrain at;
    private AutoActiveTrain aat;
    private AutoActiveTrain.AutoEngineer engineer;
    private DebugThrottle throttle;
    private TransitSection ts;

    private void setField(String name, Object value) throws ReflectiveOperationException {
        Field f = AutoActiveTrain.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(aat, value);
    }

    private TransitSectionAction action(int what, int data) {
        TransitSectionAction tsa = new TransitSectionAction(TransitSectionAction.ENTRY, what, 0, data, 0, "", "On");
        tsa.setTargetTransitSection(ts);
        return tsa;
    }

    /** Run an action, and return what the throttle is then set to. */
    private float after(int what, int percent) {
        aat.getAutoTrainAction().executeAction(action(what, percent));
        return throttle.getSpeedSetting();
    }

    /** Dispatcher tells the train to run at a speed. */
    private void running(float speed) {
        engineer.setToldToRun(true);
        engineer.setTargetSpeed(speed);
    }

    @ParameterizedTest(name = "action {0}")
    @ValueSource(ints = {SET, RAMP})
    public void testSpeedFactorIsAppliedOnce(int what) {
        engineer.setSpeedLimits(0.0f, 1.0f, 0.5f);
        aat.setSpeedFactor(0.5f);
        running(1.0f);
        assertEquals(0.2f, after(what, 40), 0.0001f, "40% x 0.5");
    }

    @ParameterizedTest(name = "action {0}")
    @ValueSource(ints = {SET, RAMP})
    public void testMaximumSpeedIsAppliedAfterTheSpeedFactor(int what) {
        engineer.setSpeedLimits(0.0f, 0.6f, 0.5f);
        aat.setSpeedFactor(0.5f);
        running(1.0f);
        assertEquals(0.5f, after(what, 100), 0.0001f, "100% x 0.5, under the maximum of 0.6");
        engineer.setSpeedLimits(0.0f, 0.3f, 0.5f);
        assertEquals(0.3f, after(what, 100), 0.0001f, "limited to the maximum of 0.3");
    }

    @ParameterizedTest(name = "action {0}")
    @ValueSource(ints = {SET, RAMP})
    public void testNoSpeedForATrainToldToStop(int what) {
        running(0.5f);
        assertEquals(0.3f, after(what, 30), 0.0001f, "told to run");
        engineer.setHalt(true);
        assertEquals(0.0f, after(what, 30), 0.0f, "told to stop");
        // told while it stands already, after an action has stopped it
        running(0.5f);
        assertEquals(0.0f, after(SET, 0), 0.0f, "stopped by an action");
        assertEquals(0.3f, after(what, 30), 0.0001f, "set going again by an action, as Dispatcher has it running");
        after(SET, 0);
        engineer.setToldToRun(false);
        assertEquals(0.0f, after(what, 30), 0.0f, "told to stop since");
    }

    @Test
    public void testNoSpeedForATrainNotYetToldToRun() {
        assertEquals(0.0f, after(SET, 30), 0.0f, "Dispatcher has not given it a speed yet");
    }

    @ParameterizedTest(name = "action {0}")
    @ValueSource(ints = {SET, RAMP})
    public void testOnItsWayToAStoppingSensorAnActionOnlySlowsIt(int what) throws Exception {
        running(0.3f);
        engineer.setToldToRun(false);
        setField("_stoppingBySensor", true);
        assertEquals(0.3f, after(what, 50), 0.0001f, "not faster");
        assertEquals(0.2f, after(what, 20), 0.0001f, "slower");
        // slowing over a distance: any other speed would undo that
        setField("_stoppingUsingSpeedProfile", true);
        assertEquals(0.2f, after(what, 10), 0.0001f, "left to its stop");
    }

    @ParameterizedTest(name = "status {0}")
    @ValueSource(ints = {ActiveTrain.STOPPED, ActiveTrain.PAUSED, ActiveTrain.READY})
    public void testNoSpeedForATrainThatIsNotRunning(int status) {
        running(0.5f);
        after(SET, 0);
        at.setStatus(status);
        assertEquals(0.0f, after(SET, 30), 0.0f, at.getStatusText());
    }

    @Test
    public void testAStopIsAlwaysMade() {
        running(0.5f);
        engineer.setToldToRun(false);
        assertEquals(0.0f, after(SET, 0), 0.0f, "speed 0");
        throttle.setSpeedSetting(0.5f);
        at.setStatus(ActiveTrain.STOPPED);
        assertEquals(-1.0f, after(ESTOP, 0), 0.0f, "emergency stop");
    }

    /**
     * A thread setting a standing train's speed for Dispatcher locks the
     * train, then its actions, for its start delay. An action has the actions
     * locked as it runs, on another thread: if it needed the train too, each
     * could wait for the other for ever.
     */
    @ParameterizedTest(name = "action {0}")
    @ValueSource(ints = {SET, RAMP, TransitSectionAction.PRESTARTRESUME})
    public void testAnActionDoesNotWaitForTheTrainsLock(int what) {
        running(0.5f);
        after(SET, 0);
        TransitSectionAction tsa = action(what, 30);
        tsa.setDataWhat1Float(0.3f);   // for the end of a start delay
        tsa.setDataWhat2Float(-1.0f);
        Thread acting = ThreadingUtil.newThread(() -> aat.getAutoTrainAction().executeAction(tsa), "Transit action");
        synchronized (aat) {
            acting.start();
            JUnitUtil.waitFor(() -> !acting.isAlive(), "action done while the train is locked");
        }
        assertEquals(0.3f, throttle.getSpeedSetting(), 0.0001f, "set going again");
    }

    /**
     * An action that needs the throttle and comes due before a train just
     * activated has one, as on entering the Section it starts in, is done when
     * it has. Later, with the train handed over to an operator, it is ignored.
     */
    @Test
    public void testActionsDueBeforeTheThrottleComes() throws Exception {
        setField("_autoEngineer", null);
        TransitSectionAction function = new TransitSectionAction(TransitSectionAction.ENTRY,
                TransitSectionAction.LOCOFUNCTION, 0, 5, 0, "", "On");
        ts.addAction(function);
        aat.getAutoTrainAction().addTransitSection(ts);
        assertFalse(throttle.getFunction(5), "no throttle yet");

        setField("_autoEngineer", engineer);
        aat.getAutoTrainAction().throttleReady();
        assertTrue(throttle.getFunction(5), "done once it has its throttle");

        setField("_autoEngineer", null);
        aat.getAutoTrainAction().executeAction(action(SET, 30));
        aat.getAutoTrainAction().executeAction(action(ESTOP, 0));
        setField("_autoEngineer", engineer);
        aat.getAutoTrainAction().throttleReady();
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0f, "ignored without a throttle, later");
    }

    @Test
    public void testMaximumSpeedSlowsAFasterTrain() throws Exception {
        running(0.8f);
        after(TransitSectionAction.SETMAXSPEED, 50);
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.0001f, "slowed to it at once");
        after(TransitSectionAction.SETMAXSPEED, 90);
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.0001f, "not sped up by a higher one");

        setField("_stoppingUsingSpeedProfile", true);
        after(TransitSectionAction.SETMAXSPEED, 30);
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.0001f, "slowing to a stop: left to that");
    }

    @Test
    public void testMaximumSpeedAllowsForTheSpeedFactor() {
        engineer.setSpeedLimits(0.0f, 1.0f, 0.5f);
        aat.setSpeedFactor(0.5f);
        running(0.8f);
        assertEquals(0.4f, throttle.getSpeedSetting(), 0.0001f, "0.8 x 0.5");
        after(TransitSectionAction.SETMAXSPEED, 50);
        assertEquals(0.4f, throttle.getSpeedSetting(), 0.0001f, "under it already");
        after(TransitSectionAction.SETMAXSPEED, 30);
        assertEquals(0.3f, throttle.getSpeedSetting(), 0.0001f, "slowed to it");
    }

    @BeforeEach
    public void setUp() throws ReflectiveOperationException {
        JUnitUtil.setUp();
        DispatcherFrame dispatcher = Mockito.mock(DispatcherFrame.class);
        Mockito.when(dispatcher.getScale()).thenReturn(jmri.ScaleManager.getScale("HO"));
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        throttle = new DebugThrottle(new DccLocoAddress(3, false), memo);
        throttle.setSpeedSetting(0.0f);

        at = new ActiveTrain(new DefaultTransit("TT1"), "Train", ActiveTrain.USER);
        aat = new AutoActiveTrain(at);
        at.setMode(ActiveTrain.AUTOMATIC);
        at.setStarted();
        at.setStatus(ActiveTrain.RUNNING);
        setField("_dispatcher", dispatcher);
        setField("_throttle", throttle);
        engineer = aat.new AutoEngineer(throttle, null);
        engineer.setSpeedLimits(0.0f, 1.0f, 1.0f);
        engineer.setRamping(AutoActiveTrain.RAMP_NONE, 1000, 100, 1);
        setField("_autoEngineer", engineer);
        ts = new TransitSection(new DefaultSection("TS1"), 1, Section.FORWARD);
    }

    @AfterEach
    public void tearDown() {
        engineer.abort();
        JUnitUtil.tearDown();
    }
}
