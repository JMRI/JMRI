package jmri;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.ResourceBundle;

import jmri.implementation.DefaultClockControl;
import jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.time.EventRecorder;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Behavior every Timebase shares with SimpleTimebase; each subclass runs it against one implementation. */
public abstract class TimebaseBehaviorTestBase {

    protected InternalSystemConnectionMemo memo = null;
    protected Timebase clock = null;
    protected RecordingClockControl hardware = null;

    protected abstract Timebase createTimebase(InternalSystemConnectionMemo memo);

    // stands in for a hardware clock and records what the Timebase tells it
    protected static class RecordingClockControl extends DefaultClockControl {

        public final List<String> calls = Collections.synchronizedList(new ArrayList<>());

        @Override
        public String getHardwareClockName() {
            return "Recording";
        }

        @Override
        public void setRate(double newRate) {
            calls.add("setRate " + newRate);
        }

        @Override
        public void setTime(Date now) {
            calls.add("setTime");
        }

        @Override
        public void startHardwareClock(Date now) {
            calls.add("start");
        }

        @Override
        public void stopHardwareClock() {
            calls.add("stop");
        }

        @Override
        public void initializeHardwareClock(double rate, Date now, boolean getTime) {
            calls.add("initialize");
        }
    }

    // a fixed date, so the tests don't depend on today's date
    protected static Date at(int hour, int minute) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(1957, Calendar.JUNE, 14, hour, minute, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTime();
    }

    protected Memory memory(String suffix) {
        return InstanceManager.getDefault(MemoryManager.class).getMemory(memo.getSystemPrefix() + "M" + suffix);
    }

    protected Sensor clockRunningSensor() {
        return InstanceManager.getDefault(SensorManager.class).getSensor(memo.getSystemPrefix() + "SCLOCKRUNNING");
    }

    // JMRI keeps the time and sync is on, so changes go to the hardware clock; then forget what setup sent
    protected void syncWithHardware() {
        clock.setInternalMaster(true, false);
        clock.setSynchronize(true, false);
        hardware.calls.clear();
    }

    // the ISCLOCKRUNNING sensor starts out active, so a new clock has to be running
    @Test
    public void testNewClockIsRunning() {
        assertTrue(clock.getRun());
    }

    @Test
    public void testStopAndStart() {
        clock.setRun(true); // make sure it's running, so the stop below is a real change
        clock.setRun(false);
        assertFalse(clock.getRun(), "stopped");
        clock.setRun(true);
        assertTrue(clock.getRun(), "running again");
    }

    @Test
    public void testSetTimeWhileStopped() {
        clock.setRun(false); // prevent clock ticking during test
        clock.setTime(at(6, 0));
        assertEquals(at(6, 0), clock.getTime(), "stopped clock keeps the time it was set to");
    }

    @Test
    public void testSetTimeWhileRunningDoesNotJump() throws TimebaseRateException {
        clock.setRun(true);
        clock.userSetRate(60.0);
        JUnitUtil.waitFor(2000); // without the fix, the next tick would add these 2 seconds times 60
        clock.setTime(at(6, 0));
        JUnitUtil.waitFor(() -> clock.getTime().after(at(6, 0)), "clock moved on");
        assertTrue(clock.getTime().before(at(6, 1)), "no jump after setting the time: " + clock.getTime());
    }

    @Test
    public void testRateChangeDoesNotJump() throws TimebaseRateException {
        clock.setRun(true);
        clock.setTime(at(6, 0));
        JUnitUtil.waitFor(2000); // without the fix, the new rate would apply to these 2 seconds too
        clock.userSetRate(60.0);
        Date changed = clock.getTime();
        // the clock is already past 6:00, so wait for a tick at the new rate
        JUnitUtil.waitFor(() -> clock.getTime().after(changed), "clock moved on");
        assertTrue(clock.getTime().before(at(6, 1)), "no jump after changing the rate: " + clock.getTime());
    }

    @Test
    public void testRestartDoesNotJump() throws TimebaseRateException {
        clock.setRun(true);
        clock.userSetRate(60.0);
        clock.setTime(at(6, 0));
        clock.setRun(false);
        JUnitUtil.waitFor(2000); // without the fix, the restart would count these 2 seconds times 60
        clock.setRun(true);
        JUnitUtil.waitFor(() -> clock.getTime().after(at(6, 0)), "clock moved on");
        assertTrue(clock.getTime().before(at(6, 1)), "no jump after a restart: " + clock.getTime());
    }

    @Test
    public void testUserSetRate() throws TimebaseRateException {
        clock.userSetRate(4.0);
        assertEquals(4.0, clock.userGetRate(), 0.0001);
    }

