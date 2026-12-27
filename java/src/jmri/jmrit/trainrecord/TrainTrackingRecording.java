package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.BlockManager;
import jmri.DccLocoAddress;
import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.InvokeOnAnyThread;
import jmri.InvokeOnLayoutThread;
import jmri.JmriException;
import jmri.LocoAddress;
import jmri.LocoSpeedSource;
import jmri.Manager;
import jmri.NamedBean;
import jmri.PowerManager;
import jmri.Reporter;
import jmri.ReporterManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.ThrottleManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.implementation.AbstractSensor;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrix.ConnectionConfig;
import jmri.jmrix.ConnectionConfigManager;
import jmri.util.ThreadingUtil;

/**
 * Records what train tracking is told, to replay it later, so that a session
 * on a layout can be reproduced exactly on a computer with no layout.
 * <p>
 * A recording holds the state when it started (each Block sensor, turnout,
 * Block reporter, the track power, each Block's value, and the trains placed),
 * then, with the time from the start: each raw change of a Block sensor, with
 * the time its connection received it; each change of a turnout, of a Block
 * reporter's report and of the track power; and each speed command and
 * release for a loco address. Blocks, turnouts and reporters loaded after it
 * starts, as panel files are, are recorded from then on.
 * <p>
 * It is a text file, one event per line, its fields separated by tabs (shown
 * here as spaces):
 * <pre>
 * # JMRI train tracking recording 2
 * # started 2026-12-08T20:30:00Z
 * 0     state    sensor   IS12  INACTIVE
 * 0     state    turnout  IT3   CLOSED
 * 0     train    Up goods true  IB4  Class 37=3/short
 * 1520  raw      IS12     ACTIVE
 * 1600  speed    3        short  0.5  forward
 * 2100  turnout  IT3      THROWN
 * 9000  release  3        short
 * 9500  about     Up goods  -  HEAD_ONLY  1000.0
 * 9500  uncoupled Up goods  Up goods stock  REAR  all
 * 9900  joined    Up goods  Up goods stock  FRONT
 * </pre>
 * An {@code about} line says what a train is: the train it was left standing
 * by if it is stock left standing, how it is detected, and its length. There
 * is one for each train placed when the recording starts, and for the trains
 * concerned before each {@code uncoupled} and {@code joined}, as what was
 * entered for a train may have changed. JMRI before 5.19.4 warns of these
 * lines when it replays the recording, and goes on without them.
 * <p>
 * Recordings made before version 2 (with {@code sensor} lines for each known
 * state change) are replayed as before.
 * <p>
 * Replaying sets the starting state, places the trains, then sets the same
 * sensors, turnouts and reporters at the same times (or faster), and tells
 * train tracking of the same speed commands. A sensor's raw changes are
 * replayed as raw changes, so its own debounce settings act on them as they
 * did. So that nothing on a layout is ever changed, a recording is replayed
 * onto internal sensors, turnouts and reporters, unless the profile is fully
 * simulated (every connection is a simulator): then onto any connection's, so that
 * the layout's own panel file can be used unchanged. Track power is replayed
 * only in a fully simulated profile.
 * <p>
 * A replay leaves things as they were when it ended. {@link #returnToStart}
 * sets the recording's starting state again and places its trains where they
 * started, ready to replay again.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class TrainTrackingRecording {

    /** The first line of a recording. */
    public static final String HEADER = "# JMRI train tracking recording 2"; // NOI18N

    /** The first line of a recording made before the starting state was kept. */
    static final String HEADER_1 = "# JMRI train tracking recording 1"; // NOI18N

    static final String STATE = "state"; // NOI18N
    static final String TRAIN = "train"; // NOI18N
    static final String RAW = "raw"; // NOI18N
    static final String SENSOR = "sensor"; // NOI18N
    static final String TURNOUT = "turnout"; // NOI18N
    static final String REPORT = "report"; // NOI18N
    static final String REPORTER = "reporter"; // NOI18N
    static final String POWER = "power"; // NOI18N
    static final String VALUE = "value"; // NOI18N
    static final String SPEED = "speed"; // NOI18N
    static final String RELEASE = "release"; // NOI18N
    static final String ABOUT = "about"; // NOI18N
    static final String UNCOUPLED = "uncoupled"; // NOI18N
    static final String JOINED = "joined"; // NOI18N
    private static final String TAG = "tag:"; // NOI18N
    /** In place of a thing that there isn't, or isn't known. */
    private static final String NONE = "-"; // NOI18N
    /** The length left standing, where that is all the train's stock. */
    private static final String ALL = "all"; // NOI18N

    private final PrintWriter out;
    private final long startNanos = System.nanoTime();
    private final Set<Block> blocks = new HashSet<>();
    private final Set<Sensor> rawSensors = new HashSet<>();
    private final Set<Sensor> knownSensors = new HashSet<>();
    private final Set<Turnout> turnouts = new HashSet<>();
    private final Set<Reporter> reporters = new HashSet<>();
    private final Set<LocoSpeedSource> sources = new HashSet<>();
    private final BlockManager blockManager = InstanceManager.getDefault(BlockManager.class);
    private final TurnoutManager turnoutManager = InstanceManager.getDefault(TurnoutManager.class);
    private final PowerManager powerManager = InstanceManager.getNullableDefault(PowerManager.class);
    private final PropertyChangeListener blockManagerListener = this::blockManagerChanged;
    private final PropertyChangeListener turnoutManagerListener = this::turnoutManagerChanged;
    private final PropertyChangeListener blockListener = this::blockChanged;
    private final Sensor.RawStateListener rawListener = this::rawChanged;
    private final PropertyChangeListener sensorListener = this::sensorChanged;
    private final PropertyChangeListener turnoutListener = this::turnoutChanged;
    private final PropertyChangeListener reporterListener = this::reporterChanged;
    private final PropertyChangeListener powerListener = this::powerChanged;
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
    private final TrainCorrections.Listener correctionsListener = new TrainCorrections.Listener() {
        @Override
        public void uncoupled(@Nonnull TrainRecord train, @Nonnull String name, @Nonnull TrainRecord.End left,
                @CheckForNull Double lengthMm) {
            long now = System.nanoTime();
            write(now, about(train));
            write(now, UNCOUPLED + "\t" + clean(train.getName()) + "\t" + clean(name) + "\t" + left.name() + "\t"
                    + (lengthMm == null ? ALL : lengthMm));
        }

        @Override
        public void joined(@Nonnull TrainRecord train, @Nonnull TrainRecord standing, @Nonnull TrainRecord.End at) {
            long now = System.nanoTime();
            write(now, about(train));
            write(now, about(standing));
            write(now, JOINED + "\t" + clean(train.getName()) + "\t" + clean(standing.getName()) + "\t" + at.name());
        }
    };
    private int events = 0;
    private boolean stopped = false;
    /** True while the constructor records the starting state, which is all at time 0. */
    private boolean starting = true;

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
        out.println("# started " + Instant.now()); // NOI18N
        out.println("# JMRI " + jmri.Version.name()); // NOI18N
        out.flush();
        if (powerManager != null) {
            writeState(STATE + "\t" + POWER + "\t" + power(powerManager.getPower()));
            powerManager.addPropertyChangeListener(PowerManager.POWER, powerListener);
        }
        blockManager.addPropertyChangeListener(Manager.PROPERTY_BEANS, blockManagerListener);
        for (Block b : blockManager.getNamedBeanSet()) {
            attach(b);
        }
        turnoutManager.addPropertyChangeListener(Manager.PROPERTY_BEANS, turnoutManagerListener);
        for (Turnout t : turnoutManager.getNamedBeanSet()) {
            attach(t);
        }
        TrainRecordManager records = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (records != null) {
            for (TrainRecord r : records.getRecords()) {
                if (!r.getBlocks().isEmpty()) {
                    writeState(train(r));
                    writeState(about(r));
                }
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
        InstanceManager.store(correctionsListener, TrainCorrections.Listener.class);
        synchronized (this) {
            starting = false;
        }
    }

    private void blockManagerChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof Block) {
            attach((Block) e.getNewValue());
        }
    }

    private void turnoutManagerChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof Turnout) {
            attach((Turnout) e.getNewValue());
        }
    }

    /**
     * Any change of a Block: its sensor or reporter may be new. Layout Editor
     * sets a Block's sensor without the Block saying so, which shows only
     * when the Block's state then changes. A sensor or reporter already
     * recorded is not attached twice.
     */
    private void blockChanged(PropertyChangeEvent e) {
        Block b = (Block) e.getSource();
        attach(b.getSensor());
        attach(b.getReporter());
    }

    private synchronized void attach(@Nonnull Block b) {
        if (stopped || !blocks.add(b)) {
            return;
        }
        b.addPropertyChangeListener(blockListener);
        attach(b.getSensor());
        attach(b.getReporter());
        Object value = b.getValue();
        if (value != null) {
            writeState(STATE + "\t" + VALUE + "\t" + b.getSystemName() + "\t" + text(value));
        }
    }

    private synchronized void attach(@CheckForNull Sensor s) {
        if (s == null || stopped || rawSensors.contains(s) || knownSensors.contains(s)) {
            return;
        }
        writeState(STATE + "\t" + SENSOR + "\t" + s.getSystemName() + "\t" + sensorState(s.getKnownState()));
        if (s instanceof AbstractSensor) {
            // raw changes, timed when the connection received them: a replay gives them to the sensor's own debounce
            rawSensors.add(s);
            s.addRawStateListener(rawListener);
        } else {
            knownSensors.add(s);
            s.addPropertyChangeListener(NamedBean.PROPERTY_KNOWN_STATE, sensorListener);
        }
    }

    private synchronized void attach(@Nonnull Turnout t) {
        if (stopped || !turnouts.add(t)) {
            return;
        }
        writeState(STATE + "\t" + TURNOUT + "\t" + t.getSystemName() + "\t" + turnoutState(t.getKnownState()));
        t.addPropertyChangeListener(NamedBean.PROPERTY_KNOWN_STATE, turnoutListener);
    }

    private synchronized void attach(@CheckForNull Reporter r) {
        if (r == null || stopped || !reporters.add(r)) {
            return;
        }
        writeState(STATE + "\t" + REPORTER + "\t" + r.getSystemName() + "\t" + report(r.getCurrentReport()));
        r.addPropertyChangeListener(Reporter.PROPERTY_CURRENT_REPORT, reporterListener);
    }

    private void rawChanged(Sensor s, int oldState, int newState, long timeNanos) {
        write(timeNanos, RAW + "\t" + s.getSystemName() + "\t" + sensorState(newState));
    }

    private void sensorChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof Integer) {
            write(System.nanoTime(), SENSOR + "\t" + ((Sensor) e.getSource()).getSystemName() + "\t"
                    + sensorState((Integer) e.getNewValue()));
        }
    }

    private void turnoutChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof Integer) {
            write(System.nanoTime(), TURNOUT + "\t" + ((Turnout) e.getSource()).getSystemName() + "\t"
                    + turnoutState((Integer) e.getNewValue()));
        }
    }

    private void reporterChanged(PropertyChangeEvent e) {
        write(System.nanoTime(), REPORT + "\t" + ((Reporter) e.getSource()).getSystemName() + "\t"
                + report(e.getNewValue()));
    }

    private void powerChanged(PropertyChangeEvent e) {
        if (powerManager != null) {
            write(System.nanoTime(), POWER + "\t" + power(powerManager.getPower()));
        }
    }

    /**
     * A train's line: its name, whether its front is known, its Blocks, and
     * the roster entries of its locos (id and address), so that a replay
     * without the layout's roster still links the speed commands to it.
     */
    private static String train(TrainRecord r) {
        StringBuilder sb = new StringBuilder(TRAIN).append('\t').append(clean(r.getName()))
                .append('\t').append(r.isFrontKnown()).append('\t');
        List<String> names = new ArrayList<>();
        for (Block b : r.getBlocks()) {
            names.add(b.getSystemName());
        }
        sb.append(String.join(",", names)); // NOI18N
        for (BasicRosterEntry e : r.getRosterEntries()) {
            DccLocoAddress a = e.getDccLocoAddress();
            sb.append('\t').append(clean(e.getId()).replace('=', ' ')).append('=') // NOI18N
                    .append(a == null ? "" : a.getNumber() + "/" + (a.isLongAddress() ? "long" : "short")); // NOI18N
        }
        return sb.toString();
    }

    /**
     * What a train is: its name, what it was left standing by, its detection
     * and its length.
     */
    private static String about(TrainRecord r) {
        String by = r.getLeftStandingBy();
        StringBuilder detection = new StringBuilder(r.getDetection().name());
        if (r.getDetection() == TrainRecord.Detection.CUSTOM) {
            for (TrainRecord.DetectionMarker m : r.getMarkers()) {
                detection.append(',').append(m.getPlacement().name()).append('/')
                        .append(m.getOffset() == null ? NONE : m.getOffset()).append('/')
                        .append(m.getLength() == null ? NONE : m.getLength());
            }
        }
        Double length = r.getHoldingLength();
        return ABOUT + "\t" + clean(r.getName()) + "\t" + (by == null ? NONE : clean(by)) + "\t"
                + (r.isDetectionSet() ? detection : NONE) + "\t" + (length == null ? NONE : length);
    }

    private static String address(LocoAddress a) {
        return a.getNumber() + "\t" + (a.getProtocol() == LocoAddress.Protocol.DCC_LONG ? "long" : "short"); // NOI18N
    }

    private static String report(@CheckForNull Object report) {
        if (report instanceof IdTag) {
            return TAG + ((IdTag) report).getSystemName();
        }
        return report == null ? "" : clean(report.toString());
    }

    private static String text(@Nonnull Object value) {
        if (value instanceof BasicRosterEntry) {
            return clean(((BasicRosterEntry) value).getId());
        }
        if (value instanceof IdTag) {
            return TAG + ((IdTag) value).getSystemName();
        }
        return clean(value.toString());
    }

    /** Text kept on one line, with no field separators in it. */
    private static String clean(@CheckForNull String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static String sensorState(int state) {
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

    private static String turnoutState(int state) {
        switch (state) {
            case Turnout.CLOSED:
                return "CLOSED"; // NOI18N
            case Turnout.THROWN:
                return "THROWN"; // NOI18N
            case Turnout.INCONSISTENT:
                return "INCONSISTENT"; // NOI18N
            default:
                return "UNKNOWN"; // NOI18N
        }
    }

    private static String power(int state) {
        switch (state) {
            case PowerManager.ON:
                return "ON"; // NOI18N
            case PowerManager.OFF:
                return "OFF"; // NOI18N
            case PowerManager.IDLE:
                return "IDLE"; // NOI18N
            default:
                return "UNKNOWN"; // NOI18N
        }
    }

    /**
     * Write the state of something when the recording started, or when it
     * was first seen after that, as when a panel file loads. Not counted as
     * an event.
     */
    private synchronized void writeState(String line) {
        if (stopped) {
            return;
        }
        out.println(Math.max(0, ((starting ? startNanos : System.nanoTime()) - startNanos) / 1_000_000) + "\t" + line);
        out.flush();
    }

    /**
     * Write one event. Each line is flushed, so that a recording is kept up
     * to the moment JMRI stopped, however it stopped.
     */
    private synchronized void write(long timeNanos, String event) {
        if (stopped) {
            return;
        }
        out.println(Math.max(0, (timeNanos - startNanos) / 1_000_000) + "\t" + event);
        out.flush();
        events++;
    }

    /**
     * @return how many changes have been recorded, not counting the state
     *         things were in when the recording started or first saw them
     */
    @InvokeOnAnyThread
    public synchronized int getEvents() {
        return events;
    }

    /**
     * Stop recording, and close the file.
     */
    @InvokeOnLayoutThread
    public void stop() {
        synchronized (this) {
            if (stopped) {
                return;
            }
            stopped = true;
            out.close();
        }
        InstanceManager.deregister(correctionsListener, TrainCorrections.Listener.class);
        blockManager.removePropertyChangeListener(Manager.PROPERTY_BEANS, blockManagerListener);
        turnoutManager.removePropertyChangeListener(Manager.PROPERTY_BEANS, turnoutManagerListener);
        if (powerManager != null) {
            powerManager.removePropertyChangeListener(PowerManager.POWER, powerListener);
        }
        for (Block b : blocks) {
            b.removePropertyChangeListener(blockListener);
        }
        for (Sensor s : rawSensors) {
            s.removeRawStateListener(rawListener);
        }
        for (Sensor s : knownSensors) {
            s.removePropertyChangeListener(NamedBean.PROPERTY_KNOWN_STATE, sensorListener);
        }
        for (Turnout t : turnouts) {
            t.removePropertyChangeListener(NamedBean.PROPERTY_KNOWN_STATE, turnoutListener);
        }
        for (Reporter r : reporters) {
            r.removePropertyChangeListener(Reporter.PROPERTY_CURRENT_REPORT, reporterListener);
        }
        for (LocoSpeedSource source : sources) {
            source.removeLocoSpeedListener(speedListener);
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

        /**
         * @param i which field, 0 being the time
         * @return that field, or "" if the line has fewer
         */
        String field(int i) {
            return i < fields.length ? fields[i] : "";
        }
    }

    /**
     * Read a recording, of either version.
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
            if (!HEADER.equals(line) && !HEADER_1.equals(line)) {
                throw new JmriException(Bundle.getMessage("RecordingNotRecording", file.getName()));
            }
            while ((line = in.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t", -1);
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
     * The name of the sensor, turnout or reporter an event sets, if any.
     */
    @CheckForNull
    private static String target(Event e) {
        switch (e.kind) {
            case RAW:
            case SENSOR:
            case TURNOUT:
            case REPORT:
                return e.field(2);
            case STATE:
                return POWER.equals(e.field(2)) || VALUE.equals(e.field(2)) ? null : e.field(3);
            default:
                return null;
        }
    }

    /**
     * The sensors, turnouts and reporters a recording sets that can't be
     * replayed onto: those that don't exist, and, unless the profile is fully
     * simulated, those that aren't internal.
     *
     * @param events the recording's events
     * @return their names, or an empty list if it can be replayed
     */
    @Nonnull
    @InvokeOnLayoutThread
    static List<String> notReplayable(@Nonnull List<Event> events) {
        boolean simulated = isFullySimulated();
        Set<String> bad = new LinkedHashSet<>();
        for (Event e : events) {
            String name = target(e);
            if (name == null || name.isEmpty() || bad.contains(name)) {
                continue;
            }
            if (bean(e, name) == null || (!simulated && !isInternal(name))) {
                bad.add(name);
            }
        }
        return new ArrayList<>(bad);
    }

    /**
     * Is every connection a simulator? The same test simulated trains make
     * (jmri.jmrit.simulation.SimulationCheck), made here because nothing
     * outside the simulator may depend on it. With no connection manager the
     * connections can't be known, so the profile does not count as simulated.
     *
     * @return true if every connection is known to be a simulator
     */
    static boolean isFullySimulated() {
        ConnectionConfigManager manager = InstanceManager.getNullableDefault(ConnectionConfigManager.class);
        if (manager == null) {
            return false;
        }
        for (ConnectionConfig c : manager.getConnections()) {
            if (!c.isSimulator()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isInternal(String name) {
        try {
            return "I".equals(Manager.getSystemPrefix(name)); // NOI18N
        } catch (NamedBean.BadSystemNameException ex) {
            return false;
        }
    }

    @CheckForNull
    private static NamedBean bean(Event e, String name) {
        String kind = STATE.equals(e.kind) ? e.field(2) : e.kind;
        switch (kind) {
            case RAW:
            case SENSOR:
                return InstanceManager.getDefault(SensorManager.class).getBySystemName(name);
            case TURNOUT:
                return InstanceManager.getDefault(TurnoutManager.class).getBySystemName(name);
            case REPORT:
            case REPORTER:
                return InstanceManager.getDefault(ReporterManager.class).getBySystemName(name);
            default:
                return null;
        }
    }

    /**
     * Replay a recording: onto internal sensors, turnouts and reporters only,
     * unless the profile is fully simulated.
     *
     * @param file  the recording
     * @param speed how much faster than recorded: 1 for as recorded, 0 for
     *              with no waiting between events
     * @return the thread replaying it, already started; interrupt it to stop
     * @throws IOException   if it can't be read
     * @throws JmriException if it isn't a recording, or sets sensors,
     *                       turnouts or reporters that don't exist or may not
     *                       be set
     */
    @Nonnull
    @InvokeOnAnyThread
    public static Thread replay(@Nonnull File file, double speed) throws IOException, JmriException {
        return replay(file, speed, null);
    }

    /**
     * How long a recording takes to replay as recorded: from its first
     * change to its last. The time before the first change, when nothing
     * happened, is not replayed.
     *
     * @param file the recording
     * @return the time in ms; 0 if it has no changes
     * @throws IOException   if it can't be read
     * @throws JmriException if it isn't a recording
     */
    @InvokeOnAnyThread
    public static long duration(@Nonnull File file) throws IOException, JmriException {
        List<Event> events = read(file);
        return events.isEmpty() ? 0 : events.get(events.size() - 1).millis - firstChange(events);
    }

    /*
     * When the first change was recorded, in ms from the start of the recording: the first event that is not
     * part of the starting state.
     */
    private static long firstChange(List<Event> events) {
        for (Event e : events) {
            if (!STATE.equals(e.kind) && !TRAIN.equals(e.kind) && !ABOUT.equals(e.kind)) {
                return e.millis;
            }
        }
        return events.isEmpty() ? 0 : events.get(events.size() - 1).millis;
    }

    /**
     * Replay a recording: onto internal sensors, turnouts and reporters only,
     * unless the profile is fully simulated. The first change is replayed at
     * once, not after the time the recording ran before it.
     *
     * @param file     the recording
     * @param speed    how much faster than recorded: 1 for as recorded, 0 for
     *                 with no waiting between events
     * @param whenDone run, on the replaying thread, when the replay ends:
     *                 given true if every event was replayed, false if it was
     *                 stopped; may be null
     * @return the thread replaying it, already started; interrupt it to stop
     * @throws IOException   if it can't be read
     * @throws JmriException if it isn't a recording, or sets sensors,
     *                       turnouts or reporters that don't exist or may not
     *                       be set
     */
    @Nonnull
    @InvokeOnAnyThread
    public static Thread replay(@Nonnull File file, double speed,
            @CheckForNull java.util.function.Consumer<Boolean> whenDone) throws IOException, JmriException {
        List<Event> events = read(file);
        List<String> bad = ThreadingUtil.runOnGUIwithReturn(() -> notReplayable(events));
        boolean power = isFullySimulated();
        if (!bad.isEmpty()) {
            throw new JmriException(Bundle.getMessage(power ? "RecordingMissing" : "RecordingNotInternal",
                    String.join(", ", bad)));
        }
        ReplaySource source = new ReplaySource();
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, LocoSpeedSource.class));
        Thread t = ThreadingUtil.newThread(() -> {
            boolean all = false;
            try {
                all = play(events, speed, source, power);
            } finally {
                if (whenDone != null) {
                    whenDone.accept(all);
                }
                ThreadingUtil.runOnLayoutEventually(() -> InstanceManager.deregister(source, LocoSpeedSource.class));
            }
        }, "Train tracking replay"); // NOI18N
        t.start();
        return t;
    }

    /**
     * Put back the state a recording started with: set its starting state
     * again and place its trains where they were, onto the same sensors,
     * turnouts and reporters a replay sets. Nothing that changed during the
     * recording is replayed.
     *
     * @param file the recording
     * @throws IOException   if it can't be read
     * @throws JmriException if it isn't a recording, has no starting state
     *                       (one made before version 2), or sets sensors,
     *                       turnouts or reporters that don't exist or may not
     *                       be set
     * @since 5.19.3
     */
    @InvokeOnAnyThread
    public static void returnToStart(@Nonnull File file) throws IOException, JmriException {
        List<Event> start = new ArrayList<>();
        Set<String> stock = new LinkedHashSet<>();
        for (Event e : read(file)) {
            if (e.millis == 0 && (STATE.equals(e.kind) || TRAIN.equals(e.kind) || ABOUT.equals(e.kind))) {
                start.add(e);
            } else if (UNCOUPLED.equals(e.kind)) {
                stock.add(e.field(3));
            }
        }
        if (start.isEmpty()) {
            throw new JmriException(Bundle.getMessage("RecordingNoStart", file.getName()));
        }
        List<String> bad = ThreadingUtil.runOnGUIwithReturn(() -> notReplayable(start));
        boolean power = isFullySimulated();
        if (!bad.isEmpty()) {
            throw new JmriException(Bundle.getMessage(power ? "RecordingMissing" : "RecordingNotInternal",
                    String.join(", ", bad)));
        }
        ThreadingUtil.runOnLayout(() -> {
            // stock the replay left standing; any that was standing at the start is made again below
            stock.forEach(TrainTrackingRecording::removeStock);
            for (Event e : start) {
                try {
                    if (TRAIN.equals(e.kind)) {
                        applyTrain(e);
                    } else if (ABOUT.equals(e.kind)) {
                        applyAbout(e);
                    } else {
                        applyState(e, power);
                    }
                } catch (JmriException | RuntimeException ex) {
                    log.warn("Starting state not set: {}: {}", String.join(" ", e.fields), ex.getMessage());
                }
            }
        });
    }

    private static boolean play(List<Event> events, double speed, ReplaySource source, boolean power) {
        long start = System.nanoTime();
        long first = firstChange(events);
        for (Event e : events) {
            if (speed > 0) {
                long due = start + (long) (Math.max(0, e.millis - first) * 1_000_000 / speed);
                // a sleep can end a little early on Windows (its timer ticks every millisecond or more), so sleep
                // again until the change is due, never giving it early
                for (long wait = due - System.nanoTime(); wait > 0; wait = due - System.nanoTime()) {
                    try {
                        Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            } else if (Thread.currentThread().isInterrupted()) {
                return false;
            }
            ThreadingUtil.runOnLayout(() -> apply(e, source, power));
        }
        return true;
    }

    private static void apply(Event e, ReplaySource source, boolean power) {
        try {
            switch (e.kind) {
                case STATE:
                    applyState(e, power);
                    break;
                case TRAIN:
                    applyTrain(e);
                    break;
                case ABOUT:
                    applyAbout(e);
                    break;
                case UNCOUPLED:
                    removeStock(e.field(3)); // left by an earlier replay
                    TrainCorrections.uncoupled(recorded(e.field(2)), e.field(3), TrainRecord.End.valueOf(e.field(4)),
                            ALL.equals(e.field(5)) ? null : Double.valueOf(e.field(5)));
                    break;
                case JOINED:
                    TrainCorrections.joined(recorded(e.field(2)), recorded(e.field(3)),
                            TrainRecord.End.valueOf(e.field(4)));
                    break;
                case RAW:
                    setRaw(e.field(2), e.field(3));
                    break;
                case SENSOR:
                    Sensor s = InstanceManager.getDefault(SensorManager.class).getBySystemName(e.field(2));
                    if (s != null) {
                        s.setKnownState(sensorState(e.field(3)));
                    }
                    break;
                case TURNOUT:
                    setTurnout(e.field(2), e.field(3));
                    break;
                case REPORT:
                    setReport(e.field(2), e.field(3));
                    break;
                case POWER:
                    if (power) {
                        setPower(e.field(2));
                    }
                    break;
                case SPEED:
                    source.commanded(address(e.field(2), e.field(3)), Float.parseFloat(e.field(4)),
                            "forward".equals(e.field(5))); // NOI18N
                    break;
                case RELEASE:
                    source.released(address(e.field(2), e.field(3)));
                    break;
                default:
                    log.warn("Unknown event in recording: {}", e.kind);
            }
        } catch (JmriException | RuntimeException ex) {
            log.warn("Event not replayed: {}: {}", String.join(" ", e.fields), ex.getMessage());
        }
    }

    private static void applyState(Event e, boolean power) throws JmriException {
        switch (e.field(2)) {
            case SENSOR:
                setRaw(e.field(3), e.field(4));
                break;
            case TURNOUT:
                setTurnout(e.field(3), e.field(4));
                break;
            case REPORTER:
                setReport(e.field(3), e.field(4));
                break;
            case POWER:
                if (power) {
                    setPower(e.field(3));
                }
                break;
            case VALUE:
                Block b = InstanceManager.getDefault(BlockManager.class).getBySystemName(e.field(3));
                if (b != null) {
                    b.setValue(value(e.field(4)));
                }
                break;
            default:
                log.warn("Unknown starting state in recording: {}", e.field(2));
        }
    }

    /**
     * Place a train as it was when the recording started, making its record
     * if there is none, and giving it its locos: from the roster where they
     * are in it, otherwise from the address recorded.
     */
    private static void applyTrain(Event e) {
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        List<Block> placed = new ArrayList<>();
        for (String name : e.field(4).split(",")) { // NOI18N
            Block b = bm.getBySystemName(name);
            if (b == null) {
                log.warn("Train \"{}\" not placed: no Block {}", e.field(2), name);
                return;
            }
            placed.add(b);
        }
        if (placed.isEmpty() || e.field(2).isEmpty()) {
            return;
        }
        TrainRecordManager m = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = m.getByName(e.field(2));
        if (r == null) {
            r = m.newRecord(e.field(2));
        }
        if (r.getRosterEntries().isEmpty()) {
            List<BasicRosterEntry> locos = new ArrayList<>();
            for (int i = 5; i < e.fields.length; i++) {
                BasicRosterEntry loco = loco(e.fields[i]);
                if (loco != null) {
                    locos.add(loco);
                }
            }
            r.setRosterEntries(locos);
        }
        r.place(placed, Boolean.parseBoolean(e.field(3)), TrainRecord.Reason.Rule.PLACED_BY_OPERATOR);
    }

    @Nonnull
    private static TrainRecord recorded(String name) throws JmriException {
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).getByName(name);
        if (r == null) {
            throw new JmriException("no train " + name); // NOI18N
        }
        return r;
    }

    /**
     * Remove stock left standing, if there is any of this name.
     */
    private static void removeStock(String name) {
        TrainRecordManager m = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = m.getByName(name);
        if (r != null && r.getLeftStandingBy() != null) {
            m.remove(r);
        }
    }

    /**
     * Give a train what the recording says it is.
     */
    private static void applyAbout(Event e) throws JmriException {
        TrainRecord r = recorded(e.field(2));
        if (r.getRosterEntries().isEmpty()) {
            r.setLeftStandingBy(NONE.equals(e.field(3)) ? null : e.field(3));
        }
        String[] detection = e.field(4).split(","); // NOI18N
        if (TrainRecord.Detection.CUSTOM.name().equals(detection[0])) {
            List<TrainRecord.DetectionMarker> markers = new ArrayList<>();
            for (int i = 1; i < detection.length; i++) {
                markers.add(marker(detection[i]));
            }
            r.setCustomMarkers(markers);
        } else if (!NONE.equals(detection[0])) {
            r.setDetection(TrainRecord.Detection.valueOf(detection[0]));
        }
        Double length = number(e.field(5));
        if (!java.util.Objects.equals(length, r.getHoldingLength())) {
            r.setLength(TrainRecord.LengthSource.ENTERED, length);
        }
    }

    @Nonnull
    private static TrainRecord.DetectionMarker marker(String text) {
        String[] f = text.split("/"); // NOI18N
        Double length = number(f[2]);
        switch (TrainRecord.DetectionMarker.Placement.valueOf(f[0])) {
            case FRONT:
                return TrainRecord.DetectionMarker.front(length);
            case REAR:
                return TrainRecord.DetectionMarker.rear(length);
            default:
                return TrainRecord.DetectionMarker.atOffset(number(f[1]), length);
        }
    }

    @CheckForNull
    private static Double number(String text) {
        return text.isEmpty() || NONE.equals(text) ? null : Double.valueOf(text);
    }

    @CheckForNull
    private static BasicRosterEntry loco(String field) {
        int eq = field.lastIndexOf('=');
        if (eq <= 0) {
            return null;
        }
        String id = field.substring(0, eq);
        Roster roster = InstanceManager.getNullableDefault(Roster.class);
        RosterEntry known = roster == null ? null : roster.getEntryForId(id);
        if (known != null) {
            return known;
        }
        String[] address = field.substring(eq + 1).split("/"); // NOI18N
        if (address.length != 2) {
            return null;
        }
        RosterEntry made = new RosterEntry(); // not added to the roster: it only links commands to the train
        made.setId(id);
        made.setDccAddress(address[0]);
        made.setProtocol("long".equals(address[1]) ? LocoAddress.Protocol.DCC_LONG : LocoAddress.Protocol.DCC_SHORT); // NOI18N
        return made;
    }

    @CheckForNull
    private static Object value(String text) {
        if (text.isEmpty()) {
            return null;
        }
        if (text.startsWith(TAG)) {
            return InstanceManager.getDefault(IdTagManager.class).provideIdTag(text.substring(TAG.length()));
        }
        Roster roster = InstanceManager.getNullableDefault(Roster.class);
        RosterEntry entry = roster == null ? null : roster.getEntryForId(text);
        return entry != null ? entry : text;
    }

    /**
     * Set a sensor as its connection would: a raw change, which its debounce
     * then acts on.
     */
    private static void setRaw(String name, String state) throws JmriException {
        Sensor s = InstanceManager.getDefault(SensorManager.class).getBySystemName(name);
        if (s instanceof AbstractSensor) {
            ((AbstractSensor) s).setOwnState(sensorState(state), System.nanoTime());
        } else if (s != null) {
            s.setKnownState(sensorState(state));
        }
    }

    private static void setTurnout(String name, String state) {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).getBySystemName(name);
        int s = turnoutState(state);
        if (t != null && (s == Turnout.CLOSED || s == Turnout.THROWN)) {
            t.setCommandedState(s);
        }
    }

    private static void setReport(String name, String report) {
        Reporter r = InstanceManager.getDefault(ReporterManager.class).getBySystemName(name);
        if (r != null) {
            r.setReport(report.isEmpty() ? null
                    : report.startsWith(TAG) ? InstanceManager.getDefault(IdTagManager.class)
                            .provideIdTag(report.substring(TAG.length())) : report);
        }
    }

    private static void setPower(String state) throws JmriException {
        PowerManager pm = InstanceManager.getNullableDefault(PowerManager.class);
        int s = power(state);
        if (pm != null && s != PowerManager.UNKNOWN) {
            pm.setPower(s);
        }
    }

    private static DccLocoAddress address(String number, String length) {
        return new DccLocoAddress(Integer.parseInt(number), "long".equals(length)); // NOI18N
    }

    private static int sensorState(String name) {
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

    private static int turnoutState(String name) {
        switch (name.toUpperCase(Locale.ROOT)) {
            case "CLOSED": // NOI18N
                return Turnout.CLOSED;
            case "THROWN": // NOI18N
                return Turnout.THROWN;
            case "INCONSISTENT": // NOI18N
                return Turnout.INCONSISTENT;
            default:
                return Turnout.UNKNOWN;
        }
    }

    private static int power(String name) {
        switch (name.toUpperCase(Locale.ROOT)) {
            case "ON": // NOI18N
                return PowerManager.ON;
            case "OFF": // NOI18N
                return PowerManager.OFF;
            case "IDLE": // NOI18N
                return PowerManager.IDLE;
            default:
                return PowerManager.UNKNOWN;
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
