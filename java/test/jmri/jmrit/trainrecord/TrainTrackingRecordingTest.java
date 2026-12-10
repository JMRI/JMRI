package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.LocoSpeedSource;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Recording what train tracking is told, replaying it, and saving
 * diagnostics.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainTrackingRecordingTest {

    @TempDir
    File dir;

    private SensorManager sm;

    private Block block(String name, int number) {
        Block b = new Block("IB" + number, name);
        b.setLength(500);
        b.setSensor("IS" + number);
        sm.provideSensor("IS" + number);
        InstanceManager.getDefault(BlockManager.class).register(b);
        return b;
    }

    private static class Source implements LocoSpeedSource {

        Listener listener;

        @Override
        public void addLocoSpeedListener(Listener l) {
            listener = l;
        }

        @Override
        public void removeLocoSpeedListener(Listener l) {
            listener = null;
        }
    }

    @Test
    public void testRecord() throws IOException {
        block("A", 1);
        Source source = new Source();
        InstanceManager.store(source, LocoSpeedSource.class);
        File file = new File(dir, "recording.txt");
        TrainTrackingRecording recording = ThreadingUtil.runOnGUIwithReturn(() -> {
            try {
                return new TrainTrackingRecording(file);
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        });
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE));
        source.listener.speedCommanded(new DccLocoAddress(3, false), 0.5f, true, System.nanoTime());
        source.listener.released(new DccLocoAddress(1234, true), System.nanoTime());
        JUnitUtil.waitFor(() -> recording.getEvents() == 3, "three events");
        recording.stop();
        source.listener = null;

        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        assertEquals(TrainTrackingRecording.HEADER, lines.get(0));
        assertEquals(4, lines.size(), lines.toString());
        assertTrue(lines.get(1).matches("\\d+\tsensor\tIS1\tACTIVE"), lines.get(1));
        assertTrue(lines.get(2).matches("\\d+\tspeed\t3\tshort\t0.5\tforward"), lines.get(2));
        assertTrue(lines.get(3).matches("\\d+\trelease\t1234\tlong"), lines.get(3));
    }

    @Test
    public void testRecordsJmrisOwnThrottles() throws IOException {
        JUnitUtil.initDebugThrottleManager(); // a ThrottleManager is a speed source itself, as on a layout
        File file = new File(dir, "throttles.txt");
        TrainTrackingRecording recording = ThreadingUtil.runOnGUIwithReturn(() -> {
            try {
                return new TrainTrackingRecording(file);
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        });
        jmri.DccThrottle[] throttle = new jmri.DccThrottle[1];
        jmri.ThrottleListener user = new jmri.ThrottleListener() {
            @Override
            public void notifyThrottleFound(jmri.DccThrottle t) {
                throttle[0] = t;
            }

            @Override
            public void notifyFailedThrottleRequest(jmri.LocoAddress address, String reason) {
            }

            @Override
            public void notifyDecisionRequired(jmri.LocoAddress address, DecisionType question) {
            }
        };
        assertTrue(InstanceManager.getDefault(jmri.ThrottleManager.class)
                .requestThrottle(new DccLocoAddress(3, false), user, false));
        JUnitUtil.waitFor(() -> throttle[0] != null, "a throttle");
        throttle[0].setSpeedSetting(0.5f);
        JUnitUtil.waitFor(() -> recording.getEvents() >= 1, "the throttle's speed recorded");
        recording.stop();

        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        assertTrue(lines.stream().anyMatch(l -> l.matches("\\d+\tspeed\t3\tshort\t0.5\tforward")), lines.toString());
    }

    @Test
    public void testReplay() throws IOException, JmriException, InterruptedException {
        Block a = block("A", 1);
        Block b = block("B", 2);
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1");
            t.place(List.of(a), true);
            return t;
        });
        File file = new File(dir, "replay.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER,
                "100\tsensor\tIS2\tACTIVE", "900\tsensor\tIS1\tINACTIVE"), StandardCharsets.UTF_8);
        Thread t = TrainTrackingRecording.replay(file, 0);
        t.join(10_000);
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the train moved to B");
        JUnitUtil.waitFor(() -> InstanceManager.getList(LocoSpeedSource.class).isEmpty(), "replay source gone");
    }

    @Test
    public void testReplaySpeedCommandsAtTheRecordedPace() throws IOException, JmriException, InterruptedException {
        jmri.jmrit.roster.RosterEntry loco = new jmri.jmrit.roster.RosterEntry();
        loco.setId("Class 37");
        loco.setDccAddress("3");
        loco.setProtocol(jmri.LocoAddress.Protocol.DCC_SHORT);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Up goods");
            t.insertFirstRosterEntry(loco);
            return t;
        });
        File file = new File(dir, "speeds.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER,
                "0\tspeed\t3\tshort\t0.5\tforward", "300\tspeed\t3\tshort\t0.25\treverse",
                "600\trelease\t3\tshort"), StandardCharsets.UTF_8);

        long before = System.nanoTime();
        Thread t = TrainTrackingRecording.replay(file, 2.0); // twice as fast: the last event is due after 300 ms
        t.join(10_000);
        long took = System.nanoTime() - before;
        assertFalse(t.isAlive(), "replayed");
        // each event waits until it is due, so the replay can't take less than the recording at that speed
        assertTrue(took >= 300_000_000L, "at the recorded pace, not all at once: " + took / 1_000_000 + " ms");

        JUnitUtil.waitFor(() -> r.getCommands().size() == 3, "the speeds and the release reached the record");
        List<TrainRecord.SpeedCommand> c = r.getCommands();
        assertEquals(0.5f, c.get(0).getSpeedSetting());
        assertTrue(c.get(0).isForward());
        assertEquals(0.25f, c.get(1).getSpeedSetting());
        assertFalse(c.get(1).isForward(), "reverse");
        assertTrue(c.get(2).isRelease(), "then released");
        assertTrue(c.get(0).getTimeNanos() < c.get(1).getTimeNanos()
                && c.get(1).getTimeNanos() < c.get(2).getTimeNanos(), "in the order recorded");
        JUnitUtil.waitFor(() -> InstanceManager.getList(LocoSpeedSource.class).isEmpty(), "replay source gone");
    }

    @Test
    public void testReplayRefused() throws IOException {
        block("A", 1);
        File file = new File(dir, "layout.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER,
                "100\tsensor\tIS1\tACTIVE", "200\tsensor\tLS12\tACTIVE"), StandardCharsets.UTF_8);
        JmriException e = assertThrows(JmriException.class, () -> TrainTrackingRecording.replay(file, 0));
        assertTrue(e.getMessage().endsWith(": LS12"), e.getMessage());

        File notOne = new File(dir, "other.txt");
        Files.write(notOne.toPath(), List.of("something else"), StandardCharsets.UTF_8);
        e = assertThrows(JmriException.class, () -> TrainTrackingRecording.replay(notOne, 0));
        assertEquals("other.txt is not a train tracking recording.", e.getMessage());
    }

    @Test
    public void testDiagnostics() {
        Block a = block("Yard Road 2", 1);
        ThreadingUtil.runOnLayout(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            InstanceManager.getDefault(TrainRecordManager.class).newRecord("47012 Coal empties")
                    .place(List.of(a), false);
        });
        StringWriter text = new StringWriter();
        ThreadingUtil.runOnLayout(() -> TrainTrackingDiagnostics.write(new PrintWriter(text)));
        String s = text.toString();
        assertTrue(s.contains("Train: 47012 Coal empties"), s);
        assertTrue(s.contains("  in: Yard Road 2"), s);
        assertTrue(s.contains("  history: Placed in Yard Road 2"), s);
        assertTrue(s.contains("Occupied, no train: none"), s);
    }

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(dir));
        JUnitUtil.initInternalSensorManager();
        sm = InstanceManager.getDefault(SensorManager.class);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
