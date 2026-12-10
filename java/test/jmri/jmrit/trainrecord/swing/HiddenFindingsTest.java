package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for the Set-up Checks findings the user has hidden.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class HiddenFindingsTest {

    @TempDir
    File userFiles;
    private jmri.profile.Profile profile;
    private String userFilesBefore;

    @Test
    public void testKeptInTheUserFiles() {
        assertEquals(new File(new File(userFiles, "traintracking"), HiddenFindings.FILE_NAME), HiddenFindings.file());
    }

    @Test
    public void testHiddenUntilWhatItSaysChanges() {
        Finding f = new Finding(Kind.TRAIN_NO_LENGTH, "Goods", List.of(), "no length\nat all");
        HiddenFindings hidden = new HiddenFindings();
        assertFalse(hidden.isHidden(f));
        hidden.setHidden(List.of(f), true);
        assertTrue(hidden.isHidden(f));
        assertEquals("TRAIN_NO_LENGTH\tGoods\tno length at all", HiddenFindings.key(f), "one line");

        HiddenFindings read = new HiddenFindings();
        assertTrue(read.isHidden(f), "read back, as in a new session");
        assertFalse(read.isHidden(new Finding(Kind.TRAIN_NO_LENGTH, "Goods", List.of(), "no length yet")),
                "a finding that says something else is not hidden");
        read.setHidden(List.of(f), false);
        assertFalse(new HiddenFindings().isHidden(f), "shown again");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initRosterConfigManager(); // setting the user files path tells the roster
        profile = jmri.profile.ProfileManager.getDefault().getActiveProfile();
        userFilesBefore = jmri.util.FileUtil.getUserFilesPath(profile);
        jmri.util.FileUtil.setUserFilesPath(profile, userFiles.getPath() + File.separator);
    }

    @AfterEach
    public void tearDown() {
        jmri.util.FileUtil.setUserFilesPath(profile, userFilesBefore);
        JUnitUtil.tearDown();
    }
}
