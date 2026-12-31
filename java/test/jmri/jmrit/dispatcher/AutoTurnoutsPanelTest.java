package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import jmri.InstanceManager;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Which turnouts of the Block a train is standing in are checked against its
 * route, on a real panel: LEConnectTest.xml, where every turnout has both of
 * its legs in its own Block.
 * <ul>
 * <li>IT6, in Block 62, and IT7, in Block 32, each have a piece of track on
 * the throat and then an anchor point at the Block's boundary, with Block 61
 * and Block 31: the usual way to draw a turnout's Block. A train from there
 * comes to the turnout at its throat, so it is checked.
 * <li>IT8 and IT9 are inside Block 32, joined to its other turnouts: which
 * track of the Block a train is on is not known, so they are not checked.
 * </ul>
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class AutoTurnoutsPanelTest {

    private LayoutBlock block(String name) {
        LayoutBlock b = InstanceManager.getDefault(LayoutBlockManager.class).getLayoutBlock(name);
        assertNotNull(b, "Block " + name);
        return b;
    }

    private LayoutTurnout turnout(String name) {
        for (LayoutEditor panel : InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class)) {
            for (LayoutTurnout lt : panel.getLayoutTurnouts()) {
                if (name.equals(lt.getTurnoutName())) {
                    return lt;
                }
            }
        }
        return org.junit.jupiter.api.Assertions.fail("turnout " + name + " is not on the panel");
    }

    @Test
    public void testTurnoutMetAtItsThroatFromTheNextBlockIsChecked() {
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(turnout("IT6"), block("62"), block("61")), "IT6 from Block 61");
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(turnout("IT7"), block("32"), block("31")), "IT7 from Block 31");
    }

    @Test
    public void testSameTurnoutsFromAnyOtherBlockAreNotChecked() {
        // from anywhere else the train runs through them from a leg, and both legs are in the Block
        assertTrue(AutoTurnouts.dependsOnTrackOfBlock(turnout("IT6"), block("62"), block("31")), "IT6 from Block 31");
        assertTrue(AutoTurnouts.dependsOnTrackOfBlock(turnout("IT7"), block("32"), block("61")), "IT7 from Block 61");
    }

    @Test
    public void testTurnoutsInsideABlockAreNotChecked() {
        for (String from : new String[]{"31", "61", "62"}) {
            assertTrue(AutoTurnouts.dependsOnTrackOfBlock(turnout("IT8"), block("32"), block(from)), "IT8 from Block " + from);
            assertTrue(AutoTurnouts.dependsOnTrackOfBlock(turnout("IT9"), block("32"), block(from)), "IT9 from Block " + from);
        }
    }

    @BeforeEach
    public void setUp() throws jmri.JmriException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSensorManager();
        InstanceManager.getDefault(jmri.ConfigureManager.class).load(
                new File("java/test/jmri/jmrit/display/layoutEditor/valid/LEConnectTest.xml"));
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.closeAllPanels();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
