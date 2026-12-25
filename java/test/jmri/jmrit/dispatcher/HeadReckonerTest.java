package jmri.jmrit.dispatcher;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

import jmri.Block;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Transit;
import jmri.implementation.DefaultSection;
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
 * Reckoning how far a train's head is into its Block, and starting a stop by
 * distance from there.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class HeadReckonerTest {

    private final AtomicLong nanos = new AtomicLong(5_000_000_000L);
    private double speed = 100.0;
    private Block b1;
    private Block b2;
    private Block b3;

    private void seconds(double s) {
        nanos.addAndGet((long) (s * 1e9));
    }

    @Test
    public void testReckonsFromTheStartOfTheBlock() {
        HeadReckoner r = new HeadReckoner(() -> speed, nanos::get);
        assertEquals(0.0f, r.mmInto(b2, true), 0.001f, "nothing reckoned yet");
        seconds(2.0);
        r.headEntered(b2, true);
        seconds(1.0);
        assertEquals(100.0f, r.mmInto(b2, true), 0.001f);
        speed = 0.0; // stopped: kept
        seconds(10.0);
        assertEquals(100.0f, r.mmInto(b2, true), 0.001f, "kept while stopped");
        speed = 50.0;
        seconds(1.0);
        assertEquals(150.0f, r.mmInto(b2, true), 0.001f, "and on from there");
        assertEquals(0.0f, r.mmInto(b3, true), 0.001f, "another Block");
        assertEquals(0.0f, r.mmInto(b2, false), 0.001f, "reversed");
        speed = 1000.0;
        seconds(1.0);
        assertEquals(300.0f, r.mmInto(b2, true), 0.001f, "no more than the Block's length");
        r.headEntered(b3, true);
        assertEquals(0.0f, r.mmInto(b3, true), 0.001f, "from the start of the next");
        r.dispose();
        assertEquals(0.0f, r.mmInto(b3, true), 0.001f, "disposed");
    }

    /**
     * A train stopped 100 mm into Block 2 of a Section of three 300 mm
     * Blocks, with a stop point 750 mm in, has 350 mm to go, not 450 mm.
     */
    @Test
    public void testStopByDistanceStartsFromTheReckonedPosition() throws Exception {
        AutoActiveTrain aat = trainIn(b2);
        AutoActiveTrain.AutoEngineer engineer = engineer(aat);
        plan(aat);
        Mockito.verify(engineer).slowOverDistance(ArgumentMatchers.floatThat(f -> Math.abs(f - 450.0f) < 0.01f),
                ArgumentMatchers.eq(true));

        aat = trainIn(b2);
        engineer = engineer(aat);
        HeadReckoner r = new HeadReckoner(() -> speed, nanos::get);
        r.headEntered(b2, true);
        seconds(1.0);
        setField(aat, "_headReckoner", r);
        aat.setReckonInBlock(true);
        plan(aat);
        Mockito.verify(engineer).slowOverDistance(ArgumentMatchers.floatThat(f -> Math.abs(f - 350.0f) < 0.01f),
                ArgumentMatchers.eq(true));
        setField(aat, "_waitForTrainToStop", null);
    }

    @Test
    public void testKeptInTrainInfoOnlyWhenChosen(@TempDir Path dir) throws Exception {
        TrainInfoFile file = new TrainInfoFile();
        file.setFileLocation(dir.toString() + File.separator);
        TrainInfo info = new TrainInfo();
        info.setTransitName("T");
        info.setTrainName("Train");
        file.writeTrainInfo(info, "off.xml");
        assertFalse(Files.readString(dir.resolve("off.xml")).contains("reckoninblock"), "written as before");
        assertFalse(file.readTrainInfo("off.xml").getReckonInBlock());
        info.setReckonInBlock(true);
        file.writeTrainInfo(info, "on.xml");
        assertTrue(file.readTrainInfo("on.xml").getReckonInBlock());
    }

    private AutoActiveTrain trainIn(Block head) throws Exception {
        Section section = new DefaultSection("IY1", "S1");
        for (Block b : new Block[]{b1, b2, b3}) {
            section.addBlock(b);
        }
        section.setState(Section.FORWARD);
        section.setStopPointMm(Section.FORWARD, 750.0f);
        jmri.Sensor stop = InstanceManager.getDefault(jmri.SensorManager.class).provideSensor("IS_STOP");
        section.setForwardStoppingSensorName(stop.getSystemName());
        Transit transit = new jmri.implementation.DefaultTransit("TT1");
        ActiveTrain at = new ActiveTrain(transit, "Train", ActiveTrain.USER);
        at.setUseStopSensor(true);
        AutoActiveTrain aat = new AutoActiveTrain(at);
        setField(aat, "_dispatcher", InstanceManager.getDefault(DispatcherFrame.class));
        setField(aat, "_currentAllocatedSection", new AllocatedSection(section, at, 1, null, 0));
        setField(aat, "_currentBlock", head);
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        DebugThrottle throttle = new DebugThrottle(new DccLocoAddress(3, false), memo);
        throttle.setIsForward(true);
        setField(aat, "_throttle", throttle);
        RosterEntry re = new RosterEntry();
        RosterSpeedProfile profile = Mockito.mock(RosterSpeedProfile.class);
        Mockito.when(profile.getRosterEntry()).thenReturn(re);
        Mockito.when(profile.hasForwardSpeeds()).thenReturn(true);
        Mockito.when(profile.hasReverseSpeeds()).thenReturn(true);
        re.setSpeedProfile(profile);
        setField(aat, "re", re);
        return aat;
    }

    private AutoActiveTrain.AutoEngineer engineer(AutoActiveTrain aat) throws Exception {
        AutoActiveTrain.AutoEngineer engineer = Mockito.mock(AutoActiveTrain.AutoEngineer.class);
        Mockito.when(engineer.getIsForward()).thenReturn(true);
        setField(aat, "_autoEngineer", engineer);
        return engineer;
    }

    private void plan(AutoActiveTrain aat) throws Exception {
        Method plan = AutoActiveTrain.class.getDeclaredMethod("planStopByDistance", int.class, boolean.class);
        plan.setAccessible(true);
        assertTrue((Boolean) plan.invoke(aat, AutoActiveTrain.NO_TASK, false), "planned");
        // let the wait for the train to stop end
        setField(aat, "_waitForTrainToStop", null);
    }

    private static void setField(AutoActiveTrain aat, String name, Object value) throws ReflectiveOperationException {
        Field f = AutoActiveTrain.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(aat, value);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        DispatcherFrame dispatcher = Mockito.mock(DispatcherFrame.class);
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        JUnitUtil.initDebugThrottleManager(InstanceManager.getDefault(InternalSystemConnectionMemo.class));
        b1 = new Block("IB1", "B1");
        b2 = new Block("IB2", "B2");
        b3 = new Block("IB3", "B3");
        for (Block b : new Block[]{b1, b2, b3}) {
            b.setLength(300.0f);
            b.setState(Block.UNOCCUPIED);
        }
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }

}
