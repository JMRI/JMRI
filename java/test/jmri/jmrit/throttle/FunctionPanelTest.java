package jmri.jmrit.throttle;

import java.io.File;
import java.io.IOException;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.LocoAddress;
import jmri.ThrottleListener;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.symbolicprog.ProgrammerConfigManager;
import jmri.jmrit.throttle.implementation.ThrottleFrame;
import jmri.jmrit.throttle.panels.FunctionButton;
import jmri.jmrit.throttle.panels.FunctionPanel;
import jmri.profile.NullProfile;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Test simple functioning of FunctionPanel
 *
 * @author Paul Bender Copyright (C) 2016
 */
@DisabledIfSystemProperty(named ="java.awt.headless", matches ="true")
public class FunctionPanelTest {

    FunctionPanel frame = null; // not a panel despite class name

    @Test
    public void testCtor() {
        Assert.assertNotNull("exists", frame);
    }

    @Test
    public void testGetFunctionButtons() {
        Assert.assertNotNull(frame);
        FunctionButton fba[] = frame.getFunctionButtons();
        Assert.assertNotNull("Function Button Array exists", fba);        
    }

    /**
     * Saving a throttle to its roster entry, as saving a layout of throttles
     * does, leaves a function without a label as it is.
     */
    @Test
    public void testOnlyLabelsGivenAreSavedToTheRoster(@TempDir File folder) throws IOException {
        // the roster is saved: in a folder of its own, not where later tests look for theirs
        JUnitUtil.resetProfileManager(new NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        InstanceManager.setDefault(ProgrammerConfigManager.class, new ProgrammerConfigManager());
        RosterEntry loco = new RosterEntry("tank.xml");
        loco.setId("Tank");
        loco.setDccAddress("3");
        loco.setFunctionLabel(3, "Whistle");
        Roster.getDefault().addEntry(loco);
        ThrottleFrame throttle = ThreadingUtil.runOnGUIwithReturn(() -> {
            ThrottleFrame f = (ThrottleFrame) InstanceManager.getDefault(ThrottleFrameManager.class).createThrottleFrame();
            f.setRosterEntry(loco);
            return f;
        });
        JUnitUtil.waitFor(() -> throttle.getThrottle() != null, "the loco's throttle");
        ThreadingUtil.runOnGUI(() -> {
            FunctionButton[] buttons = buttons(throttle);
            Assert.assertEquals("a function with no label", "F4", buttons[4].getButtonLabel());
            buttons[5].setButtonLabel("Couplers"); // as its user edits it
            throttle.saveRosterChanges();
        });
        Assert.assertEquals("Whistle", loco.getFunctionLabel(3));
        Assert.assertEquals("Couplers", loco.getFunctionLabel(5));
        for (int fn : new int[]{0, 1, 2, 4, 28}) {
            Assert.assertNull("F" + fn + " has no label", loco.getFunctionLabel(fn));
        }
        JUnitUtil.dispose(throttle.getThrottleControllersContainer());
    }

    private static FunctionButton[] buttons(java.awt.Container c) {
        for (java.awt.Component x : c.getComponents()) {
            if (x instanceof FunctionPanel) {
                return ((FunctionPanel) x).getFunctionButtons();
            }
            FunctionButton[] found = x instanceof java.awt.Container ? buttons((java.awt.Container) x) : null;
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /**
     * A function changed on another thread is shown on the GUI thread.
     *
     * @throws InterruptedException if interrupted while holding the GUI thread
     */
    @Test
    public void testFunctionChangeOnOtherThreadShownOnGuiThread() throws InterruptedException {
        DccThrottle[] throttle = new DccThrottle[1];
        InstanceManager.throttleManagerInstance().requestThrottle(3, new ThrottleListener() {
            @Override
            public void notifyThrottleFound(DccThrottle t) {
                throttle[0] = t;
            }

            @Override
            public void notifyFailedThrottleRequest(LocoAddress address, String reason) {
            }

            @Override
            public void notifyDecisionRequired(LocoAddress address, DecisionType question) {
            }
        });
        Assert.assertNotNull(throttle[0]);
        ThreadingUtil.runOnGUI(() -> frame.notifyAddressThrottleFound(throttle[0]));
        FunctionButton f1 = null;
        for (FunctionButton b : frame.getFunctionButtons()) {
            if (b.getIdentity() == 1) {
                f1 = b;
            }
        }
        Assert.assertNotNull("button for F1", f1);
        FunctionButton button = f1;
        boolean before = ThreadingUtil.runOnGUIwithReturn(button::getState);
        boolean whileHeld;
        try (GuiThreadHold hold = new GuiThreadHold()) {
            throttle[0].setFunction(1, !before); // on this thread, not the GUI thread
            whileHeld = button.getState();
        }
        Assert.assertEquals("button not changed off the GUI thread", before, whileHeld);
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(() -> button.getState() != before),
            "button follows the throttle");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initDebugThrottleManager();
        frame = new FunctionPanel();
    }

    @AfterEach
    public void tearDown() {
        if (frame != null) {
            frame.dispose();
        }
        JUnitUtil.resetWindows(false, false);
        JUnitUtil.tearDown();
    }
}
