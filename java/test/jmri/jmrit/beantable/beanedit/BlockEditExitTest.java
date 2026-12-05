package jmri.jmrit.beantable.beanedit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.jmrit.trainrecord.BlockExits;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * The Edit Block window's Trains Can Leave onto Undetected Track setting.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BlockEditExitTest {

    @Test
    public void testExitSettingShownAndSaved() {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        BlockEditAction t = new BlockEditAction();
        t.setBean(b);
        BeanItemPanel physical = t.physicalDetails();
        physical.resetField();
        assertEquals(3, t.exitField.getItemCount());
        assertEquals("As the panel shows (no)", t.exitField.getItemAt(0), "no panel: no exit found");
        assertEquals(0, t.exitField.getSelectedIndex(), "going by the panels");

        t.exitField.setSelectedIndex(1);
        physical.saveItem();
        assertEquals(Boolean.TRUE, BlockExits.getSetting(b), "Yes");
        t.exitField.setSelectedIndex(2);
        physical.saveItem();
        assertEquals(Boolean.FALSE, BlockExits.getSetting(b), "No");
        t.exitField.setSelectedIndex(1);
        physical.resetField();
        assertEquals(2, t.exitField.getSelectedIndex(), "Reset shows what is saved");
        t.exitField.setSelectedIndex(0);
        physical.saveItem();
        assertNull(BlockExits.getSetting(b), "back to the panels");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
