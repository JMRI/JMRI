package jmri.jmrit.display.layoutEditor.configurexml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.geom.Point2D;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LayoutTrack;
import jmri.jmrit.display.layoutEditor.LayoutTurntable;
import jmri.jmrit.display.layoutEditor.LayoutTurntableView;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.Assert;
import org.junit.jupiter.api.*;
import org.jdom2.Element;

/**
 * @author   Paul Bender  Copyright (C) 2016
 * @author   Bob Jacobsen Copyright (C) 2020
 */
public class LayoutTurntableViewXmlTest {

    private LayoutEditor le;

    @Test
    public void testCtor(){
      Assert.assertNotNull("LayoutTurntableXml constructor", new LayoutTurntableViewXml());
    }

    /**
     * How the bridge turns is stored only when it isn't the default, so the
     * files of turntables that don't set it are unchanged, and is loaded
     * back.
     */
    @Test
    @DisabledIfHeadless
    public void testBridgeTurnStoredAndLoaded() {
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initLayoutBlockManager();
        le = ThreadingUtil.runOnGUIwithReturn(() -> new LayoutEditor("Turntable Xml Test"));
        LayoutTurntableView view = ThreadingUtil.runOnGUIwithReturn(() -> {
            LayoutTurntable t = new LayoutTurntable("TT1", le);
            LayoutTurntableView v = new LayoutTurntableView(t, new Point2D.Double(50.0, 50.0), le);
            le.addLayoutTrack(t, v);
            return v;
        });
        LayoutTurntableViewXml xml = new LayoutTurntableViewXml();
        Element element = ThreadingUtil.runOnGUIwithReturn(() -> xml.store(view));
        assertNull(element.getAttribute("bridgeTurn"), "the default is not stored");

        ThreadingUtil.runOnGUI(() -> view.getTurntable().setBridgeTurn(LayoutTurntable.BridgeTurn.SHORTER_WAY));
        Element stored = ThreadingUtil.runOnGUIwithReturn(() -> xml.store(view));
        assertEquals("SHORTER_WAY", stored.getAttributeValue("bridgeTurn"));

        stored.setAttribute("ident", "TT2");
        ThreadingUtil.runOnGUI(() -> xml.load(stored, le));
        LayoutTurntable loaded = null;
        for (LayoutTrack t : le.getLayoutTracks()) {
            if (t instanceof LayoutTurntable && "TT2".equals(t.getId())) {
                loaded = (LayoutTurntable) t;
            }
        }
        Assert.assertNotNull("loaded", loaded);
        assertEquals(LayoutTurntable.BridgeTurn.SHORTER_WAY, loaded.getBridgeTurn());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        if (le != null) {
            JUnitUtil.dispose(le);
            le = null;
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
