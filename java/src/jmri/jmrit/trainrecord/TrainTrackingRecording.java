package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.JmriException;
import jmri.LocoAddress;
import jmri.LocoSpeedSource;
import jmri.Manager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.ThrottleManager;
import jmri.util.ThreadingUtil;

/**
 * Records what train tracking is told, to replay it later: each change of a
 * Block sensor's state, and each speed command and release for a loco
 * address, with the time from the start of the recording.
 * <p>
 * A recording is a text file, one event per line, its fields separated by
 * tabs (shown here as spaces):
 * <pre>
 * # JMRI train tracking recording 1
 * 1520  sensor   IS12  ACTIVE
 * 1600  speed    3     short  0.5  forward
 * 9000  release  3     short
 * </pre>
 * Replaying sets the same sensors, at the same times (or faster), and tells
 * train tracking of the same speed commands. So that nothing on a layout is
 * ever changed, it replays only onto internal sensors: a copy of the panel
 * file with internal sensors, as the layout simulator uses.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class TrainTrackingRecording {

    /** The first line of a recording. */
    public static final String HEADER = "# JMRI train tracking recording 1"; // NOI18N

    private static final String SENSOR = "sensor"; // NOI18N
    private static final String SPEED = "speed"; // NOI18N
    private static final String RELEASE = "release"; // NOI18N

    private final PrintWriter out;
    private final long startNanos = System.nanoTime();
    private final Set<Sensor> sensors = new HashSet<>();
    private final Set<LocoSpeedSource> sources = new HashSet<>();
    private final PropertyChangeListener sensorListener = this::sensorChanged;
    private final LocoSpeedSource.Listener speedListener = new LocoSpeedSource.Listener() {
        @Override
        public void speedCommanded(LocoAddress address, float speed, boolean forward, long timeNanos) {
            write(timeNanos, SPEED + "\t" + address(address) + "\t" + speed + "\t"
                    + (forward ? "forward" : "reverse")); // NOI18N
        }

        @Override
        public void released(LocoAddress address, long timeNanos) {
            write(timeNanos, RELEASE + "\t" + address(address));
        }
    };
    private int events = 0;
    private boolean stopped = false;

    /**
     * Start recording to a file, replacing anything in it.
     *
     * @param file the file
     * @throws IOException if it can't be written
     */
    @InvokeOnLayoutThread
    public TrainTrackingRecording(@Nonnull File file) throws IOException {
        out = new PrintWriter(Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8));
        out.println(HEADER);
        for (Block b : InstanceManager.getDefault(BlockManager.class).getNamedBeanSet()) {
            Sensor s = b.getSensor();
            if (s != null && sensors.add(s)) {
                s.addPropertyChangeListener("KnownState", sensorListener); // NOI18N
            }
        }
        for (ThrottleManager tm : InstanceManager.getList(ThrottleManager.class)) {
            if (tm instanceof LocoSpeedSource) {
                sources.add((LocoSpeedSource) tm);
            }
        }
        sources.addAll(InstanceManager.getList(LocoSpeedSource.class));
        for (LocoSpeedSource source : sources) {
            source.addLocoSpeedListener(speedListener);
        }
    }

    private void sensorChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof Integer) {
            Sensor s = (Sensor) e.getSource();
            write(System.nanoTime(), SENSOR + "\t" + s.getSystemName() + "\t" + state((Integer) e.getNewValue()));
        }
    }

    private static String address(LocoAddress a) {
        return a.getNumber() + "\t" + (a.getProtocol() == LocoAddress.Protocol.DCC_LONG ? "long" : "short"); // NOI18N
    }

    private static String state(int state) {
        switch (state) {
            case Sensor.ACTIVE:
                return "ACTIVE"; // NOI18N
            case Sensor.INACTIVE:
                return "INACTIVE"; // NOI18N
            case Sensor.INCONSISTENT:
                return "INCONSISTENT"; // NOI18N
            default:
                return "UNKNOWN"; // NOI18N
        }
    }

    private synchronized void write(long timeNanos, String event) {
        if (stopped) {
            return;
        }
        out.println(Math.max(0, (timeNanos - startNanos) / 1_000_000) + "\t" + event);
        events++;
    }

    /**
     * @return how many events have been recorded
     */
    public synchronized int getEvents() {
        return events;
    }

    /**
     * Stop recording, and close the file.
     */
    public void stop() {
        for (Sensor s : sensors) {
            s.removePropertyChangeListener("KnownState", sensorListener); // NOI18N
        }
        for (LocoSpeedSource source : sources) {
            source.removeLocoSpeedListener(speedListener);
        }
        synchronized (this) {
            stopped = true;
            out.close();
        }
    }

    /**
     * One event read from a recording.
     */
    static final class Event {

        final long millis;
        final String kind;
        final String[] fields;

        Event(long millis, String kind, String[] fields) {
            this.millis = millis;
            this.kind = kind;
            this.fields = fields;
        }
    }

    /**
     * Read a recording.
     *
     * @param file the file
     * @return its events, in order
     * @throws IOException   if it can't be read
     * @throws JmriException if it isn't a recording
     */
    @Nonnull
    static List<Event> read(@Nonnull File file) throws IOException, JmriException {
        List<Event> events = new ArrayList<>();
        try (BufferedReader in = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String line = in.readLine();
            if (!HEADER.equals(line)) {
                throw new JmriException(Bundle.getMessage("RecordingNotRecording", file.getName()));
            }
            while ((line = in.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t");
                try {
                    events.add(new Event(Long.parseLong(f[0]), f[1], f));
                } catch (NumberFormatException | ArrayIndexOutOfBoundsException ex) {
                    throw new JmriException(Bundle.getMessage("RecordingBadLine", line), ex);
                }
            }
        }
        return events;
    }

    /**
     * The sensors a recording sets that can't be replayed onto: those that
     * don't exist, and those that aren't internal.
     *
     * @param events the recording's events
     * @return their names, or an empty list if it can be replayed
     */
    @Nonnull
    static List<String> notReplayable(@Nonnull List<Event> events) {
        List<String> bad = new ArrayList<>();
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        for (Event e : events) {
            if (SENSOR.equals(e.kind) && e.fields.length > 2 && !bad.contains(e.fields[2])) {
                String name = e.fields[2];
                if (sm.getBySystemName(name) == null || !"I".equals(Manager.getSystemPrefix(name))) { // NOI18N
                    bad.add(name);
                }
            }
        }
        return bad;
    }

    /**
     * Replay a recording, onto internal sensors only.
     *
     * @param file  the recording
     * @param speed how much faster than recorded: 1 for as recorded, 0 for
     *              with no waiting between events
     * @return the thread replaying it, already started; interrupt it to stop
     * @throws IOException   if it can't be read
     * @throws JmriException if it isn't a recording, or sets sensors that
     *                       don't exist or aren't internal
     */
    @Nonnull
    public static Thread replay(@Nonnull File file, double speed) throws IOException, JmriException {
        List<Event> events = read(file);
        List<String> bad = notReplayable(events);
        if (!bad.isEmpty()) {
            throw new JmriException(Bundle.getMessage("RecordingNotInternal", String.join(", ", bad)));
        }
        ReplaySource source = new ReplaySource();
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, LocoSpeedSource.class));
        Thread t = ThreadingUtil.newThread(() -> {
            try {
                play(events, speed, source);
            } finally {
                ThreadingUtil.runOnLayoutEventually(() -> InstanceManager.deregister(source, LocoSpeedSource.class));
            }
        }, "Train tracking replay"); // NOI18N
        t.start();
        return t;
    }

    private static void play(List<Event> events, double speed, ReplaySource source) {
        long start = System.nanoTime();
        for (Event e : events) {
            if (speed > 0) {
                long due = start + (long) (e.millis * 1_000_000 / speed);
                long wait = due - System.nanoTime();
                if (wait > 0) {
                    try {
                        Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            } else if (Thread.currentThread().isInterrupted()) {
                return;
            }
            ThreadingUtil.runOnLayout(() -> apply(e, source));
        }
    }

    private static void apply(Event e, ReplaySource source) {
        try {
            switch (e.kind) {
                case SENSOR:
                    Sensor s = InstanceManager.getDefault(SensorManager.class).getBySystemName(e.fields[2]);
                    if (s != null) {
                        s.setKnownState(state(e.fields[3]));
                    }
                    break;
                case SPEED:
                    source.commanded(address(e.fields[2], e.fields[3]), Float.parseFloat(e.fields[4]),
                            "forward".equals(e.fields[5])); // NOI18N
                    break;
                case RELEASE:
                    source.released(address(e.fields[2], e.fields[3]));
                    break;
                default:
                    log.warn("Unknown event in recording: {}", e.kind);
            }
        } catch (JmriException | RuntimeException ex) {
            log.warn("Event not replayed: {}: {}", String.join(" ", e.fields), ex.getMessage());
        }
    }

    private static DccLocoAddress address(String number, String length) {
        return new DccLocoAddress(Integer.parseInt(number), "long".equals(length)); // NOI18N
    }

    private static int state(String name) {
        switch (name.toUpperCase(Locale.ROOT)) {
            case "ACTIVE": // NOI18N
                return Sensor.ACTIVE;
            case "INACTIVE": // NOI18N
                return Sensor.INACTIVE;
            case "INCONSISTENT": // NOI18N
                return Sensor.INCONSISTENT;
            default:
                return Sensor.UNKNOWN;
        }
    }

    /**
     * The speed commands of a recording, as a source train tracking listens
     * to while it is replayed.
     */
    private static final class ReplaySource implements LocoSpeedSource {

        private final List<Listener> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public void addLocoSpeedListener(@Nonnull Listener listener) {
            listeners.add(listener);
        }

        @Override
        public void removeLocoSpeedListener(@Nonnull Listener listener) {
            listeners.remove(listener);
        }

        void commanded(LocoAddress address, float speed, boolean forward) {
            long now = System.nanoTime();
            for (Listener l : listeners) {
                l.speedCommanded(address, speed, forward, now);
            }
        }

        void released(@CheckForNull LocoAddress address) {
            if (address == null) {
                return;
            }
            long now = System.nanoTime();
            for (Listener l : listeners) {
                l.released(address, now);
            }
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainTrackingRecording.class);
}
