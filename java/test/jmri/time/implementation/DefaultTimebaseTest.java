package jmri.time.implementation;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import jmri.ConfigureManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.Timebase;
import jmri.TimebaseBehaviorTestBase;
import jmri.TimebaseRateException;
import jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.managers.DefaultInstanceInitializer;
import jmri.time.EventRecorder;
import jmri.time.RateSetter;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the shared Timebase behavior tests against DefaultTimebase, plus a few of its own. */
public class DefaultTimebaseTest extends TimebaseBehaviorTestBase {

    @Override
    protected Timebase createTimebase(InternalSystemConnectionMemo memo) {
        return new DefaultTimebase(memo);
    }

    // the computer clock can't change its rate or stop
    private void useComputerClock() {
        InstanceManager.getDefault(TimeProviderManager.class).getMainTimeProviderHandler().setUsePrimaryTimeProvider(false);
    }

    @Test
    public void testComputerClockRateChangeThrows() {
        useComputerClock();
        assertThrows(TimebaseRateException.class, () -> clock.userSetRate(2.0));
    }

    @Test
    public void testComputerClockSetRunThrows() {
        useComputerClock();
        assertThrows(IllegalStateException.class, () -> clock.setRun(false));
        assertTrue(clock.getRun(), "still running");
    }

    @Test
    public void testComputerClockSetTimeThrowsAndSkipsHardware() {
        useComputerClock();
        syncWithHardware();
        assertThrows(IllegalStateException.class, () -> clock.setTime(at(6, 0)));
        assertTrue(hardware.calls.isEmpty(), "hardware not sent a time the clock didn't take: " + hardware.calls);
    }

    @Test
    public void testComputerClockSensorGoesBackToRunning() throws JmriException {
        useComputerClock();
        Sensor sensor = clockRunningSensor();
        sensor.setKnownState(Sensor.INACTIVE);
        JUnitAppender.assertWarnMessageStartingWith("Clock running sensor ignored since the clock jmri.time.implementation.SystemDateTime cannot start or stop: IUSystemClock can't start or stop now");
        JUnitUtil.waitFor(() -> sensor.getKnownState() == Sensor.ACTIVE, "sensor back to match the running clock");
    }

    @Test
    public void testComputerClockLoadsOldFileSettings() {
        useComputerClock();
        Element element = new Element("timebase");
        element.setAttribute("class", "jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml");
        element.setAttribute("time", "Mon Dec 22 06:00:00 UTC 2025");
        element.setAttribute("startsettime", "yes");
        element.setAttribute("startstopped", "yes");
        assertTrue(new SimpleTimebaseXml().load(element, null), "loaded");
        JUnitAppender.assertWarnMessageStartingWith("Stored run state not applied to clock jmri.time.implementation.DefaultTimebase: IUSystemClock can't start or stop now");
        JUnitAppender.assertWarnMessageStartingWith("Stored time not applied to clock jmri.time.implementation.DefaultTimebase: IUSystemClock can't set its time now");
        assertEquals(Timebase.ClockInitialRunState.DO_STOP, clock.getClockInitialRunState(), "rest of the settings still load");
    }

    @Test
    public void testComputerClockRunWhileRunningIsQuiet() {
        useComputerClock();
        clock.setRun(true); // no change, so nothing is refused
        assertTrue(clock.getRun());
    }

    @Test
    public void testDisposeRemovesSensorListener() {
        Sensor sensor = clockRunningSensor();
        int before = sensor.getNumPropertyChangeListeners();
        clock.dispose();
        assertEquals(before - 1, sensor.getNumPropertyChangeListeners(), "sensor listener removed");
        clock = null; // already disposed
    }

    @Test
    public void testSameStartTimeFiresNoConfigEvent() {
        clock.setStartSetTime(true, at(6, 0));
        List<String> events = new ArrayList<>();
        clock.addPropertyChangeListener("config", e -> events.add(e.getPropertyName()));
        clock.setStartSetTime(true, at(6, 0));
        assertTrue(events.isEmpty(), "no config event for the same values");
    }

    @Test
    public void testDirectProviderRateChangeIsTheUserRate() {
        clock.setInternalMaster(false, false);
        clock.initializeHardwareClock(); // a hardware master only adjusts the rate after startup
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, recorder);
        setProviderRate(6.0);
        assertEquals(1, recorder.names.size(), "rate events: " + recorder.names);
        assertEquals(6.0, clock.userGetRate(), "user rate");
        assertEquals(6.0, memory("RATEFACTOR").getValue(), "rate memory");
    }

    @Test
    public void testDirectProviderRateChangeGoesToHardware() {
        clock.initializeHardwareClock();
        syncWithHardware();
        setProviderRate(6.0);
        assertTrue(hardware.calls.contains("setRate 6.0"), "calls: " + hardware.calls);
    }

    @Test
    public void testDirectProviderRateBeforeStartupWaitsForStartup() {
        // like a panel file loading the clock's rate
        syncWithHardware();
        setProviderRate(6.0);
        assertTrue(hardware.calls.isEmpty(), "calls: " + hardware.calls);
    }

    @Test
    public void testDirectProviderRateOutOfRangeNotSentToHardware() {
        clock.initializeHardwareClock();
        syncWithHardware();
        setProviderRate(500.0);
        JUnitAppender.assertWarnMessageStartingWith("Rate 500.0 is outside");
        assertTrue(hardware.calls.isEmpty(), "calls: " + hardware.calls);
    }

    @Test
    public void testSwitchToInternalMasterKeepsDirectProviderRate() {
        setProviderRate(4.0);
        clock.setInternalMaster(false, false);
        clock.setInternalMaster(true, false);
        assertEquals(4.0, clock.getRate(), "rate");
    }

    @Test
    public void testHardwareMasterSetRateBeforeStartupFires() throws TimebaseRateException {
        // unlike SimpleTimebase: before startup this sets the user rate, so the event and memory follow it
        clock.setInternalMaster(false, false);
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, recorder);
        clock.setRate(4.0);
        assertEquals(1, recorder.names.size(), "rate events: " + recorder.names);
        assertEquals(4.0, memory("RATEFACTOR").getValue(), "rate memory");
    }

    @Test
    @Disabled("TEMPORARY: the new file format doesn't store the Setup Fast Clock options yet")
    public void testStoreKeepsSetupFastClockOptions(@TempDir File dir) throws IOException {
        JUnitUtil.initConfigureManager();
        // the Timebase JMRI builds at startup, as a panel file store sees it
        Timebase startupClock = (Timebase) new DefaultInstanceInitializer().getDefault(Timebase.class);
        startupClock.setSetRateAtStart(false);
        File file = new File(dir, "clock.xml");
        InstanceManager.getDefault(ConfigureManager.class).storeConfig(file);
        assertTrue(Files.readString(file.toPath()).contains("startsetrate=\"no\""), "Set Fast Clock Rate option stored");
    }

    private void setProviderRate(double rate) {
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getCurrentTimeProvider();
        ((RateSetter) tp.getRate()).setRate(rate);
    }

}
