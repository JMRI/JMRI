package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.FunctionChange;
import jmri.TrainRecord.SpeedCommand;
import jmri.TrainRecordManager;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.roster.FunctionRole;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.util.FileUtil;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The lower bound on how far a train has gone, for letting track behind it go:
 * each thing the estimate's own least distance takes for granted, and the
 * lower bound doesn't.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainPositionEstimatorLeastTest {

    private static final long S = 1_000_000_000L; // a second, in nanoseconds
    private static final DccLocoAddress LOCO = new DccLocoAddress(7, false);

    private static SpeedCommand cmd(double seconds, float setting) {
        return new SpeedCommand(LOCO, setting, true, false, (long) (seconds * S), Instant.EPOCH);
    }

    private static SpeedCommand release(double seconds, float setting, boolean heardAfter) {
        return new SpeedCommand(LOCO, setting, true, true, heardAfter, (long) (seconds * S), Instant.EPOCH);
    }

    private static FunctionChange fn(double seconds, int function, boolean on) {
        return new FunctionChange(LOCO, function, on, (long) (seconds * S));
    }

    private RosterEntry entry;

    /** The setting and time of each command, to compare. */
    private static List<String> settings(List<SpeedCommand> cs) {
        List<String> out = new ArrayList<>();
        for (SpeedCommand c : cs) {
            out.add(c.getSpeedSetting() + "@" + (c.getTimeNanos() / (double) S));
        }
        return out;
    }

    @Test
    public void testAHoldingFunctionCountsNoDistance() {
        entry.setFunctionRoles(4, EnumSet.of(FunctionRole.BRAKE));
        entry.setFunctionRoles(5, EnumSet.of(FunctionRole.SOUND_ON));
        List<SpeedCommand> cs = TrainPositionEstimator.leastCommands(List.of(cmd(0, 0.5f)),
                List.of(fn(2, 4, true), fn(3, 5, true), fn(5, 4, false)), entry, 0, 1 * S);
        assertEquals(List.of("0.0@0.0", "0.5@0.0", "0.0@2.0", "0.0@5.0", "0.5@5.0"),
                settings(Objects.requireNonNull(cs)),
                "stopped while the brake is on, then a start from rest; the sound function changes nothing");
    }

    @Test
    public void testAReleaseNotFollowedCountsNoDistance() {
        List<SpeedCommand> unheard = TrainPositionEstimator.leastCommands(
                List.of(cmd(0, 0.5f), release(2, 0.5f, false)), List.of(), entry, 0, 1 * S);
        assertEquals(List.of("0.0@0.0", "0.5@0.0", "0.0@2.0"), settings(Objects.requireNonNull(unheard)));
        List<SpeedCommand> heard = TrainPositionEstimator.leastCommands(
                List.of(cmd(0, 0.5f), release(2, 0.5f, true)), List.of(), entry, 0, 1 * S);
        assertEquals(List.of("0.0@0.0", "0.5@0.0", "0.5@2.0"), settings(Objects.requireNonNull(heard)),
                "every cab's commands will be heard: it goes on");
    }

    @Test
    public void testAStartFromRestWaitsForTheStartDelay() {
        List<SpeedCommand> cs = TrainPositionEstimator.leastCommands(List.of(cmd(0, 0), cmd(4, 0.5f)), List.of(),
                entry, 1500, 1 * S);
        assertEquals(List.of("0.0@0.0", "0.0@4.0", "0.5@5.5"), settings(Objects.requireNonNull(cs)));

        List<SpeedCommand> calledOff = TrainPositionEstimator.leastCommands(
                List.of(cmd(0, 0), cmd(4, 0.5f), cmd(5, 0)), List.of(), entry, 1500, 1 * S);
        assertEquals(List.of("0.0@0.0", "0.0@4.0", "0.0@5.0"), settings(Objects.requireNonNull(calledOff)),
                "stopped again before the delay had passed: it never started");

        assertNull(TrainPositionEstimator.leastCommands(List.of(cmd(0, 0), cmd(4, 0.5f)), List.of(), entry, -1,
                1 * S), "a start since the Block was entered, its delay not known: no distance at all");
    }

    @Test
    public void testMomentum() throws IOException {
        // no roster file: CV3 not known, the most
        assertEquals(255 * 0.896, TrainPositionEstimator.leastMomentum(new RosterEntry(), List.of())
                .getAccelerationSeconds(), 1e-3);
        assertEquals(0, TrainPositionEstimator.leastMomentum(entry, List.of()).getAccelerationSeconds(), 1e-9,
                "CV3 read as 0");
        File dir = new File(Roster.getDefault().getRosterFilesLocation());
        Files.write(new File(dir, "cv.xml").toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"cv\" fileName=\"cv.xml\" dccAddress=\"7\">"
                + "<values><CVvalue name=\"3\" value=\"5\"/><CVvalue name=\"4\" value=\"7\"/></values>"
                + "</locomotive></locomotive-config>\n").getBytes(StandardCharsets.UTF_8));
        RosterEntry withCvs = new RosterEntry("cv.xml");
        withCvs.setDecoderFamily("ESU LokSound 5"); // 0.25 s a unit, quicker than the NMRA's
        TrainPositionEstimator.Momentum m = TrainPositionEstimator.leastMomentum(withCvs, List.of());
        assertEquals(5 * 0.896, m.getAccelerationSeconds(), 1e-3, "the slower of the decoder's and the NMRA's");
        assertEquals(0, m.getDecelerationSeconds(), 1e-9, "slowing as at once");

        withCvs.setFunctionRoles(6, EnumSet.of(FunctionRole.LOAD));
        assertEquals(255 * 0.896, TrainPositionEstimator.leastMomentum(withCvs, List.of(fn(1, 6, true)))
                .getAccelerationSeconds(), 1e-3, "a load function on: the most");
    }

    @Test
    public void testSpeedFactorFromTheArrivalAllowance() {
        TrainRecord r = record();
        assertEquals(1 / 1.5, TrainPositionEstimator.leastSpeedFactor(r), 1e-9, "the default allowance");
        TrainTrackingPreferences p = new TrainTrackingPreferences();
        p.setArrivalAllowance(2.0);
        InstanceManager.store(p, TrainTrackingPreferences.class);
        assertEquals(0.5, TrainPositionEstimator.leastSpeedFactor(r), 1e-9);
    }

    /**
     * A train running 30% slower than its profile: the estimate's least
     * distance is more than it ran, the lower bound isn't.
     */
    @Test
    public void testAGreaterDistanceThanASlowTrainRanIsNotGiven() throws IOException {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Block a = new Block("IB1", "A");
        Block b = new Block("IB2", "B");
        a.setLength(1000);
        b.setLength(3000);
        Sensor sa = sm.provideSensor("IS1");
        Sensor sb = sm.provideSensor("IS2");
        a.setSensor("IS1");
        b.setSensor("IS2");
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
        InstanceManager.getDefault(jmri.BlockManager.class).register(a);
        InstanceManager.getDefault(jmri.BlockManager.class).register(b);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        List<TrainRecord> made = new ArrayList<>();
        ThreadingUtil.runOnLayout(() -> {
            sa.setCommandedState(Sensor.ACTIVE);
            TrainRecord r = manager.newRecord("Shunter");
            r.setRosterEntries(List.of(entry));
            r.setTrainComponents(List.of(new TrainRecord.TrainComponent("Shunter", 300.0, 20.0, 15.0)));
            r.place(List.of(a), true);
            made.add(r);
        });
        TrainRecord r = made.get(0);
        long start = System.nanoTime();
        jmri.LocoSpeedSource source = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                listener.speedCommanded(LOCO, 0.5f, true, start);
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> r.getCommands().size() == 1, "the command reached the record");
        ThreadingUtil.runOnLayout(() -> sb.setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        double ran = 2 * 200 * 0.7 + 20; // 2 s at 70% of the profile's 200 mm/s, and the 20 mm overhang
        TrainPositionEstimate estimate = Objects.requireNonNull(TrainPositionEstimator.estimate(r,
                TrainPositionEstimator.Momentum.fromRoster(entry), entered + 2 * S));
        assertTrue(estimate.getMinMm() > ran, "the estimate's least, " + estimate.getMinMm()
                + " mm, is more than the slow train ran");
        double least = TrainPositionEstimator.leastGoneMm(r, entered + 2 * S);
        assertEquals(2 * 200 / 1.5 + 20, least, 1, "the profile's speed over the arrival allowance");
        assertTrue(least <= ran, "no more than the slow train ran");

        // its roster file is read once, and again when it has been written: Blocks may be asked about twice a second
        File file = new File(Roster.getDefault().getRosterFilesLocation(), "cv0.xml");
        byte[] cv3AsZero = Files.readAllBytes(file.toPath());
        long written = file.lastModified();
        Files.write(file.toPath(), new byte[cv3AsZero.length]); // not to be read: the same size and time, and no XML
        assertTrue(file.setLastModified(written));
        assertEquals(least, TrainPositionEstimator.leastGoneMm(r, entered + 2 * S), 1e-9, "not read again");
        Files.write(file.toPath(), new String(cv3AsZero, StandardCharsets.UTF_8)
                .replace("name=\"3\" value=\"0\"", "name=\"3\" value=\"200\"").getBytes(StandardCharsets.UTF_8));
        assertTrue(TrainPositionEstimator.leastGoneMm(r, entered + 2 * S) < least, "read again: slower to start");
        Files.write(file.toPath(), cv3AsZero);

        // the brake put on a second after it entered
        entry.setFunctionRoles(4, EnumSet.of(FunctionRole.BRAKE));
        jmri.LocoSpeedSource.Listener[] heard = new jmri.LocoSpeedSource.Listener[1];
        jmri.LocoSpeedSource later = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                heard[0] = listener;
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(later, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> heard[0] != null, "listened to");
        heard[0].functionChanged(LOCO, 4, true, entered + S);
        JUnitUtil.waitFor(() -> r.getFunctionChanges(LOCO).size() == 1, "the function reached the record");
        assertEquals(1 * 200 / 1.5 + 20, TrainPositionEstimator.leastGoneMm(r, entered + 2 * S), 1,
                "nothing after the brake went on");
        heard[0].functionChanged(LOCO, 4, true, entered + S + 1);
        ThreadingUtil.runOnLayout(() -> {
        }); // after the repeat, handed to the layout thread before this
        assertEquals(1, r.getFunctionChanges(LOCO).size(), "a repeat of the state isn't kept");
    }

    private TrainRecord record() {
        List<TrainRecord> made = new ArrayList<>();
        ThreadingUtil.runOnLayout(() -> made.add(InstanceManager.getDefault(TrainRecordManager.class).newRecord("T")));
        return made.get(0);
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        // a decoder whose momentum CVs were read as 0, and whose start delay its settings don't give
        File dir = new File(Roster.getDefault().getRosterFilesLocation());
        FileUtil.createDirectory(dir);
        Files.write(new File(dir, "cv0.xml").toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"cv0\" fileName=\"cv0.xml\" dccAddress=\"7\">"
                + "<values><CVvalue name=\"3\" value=\"0\"/><CVvalue name=\"4\" value=\"0\"/></values>"
                + "</locomotive></locomotive-config>\n").getBytes(StandardCharsets.UTF_8));
        entry = new RosterEntry("cv0.xml");
        entry.setId("Class 08");
        entry.setDccAddress("7");
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, 400, 400); // 400 mm/s at full setting
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
