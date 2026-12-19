package jmri.jmrix.bachrus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.PowerManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.profile.NullProfile;
import jmri.util.FileUtil;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class SpeedoConsoleFrameTest extends jmri.util.JmriJFrameTestBase {

    /** The momentum in a loco's roster entry is shown, and is what speed matching puts back, so it doesn't ask. */
    @Test
    @DisabledIfHeadless
    public void testMomentumFromRoster(@TempDir File folder) throws IOException {
        JUnitUtil.resetProfileManager(new NullProfile(folder));
        File locos = new File(Roster.getDefault().getRosterFilesLocation());
        FileUtil.createDirectory(locos);
        Files.write(new File(locos, "loco.xml").toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"loco\" fileName=\"loco.xml\" dccAddress=\"3\">"
                + "<values><CVvalue name=\"3\" value=\"12\"/><CVvalue name=\"4\" value=\"7\"/></values>"
                + "</locomotive></locomotive-config>\n").getBytes(StandardCharsets.UTF_8));
        RosterEntry entry = new RosterEntry("loco.xml");
        entry.setId("loco");
        entry.setDccAddress("3");
        SpeedoConsoleFrame console = console();

        ThreadingUtil.runOnGUI(() -> {
            console.setRosterEntry(entry);
            assertEquals(12, console.accelerationSM.getNumber().intValue());
            assertEquals(7, console.decelerationSM.getNumber().intValue());
            console.basicSpeedMatchStartStopButton.doClick(); // a question would stop the test here
            assertEquals("Programmer request failed", console.statusLabel.getText(), "it went on to start");
        });
        JUnitAppender.assertErrorMessage("Programmer request failed.");
    }

    @Test
    @DisabledIfHeadless
    public void testAsksForMomentumNotKnown() {
        SpeedoConsoleFrame console = console();
        RosterEntry noFile = new RosterEntry();
        noFile.setId("loco");
        noFile.setDccAddress("3");
        ThreadingUtil.runOnGUI(() -> console.setRosterEntry(noFile));

        Thread cancel = JemmyUtil.createModalDialogOperatorThread("Read and Set Momentum",
                Bundle.getMessage("ButtonCancel"));
        ThreadingUtil.runOnGUI(() -> console.basicSpeedMatchStartStopButton.doClick());
        JUnitUtil.waitFor(() -> !cancel.isAlive(), "asked, and cancelled");
        assertNull(console.speedMatcher, "not started");

        Thread ok = JemmyUtil.createModalDialogOperatorThread("Read and Set Momentum", Bundle.getMessage("ButtonOK"));
        ThreadingUtil.runOnGUI(() -> console.basicSpeedMatchStartStopButton.doClick());
        JUnitUtil.waitFor(() -> !ok.isAlive(), "asked, and answered");
        JUnitAppender.assertErrorMessage("Programmer request failed.");
        ThreadingUtil.runOnGUI(() -> console.basicSpeedMatchStartStopButton.doClick());
        JUnitAppender.assertErrorMessage("Programmer request failed."); // asked once only
    }

    /** With nothing running, Power Down threw an exception, and the power stayed on. */
    @Test
    @DisabledIfHeadless
    public void testPowerDownWithNothingRunning() throws JmriException {
        PowerManager power = InstanceManager.getDefault(PowerManager.class);
        power.setPower(PowerManager.ON);
        SpeedoConsoleFrame console = console();
        ThreadingUtil.runOnGUI(console::trackPower);
        assertEquals(PowerManager.OFF, power.getPower());
    }

    private SpeedoConsoleFrame console() {
        SpeedoConsoleFrame console = (SpeedoConsoleFrame) frame;
        ThreadingUtil.runOnGUI(() -> console.initComponents());
        return console;
    }

    @BeforeEach
    @Override
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDefaultUserMessagePreferences();
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initDebugPowerManager();
        if (!GraphicsEnvironment.isHeadless()) {
            SpeedoSystemConnectionMemo m = new SpeedoSystemConnectionMemo();
            SpeedoTrafficController tc = new SpeedoTrafficController(m);
            m.setSpeedoTrafficController(tc);
            frame = new SpeedoConsoleFrame(m);
        }
    }

    @AfterEach
    @Override
    public void tearDown() {
        JUnitUtil.clearShutDownManager(); // put in place because AbstractMRTrafficController implementing subclass was not terminated properly
        super.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(SpeedoConsoleFrameTest.class);
}
