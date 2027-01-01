package jmri.time.implementation;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.ResourceBundle;

import jmri.ClockControl;
import jmri.ConfigureManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.Timebase;
import jmri.TimebaseBehaviorTestBase;
import jmri.TimebaseRateException;
import jmri.implementation.DefaultClockControl;
import jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.managers.DefaultInstanceInitializer;
import jmri.time.EventRecorder;
import jmri.time.RateSetter;
import jmri.time.TimePreferences;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.configurexml.DefaultTimebaseXml;
import jmri.time.implementation.configurexml.InternalTimeProviderXml;
import jmri.time.implementation.configurexml.TimeProviderStateFile;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the shared Timebase behavior tests against DefaultTimebase, plus a few of its own. */
public class DefaultTimebaseTest extends TimebaseBehaviorTestBase {

    private static final ZonedDateTime STORED_TIME = ZonedDateTime.parse("1955-06-01T19:30-06:00[America/Denver]");

    @Override
    protected Timebase createTimebase(InternalSystemConnectionMemo memo) {
        return new DefaultTimebase(memo);
    }

    // the computer clock can't change its rate or stop
    private void useComputerClock() {
        JUnitUtil.useComputerTimeProvider();
    }

    @Test
    public void testComputerClockRateChangeThrows() {
        useComputerClock();
        TimebaseRateException ex = assertThrows(TimebaseRateException.class, () -> clock.userSetRate(2.0));
        assertEquals("IUMainTimeProvider can't change its rate, because it follows IUSystemClock", ex.getMessage());
    }

