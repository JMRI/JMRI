package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import jmri.Section;
import jmri.Sensor;
import jmri.Transit;
import jmri.TransitSection;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.util.FileUtil;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The warning that a train's decoder momentum may carry it past the end of a
 * trip: given only where nothing allows for the momentum, and once.
 * <p>
 * A train runs a Transit of three Sections, Start, Middle and End, each run
 * forward, and ends its trip in End.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class MomentumOverrunCheckTest {

    private Section start;
    private Section end;
    private ActiveTrain at;
    private AutoActiveTrain aat;
    private RosterSpeedProfile profile;

    private static Section section(String name) {
        Section s = mock(Section.class);
        when(s.getDisplayName(any())).thenReturn(name);
        return s;
    }

    private List<String> check() {
        return MomentumOverrunCheck.check(at, aat, 17.92);
    }

    @Test
    public void testNoMomentumNoWarning() {
        assertTrue(MomentumOverrunCheck.check(at, aat, 0).isEmpty());
    }

    @Test
    public void testWarnsWhereNothingAllowsForTheMomentum() {
        List<String> w = check();
        assertEquals(1, w.size(), "the end Section only: the train doesn't stop in the others");
        assertTrue(w.get(0).startsWith("Express: its decoder's momentum (CV4: 18 s from full speed to a stop) may"
                + " carry it past the end of Section End, where it ends a trip."), w.get(0));
        assertTrue(w.get(0).contains("the Section has no stopping sensor for that direction"), w.get(0));
    }

    @Test
    public void testStoppingSensorForTheTrainsDirection() {
        when(end.getReverseStoppingSensor()).thenReturn(mock(Sensor.class));
        assertEquals(1, check().size(), "a stopping sensor for the other direction doesn't stop this train");

        when(end.getForwardStoppingSensor()).thenReturn(mock(Sensor.class));
        assertTrue(check().isEmpty(), "the train stops at the stopping sensor");

        when(at.getUseStopSensor()).thenReturn(false);
        List<String> w = check();
        assertEquals(1, w.size(), "the train is set not to use stopping sensors");
        assertTrue(w.get(0).contains("the train doesn't use stopping sensors"), w.get(0));
    }

    @Test
    public void testStopBySpeedProfile() {
        when(aat.getStopBySpeedProfile()).thenReturn(true);
        assertEquals(1, check().size(), "Stop By Speed Profile does nothing without a speed profile in use");

        aat.useSpeedProfile = true;
        assertTrue(check().isEmpty(), "the train slows to a stop from its speed profile");
    }

    @Test
    public void testStopByDistance() {
        when(aat.getStopByDistanceMm()).thenReturn(300.0f);
        assertEquals(1, check().size(), "a stop by distance needs a speed profile");

        RosterEntry loco = loco();
        when(at.getRosterEntry()).thenReturn(loco);
        assertEquals(1, check().size(), "and one with speeds for the way the loco runs");

        when(profile.hasForwardSpeeds()).thenReturn(true);
        assertTrue(check().isEmpty(), "the train stops by distance");

        when(aat.getRunInReverse()).thenReturn(true);
        assertEquals(1, check().size(), "the loco runs in reverse, and its profile has no reverse speeds");
    }

    @Test
    public void testStopPointOnTheSection() {
        RosterEntry loco = loco();
        when(at.getRosterEntry()).thenReturn(loco);
        when(profile.hasForwardSpeeds()).thenReturn(true);
        assertEquals(1, check().size(), "no distance to stop at");

        when(end.getStopPointMm(Section.REVERSE)).thenReturn(500.0f);
        assertEquals(1, check().size(), "a stop point for the other direction");

        when(end.getStopPointMm(Section.FORWARD)).thenReturn(500.0f);
        assertTrue(check().isEmpty(), "the train stops at the Section's stop point");
    }

    @Test
    public void testReverseAtEndStopsInTheStartSectionToo() {
        when(at.getReverseAtEnd()).thenReturn(true);
        List<String> w = check();
        assertEquals(2, w.size());
        assertTrue(w.get(0).contains("Section Start,"), w.get(0));
        assertTrue(w.get(1).contains("Section End,"), w.get(1));

        when(end.getForwardStoppingSensor()).thenReturn(mock(Sensor.class));
        when(start.getForwardStoppingSensor()).thenReturn(mock(Sensor.class));
        w = check();
        assertEquals(1, w.size(), "the train comes back into Start in reverse, where it has no stopping sensor");
        assertTrue(w.get(0).contains("Section Start,"), w.get(0));

        when(start.getReverseStoppingSensor()).thenReturn(mock(Sensor.class));
        assertTrue(check().isEmpty());
    }

    @Test
    public void testRoundAndRoundWithoutStopping() {
        when(at.getResetWhenDone()).thenReturn(true);
        assertTrue(check().isEmpty(), "the train runs on through its end Section");

        when(at.getDelayedRestart()).thenReturn(ActiveTrain.TIMEDDELAY);
        assertEquals(1, check().size(), "the train stops in its end Section until it restarts");
    }

    /**
     * {@link AutoActiveTrain} reads the momentum from the loco's roster file
     * and logs the warning, the first time only.
     */
    @Test
    public void testLoggedOnceFromTheRosterFile() throws Exception {
        File dir = new File(Roster.getDefault().getRosterFilesLocation());
        FileUtil.createDirectory(dir);
        writeRosterFile(dir, "heavy.xml", 20);
        writeRosterFile(dir, "light.xml", 0);

        Section s = jmri.InstanceManager.getDefault(jmri.SectionManager.class).createNewSection("IY:AUTO:0001", "Platform");
        Transit transit = new jmri.implementation.DefaultTransit("IZ1");
        transit.addTransitSection(new TransitSection(s, 1, Section.FORWARD));
        ActiveTrain train = new ActiveTrain(transit, "Express", ActiveTrain.USER);
        train.setEndBlockSectionSequenceNumber(1);
        train.setResetWhenDone(false); // it ends its trip there, and doesn't run round again

        Method warn = AutoActiveTrain.class.getDeclaredMethod("warnOfMomentumOverrun");
        warn.setAccessible(true);
        Field re = AutoActiveTrain.class.getDeclaredField("re");
        re.setAccessible(true);

        AutoActiveTrain light = new AutoActiveTrain(train);
        re.set(light, new RosterEntry("light.xml"));
        warn.invoke(light);
        JUnitAppender.assertNoErrorMessage(); // and no warning: tearDown fails on one not expected

        AutoActiveTrain heavy = new AutoActiveTrain(train);
        re.set(heavy, new RosterEntry("heavy.xml"));
        warn.invoke(heavy);
        JUnitAppender.assertWarnMessageStartsWith("Express: its decoder's momentum (CV4: 18 s from full speed to a"
                + " stop) may carry it past the end of Section Platform");
        warn.invoke(heavy); // as when the train gets a throttle again after working
    }

    private static void writeRosterFile(File dir, String name, int cv4) throws IOException {
        Files.write(new File(dir, name).toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"" + name + "\" fileName=\"" + name + "\" dccAddress=\"3\">"
                + "<values><CVvalue name=\"4\" value=\"" + cv4 + "\"/></values>"
                + "</locomotive></locomotive-config>\n").getBytes(StandardCharsets.UTF_8));
    }

    private RosterEntry loco() {
        RosterEntry re = mock(RosterEntry.class);
        when(re.getSpeedProfile()).thenReturn(profile);
        return re;
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        start = section("Start");
        end = section("End");
        List<TransitSection> list = new ArrayList<>();
        list.add(new TransitSection(start, 1, Section.FORWARD));
        list.add(new TransitSection(section("Middle"), 2, Section.FORWARD));
        list.add(new TransitSection(end, 3, Section.FORWARD));
        Transit transit = mock(Transit.class);
        when(transit.getTransitSectionList()).thenReturn(new ArrayList<>(list));
        at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn("Express");
        when(at.getTransit()).thenReturn(transit);
        when(at.getStartBlockSectionSequenceNumber()).thenReturn(1);
        when(at.getEndBlockSectionSequenceNumber()).thenReturn(3);
        when(at.getUseStopSensor()).thenReturn(true);
        when(at.getDelayedRestart()).thenReturn(ActiveTrain.NODELAY);
        aat = mock(AutoActiveTrain.class);
        profile = mock(RosterSpeedProfile.class);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
