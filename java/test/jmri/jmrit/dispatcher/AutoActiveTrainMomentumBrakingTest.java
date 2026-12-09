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
 * Stopping by distance with the decoder's own momentum, as measured by the
 * speed profile tool's braking test, where the train is set to.
 * <p>
 * The profile: 500 mm/s at full throttle, slowing at 1000 mm/s/s with no
 * delay. From 0.5 (250 mm/s) the train takes 250^2 / 2000 = 31.25 mm and
 * 0.25 s to stop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoActiveTrainMomentumBrakingTest {

    private DispatcherFrame dispatcher;
    private DebugThrottle throttle;
    private AutoActiveTrain aat;
    private AutoActiveTrain.AutoEngineer engineer;
    private RosterSpeedProfile profile;

    @Test
    public void testBrakePoint() {
        // 62.5 mm before slowing, then 260.4 mm: 177.1 mm to go at 250 mm/s first
        assertEquals(708, AutoActiveTrain.brakePointMs(250.0f, 0.0f, 120.0f, 0.25f, 500.0f), 1);
        assertTrue(AutoActiveTrain.brakePointMs(250.0f, 0.0f, 120.0f, 0.25f, 300.0f) <= 0, "brake now");
        assertEquals(0, AutoActiveTrain.brakePointMs(100.0f, 100.0f, 120.0f, 0.0f, 500.0f), "at the speed already");
        // to 100 mm/s: (250^2 - 100^2) / 240 = 218.75 mm
        assertEquals(1125, AutoActiveTrain.brakePointMs(250.0f, 100.0f, 120.0f, 0.0f, 500.0f), 1);
    }

    @Test
    public void testOffSlowsStepByStepAsBefore() {
        engineer.slowOverDistance(200.0f, false);
        Mockito.verify(profile).planStopToZeroOverDistance(ArgumentMatchers.eq(throttle),
                ArgumentMatchers.eq(200.0f), ArgumentMatchers.anyFloat(), ArgumentMatchers.anyBoolean());
    }

    @Test
    public void testWithoutABrakingTestSlowsStepByStep() {
        aat.setMomentumBraking(true);
        Mockito.when(profile.getBrakingDeceleration(true)).thenReturn(0.0f);
        engineer.slowOverDistance(200.0f, false);
        Mockito.verify(profile).planStopToZeroOverDistance(ArgumentMatchers.eq(throttle),
                ArgumentMatchers.eq(200.0f), ArgumentMatchers.anyFloat(), ArgumentMatchers.anyBoolean());
    }

    @Test
    public void testKeepsSpeedThenStopsAtTheBrakePoint() {
        aat.setMomentumBraking(true);
        // 31.25 mm to stop: 50 mm at 250 mm/s first, 200 ms
        engineer.slowOverDistance(81.25f, false);
        Mockito.verify(profile, Mockito.never()).planStopToZeroOverDistance(ArgumentMatchers.any(),
                ArgumentMatchers.anyFloat(), ArgumentMatchers.anyFloat(), ArgumentMatchers.anyBoolean());
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.0001f, "keeps speed");
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() == 0.0f, "told to stop");
        assertFalse(engineer.isStopped(), "still slowing with the decoder's momentum");
        JUnitUtil.waitFor(() -> engineer.isStopped(), "stopped once the momentum has brought it to a stop");
    }

    @Test
    public void testDecoderStopDistance() {
        aat.setMomentumBraking(true);
        // no braking test, but the decoder stops in 31.25 mm: 50 mm at 250 mm/s first, 200 ms
        Mockito.when(profile.getBrakingDeceleration(ArgumentMatchers.anyBoolean())).thenReturn(0.0f);
        Mockito.when(profile.getDecoderStopDistance(true)).thenReturn(31.25f);
        engineer.slowOverDistance(81.25f, false);
        Mockito.verify(profile, Mockito.never()).planStopToZeroOverDistance(ArgumentMatchers.any(),
                ArgumentMatchers.anyFloat(), ArgumentMatchers.anyFloat(), ArgumentMatchers.anyBoolean());
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.0001f, "keeps speed");
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() == 0.0f, "told to stop");
        assertFalse(engineer.isStopped(), "still stopping in the decoder's distance");
        JUnitUtil.waitFor(() -> engineer.isStopped(), "stopped");
    }

    @Test
    public void testDecoderStopDistanceNotUsedToSlowToTheMinimum() {
        aat.setMomentumBraking(true);
        Mockito.when(profile.getBrakingDeceleration(ArgumentMatchers.anyBoolean())).thenReturn(0.0f);
        Mockito.when(profile.getDecoderStopDistance(true)).thenReturn(31.25f);
        engineer.slowOverDistance(200.0f, true);
        // slowing to the minimum isn't a stop: stepped down as before
        Mockito.verify(profile).planApproachToMinOverDistance(ArgumentMatchers.eq(throttle),
                ArgumentMatchers.eq(200.0f), ArgumentMatchers.anyFloat(), ArgumentMatchers.anyBoolean());
    }

    @Test
    public void testBrakesAtTheDecelerationForItsSpeed() {
        aat.setMomentumBraking(true);
        // 250 mm/s: by speed 2000 mm/s/s, 15.625 mm to stop: 50 mm at speed first, 200 ms
        Mockito.when(profile.getBrakingDeceleration(ArgumentMatchers.eq(true), ArgumentMatchers.eq(250.0f)))
                .thenReturn(2000.0f);
        engineer.slowOverDistance(65.625f, false);
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.0001f, "keeps speed");
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() == 0.0f, "told to stop");
    }

    @Test
    public void testSlowsToTheMinimumAtTheBrakePoint() {
        aat.setMomentumBraking(true);
        // 0.2 is 100 mm/s: (250^2 - 100^2) / 2000 = 26.25 mm
        engineer.slowOverDistance(20.0f, true);
        assertEquals(0.2f, throttle.getSpeedSetting(), 0.0001f, "at once: already within its slowing distance");
    }

    @Test
    public void testAReplanCancelsTheBrakePoint() {
        aat.setMomentumBraking(true);
        engineer.slowOverDistance(1000.0f, false);  // 3.9 s at speed
        engineer.stopAllTimers();
        JUnitUtil.waitFor(300);
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.0001f, "not stopped by the cancelled plan");
    }

    @Test
    public void testKeptInTrainInfoOnlyWhenChosen(@TempDir Path dir) throws Exception {
        TrainInfoFile file = new TrainInfoFile();
        file.setFileLocation(dir.toString() + File.separator);
        TrainInfo info = new TrainInfo();
        info.setTransitName("T");
        info.setTrainName("Train");
        file.writeTrainInfo(info, "off.xml");
        assertFalse(Files.readString(dir.resolve("off.xml")).contains("momentumbraking"), "written as before");
        assertFalse(file.readTrainInfo("off.xml").getMomentumBraking());
        info.setMomentumBraking(true);
        file.writeTrainInfo(info, "on.xml");
        assertTrue(file.readTrainInfo("on.xml").getMomentumBraking());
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
        dispatcher = Mockito.mock(DispatcherFrame.class);
        Mockito.when(dispatcher.getScale()).thenReturn(jmri.ScaleManager.getScale("HO"));
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        throttle = new DebugThrottle(new DccLocoAddress(3, false), memo);
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.5f);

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
        Mockito.when(profile.getBrakingDeceleration(ArgumentMatchers.anyBoolean())).thenReturn(1000.0f);
        // by speed: as the single figure, as for a braking test at one speed
        Mockito.when(profile.getBrakingDeceleration(ArgumentMatchers.anyBoolean(), ArgumentMatchers.anyFloat()))
                .thenAnswer(i -> profile.getBrakingDeceleration((Boolean) i.getArgument(0)));
        re.setSpeedProfile(profile);
        setField("re", re);
        setField("_dispatcher", dispatcher);
        setField("_throttle", throttle);

        engineer = aat.new AutoEngineer(throttle, re);
        engineer.setSpeedLimits(0.2f, 1.0f, 1.0f);
        setField("_autoEngineer", engineer);
    }

    @AfterEach
    public void tearDown() {
        engineer.abort();
        JUnitUtil.tearDown();
    }

}