    @Test
    public void testRateOutOfRangeThrows() {
        // SimpleTimebase allows rates up to 100
        assertThrows(TimebaseRateException.class, () -> clock.userSetRate(1000.0));
        JUnitAppender.suppressErrorMessageStartsWith("rate of");
    }

    // the new clocks fire some events from a timer thread, so these tests wait for them

    @Test
    public void testRateEvent() throws TimebaseRateException {
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, recorder);
        clock.userSetRate(4.0);
        JUnitUtil.waitFor(() -> recorder.names.contains(Timebase.PROPERTY_CHANGE_RATE), "rate event");
    }

    @Test
    public void testUserSetRateFiresOneRateEvent() throws TimebaseRateException {
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, recorder);
        clock.userSetRate(4.0);
        assertEquals(1, recorder.names.size(), "rate events: " + recorder.names);
    }

    @Test
    public void testHardwareMasterRateUpdateFiresNoRateEvent() throws TimebaseRateException {
        // connections such as NCE call setRate to follow a hardware master; SimpleTimebase keeps that quiet
        clock.setInternalMaster(false, false);
        clock.initializeHardwareClock(); // a hardware master only adjusts the rate after startup
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, recorder);
        clock.setRate(4.0);
        assertFalse(recorder.names.contains(Timebase.PROPERTY_CHANGE_RATE), "no rate event");
        assertEquals(1.0, memory("RATEFACTOR").getValue(), "rate memory unchanged");
    }

    @Test
    public void testUserSetRateFiresEvenIfAdjustedRateMatches() throws TimebaseRateException {
        clock.setInternalMaster(false, false);
        clock.initializeHardwareClock(); // a hardware master only adjusts the rate after startup
        clock.setRate(2.0);
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, recorder);
        clock.userSetRate(2.0);
        assertEquals(1, recorder.names.size(), "rate events: " + recorder.names);
        assertEquals(2.0, memory("RATEFACTOR").getValue(), "rate memory");
    }

    @Test
    public void testSwitchToInternalMasterClearsAdjustedRate() throws TimebaseRateException {
        clock.setInternalMaster(false, false);
        clock.initializeHardwareClock(); // a hardware master only adjusts the rate after startup
        clock.setRate(1.03);
        clock.setInternalMaster(true, false);
        assertEquals(1.0, clock.getRate(), "rate");
    }

    @Test
    public void testRunEvent() {
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RUN, recorder);
        clock.setRun(false);
        JUnitUtil.waitFor(() -> recorder.names.contains(Timebase.PROPERTY_CHANGE_RUN), "run event");
    }

    @Test
    public void testMinutesEventOnSetTime() {
        clock.setRun(false); // prevent clock ticking during test
        clock.setTime(at(6, 0));
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_MINUTES, recorder);
        clock.setTime(at(6, 5));
        JUnitUtil.waitFor(() -> recorder.names.contains(Timebase.PROPERTY_CHANGE_MINUTES), "minutes event");
    }

    @Test
    public void testTimeEventOnSetTime() {
        clock.setRun(false); // prevent clock ticking during test
        clock.setTime(at(6, 0));
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_TIME, recorder);
        clock.setTime(at(6, 5));
        JUnitUtil.waitFor(() -> recorder.names.contains(Timebase.PROPERTY_CHANGE_TIME), "time event");
    }

    @Test
    public void testMinuteChangeListenerOnSetTime() {
        clock.setRun(false); // prevent clock ticking during test
        clock.setTime(at(6, 0));
        EventRecorder recorder = new EventRecorder();
        clock.addMinuteChangeListener(recorder);
        clock.setTime(at(6, 5));
        JUnitUtil.waitFor(() -> !recorder.names.isEmpty(), "minute change listener called");
    }

    @Test
    public void testRateMemoryFollowsRate() throws TimebaseRateException {
        clock.userSetRate(4.0);
        assertEquals(4.0, memory("RATEFACTOR").getValue());
    }

    @Test
    public void testTimeMemoryFollowsTime() {
        clock.setRun(false); // prevent clock ticking during test
        clock.setTime(at(6, 5));
        // same pattern the clock uses, so this works in any locale
        String pattern = ResourceBundle.getBundle("jmri.jmrit.simpleclock.SimpleClockBundle").getString("TimeStorageFormat");
        String expected = new SimpleDateFormat(pattern).format(at(6, 5));
        JUnitUtil.waitFor(() -> expected.equals(memory("CURRENTTIME").getValue()), "time memory shows " + expected);
    }

    @Test
    public void testSetRunUpdatesSensor() {
        clock.setRun(false);
        assertEquals(Sensor.INACTIVE, clockRunningSensor().getKnownState(), "sensor off when stopped");
        clock.setRun(true);
        assertEquals(Sensor.ACTIVE, clockRunningSensor().getKnownState(), "sensor on when running");
    }

    @Test
    public void testSensorStopsClock() throws JmriException {
        clock.setRun(true);
        clockRunningSensor().setKnownState(Sensor.INACTIVE);
        assertFalse(clock.getRun());
    }

    @Test
    public void testSensorRestartsClock() throws JmriException {
        clockRunningSensor().setKnownState(Sensor.INACTIVE);
        clockRunningSensor().setKnownState(Sensor.ACTIVE);
        assertTrue(clock.getRun());
    }

    @Test
    public void testHardwareToldRate() throws TimebaseRateException {
        syncWithHardware();
        clock.userSetRate(4.0);
        assertTrue(hardware.calls.contains("setRate 4.0"), "calls: " + hardware.calls);
    }

    @Test
    public void testHardwareToldTime() {
        syncWithHardware();
        // userSetTime is what the Setup Fast Clock window calls
        clock.userSetTime(at(6, 0));
        assertTrue(hardware.calls.contains("setTime"), "calls: " + hardware.calls);
    }

    @Test
    public void testHardwareToldStop() {
        clock.setRun(true);
        syncWithHardware();
        clock.setRun(false);
        assertTrue(hardware.calls.contains("stop"), "calls: " + hardware.calls);
    }

    @Test
    public void testHardwareToldStart() {
        clock.setRun(false);
        syncWithHardware();
        clock.setRun(true);
        assertTrue(hardware.calls.contains("start"), "calls: " + hardware.calls);
    }

    // an old panel file loads into whichever Timebase is the default
    @Test
    public void testLoadOldTimebaseElement() {
        Element element = new Element("timebase");
        element.setAttribute("class", "jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml");
        element.setAttribute("time", at(6, 0).toString());
        element.setAttribute("rate", "5.0");
        element.setAttribute("startrate", "5.0");
        element.setAttribute("master", "yes");
        element.setAttribute("sync", "yes");
        element.setAttribute("correct", "no");
        element.setAttribute("display", "yes");
        element.setAttribute("startstopped", "yes");
        element.setAttribute("startrunning", "no");
        element.setAttribute("startsettime", "yes");
        element.setAttribute("startclockoption", "0"); // any other value opens a clock window
        element.setAttribute("showbutton", "yes");
        element.setAttribute("startsetrate", "yes");

        clock.setRun(true); // so "stopped" below shows the element stopped it
        assertTrue(new SimpleTimebaseXml().load(element, null), "loaded");

        assertEquals(5.0, clock.userGetRate(), 0.0001, "rate");
        assertEquals(5.0, clock.getStartRate(), 0.0001, "start rate");
        assertFalse(clock.getRun(), "stopped");
        assertTrue(clock.getSynchronize(), "sync");
        assertTrue(clock.use12HourDisplay(), "12 hour display");
        assertEquals(Timebase.ClockInitialRunState.DO_STOP, clock.getClockInitialRunState(), "start stopped");
        assertTrue(clock.getStartSetTime(), "set time at start");
        assertEquals(at(6, 0), clock.getStartTime(), "start time");
        assertEquals(Timebase.NONE, clock.getStartClockOption(), "start clock option");
        assertTrue(clock.getShowStopButton(), "show stop button");
        assertTrue(clock.getSetRateAtStart(), "set rate at start");
    }

    @Test
    public void testLoadOldTimebaseWithoutSetRateKeepsRate() {
        // "Set Fast Clock Rate to" unchecked in Setup Fast Clock
        Element element = new Element("timebase");
        element.setAttribute("class", "jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml");
        element.setAttribute("time", at(6, 0).toString());
        element.setAttribute("rate", "5.0");
        element.setAttribute("startrate", "5.0");
        element.setAttribute("startsetrate", "no");
        assertTrue(new SimpleTimebaseXml().load(element, null), "loaded");
        assertEquals(1.0, clock.userGetRate(), 0.0001, "rate");
        assertEquals(5.0, clock.getStartRate(), 0.0001, "start rate");
        assertFalse(clock.getSetRateAtStart(), "set rate at start");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initMemoryManager();
        JUnitUtil.initTimeProviderManager();
        memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        hardware = new RecordingClockControl();
        InstanceManager.setDefault(ClockControl.class, hardware);
        clock = createTimebase(memo);
        InstanceManager.setDefault(Timebase.class, clock);
    }

    @AfterEach
    public void tearDown() {
        if (clock != null) {
            clock.dispose();
        }
        clock = null;
        hardware = null;
        memo = null;
        JUnitUtil.tearDown();
    }

}
