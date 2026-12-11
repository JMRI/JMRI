package jmri.jmrit.roster;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import jmri.util.FileUtil;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The start delay a decoder's settings in the roster file give.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DecoderStartDelayTest {

    @Test
    public void testEsuLokPilot5() throws IOException {
        RosterEntry re = makeEntry("esu", "<CVvalue name=\"252\" value=\"46\"/>",
                DecoderStartDelay.ESU_START_DELAY_TIME);
        assertEquals(3006.0f, DecoderStartDelay.fromRoster(re), 1.0f, "46 x 65.35 ms");
    }

    @Test
    public void testZimo() throws IOException {
        RosterEntry re = makeEntry("zimo", "<CVvalue name=\"273\" value=\"15\"/>",
                DecoderStartDelay.ZIMO_START_DELAY);
        assertEquals(1500.0f, DecoderStartDelay.fromRoster(re), 0.1f, "tenths of a second");
        re = makeEntry("zimo1", "<CVvalue name=\"273\" value=\"1\"/>", DecoderStartDelay.ZIMO_START_DELAY);
        assertEquals(-1.0f, DecoderStartDelay.fromRoster(re), "1: on speed step 1, no set time");
        re = makeEntry("zimo0", "<CVvalue name=\"273\" value=\"0\"/>", DecoderStartDelay.ZIMO_START_DELAY);
        assertEquals(0.0f, DecoderStartDelay.fromRoster(re), "none");
    }

    @Test
    public void testOtherDecodersDontSay() throws IOException {
        // CV252 on a decoder whose definition doesn't name it as the start delay
        RosterEntry re = makeEntry("other", "<CVvalue name=\"252\" value=\"46\"/>", "Something Else");
        assertEquals(-1.0f, DecoderStartDelay.fromRoster(re));
        re = new RosterEntry("missing.xml");
        assertEquals(-1.0f, DecoderStartDelay.fromRoster(re), "no file");
    }

    @Test
    public void testStartDelayKeptWithTheProfileOnlyWhenSet() {
        RosterEntry re = new RosterEntry();
        re.setId("startDelay");
        RosterSpeedProfile sp = new RosterSpeedProfile(re);
        sp.setSpeed(500, 100.0f, 90.0f);
        org.jdom2.Element e = new org.jdom2.Element("locomotive");
        sp.store(e);
        Assertions.assertNull(e.getChild("speedprofile").getChild("startDelay"), "stored as before");

        sp.setStartDelay(true, 2500.0f);
        sp.setStartDelay(false, 3000.0f);
        e = new org.jdom2.Element("locomotive");
        sp.store(e);
        RosterSpeedProfile loaded = new RosterSpeedProfile(re);
        loaded.load(e.getChild("speedprofile"));
        assertEquals(2500.0f, loaded.getStartDelay(true), 0.0001f);
        assertEquals(3000.0f, loaded.getStartDelay(false), 0.0001f);
        sp.setStartDelay(true, -5.0f);
        assertEquals(0.0f, sp.getStartDelay(true), 0.0001f, "not a delay");
    }

    private static RosterEntry makeEntry(String id, String cvValues, String item) throws IOException {
        String fileName = id + ".xml";
        File dir = new File(Roster.getDefault().getRosterFilesLocation());
        FileUtil.createDirectory(dir);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<locomotive-config>\n"
                + "  <locomotive id=\"" + id + "\" fileName=\"" + fileName + "\" dccAddress=\"3\">\n"
                + "    <values><decoderDef><varValue item=\"" + item + "\" value=\"0\"/></decoderDef>"
                + cvValues + "</values>\n  </locomotive>\n</locomotive-config>\n";
        Files.write(new File(dir, fileName).toPath(), xml.getBytes(StandardCharsets.UTF_8));
        RosterEntry re = new RosterEntry(fileName);
        re.setId(id);
        return re;
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
