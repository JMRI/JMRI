package jmri.jmrit.dispatcher;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;

import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.Transit;
import jmri.jmrit.roster.FunctionRole;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Apply Brake Function at Each Stop: the functions the roster entry gives the
 * Brake role go on with each speed 0 sent to the train and off with the next
 * speed.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoActiveTrainBrakeFunctionTest {

    private DebugThrottle throttle;
    private AutoActiveTrain aat;

    /**
     * An automatic train with a throttle, as when its throttle has just been
     * found.
     *
     * @param brakeFunctions the functions its roster entry gives the Brake role
     */
    private void train(int... brakeFunctions) throws ReflectiveOperationException {
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        throttle = new DebugThrottle(new DccLocoAddress(3, false), memo);
        Transit transit = new jmri.implementation.DefaultTransit("TT1");
        aat = new AutoActiveTrain(new ActiveTrain(transit, "Train", ActiveTrain.USER));
        RosterEntry re = new RosterEntry();
        for (int f : brakeFunctions) {
            re.setFunctionRoles(f, EnumSet.of(FunctionRole.BRAKE));
        }
        set("_throttle", throttle);
        set("re", re);
    }

    private void set(String field, Object value) throws ReflectiveOperationException {
        Field f = AutoActiveTrain.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(aat, value);
    }

    private void follow() throws ReflectiveOperationException {
        Method m = AutoActiveTrain.class.getDeclaredMethod("followSpeedWithBrakeFunctions", DccThrottle.class);
        m.setAccessible(true);
        m.invoke(aat, throttle);
    }

    private void stopFollowing(boolean release) throws ReflectiveOperationException {
        Method m = AutoActiveTrain.class.getDeclaredMethod("stopFollowingSpeedWithBrakeFunctions", boolean.class);
        m.setAccessible(true);
        m.invoke(aat, release);
    }

    @Test
    public void testOnWithEachStopAndOffForEachStart() throws Exception {
        train(10);
        aat.setBrakeFunctionAtStops(true);
        throttle.setFunction(10, true); // as a loco left braked
        throttle.setFunction(4, true);
        follow();
        assertTrue(throttle.getFunction(10), "nothing is sent to a train waiting to start");

        throttle.setSpeedSetting(0.3f);
        assertFalse(throttle.getFunction(10), "off for the start");
        throttle.setSpeedSetting(0.1f);
        assertFalse(throttle.getFunction(10), "off while the train slows");
        throttle.setSpeedSetting(0.0f);
        assertTrue(throttle.getFunction(10), "on with speed 0");
        throttle.setSpeedSetting(0.2f);
        assertFalse(throttle.getFunction(10), "off for the next start");
        throttle.setSpeedSetting(-1.0f);
        assertTrue(throttle.getFunction(10), "on with an emergency stop");
        assertTrue(throttle.getFunction(4), "a function without the role is not touched");
    }

    @Test
    public void testEveryFunctionWithTheRoleIsWorked() throws Exception {
        train(10, 11);
        aat.setBrakeFunctionAtStops(true);
        follow();
        throttle.setSpeedSetting(0.3f);
        throttle.setSpeedSetting(0.0f);
        assertTrue(throttle.getFunction(10));
        assertTrue(throttle.getFunction(11));
    }

    @Test
    public void testNothingWorkedUnlessAskedFor() throws Exception {
        train(10);
        follow();
        throttle.setSpeedSetting(0.3f);
        throttle.setSpeedSetting(0.0f);
        assertFalse(throttle.getFunction(10), "the option is off: the brake function is not touched");
    }

    @Test
    public void testNoBrakeRoleIsWarnedOf() throws Exception {
        train();
        aat.setBrakeFunctionAtStops(true);
        follow();
        JUnitAppender.assertWarnMessageStartsWith("Train: Apply Brake Function at Each Stop is on, but the roster entry");
        throttle.setSpeedSetting(0.3f);
        throttle.setSpeedSetting(0.0f);
        for (int f = 0; f <= 28; f++) {
            assertFalse(throttle.getFunction(f), "no function is worked: F" + f);
        }
    }

    @Test
    public void testLeftOnWhenTheTrainEndsAndOffWhenHandedOver() throws Exception {
        train(10);
        aat.setBrakeFunctionAtStops(true);
        follow();
        throttle.setSpeedSetting(0.3f);
        throttle.setSpeedSetting(0.0f);
        stopFollowing(false);
        assertTrue(throttle.getFunction(10), "left on when the train ends");
        throttle.setSpeedSetting(0.3f);
        assertTrue(throttle.getFunction(10), "and no longer worked");

        throttle.setSpeedSetting(0.0f);
        follow();
        throttle.setSpeedSetting(0.3f);
        throttle.setSpeedSetting(0.0f);
        assertTrue(throttle.getFunction(10));
        stopFollowing(true);
        assertFalse(throttle.getFunction(10), "off when the loco is handed to the operator");
        throttle.setSpeedSetting(0.3f);
        throttle.setSpeedSetting(0.0f);
        assertFalse(throttle.getFunction(10), "and no longer worked");
    }

    @Test
    public void testKeptInTrainInfoOnlyWhenOn(@TempDir Path dir) throws Exception {
        TrainInfoFile file = new TrainInfoFile();
        file.setFileLocation(dir.toString() + File.separator);
        TrainInfo info = new TrainInfo();
        info.setTransitName("T");
        info.setTrainName("Train");
        file.writeTrainInfo(info, "off.xml");
        assertFalse(Files.readString(dir.resolve("off.xml")).contains("brakefunctionatstops"), "written as before");
        assertFalse(file.readTrainInfo("off.xml").getBrakeFunctionAtStops());
        info.setBrakeFunctionAtStops(true);
        file.writeTrainInfo(info, "on.xml");
        assertTrue(file.readTrainInfo("on.xml").getBrakeFunctionAtStops());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
