package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.trainrecord.TrainPositionEstimator.Momentum;
import jmri.profile.NullProfile;
import jmri.util.FileUtil;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for RosterMomentum.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class RosterMomentumTest {

    private final RosterMomentum momentum = new RosterMomentum();
    private final RosterEntry entry = new RosterEntry("loco.xml");
    private File file;

    /** The file is read once, and again when DecoderPro has written it. */
    @Test
    public void testReadOnceUntilChanged() throws IOException {
        writeCv3(5);
        Momentum first = momentum.of(entry);
        assertEquals(5 * 0.896, first.getAccelerationSeconds(), 1e-9);
        assertSame(first, momentum.of(entry), "not read again");

        writeCv3(12);
        assertEquals(12 * 0.896, momentum.of(entry).getAccelerationSeconds(), 1e-9, "read again once written");
        Files.delete(file.toPath());
        assertSame(Momentum.NONE, momentum.of(entry), "file deleted");
    }

    /** A file that can't be read is reported once, not each time it is asked for. */
    @Test
    public void testBrokenFileReportedOnce() throws IOException {
        Files.write(file.toPath(), "<locomotive-config><locomotive".getBytes(StandardCharsets.UTF_8));
        assertSame(Momentum.NONE, momentum.of(entry));
        JUnitAppender.assertWarnMessageStartsWith("Can't read the momentum CVs from");
        assertSame(Momentum.NONE, momentum.of(entry)); // another warning would fail the test at tearDown
    }

    @Test
    public void testNoRosterEntry() {
        assertSame(Momentum.NONE, momentum.of(null));
        assertSame(Momentum.NONE, momentum.of(new RosterEntry()), "no file name");
    }

    private void writeCv3(int value) throws IOException {
        Files.write(file.toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"loco\" fileName=\"loco.xml\" dccAddress=\"3\">"
                + "<values><CVvalue name=\"3\" value=\"" + value + "\"/></values>"
                + "</locomotive></locomotive-config>\n").getBytes(StandardCharsets.UTF_8));
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        File dir = new File(Roster.getDefault().getRosterFilesLocation());
        FileUtil.createDirectory(dir);
        file = new File(dir, "loco.xml");
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
