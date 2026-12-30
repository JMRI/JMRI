package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.SensorManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JCheckBoxOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

/**
 * Tests for the Train Tracking Set-up Checks window.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class SetUpChecksFrameTest {

    private SetUpChecksFrame open() {
        ThreadingUtil.runOnGUI(() -> new SetUpChecksFrame.Action().actionPerformed(null));
        return InstanceManager.getOptionalDefault(SetUpChecksFrame.class).orElse(null);
    }

    @Test
    public void testListsFindingsAndChecksAgain() {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        b.setUserName("Platform 1");
        b.setSensor(InstanceManager.getDefault(SensorManager.class).provideSensor("IS1").getSystemName());

        SetUpChecksFrame f = open();
        assertNotNull(f, "opened");
        assertTrue(f.isVisible(), "shown");
        assertEquals(1, f.getTable().getRowCount(), "one finding: a detected Block with no paths");
        assertEquals("Platform 1", f.getTable().getValueAt(0, 0), "for the Block, by its name");
        assertTrue(f.getTable().getValueAt(0, 1).toString().contains("no paths"), "what is wrong");
        assertTrue(f.getSummary().startsWith("1 problem found"), f.getSummary());

        ThreadingUtil.runOnGUI(() -> b.setSensor(null));
        assertSame(f, open(), "the same window, checked again");
        assertEquals(0, f.getTable().getRowCount(), "nothing found once the Block has no detector");
        assertEquals(Bundle.getMessage("SetUpChecksNone"), f.getSummary());

        ThreadingUtil.runOnGUI(f::dispose);
        assertFalse(InstanceManager.getOptionalDefault(SetUpChecksFrame.class).isPresent(), "forgotten when closed");
    }

    @Test
    public void testSeveralFound() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        for (String n : new String[]{"1", "2"}) {
            InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + n)
                    .setSensor(sm.provideSensor("IS" + n).getSystemName());
        }
        SetUpChecksFrame f = open();
        assertNotNull(f, "opened");
        assertEquals(2, f.getTable().getRowCount());
        assertTrue(f.getSummary().startsWith("2 problems found"), f.getSummary());
        ThreadingUtil.runOnGUI(f::dispose);
    }

    @Test
    public void testTrainNamed() {
        ThreadingUtil.runOnGUI(() -> InstanceManager.getDefault(jmri.TrainRecordManager.class).newRecord("Goods"));
        SetUpChecksFrame f = open();
        assertNotNull(f, "opened");
        assertEquals("Goods", f.getTable().getValueAt(0, 0), "for the train, by its name");
        ThreadingUtil.runOnGUI(f::dispose);
    }

    private Block detected(String n) {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + n);
        b.setUserName("Platform " + n);
        b.setSensor(InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + n).getSystemName());
        return b;
    }

    private void select(SetUpChecksFrame f, String about) {
        ThreadingUtil.runOnGUI(() -> {
            for (int row = 0; row < f.getTable().getRowCount(); row++) {
                if (about.equals(f.getTable().getValueAt(row, 0))) {
                    f.getTable().setRowSelectionInterval(row, row);
                    return;
                }
            }
            Assertions.fail("no row for " + about);
        });
    }

    @Test
    public void testHideKeptBetweenSessionsAndShowAgain() throws Exception {
        detected("1");
        detected("2");
        SetUpChecksFrame f = open();
        assertNotNull(f, "opened");
        assertEquals(2, f.getTable().getRowCount());

        select(f, "Platform 1");
        ThreadingUtil.runOnGUI(() -> f.setSelectedHidden(true));
        assertEquals(1, f.getTable().getRowCount(), "the hidden finding is not listed");
        assertEquals("Platform 2", f.getTable().getValueAt(0, 0));
        assertTrue(f.getSummary().startsWith("1 problem found"), f.getSummary());
        assertTrue(f.getSummary().endsWith("1 more is hidden."), f.getSummary());
        List<String> kept = Files.readAllLines(HiddenFindings.file().toPath(), StandardCharsets.UTF_8);
        assertEquals(1, kept.size(), "kept in the user files: " + kept);
        assertTrue(kept.get(0).startsWith("BLOCK_NO_PATHS\tIB1\t"), kept.get(0));

        ThreadingUtil.runOnGUI(f::dispose);
        SetUpChecksFrame again = open();
        assertNotNull(again, "opened again");
        assertEquals(1, again.getTable().getRowCount(), "still hidden in a new window, as in a new session");

        assertEquals("Show Hidden (1)", again.getShowHidden().getText(), "the check box says how many");
        ThreadingUtil.runOnGUI(() -> again.getShowHidden().doClick());
        assertEquals(2, again.getTable().getRowCount(), "Show Hidden lists it");
        select(again, "Platform 1");
        ThreadingUtil.runOnGUI(() -> again.setSelectedHidden(false));
        assertEquals(2, again.getTable().getRowCount());
        assertTrue(again.getSummary().startsWith("2 problems found"), again.getSummary());
        assertTrue(Files.readAllLines(HiddenFindings.file().toPath(), StandardCharsets.UTF_8).isEmpty(),
                "no longer kept");
        ThreadingUtil.runOnGUI(again::dispose);
    }

    @Test
    public void testHiddenShownAgainWhenWhatItSaysChanges() {
        Block b = detected("1");
        SetUpChecksFrame f = open();
        assertNotNull(f, "opened");
        select(f, "Platform 1");
        ThreadingUtil.runOnGUI(() -> f.setSelectedHidden(true));
        assertEquals(0, f.getTable().getRowCount());
        assertTrue(f.getSummary().startsWith(Bundle.getMessage("SetUpChecksNone")), f.getSummary());

        ThreadingUtil.runOnGUI(() -> b.setUserName("Bay"));
        ThreadingUtil.runOnGUI(f::check);
        assertEquals(1, f.getTable().getRowCount(), "a finding that now says something else is shown");
        assertEquals("Bay", f.getTable().getValueAt(0, 0));
        ThreadingUtil.runOnGUI(f::dispose);
    }

    @Test
    public void testInToolsMenu() {
        jmri.jmrit.ToolsMenu tools = ThreadingUtil.runOnGUIwithReturn(jmri.jmrit.ToolsMenu::new);
        javax.swing.JMenu trainTracking = null;
        for (int i = 0; i < tools.getItemCount(); i++) {
            if (tools.getItem(i) instanceof javax.swing.JMenu
                    && SetUpChecksFrame.menuText().equals(tools.getItem(i).getText())) {
                trainTracking = (javax.swing.JMenu) tools.getItem(i);
            }
        }
        javax.swing.JMenu found = java.util.Objects.requireNonNull(trainTracking, "a Train Tracking submenu");
        java.util.List<String> items = new java.util.ArrayList<>();
        for (int i = 0; i < found.getItemCount(); i++) {
            items.add(found.getItem(i).getText());
        }
        assertTrue(items.contains(Bundle.getMessage("MenuItemSetUpChecks")), "Set-up Checks is in it: " + items);
        assertTrue(items.contains(Bundle.getMessage("MenuItemWarnings")), "Warnings is in it: " + items);
    }

    @TempDir
    File userFiles;
    private jmri.profile.Profile profile;
    private String userFilesBefore;

    @Test
    public void testButtonsWholeInASmallWindow() {
        SetUpChecksFrame f = open();
        JemmyUtil.assertButtonsWholeWhenSmall(f, Bundle.getMessage("SetUpChecksHide"));

        new JCheckBoxOperator(new JFrameOperator(f), Bundle.getMessage("SetUpChecksShowHidden", 0)).doClick();
        JemmyUtil.assertButtonsWholeWhenSmall(f, Bundle.getMessage("SetUpChecksUnhide"));
        ThreadingUtil.runOnGUI(f::dispose);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initRosterConfigManager(); // setting the user files path tells the roster
        profile = jmri.profile.ProfileManager.getDefault().getActiveProfile();
        userFilesBefore = jmri.util.FileUtil.getUserFilesPath(profile);
        jmri.util.FileUtil.setUserFilesPath(profile, userFiles.getPath() + File.separator); // hidden findings kept here
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
    }

    @AfterEach
    public void tearDown() {
        jmri.util.FileUtil.setUserFilesPath(profile, userFilesBefore);
        JUnitUtil.resetWindows(false, false);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