    @Test
    public void testComputerClockSetRunThrows() {
        useComputerClock();
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> clock.setRun(false));
        assertEquals("IUMainTimeProvider can't start or stop, because it follows IUSystemClock", ex.getMessage());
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
        JUnitAppender.assertWarnMessageStartingWith("Clock running sensor ignored since the clock jmri.time.implementation.ComputerTimeProvider cannot start or stop");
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
        JUnitAppender.assertWarnMessageStartingWith("Stored run state not applied to clock jmri.time.implementation.DefaultTimebase: IUMainTimeProvider can't start or stop, because it follows IUSystemClock");
        JUnitAppender.assertWarnMessageStartingWith("Stored time not applied to clock jmri.time.implementation.DefaultTimebase: IUMainTimeProvider can't set its time, because it follows IUSystemClock");
        assertEquals(Timebase.ClockInitialRunState.DO_STOP, clock.getClockInitialRunState(), "rest of the settings still load");
    }

    @Test
    public void testComputerClockRunWhileRunningIsQuiet() {
        useComputerClock();
        clock.setRun(true); // no change, so nothing is refused
        assertTrue(clock.getRun());
    }

    @Test
    public void testMainChangesFollowed() {
        clock.initializeHardwareClock();
        syncWithHardware();
        internalTimeProvider().setDateTime(STORED_TIME);
        setProviderRate(4.0);
        hardware.calls.clear();
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(recorder);

        useComputerClock();

        assertEquals(1, Collections.frequency(recorder.names, Timebase.PROPERTY_CHANGE_RATE), "events: " + recorder.names);
        assertEquals(1, Collections.frequency(recorder.names, Timebase.PROPERTY_CHANGE_MINUTES), "events: " + recorder.names);
        assertEquals(1.0, clock.userGetRate(), "user rate");
        assertEquals(1, Collections.frequency(hardware.calls, "setRate 1.0"), "calls: " + hardware.calls);
        assertEquals(new SimpleDateFormat(ResourceBundle.getBundle("jmri.jmrit.simpleclock.SimpleClockBundle")
                .getString("TimeStorageFormat")).format(clock.getTime()), memory("CURRENTTIME").getValue(), "computer time");
        assertThrows(IllegalStateException.class, () -> clock.userSetTime(at(6, 0)));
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
    public void testStoreKeepsSetupFastClockOptions(@TempDir File dir) throws IOException {
        JUnitUtil.initConfigureManager();
        // the internal time provider stores the start options; its manager was made before the configure manager
        InstanceManager.getDefault(ConfigureManager.class).registerConfig(
                InstanceManager.getDefault(InternalSystemConnectionMemo.class).getTimeProviderManager(), jmri.Manager.TIMEPROVIDERS);
        // the Timebase JMRI builds at startup, as a panel file store sees it
        Timebase startupClock = (Timebase) new DefaultInstanceInitializer().getDefault(Timebase.class);
        startupClock.setSetRateAtStart(false);
        File file = new File(dir, "clock.xml");
        InstanceManager.getDefault(ConfigureManager.class).storeConfig(file);
        assertTrue(Files.readString(file.toPath()).contains("<setStartRate>no</setStartRate>"), "Set Fast Clock Rate option stored");
    }

    @Test
    public void testStoresAndLoadsAllOptions() throws Exception {
        clock.setClockInitialRunState(Timebase.ClockInitialRunState.DO_STOP);
        clock.setStartSetTime(true, at(6, 30));
        clock.setSetRateAtStart(true);
        clock.setStartRate(4.0);
        clock.setInternalMaster(false, false);
        clock.setSynchronize(true, false);
        clock.setCorrectHardware(true, false);
        Element providerElement = new InternalTimeProviderXml().store(internalTimeProvider());
        Element element = new DefaultTimebaseXml().store(clock);

        // set every option back, so the load must restore each one
        clock.setClockInitialRunState(Timebase.ClockInitialRunState.DO_START);
        clock.setStartSetTime(false, at(1, 0));
        clock.setSetRateAtStart(false);
        clock.setStartRate(1.0);
        clock.setInternalMaster(true, false);
        clock.setSynchronize(false, false);
        clock.setCorrectHardware(false, false);
        clock.userSetRate(1.0);

        assertTrue(new InternalTimeProviderXml().load(providerElement, null), "time provider loaded");
        assertTrue(new DefaultTimebaseXml().load(element, null), "loaded");
        assertEquals(Timebase.ClockInitialRunState.DO_STOP, clock.getClockInitialRunState(), "initial run state");
        assertFalse(clock.getRun(), "stopped at start");
        assertTrue(clock.getStartSetTime(), "set time at start");
        assertEquals(at(6, 30), clock.getStartTime(), "start time");
        assertEquals(at(6, 30), clock.getTime(), "time set at start");
        assertTrue(clock.getSetRateAtStart(), "set rate at start");
        assertEquals(4.0, clock.getStartRate(), 0.0001, "start rate");
        assertEquals(4.0, clock.userGetRate(), 0.0001, "rate set at start");
        assertFalse(clock.getInternalMaster(), "hardware master");
        assertEquals(hardware.getHardwareClockName(), clock.getMasterName(), "master name");
        assertTrue(clock.getSynchronize(), "synchronize");
        assertTrue(clock.getCorrectHardware(), "correct hardware");
    }

    @Test
    public void testOldFileSetsTheDisplayPreferences() {
        Element old = new Element("timebase");
        old.setAttribute("class", "jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml");
        old.setAttribute("display", "yes");
        old.setAttribute("showbutton", "yes");
        assertTrue(new SimpleTimebaseXml().load(old, null), "old format loaded");
        TimePreferences preferences = InstanceManager.getDefault(TimePreferences.class);
        assertTrue(preferences.isUse12HourDisplay(), "12-hour display");
        assertTrue(preferences.isShowStopButton(), "stop button");
    }

    @Test
    public void testOldFileSettingsCanBeIgnored(@TempDir File folder) {
        JUnitUtil.resetProfileManager(folder);
        List<Integer> opened = new ArrayList<>();
        Timebase recording = new DefaultTimebase(InstanceManager.getDefault(InternalSystemConnectionMemo.class)) {
            @Override
            void openClockWindow(int option) {
                opened.add(option);
            }
        };
        InstanceManager.setDefault(Timebase.class, recording);
        TimePreferences preferences = InstanceManager.getDefault(TimePreferences.class);
        preferences.setStartClockOption(Timebase.LCD_CLOCK);
        preferences.setIgnoreOldFileSettings(true);
        Element old = new Element("timebase");
        old.setAttribute("class", "jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml");
        old.setAttribute("display", "yes");
        old.setAttribute("showbutton", "yes");
        old.setAttribute("startclockoption", Integer.toString(Timebase.NIXIE_CLOCK));
        old.setAttribute("startsetrate", "yes");
        old.setAttribute("startrate", "4.0");
        assertTrue(new SimpleTimebaseXml().load(old, null), "old format loaded");
        assertFalse(preferences.isUse12HourDisplay(), "12-hour display");
        assertFalse(preferences.isShowStopButton(), "stop button");
        assertEquals(Timebase.LCD_CLOCK, preferences.getStartClockOption(), "clock window");
        assertEquals(List.of(Timebase.LCD_CLOCK), opened, "the window in Preferences opens");
        assertEquals(4.0, recording.userGetRate(), 0.0001, "the other settings are loaded");
    }

    @Test
    public void testClockWindowOpensOneTime() {
        List<Integer> opened = new ArrayList<>();
        Timebase counting = new DefaultTimebase(InstanceManager.getDefault(InternalSystemConnectionMemo.class)) {
            @Override
            void openClockWindow(int option) {
                opened.add(option);
            }
        };
        InstanceManager.setDefault(Timebase.class, counting);
        counting.setStartClockOption(Timebase.NIXIE_CLOCK);
        counting.initializeHardwareClock(); // Setup Fast Clock does this before a panel file loads
        Element element = new DefaultTimebaseXml().store(counting);
        new DefaultTimebaseXml().load(element, null);
        new DefaultTimebaseXml().load(element, null);
        counting.dispose();
        assertEquals(List.of(Timebase.NIXIE_CLOCK), opened, "windows opened");
    }

    @Test
    public void test12HourDisplayFiresConfigEvent() {
        List<String> events = new ArrayList<>();
        clock.addPropertyChangeListener("config", e -> events.add(e.getPropertyName()));
        clock.set12HourDisplay(true, false);
        assertEquals(1, events.size(), "config events");
    }

    @Test
    public void testStartTimeNotAppliedWhenNotSetAtStart() throws Exception {
        clock.setStartSetTime(false, at(6, 30));
        Element element = new InternalTimeProviderXml().store(internalTimeProvider());
        clock.setTime(at(9, 0));
        clock.setRun(false);
        assertTrue(new InternalTimeProviderXml().load(element, null), "loaded");
        assertEquals(at(6, 30), clock.getStartTime(), "start time kept for Setup Fast Clock");
        assertTrue(Math.abs(clock.getTime().getTime() - at(9, 0).getTime()) < 60_000, "time not changed to the start time");
    }

    @Test
    public void testKeepsSetTimeOptionWithoutStartTime() throws Exception {
        // the Exclude Timebase preference stores no start time
        clock.setStartSetTime(true, at(6, 30));
        Element element = new InternalTimeProviderXml().store(internalTimeProvider());
        element.removeChild("startTime");
        clock.setStartSetTime(false, at(6, 30));
        assertTrue(new InternalTimeProviderXml().load(element, null), "loaded");
        assertTrue(clock.getStartSetTime(), "set time at start");
    }

    @Test
    public void testDefaultTimebaseXmlStoresHardwareMasterWithoutName() {
        // the default ClockControl has no name
        InstanceManager.setDefault(ClockControl.class, new DefaultClockControl());
        clock.setInternalMaster(false, false);
        Element element = new DefaultTimebaseXml().store(clock);
        assertEquals("no", element.getChildText("internalGenerator"), "hardware master");
    }

    @Test
    public void testOldHardwareMasterIsStoredAsGenerator() {
        Element old = new Element("timebase");
        old.setAttribute("class", "jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml");
        old.setAttribute("master", "no");
        old.setAttribute("mastername", "Recording");
        assertTrue(new SimpleTimebaseXml().load(old, null), "old format loaded");
        Element element = new DefaultTimebaseXml().store(clock);
        assertEquals("no", element.getChildText("internalGenerator"), "hardware clock is the generator");
        assertEquals("Recording", element.getChildText("generatorName"), "generator name");
    }

    @Test
    public void testOutOfRangeStartRateIsSkipped() throws Exception {
        clock.setSetRateAtStart(true);
        clock.setStartRate(2.0);
        Element element = new InternalTimeProviderXml().store(internalTimeProvider());
        element.getChild("startRate").setText("-3.0");
        assertTrue(new InternalTimeProviderXml().load(element, null), "a bad start rate does not fail the load");
        JUnitAppender.assertErrorMessageStartsWith("Stored start rate -3.0 is outside");
        assertEquals(2.0, clock.getStartRate(), 0.0001, "start rate kept");
    }

    @Test
    public void testClockKeepsStoredRateAndRunWhenStartOptionsAreNotSet() throws Exception {
        // "Set Fast Clock Rate to" not ticked, "Start with Fast Clock" is "Don't change"
        InternalTimeProvider tp = internalTimeProvider();
        setProviderRate(4.0);
        tp.stop();
        clock.setSetRateAtStart(false);
        clock.setClockInitialRunState(Timebase.ClockInitialRunState.DO_NOTHING);
        Element providerElement = new InternalTimeProviderXml().store(tp);
        Element timebaseElement = new DefaultTimebaseXml().store(clock);

        setProviderRate(1.0);
        tp.start();
        new InternalTimeProviderXml().load(providerElement, null);
        assertTrue(new DefaultTimebaseXml().load(timebaseElement, null), "loaded");
        assertEquals(4.0, clock.userGetRate(), 0.0001, "stored rate kept");
        assertFalse(clock.getRun(), "stored running state kept");
    }

    @Test
    public void testStateFileWinsOverStartOptions(@TempDir File folder) throws Exception {
        clock.setClockInitialRunState(Timebase.ClockInitialRunState.DO_START);
        clock.setSetRateAtStart(true);
        clock.setStartRate(1.0);
        clock.setStartSetTime(true, at(8, 0));
        Element providerElement = new InternalTimeProviderXml().store(internalTimeProvider());
        Element timebaseElement = new DefaultTimebaseXml().store(clock);
        storeState(folder, false, 4.0);

        new InternalTimeProviderXml().load(providerElement, null);
        assertTrue(new DefaultTimebaseXml().load(timebaseElement, null), "loaded");
        assertStateRestored();

        // a second panel file
        providerElement.getChild("startRate").setText("2.0");
        new InternalTimeProviderXml().load(providerElement, null);
        assertTrue(new DefaultTimebaseXml().load(timebaseElement, null), "loaded again");
        assertStateRestored();
        assertEquals(2.0, clock.getStartRate(), 0.0001, "the start options are loaded");
    }

    @Test
    public void testNewTimeProviderInSecondPanelFileUsesItsStartOptions(@TempDir File folder) throws Exception {
        Element providerElement = new InternalTimeProviderXml().store(internalTimeProvider());
        Element timebaseElement = new DefaultTimebaseXml().store(clock);
        storeState(folder, false, 4.0);
        assertTrue(new DefaultTimebaseXml().load(timebaseElement, null), "loaded");

        String name = internalTimeProvider().getSystemName() + "2";
        providerElement.getChild("systemName").setText(name);
        providerElement.getChild("startRate").setText("2.0");
        new InternalTimeProviderXml().load(providerElement, null);
        TimeProvider second = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(name);
        assertEquals(2.0, second.getRate().getRate(), 0.0001, "start rate");
        assertTrue(second.isRunning(), "started");
    }

    @Test
    public void testStateFileWinsOverOldPanelFile(@TempDir File folder) throws Exception {
        storeState(folder, false, 4.0);
        Element old = new Element("timebase");
        old.setAttribute("class", "jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml");
        old.setAttribute("time", "Mon Dec 22 08:00:00 UTC 2025");
        old.setAttribute("startsettime", "yes");
        old.setAttribute("startrunning", "yes");
        old.setAttribute("startrate", "1.0");
        old.setAttribute("startclockoption", "0");
        assertTrue(new SimpleTimebaseXml().load(old, null), "old format loaded");
        assertStateRestored();

        // a second panel file
        old.setAttribute("startrate", "2.0");
        assertTrue(new SimpleTimebaseXml().load(old, null), "old format loaded again");
        assertStateRestored();
        assertEquals(2.0, clock.getStartRate(), 0.0001, "the start options are loaded");
    }

    @Test
    public void testHardwareClockStartsWhenTheRestoredStateIsRunning(@TempDir File folder) throws Exception {
        assertEquals(List.of(4.0), hardwareRatesAfterRestore(folder, Timebase.ClockInitialRunState.DO_STOP, true));
    }

    @Test
    public void testHardwareClockStopsWhenTheRestoredStateIsStopped(@TempDir File folder) throws Exception {
        assertEquals(List.of(0.0), hardwareRatesAfterRestore(folder, Timebase.ClockInitialRunState.DO_START, false));
    }

    @Test
    public void testOldPanelFileDoesNotStopTheHardwareClockBeforeARestore(@TempDir File folder) throws Exception {
        RecordingClockControl hardware = new RecordingClockControl() {
        };
        InstanceManager.setDefault(ClockControl.class, hardware);
        storeState(folder, true, 4.0);
        internalTimeProvider().start(); // as at startup
        Element old = new Element("timebase");
        old.setAttribute("class", "jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml");
        old.setAttribute("sync", "yes");
        old.setAttribute("startstopped", "yes");
        assertTrue(new SimpleTimebaseXml().load(old, null), "old format loaded");
        assertTrue(clock.getRun(), "running, as stored");
        assertFalse(hardware.calls.contains("stop"), "LnClockControl does not start again after a stop");
    }

    @Test
    public void testUserRateIsStoredWithAHardwareMaster(@TempDir File folder) throws Exception {
        JUnitUtil.resetProfileManager(folder);
        InstanceManager.setDefault(ClockControl.class, new RecordingClockControl() {
        });
        clock.setInternalMaster(false, false);
        clock.initializeHardwareClock();
        clock.userSetRate(4.0);
        clock.setRate(3.7); // follow the hardware clock
        assertEquals(3.7, internalTimeProvider().getRate().getRate(), 0.0001, "adjusted rate");
        TimeProviderStateFile stateFile = new TimeProviderStateFile();
        stateFile.store(TimeProviderStateFile.getFile());
        Element stored = stateFile.rootFromFile(TimeProviderStateFile.getFile()).getChild("timeProvider");
        assertEquals("4.0", stored.getChildText("rate"), "the user rate");
    }

    // the rates that initializeHardwareClock() gets when the state file does not agree with the start option
    private List<Double> hardwareRatesAfterRestore(File folder, Timebase.ClockInitialRunState startOption,
            boolean storedRun) throws Exception {
        List<Double> rates = new ArrayList<>();
        InstanceManager.setDefault(ClockControl.class, new RecordingClockControl() {
            @Override
            public void initializeHardwareClock(double rate, Date now, boolean getTime) {
                rates.add(rate);
            }
        });
        clock.setSynchronize(true, false);
        clock.setClockInitialRunState(startOption);
        Element element = new DefaultTimebaseXml().store(clock);
        storeState(folder, storedRun, 4.0);
        assertTrue(new DefaultTimebaseXml().load(element, null), "loaded");
        return rates;
    }

    // store a state at 19:30, then change the time provider and turn on the preference
    private void storeState(File folder, boolean run, double rate) throws IOException {
        JUnitUtil.resetProfileManager(folder);
        InternalTimeProvider tp = internalTimeProvider();
        tp.stop(); // first, so that the time does not move before it is stored
        setProviderRate(rate);
        tp.setDateTime(STORED_TIME);
        if (run) {
            tp.start();
        }
        new TimeProviderStateFile().store(TimeProviderStateFile.getFile());
        setProviderRate(1.0);
        if (run) {
            tp.stop();
        } else {
            tp.start();
        }
        TimePreferences preferences = InstanceManager.getDefault(TimePreferences.class);
        preferences.setStoreStatesOnQuit(false); // no shutdown task to remove
        preferences.setStoreStates(true);
    }

    private void assertStateRestored() {
        assertFalse(clock.getRun(), "stopped");
        assertEquals(4.0, clock.userGetRate(), 0.0001, "rate");
        assertEquals(STORED_TIME, internalTimeProvider().getTime(), "time");
    }

    private InternalTimeProvider internalTimeProvider() {
        return JUnitUtil.getInternalTimeProvider();
    }

    private void setProviderRate(double rate) {
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getTimeProvider();
        ((RateSetter) tp.getRate()).setRate(rate);
    }

}
