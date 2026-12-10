package jmri.jmrit.dispatcher;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SignalMast;
import jmri.Transit;
import jmri.implementation.DefaultSection;
import jmri.implementation.VirtualSignalMast;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A train stopping for a Signal Mast with a distance to stop short of it
 * stops that far short of the mast, which may be part way along the Section.
 * A mast without one is stopped for as before.
 * <p>
 * The Section has three Blocks of 300 mm; the mast protects the third, so it
 * is 600 mm into the Section.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoActiveTrainStopShortOfMastTest {

    private Block b1;
    private Block b2;
    private Block b3;
    private Section section;
    private AllocatedSection allocated;
    private SignalMast mast;
    private AutoActiveTrain aat;
    private AutoActiveTrain.AutoEngineer engineer;

    @Test
    public void testNoSettingIsNotUsed() {
        assertNull(SignalMastStopShort.get(mast), "no setting");
        assertEquals(-1.0f, AutoActiveTrain.stopShortOfMastMm(mast, allocated, b3), 0.0001f);
    }

    @Test
    public void testStopsShortOfAMastPartWayAlongTheSection() {
        SignalMastStopShort.set(mast, 100.0f);
        assertEquals(500.0f, AutoActiveTrain.stopShortOfMastMm(mast, allocated, b3), 0.0001f);
        SignalMastStopShort.set(mast, 0.0f);
        assertEquals(600.0f, AutoActiveTrain.stopShortOfMastMm(mast, allocated, b3), 0.0001f, "at the mast");
        SignalMastStopShort.set(mast, 800.0f);
        assertEquals(0.0f, AutoActiveTrain.stopShortOfMastMm(mast, allocated, b3), 0.0001f,
                "never before the start of the Section");
    }

    @Test
    public void testMastBeyondTheSectionIsAtItsEnd() {
        SignalMastStopShort.set(mast, 100.0f);
        Block beyond = new Block("IB4", "B4");
        beyond.setLength(300.0f);
        assertEquals(800.0f, AutoActiveTrain.stopShortOfMastMm(mast, allocated, beyond), 0.0001f);
        assertEquals(800.0f, AutoActiveTrain.stopShortOfMastMm(mast, allocated, null), 0.0001f);
    }

    @Test
    public void testInReverseTheMastIsMeasuredFromTheOtherEnd() {
        SignalMastStopShort.set(mast, 100.0f);
        section.setState(Section.REVERSE);
        // travelling B3, B2, B1: the mast protecting B1 is 600 mm in
        assertEquals(500.0f, AutoActiveTrain.stopShortOfMastMm(mast, allocated, b1), 0.0001f);
    }

    @Test
    public void testABlockWithNoLengthStopsAsBefore() {
        SignalMastStopShort.set(mast, 100.0f);
        b2.setLength(0.0f);
        assertEquals(-1.0f, AutoActiveTrain.stopShortOfMastMm(mast, allocated, b3), 0.0001f);
    }

    @Test
    public void testSettingKeptAsAMastProperty() {
        SignalMastStopShort.set(mast, 25.4f);
        assertEquals("25.4", mast.getProperty(SignalMastStopShort.PROPERTY), "kept for the panel file");
        mast.setProperty(SignalMastStopShort.PROPERTY, "not a distance");
        assertNull(SignalMastStopShort.get(mast));
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("Signal Mast");
        SignalMastStopShort.set(mast, null);
        assertFalse(mast.getPropertyKeys().contains(SignalMastStopShort.PROPERTY), "cleared");
    }

    /**
     * Stopping for the mast, with the Section's stop point beyond it and a
     * stopping sensor, the train stops by distance short of the mast and not
     * on the sensor.
     */
    @Test
    public void testStopsShortOfTheMastNotAtTheStopPoint() throws Exception {
        SignalMastStopShort.set(mast, 100.0f);
        assertTrue(planStopForMast(mast), "stop planned");
        // the head is at the start of B2, 300 mm in: 200 mm to go
        Mockito.verify(engineer).slowOverDistance(ArgumentMatchers.floatThat(f -> Math.abs(f - 200.0f) < 0.01f),
                ArgumentMatchers.eq(false));
    }

    /** A stop point short of the mast's own is kept, with its sensor. */
    @Test
    public void testNearerStopPointIsKept() throws Exception {
        SignalMastStopShort.set(mast, 100.0f);
        section.setStopPointMm(Section.FORWARD, 450.0f);
        assertTrue(planStopForMast(mast), "stop planned");
        Mockito.verify(engineer).slowOverDistance(ArgumentMatchers.floatThat(f -> Math.abs(f - 150.0f) < 0.01f),
                ArgumentMatchers.eq(true));
    }

    /** Without the setting, the stop is planned as before: at the stop point, on the sensor. */
    @Test
    public void testWithoutTheSettingAsBefore() throws Exception {
        assertTrue(planStopForMast(mast), "stop planned");
        Mockito.verify(engineer).slowOverDistance(ArgumentMatchers.floatThat(f -> Math.abs(f - 450.0f) < 0.01f),
                ArgumentMatchers.eq(true));
    }

    /** Without a stop point or the setting, the train does not stop by distance, as before. */
    @Test
    public void testNoStopPointNoSettingNotByDistance() throws Exception {
        section.setStopPointMm(Section.FORWARD, 0.0f);
        assertFalse(planStopForMast(mast), "stops in the usual way");
    }

    /** Without a stop point, the setting alone has the train stop short of the mast. */
    @Test
    public void testSettingWithoutAStopPoint() throws Exception {
        section.setStopPointMm(Section.FORWARD, 0.0f);
        SignalMastStopShort.set(mast, 50.0f);
        assertTrue(planStopForMast(mast), "stop planned");
        Mockito.verify(engineer).slowOverDistance(ArgumentMatchers.floatThat(f -> Math.abs(f - 250.0f) < 0.01f),
                ArgumentMatchers.eq(false));
    }

    /**
     * A train already stopping by distance further on in the Section, at its
     * stop point on the sensor, when the mast goes to Stop, stops short of
     * the mast instead.
     */
    @Test
    public void testAlreadyStoppingFurtherOnStopsShortOfTheMast() throws Exception {
        SignalMastStopShort.set(mast, 100.0f);
        alreadyStoppingAt(750.0f);
        Method stop = AutoActiveTrain.class.getDeclaredMethod("stopInCurrentSection", int.class, SignalMast.class);
        stop.setAccessible(true);
        stop.invoke(aat, AutoActiveTrain.NO_TASK, mast);
        Mockito.verify(engineer).slowOverDistance(ArgumentMatchers.floatThat(f -> Math.abs(f - 200.0f) < 0.01f),
                ArgumentMatchers.eq(false));
    }

    /** Without the setting, or with the stop already short of the mast, the stop is left alone. */
    @Test
    public void testAlreadyStoppingLeftAlone() throws Exception {
        Method nearer = AutoActiveTrain.class.getDeclaredMethod("nearerStopShortOfMast", SignalMast.class);
        nearer.setAccessible(true);
        alreadyStoppingAt(750.0f);
        assertFalse((Boolean) nearer.invoke(aat, mast), "no setting");
        SignalMastStopShort.set(mast, 100.0f);
        alreadyStoppingAt(450.0f);
        assertFalse((Boolean) nearer.invoke(aat, mast), "already short of the mast");
        Mockito.verify(engineer, Mockito.never()).slowOverDistance(ArgumentMatchers.anyFloat(),
                ArgumentMatchers.anyBoolean());
    }

    private void alreadyStoppingAt(float mm) throws ReflectiveOperationException {
        setField("_stoppingUsingSpeedProfile", true);
        setField("_distanceStopSection", allocated);
        setField("_distanceStopMm", mm);
        setField("_distanceStopToMinimum", true);
    }

    private boolean planStopForMast(SignalMast m) throws Exception {
        setField("_stopForMast", m);
        Method plan = AutoActiveTrain.class.getDeclaredMethod("planStopByDistance", int.class, boolean.class);
        plan.setAccessible(true);
        try {
            return (Boolean) plan.invoke(aat, AutoActiveTrain.NO_TASK, false);
        } finally {
            setField("_stopForMast", null);
        }
    }

    private void setField(String name, Object value) throws ReflectiveOperationException {
        Field f = AutoActiveTrain.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(aat, value);
    }

    @BeforeEach
    public void setUp() throws Exception {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        DispatcherFrame dispatcher = Mockito.mock(DispatcherFrame.class);
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        b1 = new Block("IB1", "B1");
        b2 = new Block("IB2", "B2");
        b3 = new Block("IB3", "B3");
        section = new DefaultSection("IY1", "S1");
        for (Block b : new Block[]{b1, b2, b3}) {
            b.setLength(300.0f);
            b.setState(Block.UNOCCUPIED);
            section.addBlock(b);
        }
        section.setState(Section.FORWARD);
        section.setStopPointMm(Section.FORWARD, 750.0f);
        jmri.Sensor stop = InstanceManager.getDefault(jmri.SensorManager.class).provideSensor("IS_STOP");
        section.setForwardStoppingSensorName(stop.getSystemName());
        mast = new VirtualSignalMast("IF$vsm:basic:one-searchlight($1)", "Mast");

        Transit transit = new jmri.implementation.DefaultTransit("TT1");
        ActiveTrain at = new ActiveTrain(transit, "Train", ActiveTrain.USER);
        at.setUseStopSensor(true);
        aat = new AutoActiveTrain(at);
        setField("_dispatcher", dispatcher);
        allocated = new AllocatedSection(section, at, 1, null, 0);

        RosterEntry re = new RosterEntry();
        RosterSpeedProfile profile = Mockito.mock(RosterSpeedProfile.class);
        Mockito.when(profile.getRosterEntry()).thenReturn(re);
        Mockito.when(profile.hasForwardSpeeds()).thenReturn(true);
        Mockito.when(profile.hasReverseSpeeds()).thenReturn(true);
        re.setSpeedProfile(profile);
        setField("re", re);
        engineer = Mockito.mock(AutoActiveTrain.AutoEngineer.class);
        Mockito.when(engineer.getIsForward()).thenReturn(true);
        setField("_autoEngineer", engineer);
        setField("_currentAllocatedSection", allocated);
        setField("_currentBlock", b2);
        setField("_conSignalProtectedBlock", b3);
    }

    @AfterEach
    public void tearDown() throws Exception {
        // let the wait for the train to stop end
        setField("_waitForTrainToStop", null);
        setField("_autoEngineer", null);
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }

}
