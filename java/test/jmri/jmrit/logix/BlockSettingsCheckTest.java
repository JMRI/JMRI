package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.SensorManager;
import jmri.jmrit.trainrecord.TrainTrackingChecks;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link BlockSettingsCheck}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BlockSettingsCheckTest {

    private static List<Finding> check() {
        return ThreadingUtil.runOnGUIwithReturn(() -> new BlockSettingsCheck().check());
    }

    @Test
    public void testNothingToReport() {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        b.setUserName("West");
        b.setSensor("IS1");
        b.setLength(1000);
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "West");
        ob.setSensor("IS1");
        ob.setLength(1020);
        b.setBlockSpeedName("Normal");
        assertTrue(check().isEmpty(), check().toString());
    }

    @Test
    public void testSameNameDifferentSensors() {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        b.setUserName("West");
        b.setSensor("IS1");
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "West");
        ob.setSensor("IS2");
        List<Finding> found = check();
        assertEquals(1, found.size(), found.toString());
        assertEquals(Kind.SETTINGS_DISAGREE, found.get(0).getKind());
        assertSame(b, found.get(0).getSubject());
        assertEquals(List.of(ob), found.get(0).getRelated());
        assertTrue(found.get(0).getMessage().contains("IS1") && found.get(0).getMessage().contains("IS2"));
    }

    @Test
    public void testSameTrackDifferentLengths() {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        b.setSensor("IS1");
        b.setLength(1000);
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "East");
        ob.setSensor("IS1");
        ob.setLength(1200);
        List<Finding> found = check();
        assertEquals(1, found.size(), found.toString());
        assertTrue(found.get(0).getMessage().contains("1000 mm") && found.get(0).getMessage().contains("1200 mm"),
                found.get(0).getMessage());
    }

    @Test
    public void testUnknownSpeedNames() {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        b.setBlockSpeedName("Warp");
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "East");
        ob.setBlockSpeedName("Slow");
        List<Finding> found = check();
        assertEquals(1, found.size(), found.toString());
        assertSame(b, found.get(0).getSubject());
        assertTrue(found.get(0).getMessage().contains("Warp"), found.get(0).getMessage());
    }

    @Test
    public void testListedWithTrainTrackingChecks() {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        b.setBlockSpeedName("Warp");
        List<Finding> all = ThreadingUtil.runOnGUIwithReturn(TrainTrackingChecks::run);
        assertTrue(all.stream().anyMatch(f -> f.getMessage().contains("Warp")), all.toString());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initOBlockManager();
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS2");
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
