package jmri.jmrit.roster.swing.speedprofile;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import jmri.InstanceManager;
import jmri.jmrit.logix.WarrantPreferences;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterConfigManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrix.bachrus.speedmatcher.StartingMomentum;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link SpeedMatchPanel}, what it checks before anything is
 * written, and {@link SpeedMatchDecoder}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class SpeedMatchPanelTest {

    private static final String[] TABLE = {"NMRA standard CV definitions", "NMRA standard CV definitions"};
    private static final String[] ESU = {"ESU LokPilot 5", "LokPilot 5"};
    private static final String[] NO_TABLE = {"Function Only, with transponding", "TL1"};

    private SpeedMatchPanel panel;
    private final List<String> refused = new ArrayList<>();
    private final List<String> warned = new ArrayList<>();
    private int askedMomentum = 0;
    private boolean goOn = true;
    private StartingMomentum given = new StartingMomentum(9, 8);

    /** A roster entry with its file, as DecoderPro writes it. */
    private static RosterEntry entry(String id, String[] decoder, String cvs) throws IOException {
        String values = cvs.isEmpty() ? "" : java.util.Arrays.stream(cvs.split(" ")).map(c -> c.split("="))
                .map(c -> "<CVvalue name=\"" + c[0] + "\" value=\"" + c[1] + "\"/>")
                .collect(java.util.stream.Collectors.joining());
        File folder = new File(Roster.getDefault().getRosterFilesLocation());
        Files.createDirectories(folder.toPath());
        File file = new File(folder, id + ".xml");
        Files.writeString(file.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?><locomotive-config><locomotive id=\"" + id
                + "\" fileName=\"" + id + ".xml\" dccAddress=\"3\"><decoder model=\"" + decoder[1] + "\" family=\"" + decoder[0]
                + "\"/><locoaddress><dcclocoaddress number=\"3\" longaddress=\"no\"/>"
                + "<number>3</number><protocol>dcc_short</protocol></locoaddress><values>" + values + "</values></locomotive></locomotive-config>");
        try {
            RosterEntry re = RosterEntry.fromFile(file);
            Roster.getDefault().addEntry(re);
            return re;
        } catch (org.jdom2.JDOMException ex) {
            throw new IOException(ex);
        }
    }

    private SpeedMatch.Options prepare(RosterEntry re) {
        return ThreadingUtil.runOnGUIwithReturn(() -> panel.prepare(re));
    }

    @Test
    public void testReadyWithNothingToAsk() throws IOException {
        SpeedMatch.Options o = prepare(entry("Ready", TABLE, "3=20 4=15 29=22"));
        assertNotNull(o, refused.toString());
        assertEquals(20, o.momentum.getAcceleration());
        assertEquals(15, o.momentum.getDeceleration());
        assertTrue(o.trimReverse, "on unless turned off");
        assertFalse(o.esu);
        assertEquals(240, o.warmUpSeconds);
        assertTrue(warned.isEmpty(), warned.toString());
        assertEquals(0, askedMomentum);
    }

    /** Step n of 128 is n scale mph, or km/h, up to the highest. */
    @Test
    public void testScaleTarget() throws IOException {
        RosterEntry re = entry("Scale", TABLE, "3=0 4=0 29=22");
        double scale = WarrantPreferences.getDefault().getLayoutScale();
        SpeedTableSearch.Target mph = prepare(re).target;
        assertEquals(447.04 / scale, mph.getSpeed(1), 0.01);
        assertEquals(447.04 * 60 / scale, mph.getSpeed(28), 0.1);
        assertEquals(447.04 * (1 + 9 * 125.0 / 27) / scale, mph.getSpeed(10), 0.1);
        panel.kmh.setSelected(true);
        assertEquals(277.78 * 60 / scale, prepare(re).target.getSpeed(28), 0.1);
        panel.maxSpeed.setText("fast");
        assertNull(prepare(re));
        assertEquals(1, refused.size());
    }

    @Test
    public void testLocoTarget() throws IOException {
        RosterEntry master = entry("Master", TABLE, "");
        RosterEntry re = entry("Matched", TABLE, "3=0 4=0 29=22");
        ThreadingUtil.runOnGUI(() -> {
            panel.master.update();
            panel.toLoco.setSelected(true);
            panel.master.setSelectedItem(master);
        });
        assertNull(prepare(re));
        assertTrue(refused.get(0).contains("Master can't be matched to"), refused.toString());

        RosterSpeedProfile sp = new RosterSpeedProfile(master);
        master.setSpeedProfile(sp);
        sp.setSpeed(500, 100, 90);
        sp.setSpeed(1000, 160, 150);
        SpeedTableSearch.Target t = prepare(re).target;
        assertEquals(160, t.getSpeed(28), 0.5);
        assertEquals(130, t.getSpeed(1 + (94.5 - 1) * 27 / 125), 0.5, "between those measured, at three quarters");

        ThreadingUtil.runOnGUI(() -> panel.master.setSelectedItem(re));
        assertNull(prepare(re));
        assertTrue(refused.get(1).contains("itself"), refused.toString());
    }

    @Test
    public void testNoTableIsRefused() throws IOException {
        assertNull(prepare(entry("Function", NO_TABLE, "3=0 4=0")));
        assertTrue(refused.get(0).contains("has no speed table"), refused.toString());
        assertEquals(0, askedMomentum);
    }

    @Test
    public void testDecoderNotKnown() throws IOException {
        RosterEntry re = entry("Unknown", new String[]{"", ""}, "3=1 4=1 29=22");
        assertNotNull(prepare(re));
        assertTrue(warned.get(0).contains("doesn't know the decoder"), warned.toString());
        goOn = false;
        assertNull(prepare(re));
    }

    @Test
    public void testTableTurnedOff() throws IOException {
        RosterEntry re = entry("TableOff", TABLE, "3=1 4=1 29=6");
        assertNotNull(prepare(re), "warned, but it can go on");
        assertTrue(warned.get(0).contains("CV29"), warned.toString());
        goOn = false;
        assertNull(prepare(re));
        warned.clear();
        assertNull(new SpeedMatchDecoder(entry("NotSaid", TABLE, "")).getMomentum());
        assertFalse(new SpeedMatchDecoder(entry("NotSaid2", TABLE, "")).isTableOff(), "not known isn't off");
    }

    @Test
    public void testMomentumNotKnown() throws IOException {
        RosterEntry re = entry("NoMomentum", TABLE, "3=5 29=22"); // CV4 isn't there
        assertEquals(8, prepare(re).momentum.getDeceleration());
        assertEquals(1, askedMomentum);
        given = null;
        assertNull(prepare(re), "cancelled");
    }

    @Test
    public void testEsu() throws IOException {
        SpeedMatch.Options o = prepare(entry("Esu", ESU, "3=5 4=5 29=30"));
        assertNotNull(o, refused.toString());
        assertTrue(o.esu);
    }

    @Test
    public void testNoLocoAndBadWarmUp() throws IOException {
        assertNull(prepare(null));
        panel.warmUp.setText("-3");
        assertNull(prepare(entry("Cold", TABLE, "3=1 4=1 29=22")));
        assertEquals(2, refused.size());
        assertTrue(refused.get(1).contains("0 to 3,600"), refused.toString());
    }

    @Test
    public void testEnabled() {
        ThreadingUtil.runOnGUI(() -> {
            assertFalse(panel.stopButton.isEnabled() || panel.master.isEnabled());
            assertTrue(panel.matchButton.isEnabled() && panel.maxSpeed.isEnabled());
            panel.toLoco.setSelected(true);
            assertTrue(panel.master.isEnabled());
            assertFalse(panel.maxSpeed.isEnabled());
            panel.setRunning(true);
            assertTrue(panel.stopButton.isEnabled());
            assertFalse(panel.matchButton.isEnabled() || panel.master.isEnabled() || panel.trimReverse.isEnabled());
        });
    }

    @Test
    public void testSensorSpread() {
        jmri.Sensor s = InstanceManager.getDefault(jmri.SensorManager.class).provideSensor("IS1");
        assertEquals(0.02, SpeedMatchPanel.getSpreadSeconds(s));
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        InstanceManager.getDefault(RosterConfigManager.class);
        panel = ThreadingUtil.runOnGUIwithReturn(() -> new SpeedMatchPanel());
        panel.questions = new SpeedMatchPanel.Questions() {
            @Override
            public void refuse(String message) {
                refused.add(message);
            }

            @Override
            public boolean goOn(String message) {
                warned.add(message);
                return goOn;
            }

            @Override
            public StartingMomentum askMomentum(String loco) {
                askedMomentum++;
                return given;
            }
        };
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
