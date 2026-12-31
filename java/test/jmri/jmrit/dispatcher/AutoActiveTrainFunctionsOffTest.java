package jmri.jmrit.dispatcher;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Transit;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Functions Off at Start: the functions named are turned off when the train
 * is set running.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoActiveTrainFunctionsOffTest {

    @Test
    public void testParse() {
        assertEquals(List.of(9, 10), AutoActiveTrain.parseFunctions("9, 10"));
        assertEquals(List.of(9, 10), AutoActiveTrain.parseFunctions("F9 f10"));
        assertEquals(List.of(4), AutoActiveTrain.parseFunctions("4;4"));
        assertTrue(AutoActiveTrain.parseFunctions("").isEmpty());
        assertTrue(AutoActiveTrain.parseFunctions(null).isEmpty());
        assertTrue(AutoActiveTrain.parseFunctions("brake").isEmpty(), "not numbers: none");
        assertTrue(AutoActiveTrain.parseFunctions("9, 99").isEmpty(), "out of range: none");
    }

    @Test
    public void testTurnedOff() throws Exception {
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        DebugThrottle throttle = new DebugThrottle(new DccLocoAddress(3, false), memo);
        throttle.setFunction(9, true);
        throttle.setFunction(10, true);
        throttle.setFunction(4, true);

        Transit transit = new jmri.implementation.DefaultTransit("TT1");
        AutoActiveTrain aat = new AutoActiveTrain(new ActiveTrain(transit, "Train", ActiveTrain.USER));
        Field f = AutoActiveTrain.class.getDeclaredField("_throttle");
        f.setAccessible(true);
        f.set(aat, throttle);
        Method m = AutoActiveTrain.class.getDeclaredMethod("turnFunctionsOffAtStart");
        m.setAccessible(true);

        m.invoke(aat);
        assertTrue(throttle.getFunction(9), "none named: unchanged");

        aat.setFunctionsOffAtStart("9, 10");
        m.invoke(aat);
        assertFalse(throttle.getFunction(9));
        assertFalse(throttle.getFunction(10));
        assertTrue(throttle.getFunction(4), "not named: unchanged");
    }

    @Test
    public void testKeptInTrainInfoOnlyWhenFilledIn(@TempDir Path dir) throws Exception {
        TrainInfoFile file = new TrainInfoFile();
        file.setFileLocation(dir.toString() + File.separator);
        TrainInfo info = new TrainInfo();
        info.setTransitName("T");
        info.setTrainName("Train");
        file.writeTrainInfo(info, "off.xml");
        assertFalse(Files.readString(dir.resolve("off.xml")).contains("functionsoffatstart"), "written as before");
        assertEquals("", file.readTrainInfo("off.xml").getFunctionsOffAtStart());
        info.setFunctionsOffAtStart("9, 10");
        file.writeTrainInfo(info, "on.xml");
        assertEquals("9, 10", file.readTrainInfo("on.xml").getFunctionsOffAtStart());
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
