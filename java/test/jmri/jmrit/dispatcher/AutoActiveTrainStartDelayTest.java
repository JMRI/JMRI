package jmri.jmrit.dispatcher;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Transit;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Allow for Start Delay: after a start from rest, the first speed step is held
 * for the speed profile's start delay, and no distance is reckoned until then.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoActiveTrainStartDelayTest {

    private DebugThrottle throttle;
    private AutoActiveTrain aat;
    private AutoActiveTrain.AutoEngineer engineer;
    private RosterSpeedProfile profile;

    @Test
    public void testOffRampsUpAsBefore() {
        Mockito.when(profile.getStartDelay(true)).thenReturn(1500.0f);
        engineer.setTargetSpeed(0.5f);
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() > 0.2f, "ramps up past the first step");
        assertFalse(aat.inStartDelay(), "no start delay");
    }

    @Test
    public void testHoldsTheFirstStepForTheDelay() {
        aat.setAllowStartDelay(true);
        Mockito.when(profile.getStartDelay(true)).thenReturn(1500.0f);
        long start = System.nanoTime();
        engineer.setTargetSpeed(0.5f);
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() > 0.0f, "first step");
        assertEquals(0.2f, throttle.getSpeedSetting(), 0.0001f, "the first step is the minimum reliable speed");
        assertTrue(aat.inStartDelay(), "waiting to move");
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() > 0.2f, "ramps up after the delay");
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertTrue(ms >= 1500, "held for the start delay: " + ms + " ms");
        assertFalse(aat.inStartDelay(), "moving");
    }

    @Test
    public void testNoDelayInTheProfileRampsUpAsBefore() {
        aat.setAllowStartDelay(true);
        Mockito.when(profile.getStartDelay(true)).thenReturn(0.0f);
        engineer.setTargetSpeed(0.5f);
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() > 0.2f, "ramps up");
        assertFalse(aat.inStartDelay());
    }

    @Test
    public void testOnlyFromRest() {
        aat.setAllowStartDelay(true);
        Mockito.when(profile.getStartDelay(true)).thenReturn(1500.0f);
        throttle.setSpeedSetting(0.1f);   // moving, below the minimum
        engineer.setTargetSpeed(0.5f);
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() > 0.2f, "ramps up at once");
        assertFalse(aat.inStartDelay());
    }

    @Test
    public void testKeptInTrainInfoOnlyWhenChosen(@TempDir Path dir) throws Exception {
        TrainInfoFile file = new TrainInfoFile();
        file.setFileLocation(dir.toString() + File.separator);
        TrainInfo info = new TrainInfo();
        info.setTransitName("T");
        info.setTrainName("Train");
        file.writeTrainInfo(info, "off.xml");
        assertFalse(Files.readString(dir.resolve("off.xml")).contains("allowstartdelay"), "written as before");
        assertFalse(file.readTrainInfo("off.xml").getAllowStartDelay());
        info.setAllowStartDelay(true);
        file.writeTrainInfo(info, "on.xml");
        assertTrue(file.readTrainInfo("on.xml").getAllowStartDelay());
    }

    private void setField(String name, Object value) throws ReflectiveOperationException {
        Field f = AutoActiveTrain.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(aat, value);
    }

    @BeforeEach
    public void setUp() throws ReflectiveOperationException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        DispatcherFrame dispatcher = Mockito.mock(DispatcherFrame.class);
        Mockito.when(dispatcher.getScale()).thenReturn(jmri.ScaleManager.getScale("HO"));
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        throttle = new DebugThrottle(new DccLocoAddress(3, false), memo);
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.0f);

        Transit transit = new jmri.implementation.DefaultTransit("TT1");
        ActiveTrain at = new ActiveTrain(transit, "Train", ActiveTrain.USER);
        aat = new AutoActiveTrain(at);

        RosterEntry re = new RosterEntry();
        profile = Mockito.mock(RosterSpeedProfile.class);
        Mockito.when(profile.getRosterEntry()).thenReturn(re);
        Mockito.when(profile.hasForwardSpeeds()).thenReturn(true);
        Mockito.when(profile.hasReverseSpeeds()).thenReturn(true);
        Mockito.when(profile.getSpeed(ArgumentMatchers.anyFloat(), ArgumentMatchers.anyBoolean()))
                .thenAnswer(i -> ((Float) i.getArgument(0)) * 500.0f);
        re.setSpeedProfile(profile);
        setField("re", re);
        setField("_dispatcher", dispatcher);
        setField("_throttle", throttle);

        engineer = aat.new AutoEngineer(throttle, re);
        engineer.setSpeedLimits(0.2f, 1.0f, 1.0f);
        engineer.setRamping(AutoActiveTrain.RAMP_MEDIUM, 1000, 100, 1);
        setField("_autoEngineer", engineer);
    }

    @AfterEach
    public void tearDown() {
        engineer.abort();
        JUnitUtil.tearDown();
    }
}
