package jmri.jmrit.display.layoutEditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import jmri.InstanceManager;
import jmri.SignalMast;
import jmri.SignalMastLogic;
import jmri.SignalMastLogicManager;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.trainrecord.TrainTrackingChecks;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link SignalMastOffTrackCheck}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class SignalMastOffTrackCheckTest {

    private static List<Finding> check() {
        return ThreadingUtil.runOnGUIwithReturn(() -> new SignalMastOffTrackCheck().check());
    }

    private static LayoutEditor loadPanel() throws Exception {
        jmri.configurexml.ConfigXmlManager cm = new jmri.configurexml.ConfigXmlManager();
        assertTrue(cm.load(new File("java/test/jmri/jmrit/display/layoutEditor/load/DS-Sample-Layout-4-19-6.xml")),
                "panel loaded");
        JUnitUtil.waitFor(() -> !InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class).isEmpty(),
                "panel open");
        return InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class).iterator().next();
    }

    // a mast set at a block boundary on the panel, westbound, shown there,
    // with Signal Mast Logic that uses Layout Editor details
    private static PositionablePoint boundaryWithLogic(LayoutEditor panel) {
        SignalMastLogicManager smlm = InstanceManager.getDefault(SignalMastLogicManager.class);
        for (PositionablePoint pp : panel.getPositionablePoints()) {
            SignalMast mast = pp.getWestBoundSignalMast();
            if (mast != null && panel.containsSignalMast(mast)) {
                SignalMastLogic sml = smlm.getSignalMastLogic(mast);
                if (sml != null && !sml.getDestinationList().isEmpty()
                        && sml.useLayoutEditor(sml.getDestinationList().get(0))) {
                    return pp;
                }
            }
        }
        return null;
    }

    @Test
    public void testMastsOnTrack() throws Exception {
        loadPanel();
        assertEquals(List.of(), check(), "every mast on the sample panel is set on the track");
    }

    @Test
    public void testMastTakenOffTrack() throws Exception {
        LayoutEditor panel = loadPanel();
        PositionablePoint pp = boundaryWithLogic(panel);
        assertNotNull(pp, "sample panel has a mast at a block boundary with Signal Mast Logic");
        SignalMast mast = pp.getWestBoundSignalMast();

        ThreadingUtil.runOnGUI(() -> pp.setWestBoundSignalMast(""));

        List<Finding> found = check();
        assertEquals(1, found.size(), "found " + found);
        assertEquals(Kind.SIGNAL_MAST_OFF_TRACK, found.get(0).getKind());
        assertEquals(mast, found.get(0).getSubject());
        assertTrue(found.get(0).getMessage().contains(panel.getLayoutName()), found.get(0).getMessage());

        // listed in the Set-up Checks window with train tracking's own
        assertTrue(ThreadingUtil.runOnGUIwithReturn(() -> TrainTrackingChecks.run()).stream()
                .anyMatch(f -> f.getKind() == Kind.SIGNAL_MAST_OFF_TRACK && f.getSubject() == mast),
                "listed with the other set-up checks");
    }

    @Test
    public void testMastTakenOffPanel() throws Exception {
        LayoutEditor panel = loadPanel();
        PositionablePoint pp = boundaryWithLogic(panel);
        assertNotNull(pp, "sample panel has a mast at a block boundary with Signal Mast Logic");
        SignalMast mast = pp.getWestBoundSignalMast();

        ThreadingUtil.runOnGUI(() -> {
            pp.setWestBoundSignalMast("");
            for (jmri.jmrit.display.SignalMastIcon icon : new java.util.ArrayList<>(panel.getSignalMastList())) {
                if (icon.getSignalMast() == mast) {
                    panel.removeFromContents(icon);
                }
            }
        });

        List<Finding> found = check();
        assertEquals(1, found.size(), "found " + found);
        assertEquals(mast, found.get(0).getSubject());
        assertTrue(found.get(0).getMessage().contains("isn't on any Layout Editor panel"), found.get(0).getMessage());
    }

    @Test
    public void testMastSetByLogixNotReported() throws Exception {
        LayoutEditor panel = loadPanel();
        PositionablePoint pp = boundaryWithLogic(panel);
        assertNotNull(pp, "sample panel has a mast at a block boundary with Signal Mast Logic");
        SignalMast mast = pp.getWestBoundSignalMast();

        // without Signal Mast Logic the mast needn't be on the track
        ThreadingUtil.runOnGUI(() -> {
            InstanceManager.getDefault(SignalMastLogicManager.class).removeSignalMastLogic(
                    InstanceManager.getDefault(SignalMastLogicManager.class).getSignalMastLogic(mast));
            for (SignalMastLogic sml : new java.util.ArrayList<>(
                    InstanceManager.getDefault(SignalMastLogicManager.class).getSignalMastLogicList())) {
                if (sml.getDestinationList().contains(mast)) {
                    sml.removeDestination(mast);
                }
            }
            pp.setWestBoundSignalMast("");
        });

        assertEquals(List.of(), check(), "a mast no Signal Mast Logic places by Layout Editor isn't reported");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initMemoryManager();
    }

    @AfterEach
    public void tearDown() {
        for (LayoutEditor panel : InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class)) {
            JUnitUtil.dispose(panel);
        }
        JUnitUtil.clearRouteThreads();
        JUnitUtil.clearTurnoutThreads();
        JUnitUtil.removeMatchingThreads("Routing stabilising timer");
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
