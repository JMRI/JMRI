package jmri;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link TrackPosition}: kept as a bean's properties, read back,
 * and taken away.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrackPositionTest {

    private Block a;
    private Block b;
    private Sensor s;

    @Test
    public void testSetReadAndClear() {
        new TrackPosition(a, b, 250.5).setOn(s);
        TrackPosition p = TrackPosition.of(s).orElseThrow();
        assertEquals(a, p.getBlock());
        assertEquals(b, p.getFrom());
        assertEquals(250.5, p.getMm(), 0.0);
        assertEquals(new TrackPosition(a, b, 250.5), p);

        new TrackPosition(a, null, 0.0).setOn(s);
        p = TrackPosition.of(s).orElseThrow();
        assertNull(p.getFrom(), "from the end of the track");

        TrackPosition.clearOn(s);
        assertFalse(TrackPosition.of(s).isPresent());
        assertFalse(s.getPropertyKeys().contains(TrackPosition.PROPERTY_BLOCK));
    }

    @Test
    public void testNotReadWhenItsBlockHasGone() {
        new TrackPosition(a, b, 100.0).setOn(s);
        InstanceManager.getDefault(BlockManager.class).deregister(b);
        assertFalse(TrackPosition.of(s).isPresent(), "measured from a Block that no longer exists");
    }

    @Test
    public void testNotReadWhenNotANumber() {
        new TrackPosition(a, b, 100.0).setOn(s);
        s.setProperty(TrackPosition.PROPERTY_MM, "far");
        assertFalse(TrackPosition.of(s).isPresent());
    }

    @Test
    public void testRefused() {
        assertThrows(IllegalArgumentException.class, () -> new TrackPosition(a, a, 10.0), "from itself");
        assertThrows(IllegalArgumentException.class, () -> new TrackPosition(a, b, -1.0), "less than 0");
        assertThrows(IllegalArgumentException.class, () -> new TrackPosition(a, b, Double.NaN), "not a number");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        a = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB2");
        s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
    }

    @AfterEach
    public void tearDown() {
        a = null;
        b = null;
        s = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
