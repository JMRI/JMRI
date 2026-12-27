package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import jmri.PowerManager;
import jmri.Reporter;
import jmri.ReporterManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.implementation.AbstractSensor;
import jmri.jmrix.ConnectionConfigManager;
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
        TrainTrackingRecording recording = record(file);
        int atStart = recording.getEvents();
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE));
        source.listener.speedCommanded(new DccLocoAddress(3, false), 0.5f, true, System.nanoTime());
        source.listener.released(new DccLocoAddress(1234, true), System.nanoTime());
        JUnitUtil.waitFor(() -> recording.getEvents() == atStart + 3, "three events");
        ThreadingUtil.runOnLayout(recording::stop);
        source.listener = null;

        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        assertEquals(TrainTrackingRecording.HEADER, lines.get(0));
        assertTrue(lines.get(1).startsWith("# started "), lines.get(1));
        List<String> events = events(lines);
        assertTrue(events.contains("0\tstate\tsensor\tIS1\tUNKNOWN"), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\traw\tIS1\tACTIVE")), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\tspeed\t3\tshort\t0.5\tforward")), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\trelease\t1234\tlong")), events.toString());
    }

    /**
     * Layout Editor sets a Block's sensor without the Block saying so: the new
     * sensor is recorded from when the Block's state changes.
     */
    @Test
    public void testSensorSetWithoutTheBlockSayingSo() throws IOException {
        Block a = block("A", 1);
        File file = new File(dir, "silent.txt");
        TrainTrackingRecording recording = record(file);
        Sensor replacement = sm.provideSensor("IS9");
        ThreadingUtil.runOnLayout(() -> a.setNamedSensor(InstanceManager.getDefault(jmri.NamedBeanHandleManager.class)
                .getNamedBeanHandle("IS9", replacement)));
        int before = recording.getEvents();
        ThreadingUtil.runOnLayout(() -> replacement.setCommandedState(Sensor.ACTIVE));
        ThreadingUtil.runOnLayout(() -> replacement.setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> recording.getEvents() > before, "the new sensor recorded");
        ThreadingUtil.runOnLayout(recording::stop);

        List<String> events = events(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\tstate\tsensor\tIS9\tACTIVE")), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\traw\tIS9\tINACTIVE")), events.toString());
    }

    @Test
    public void testRecordsStartingStateAndChanges() throws IOException {
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initDebugPowerManager();
        Block a = block("A", 1);
        Reporter reader = InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        a.setReporter(reader);
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        jmri.jmrit.roster.RosterEntry loco = new jmri.jmrit.roster.RosterEntry();
        loco.setId("Class 37");
        loco.setDccAddress("6");
        loco.setProtocol(jmri.LocoAddress.Protocol.DCC_SHORT);
        ThreadingUtil.runOnLayout(() -> {
            t.setCommandedState(Turnout.CLOSED);
            a.setValue("Up goods");
            TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Up goods");
            r.insertFirstRosterEntry(loco);
            r.place(List.of(a), true);
        });
        File file = new File(dir, "state.txt");
        TrainTrackingRecording recording = record(file);
        int atStart = recording.getEvents();
        ThreadingUtil.runOnLayout(() -> {
            t.setCommandedState(Turnout.THROWN);
            reader.setReport("tag 42");
            try {
                InstanceManager.getDefault(PowerManager.class).setPower(PowerManager.OFF);
            } catch (JmriException ex) {
                throw new IllegalStateException(ex);
            }
        });
        Turnout later = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT2"); // as a panel loads
        JUnitUtil.waitFor(() -> recording.getEvents() == atStart + 3, "the three changes");
        ThreadingUtil.runOnLayout(recording::stop);
        ThreadingUtil.runOnLayout(() -> later.setCommandedState(Turnout.THROWN)); // after stopping: not recorded

        List<String> events = events(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
        assertTrue(events.contains("0\tstate\tturnout\tIT1\tCLOSED"), events.toString());
        assertTrue(events.contains("0\tstate\treporter\tIR1\t"), events.toString());
        assertTrue(events.contains("0\tstate\tvalue\tIB1\tUp goods"), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("0\tstate\tpower\t\\w+")), events.toString());
        assertTrue(events.contains("0\ttrain\tUp goods\ttrue\tIB1\tClass 37=6/short"), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\tturnout\tIT1\tTHROWN")), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\treport\tIR1\ttag 42")), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\tpower\tOFF")), events.toString());
        assertTrue(events.stream().anyMatch(l -> l.matches("\\d+\tstate\tturnout\tIT2\tUNKNOWN")),
                "a turnout made while recording is recorded from then: " + events);
        assertFalse(events.stream().anyMatch(l -> l.matches("\\d+\tturnout\tIT2\tTHROWN")), events.toString());
    }

    @Test
    public void testRawChangeRecordedWhenReceived() throws IOException {
        block("A", 1);
        File file = new File(dir, "received.txt");
        TrainTrackingRecording recording = record(file);
        int atStart = recording.getEvents();
        // received 5 s after now, as the connection says: the time recorded is when it was received
        long received = System.nanoTime() + 5_000_000_000L;
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) sm.provideSensor("IS1")).setOwnState(Sensor.ACTIVE, received));
        JUnitUtil.waitFor(() -> recording.getEvents() == atStart + 1, "the raw change");
        ThreadingUtil.runOnLayout(recording::stop);
        String raw = events(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)).stream()
                .filter(l -> l.contains("\traw\t")).findFirst().orElseThrow();
        assertTrue(Long.parseLong(raw.split("\t")[0]) >= 5000, raw);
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
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER_1, // a version 1 recording
                "100\tsensor\tIS2\tACTIVE", "900\tsensor\tIS1\tINACTIVE"), StandardCharsets.UTF_8);
        Thread t = TrainTrackingRecording.replay(file, 0);
        t.join(10_000);
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the train moved to B");
        JUnitUtil.waitFor(() -> InstanceManager.getList(LocoSpeedSource.class).isEmpty(), "replay source gone");
    }

    @Test
    public void testReplayStartsAtTheFirstChange() throws IOException, JmriException, InterruptedException {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        ThreadingUtil.runOnGUI(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        // a minute passed between starting the recording and the first change; the second came 200 ms after it
        File file = new File(dir, "late-start.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER,
                "0\tstate\tsensor\tIS1\tINACTIVE", "60000\traw\tIS1\tACTIVE", "60200\traw\tIS1\tINACTIVE"),
                StandardCharsets.UTF_8);
        assertEquals(200, TrainTrackingRecording.duration(file), "from the first change to the last");

        java.util.concurrent.atomic.AtomicReference<Boolean> done = new java.util.concurrent.atomic.AtomicReference<>();
        long before = System.nanoTime();
        Thread t = TrainTrackingRecording.replay(file, 1, done::set);
        t.join(10_000);
        long took = (System.nanoTime() - before) / 1_000_000;
        assertFalse(t.isAlive(), "replayed without waiting out the minute before the first change");
        assertTrue(took >= 200, "the changes keep their spacing: " + took + " ms");
        assertEquals(Boolean.TRUE, done.get(), "told that every event was replayed");
    }

    @Test
    public void testReplayStoppedSaysSo() throws IOException, JmriException, InterruptedException {
        File file = new File(dir, "long.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER,
                "0\tstate\tsensor\tIS1\tINACTIVE", "100\traw\tIS1\tACTIVE", "600100\traw\tIS1\tINACTIVE"),
                StandardCharsets.UTF_8);
        ThreadingUtil.runOnGUI(() -> InstanceManager.getDefault(SensorManager.class).provideSensor("IS1"));
        java.util.concurrent.atomic.AtomicReference<Boolean> done = new java.util.concurrent.atomic.AtomicReference<>();
        Thread t = TrainTrackingRecording.replay(file, 1, done::set);
        t.interrupt();
        t.join(10_000);
        assertFalse(t.isAlive(), "stopped");
        assertEquals(Boolean.FALSE, done.get(), "told that it was stopped");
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
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER_1,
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
    public void testReturnToStart() throws IOException, InterruptedException, JmriException {
        JUnitUtil.initInternalTurnoutManager();
        Block a = block("A", 1);
        Block b = block("B", 2);
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
        Reporter reader = InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        File file = new File(dir, "session.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER, "# started 2026-12-08T20:30:00Z",
                "0\tstate\tsensor\tIS1\tACTIVE", "0\tstate\tsensor\tIS2\tINACTIVE",
                "0\tstate\tturnout\tIT1\tTHROWN", "0\tstate\treporter\tIR1\ttag 7",
                "0\ttrain\tUp goods\ttrue\tIB1\tNot In This Roster=6/short",
                "100\traw\tIS2\tACTIVE", "200\traw\tIS1\tINACTIVE", "300\tturnout\tIT1\tCLOSED",
                "400\treport\tIR1\t"),
                StandardCharsets.UTF_8);
        TrainTrackingRecording.replay(file, 0).join(10_000);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).getByName("Up goods");
        assertNotNull(r, "the train's record is made");
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "replayed: the train ends in B");
        JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.CLOSED, "replayed: the turnout closed");
        assertNull(reader.getCurrentReport(), "replayed: the report cleared");

        TrainTrackingRecording.returnToStart(file);
        JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.THROWN, "the turnout as it started");
        assertEquals("tag 7", reader.getCurrentReport(), "the report as it started");
        JUnitUtil.waitFor(() -> sm.getBySystemName("IS1").getKnownState() == Sensor.ACTIVE, "A occupied again");
        JUnitUtil.waitFor(() -> sm.getBySystemName("IS2").getKnownState() == Sensor.INACTIVE, "B empty again");
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(a)), "the train back where it started, in A");
        assertEquals(1, InstanceManager.getDefault(TrainRecordManager.class).getRecords().size(), "no second record");
    }

    @Test
    public void testNoStartToReturnTo() throws IOException {
        block("A", 1);
        File file = new File(dir, "old.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER_1, "100\tsensor\tIS1\tACTIVE"),
                StandardCharsets.UTF_8);
        JmriException e = assertThrows(JmriException.class, () -> TrainTrackingRecording.returnToStart(file));
        assertEquals("old.txt was recorded before the starting state was kept, so there is no start to return to.",
                e.getMessage());
    }

    @Test
    public void testReplayRefused() throws IOException {
        block("A", 1);
        InstanceManager.getDefault(ConnectionConfigManager.class)
                .add(new jmri.jmrix.can.adapters.gridconnect.canusb.serialdriver.ConnectionConfig()); // real hardware
        File file = new File(dir, "layout.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER,
                "100\traw\tIS1\tACTIVE", "200\traw\tLS12\tACTIVE"), StandardCharsets.UTF_8);
        JmriException e = assertThrows(JmriException.class, () -> TrainTrackingRecording.replay(file, 0));
        assertTrue(e.getMessage().endsWith(": LS12"), e.getMessage());

        File notOne = new File(dir, "other.txt");
        Files.write(notOne.toPath(), List.of("something else"), StandardCharsets.UTF_8);
        e = assertThrows(JmriException.class, () -> TrainTrackingRecording.replay(notOne, 0));
        assertEquals("other.txt is not a train tracking recording.", e.getMessage());
    }

    @Test
    public void testReplayOntoAConnectionsSensorsOnlyInASimulatedProfile() throws IOException, JmriException,
            InterruptedException {
        // a second connection's sensors, as a panel file for the layout names them
        jmri.jmrix.internal.InternalSystemConnectionMemo memo
                = new jmri.jmrix.internal.InternalSystemConnectionMemo("J", "Juliet"); // NOI18N
        jmri.jmrix.internal.InternalSensorManager jm = new jmri.jmrix.internal.InternalSensorManager(memo);
        ((jmri.managers.ProxySensorManager) InstanceManager.getDefault(SensorManager.class)).addManager(jm);
        Sensor js = jm.provideSensor("JS1");
        File file = new File(dir, "panel.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER, "0\tstate\tsensor\tJS1\tINACTIVE",
                "100\traw\tJS1\tACTIVE"), StandardCharsets.UTF_8);

        ConnectionConfigManager connections = InstanceManager.getDefault(ConnectionConfigManager.class);
        jmri.jmrix.ConnectionConfig real = new jmri.jmrix.can.adapters.gridconnect.canusb.serialdriver.ConnectionConfig();
        connections.add(new jmri.jmrix.can.adapters.loopback.ConnectionConfig());
        connections.add(real);
        JmriException e = assertThrows(JmriException.class, () -> TrainTrackingRecording.replay(file, 0));
        assertTrue(e.getMessage().endsWith(": JS1"), "refused while a connection is real: " + e.getMessage());
        assertEquals(Sensor.UNKNOWN, js.getKnownState(), "nothing replayed");

        connections.remove(real);
        TrainTrackingRecording.replay(file, 0).join(10_000);
        JUnitUtil.waitFor(() -> js.getKnownState() == Sensor.ACTIVE, "replayed onto the connection's own sensor");
    }

    @Test
    public void testReplayGivesRawChangesToTheSensorsDebounce() throws IOException, InterruptedException,
            JmriException {
        block("A", 1);
        Sensor s = sm.provideSensor("IS1");
        s.setUseDefaultTimerSettings(false);
        s.setSensorDebounceGoingActiveTimer(500);
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(Sensor.INACTIVE));
        List<Integer> known = new java.util.concurrent.CopyOnWriteArrayList<>();
        s.addPropertyChangeListener(Sensor.PROPERTY_KNOWN_STATE, e -> known.add((Integer) e.getNewValue()));
        File file = new File(dir, "pulse.txt");
        // a pulse far shorter than the debounce, then a change that lasts: the sensor's debounce filters the
        // pulse, as it did on the layout, so the only change of known state is the lasting one
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER,
                "100\traw\tIS1\tACTIVE", "100\traw\tIS1\tINACTIVE", "100\traw\tIS1\tACTIVE"),
                StandardCharsets.UTF_8);
        TrainTrackingRecording.replay(file, 0).join(10_000);
        // wait for the listener, not the state: a Sensor sets its state before it tells its listeners
        JUnitUtil.waitFor(() -> !known.isEmpty(), "the lasting change taken after the debounce");
        assertEquals(List.of(Sensor.ACTIVE), known, "the pulse made no change of known state");
    }

    @Test
    public void testReplayStartingStateAndTrains() throws IOException, InterruptedException, JmriException {
        JUnitUtil.initInternalTurnoutManager();
        Block a = block("A", 1);
        Block b = block("B", 2);
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
        Reporter reader = InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        File file = new File(dir, "session.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER, "# started 2026-12-08T20:30:00Z",
                "0\tstate\tsensor\tIS1\tACTIVE", "0\tstate\tsensor\tIS2\tINACTIVE",
                "0\tstate\tturnout\tIT1\tTHROWN", "0\tstate\treporter\tIR1\ttag 7",
                "0\ttrain\tUp goods\ttrue\tIB1\tNot In This Roster=6/short",
                "50\tspeed\t6\tshort\t0.5\tforward",
                "100\traw\tIS2\tACTIVE", "200\traw\tIS1\tINACTIVE", "300\tturnout\tIT1\tCLOSED"),
                StandardCharsets.UTF_8);
        TrainTrackingRecording.replay(file, 0).join(10_000);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).getByName("Up goods");
        assertNotNull(r, "the train's record is made");
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "placed in A, then followed into B");
        assertEquals(List.of(new DccLocoAddress(6, false)), r.getLocoAddresses(),
                "its loco from the address recorded, since the roster doesn't have it");
        JUnitUtil.waitFor(() -> r.getCommands().size() == 1, "its speed command, by that address");
        JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.CLOSED, "the turnout as later recorded");
        assertEquals("tag 7", reader.getCurrentReport());
    }

    private static void joinTo(Block one, Block other) {
        one.addPath(new Path(other, 0, 0));
        other.addPath(new Path(one, 0, 0));
    }

    private void set(int sensor, int state) {
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) sm.provideSensor("IS" + sensor)).setOwnState(state));
    }

    /** Every train: what it is, where it is, and why. */
    private static String trains() {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            StringBuilder sb = new StringBuilder();
            for (TrainRecord r : InstanceManager.getDefault(TrainRecordManager.class).getRecords()) {
                sb.append(r.getName()).append(" by ").append(r.getLeftStandingBy()).append(' ').append(r.getMarkers())
                        .append(' ').append(r.getHoldingLength()).append(' ').append(r.getConfidence());
                for (Block b : r.getBlocks()) {
                    sb.append(' ').append(b.getDisplayName());
                }
                r.getHistory().forEach(h -> sb.append(' ').append(h));
                sb.append('\n');
            }
            return sb.toString();
        });
    }

    /**
     * A loco runs round its stock, which detection doesn't see, by a loop:
     * the recording, replayed where there are no trains, ends the same, and
     * can be returned to its start and replayed again.
     */
    @Test
    public void testRunRoundReplayed() throws IOException, InterruptedException, JmriException {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        Block loop = block("Loop", 4);
        joinTo(a, b);
        joinTo(b, c);
        joinTo(c, loop);
        joinTo(loop, a);
        for (int i = 1; i <= 4; i++) {
            set(i, i == 2 ? Sensor.ACTIVE : Sensor.INACTIVE);
        }
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord goods = manager.newRecord("Goods");
        ThreadingUtil.runOnLayout(() -> {
            goods.setDetection(TrainRecord.Detection.HEAD_ONLY);
            goods.setLength(TrainRecord.LengthSource.ENTERED, 400.0);
            goods.place(List.of(b), true, TrainRecord.Reason.Rule.PLACED_BY_OPERATOR); // as a replay does
        });
        File file = new File(dir, "runround.txt");
        TrainTrackingRecording recording = record(file);
        String start = trains().replaceAll("Reason.*", "");

        ThreadingUtil.runOnLayout(() -> TrainCorrections.uncoupled(goods, "Wagons", TrainRecord.End.REAR, null));
        for (int[] change : new int[][]{{3, 2}, {4, 3}, {1, 4}}) { // into C, the loop, then A
            set(change[0], Sensor.ACTIVE);
            set(change[1], Sensor.INACTIVE);
        }
        assertEquals(List.of(a), goods.getBlocks(), "run round");
        String apart = trains();
        assertTrue(apart.contains("Wagons by Goods"), apart);
        ThreadingUtil.runOnLayout(() -> TrainCorrections.joined(goods,
                java.util.Objects.requireNonNull(manager.getByName("Wagons")), TrainRecord.End.FRONT));
        String end = trains();
        ThreadingUtil.runOnLayout(recording::stop);
        int lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8).size();
        assertTrue(Files.readString(file.toPath()).contains("\tuncoupled\tGoods\tWagons\tREAR\tall"));

        // no longer recorded, and nothing of it left behind
        ThreadingUtil.runOnLayout(() -> manager.remove(goods));
        TrainTrackingRecording.replay(file, 0).join();
        assertEquals(end, trains(), "the same trains, in the same places, for the same reasons");
        assertEquals(lines, Files.readAllLines(file.toPath(), StandardCharsets.UTF_8).size());

        TrainTrackingRecording.returnToStart(file);
        assertEquals(start, trains().replaceAll("Reason.*", ""));
    }

    /** A replay stopped with stock standing: returning to the start takes that stock away. */
    @Test
    public void testReturnToStartTakesStockLeftByTheReplayAway() throws IOException, InterruptedException,
            JmriException {
        block("A", 1);
        File file = new File(dir, "left.txt");
        Files.write(file.toPath(), List.of(TrainTrackingRecording.HEADER,
                "0\tstate\tsensor\tIS1\tACTIVE",
                "0\ttrain\tGoods\ttrue\tIB1",
                "0\tabout\tGoods\t-\tCUSTOM,FRONT/-/100.0,OFFSET/600.0/-\t1000.0",
                "0\ttrain\tVans\ttrue\tIB1",
                "0\tabout\tVans\tMail\tNOT_DETECTED\t-",
                "100\tuncoupled\tGoods\tWagons\tREAR\t700.0"), StandardCharsets.UTF_8);
        for (int i = 0; i < 2; i++) { // twice: the first replay's stock doesn't stop the second
            TrainTrackingRecording.replay(file, 0).join();
            String after = trains();
            assertTrue(after.contains("Wagons by Goods [] 700.0"), after);
            assertTrue(after.contains("Goods by null") && after.contains("300.0"), after);
            assertTrue(after.contains("Vans by Mail [] null"), after);
        }
        TrainTrackingRecording.returnToStart(file);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        assertNull(manager.getByName("Wagons"));
        TrainRecord goods = java.util.Objects.requireNonNull(manager.getByName("Goods"));
        assertEquals(List.of(TrainRecord.DetectionMarker.front(100.0),
                TrainRecord.DetectionMarker.atOffset(600.0, null)), goods.getMarkers());
        assertEquals(1000.0, goods.getHoldingLength());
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

    private static TrainTrackingRecording record(File file) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            try {
                return new TrainTrackingRecording(file);
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    /** The event lines of a recording: those that aren't comments. */
    private static List<String> events(List<String> lines) {
        return lines.stream().filter(l -> !l.startsWith("#")).collect(java.util.stream.Collectors.toList());
    }

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(dir));
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initConnectionConfigManager();
        sm = InstanceManager.getDefault(SensorManager.class);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
