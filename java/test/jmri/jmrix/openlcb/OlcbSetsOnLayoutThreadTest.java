package jmri.jmrix.openlcb;

import java.util.ArrayList;
import java.util.List;

import jmri.Light;
import jmri.PowerManager;
import jmri.Sensor;
import jmri.Turnout;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.openlcb.implementations.BitProducerConsumer;
import org.openlcb.implementations.VersionedValueListener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OpenLCB sensors, turnouts, lights and the power manager set the library's
 * value only on the layout thread (Swing thread), which handles every message
 * for it, even when they are set from another thread; and the set is made by
 * the time it returns. Set on another thread, a value could be lost, or
 * overtaken by the echo of an earlier set.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class OlcbSetsOnLayoutThreadTest {

    private OlcbTestInterface t;

    /** Records whether each change of a value was made on the layout thread. */
    private static List<Boolean> watch(BitProducerConsumer pc) {
        List<Boolean> onLayout = new ArrayList<>();
        new VersionedValueListener<Boolean>(pc.getValue()) {
            @Override
            public void update(Boolean value) {
                synchronized (onLayout) {
                    onLayout.add(ThreadingUtil.isLayoutThread());
                }
            }
        };
        return onLayout;
    }

    private static void assertAllOnLayout(List<Boolean> onLayout, int atLeast) {
        synchronized (onLayout) {
            assertTrue(onLayout.size() >= atLeast, "changes seen: " + onLayout.size());
            assertFalse(onLayout.contains(Boolean.FALSE), "set off the layout thread: " + onLayout);
        }
    }

    @Test
    public void testSensor() {
        assertFalse(ThreadingUtil.isLayoutThread(), "the test sets from another thread");
        OlcbSensor s = new OlcbSensor("M", "1.2.3.4.5.6.7.8;1.2.3.4.5.6.7.9", t.systemConnectionMemo);
        s.finishLoad();
        List<Boolean> onLayout = watch(s.pc);
        s.setKnownState(Sensor.ACTIVE);
        assertEquals(Sensor.ACTIVE, s.getKnownState(), "set when it returns");
        t.flush();
        assertEquals(Sensor.ACTIVE, s.getKnownState(), "kept once its event is sent");
        s.setKnownState(Sensor.INACTIVE);
        assertEquals(Sensor.INACTIVE, s.getKnownState(), "set when it returns");
        assertAllOnLayout(onLayout, 2);
        t.flush();
        assertEquals(Sensor.INACTIVE, s.getKnownState(), "not changed back by its own events");
        s.dispose();
    }

    @Test
    public void testTurnout() {
        OlcbTurnout to = new OlcbTurnout("M", "1.2.3.4.5.6.7.8;1.2.3.4.5.6.7.9", t.systemConnectionMemo);
        to.finishLoad();
        List<Boolean> onLayout = watch(to.pc);
        to.setCommandedState(Turnout.THROWN);
        assertEquals(Turnout.THROWN, to.getKnownState(), "set when it returns");
        t.flush();
        assertEquals(Turnout.THROWN, to.getKnownState(), "kept once its event is sent");
        to.setCommandedState(Turnout.CLOSED);
        assertEquals(Turnout.CLOSED, to.getKnownState(), "set when it returns");
        assertAllOnLayout(onLayout, 2);
        t.flush();
        assertEquals(Turnout.CLOSED, to.getKnownState(), "not changed back by its own events");
        to.dispose();
    }

    @Test
    public void testLight() {
        OlcbLight l = new OlcbLight("M", "1.2.3.4.5.6.7.8;1.2.3.4.5.6.7.9", t.systemConnectionMemo);
        l.finishLoad();
        List<Boolean> onLayout = watch(l.pc);
        l.setState(Light.ON);
        assertEquals(Light.ON, l.getState());
        t.flush();
        l.setState(Light.OFF);
        assertEquals(Light.OFF, l.getState());
        assertAllOnLayout(onLayout, 2);
        l.dispose();
    }

    @Test
    public void testPower() throws Exception {
        OlcbPowerManager pm = new OlcbPowerManager(t.systemConnectionMemo);
        List<Boolean> onLayout = watch(pm.pc);
        pm.setPower(PowerManager.ON);
        assertEquals(PowerManager.ON, pm.getPower(), "set when it returns");
        t.flush();
        pm.setPower(PowerManager.OFF);
        assertEquals(PowerManager.OFF, pm.getPower(), "set when it returns");
        assertAllOnLayout(onLayout, 2);
        pm.dispose();
    }

    @Test
    public void testSetOnTheLayoutThreadAsBefore() {
        OlcbSensor s = new OlcbSensor("M", "1.2.3.4.5.6.7.8;1.2.3.4.5.6.7.9", t.systemConnectionMemo);
        s.finishLoad();
        List<Boolean> onLayout = watch(s.pc);
        ThreadingUtil.runOnLayout(() -> {
            s.setKnownState(Sensor.ACTIVE);
            assertEquals(Sensor.ACTIVE, s.getKnownState(), "set at once");
        });
        assertAllOnLayout(onLayout, 1);
        s.dispose();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        t = new OlcbTestInterface(new OlcbTestInterface.CreateConfigurationManager());
        t.waitForStartup();
    }

    @AfterEach
    public void tearDown() {
        t.dispose();
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }

}
