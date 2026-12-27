package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for OBlocksFollowBlocks.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class OBlocksFollowBlocksTest {

    private Sensor s1;
    private Sensor s2;

    /** A new sensor or length on the Block goes on the OBlock of the same name. */
    @Test
    public void testFollowsTheBlock() {
        Block b = block("IB1", "Main", s1, 500);
        OBlock ob = oblock("OB1", "Main", s1, 500);

        b.setSensor(s2.getSystemName());
        assertSame(s2, ob.getSensor());

        b.setLength(800);
        assertEquals(800, ob.getLengthMm(), 0.1);

        b.setSensor(null);
        assertNull(ob.getSensor());
    }

    /**
     * Layout Editor sets the sensor without the Block saying so: the OBlock
     * follows as soon as the Block next changes, here when the new sensor
     * reports.
     */
    @Test
    public void testSensorSetByLayoutEditor() throws jmri.JmriException {
        Block b = block("IB1", "Main", s1, 500);
        OBlock ob = oblock("OB1", "Main", s1, 500);

        b.setNamedSensor(InstanceManager.getDefault(jmri.NamedBeanHandleManager.class)
                .getNamedBeanHandle(s2.getSystemName(), s2));
        s2.setState(Sensor.ACTIVE);
        assertSame(s2, ob.getSensor());
        assertEquals(Block.OCCUPIED, ob.getState() & Block.OCCUPIED);
    }

    /** An OBlock set differently on purpose keeps its own sensor and length. */
    @Test
    public void testOwnSettingsStay() {
        Block b = block("IB1", "Main", s1, 500);
        Sensor mine = InstanceManager.sensorManagerInstance().provideSensor("IS9");
        OBlock ob = oblock("OB1", "Main", mine, 300);

        b.setSensor(s2.getSystemName());
        b.setLength(800);
        assertSame(mine, ob.getSensor());
        assertEquals(300, ob.getLengthMm(), 0.1);
    }

    /**
     * A Block made after the OBlocks, as Layout Editor makes them when its
     * panel is loaded after the OBlocks, is followed too, and another name is
     * not.
     */
    @Test
    public void testBlockMadeLater() {
        block("IB7", "Other", s2, 100); // the Blocks loaded before the OBlocks, as in a panel file
        OBlock ob = oblock("OB1", "Main", s1, 500);
        oblock("OB2", "Branch", s1, 500);
        Block b = block("IB1", "Main", s1, 500);

        b.setSensor(s2.getSystemName());
        assertSame(s2, ob.getSensor());
        assertSame(s1, InstanceManager.getDefault(OBlockManager.class).getByUserName("Branch").getSensor());
    }

    /** Once the manager is disposed, nothing follows. */
    @Test
    public void testStopsWithTheManager() {
        Block b = block("IB1", "Main", s1, 500);
        OBlock ob = oblock("OB1", "Main", s1, 500);
        InstanceManager.getDefault(OBlockManager.class).dispose();

        b.setSensor(s2.getSystemName());
        assertSame(s1, ob.getSensor());
    }

    private static Block block(String system, String user, Sensor s, float length) {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock(system);
        b.setUserName(user);
        b.setSensor(s.getSystemName());
        b.setLength(length);
        return b;
    }

    private static OBlock oblock(String system, String user, Sensor s, float length) {
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).provideOBlock(system);
        ob.setUserName(user);
        ob.setSensor(s.getSystemName());
        ob.setLength(length);
        return ob;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        s1 = InstanceManager.sensorManagerInstance().provideSensor("IS1");
        s2 = InstanceManager.sensorManagerInstance().provideSensor("IS2");
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
