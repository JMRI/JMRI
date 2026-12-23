package jmri.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.FileUtil;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A decoder's stopping time from full speed, from the deceleration rate (CV4)
 * in its roster entry's file.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DecoderMomentumTest {

    private File dir;

    private RosterEntry entry(String fileName, String values) throws IOException {
        Files.write(new File(dir, fileName).toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"" + fileName + "\" fileName=\"" + fileName
                + "\" dccAddress=\"3\">" + values + "</locomotive></locomotive-config>\n")
                .getBytes(StandardCharsets.UTF_8));
        return new RosterEntry(fileName);
    }

    @Test
    public void testFromCv4() throws IOException {
        RosterEntry e = entry("cv4.xml", "<values><CVvalue name=\"3\" value=\"5\"/><CVvalue name=\"4\" value=\" 10 \"/></values>");
        assertEquals(10 * 0.896, DecoderMomentum.stoppingSeconds(e), 1e-9);
        assertEquals(0.0, DecoderMomentum.stoppingSeconds(
                entry("zero.xml", "<values><CVvalue name=\"4\" value=\"0\"/></values>")), 1e-9,
                "no deceleration: stops at once");
    }

    @Test
    public void testInTheMakersUnits() throws IOException {
        RosterEntry zimo = entry("zimo.xml", "<values><CVvalue name=\"4\" value=\"10\"/></values>");
        zimo.setDecoderFamily("MS Sound (version 5+)");
        assertEquals(10 * 0.9, DecoderMomentum.stoppingSeconds(zimo), 1e-9, "ZIMO: 0.9 s per unit");
        RosterEntry esu = entry("esu.xml", "<values><CVvalue name=\"4\" value=\"10\"/></values>");
        esu.setDecoderFamily("ESU LokSound 5");
        esu.setDecoderModel("LokSound 5");
        assertEquals(10 * 0.25, DecoderMomentum.stoppingSeconds(esu), 1e-9, "ESU 5: 0.25 s per unit");
    }

    @Test
    public void testNothingStored() throws IOException {
        assertNull(DecoderMomentum.stoppingSeconds(entry("nocv4.xml", "<values><CVvalue name=\"3\" value=\"5\"/></values>")),
                "CV4 not stored");
        assertNull(DecoderMomentum.stoppingSeconds(entry("novalue.xml", "<values><CVvalue name=\"4\"/></values>")),
                "CV4 stored with no value");
        assertNull(DecoderMomentum.stoppingSeconds(entry("novalues.xml", "")), "no CVs read yet");
        assertNull(DecoderMomentum.stoppingSeconds(new RosterEntry("missing.xml")), "no file");
        assertNull(DecoderMomentum.stoppingSeconds(new RosterEntry()), "no file name");
    }

    @Test
    public void testUnreadable() throws IOException {
        RosterEntry e = entry("notanumber.xml", "<values><CVvalue name=\"4\" value=\"x\"/></values>");
        assertNull(DecoderMomentum.stoppingSeconds(e), "a value that isn't a number");
        JUnitAppender.assertWarnMessageStartsWith("Could not read the deceleration rate (CV4) of roster entry");

        Files.write(new File(dir, "broken.xml").toPath(), "<locomotive-config><locomotive".getBytes(StandardCharsets.UTF_8));
        assertNull(DecoderMomentum.stoppingSeconds(new RosterEntry("broken.xml")), "a file that can't be read");
        JUnitAppender.assertWarnMessageStartsWith("Could not read the deceleration rate (CV4) of roster entry");
    }

    @Test
    public void testReadOnce() throws IOException {
        RosterEntry e = entry("once.xml", "<values><CVvalue name=\"4\" value=\"2\"/></values>");
        assertEquals(2 * 0.896, DecoderMomentum.stoppingSeconds(e), 1e-9);
        entry("once.xml", "<values><CVvalue name=\"4\" value=\"9\"/></values>");
        assertEquals(2 * 0.896, DecoderMomentum.stoppingSeconds(e), 1e-9,
                "the file is read once; a CV changed later is used after a restart");
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        dir = new File(Roster.getDefault().getRosterFilesLocation());
        FileUtil.createDirectory(dir);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
