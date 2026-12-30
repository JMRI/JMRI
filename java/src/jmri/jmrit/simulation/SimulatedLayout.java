package jmri.jmrit.simulation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.GuardedBy;

import jmri.Block;
import jmri.DccLocoAddress;
import jmri.Disposable;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.InvokeOnAnyThread;
import jmri.Sensor;
import jmri.jmrix.ConnectionConfigManager;
import jmri.util.ThreadingUtil;

/**
 * Simulated trains on the layout: moves them, reports their detection, and
 * keeps the truth of where they are.
 * <p>
 * Nothing runs until a train is placed. Placing the first train starts the
 * mover's own thread; removing the last stops it. A train can only be placed
 * in a fully simulated profile ({@link SimulationCheck}); if a real connection
 * is added while trains are placed, they are all removed with a warning.
 * <p>
 * Every {@value #STEP_MS} ms each moving train is advanced from its locos'
 * commanded speeds, with their decoders' momentum. When a detected stretch of a
 * train crosses a Block boundary within a step, the exact time is worked out,
 * and the Block's sensor is reported with that time. A Block's sensor goes
 * active when the first detected stretch of any train enters it and inactive
 * when the last of every train has left. Changes are reported in the order
 * they happened, across all trains. Two trains that touch both stop, and the
 * collision is kept in the ground truth.
 * <p>
 * Speed commands come from {@link SimulatedSpeedSource}s; detection goes out
 * through {@link SimulatedDetectorOutput}s, one chosen for each sensor by the
 * connection it belongs to. Internal sensors are reported by an
 * {@link InternalSensorOutput}, and the sensors of any other simulator
 * connection without an output of its own by a
 * {@link SimulatorConnectionSensorOutput}, which sets their known state; a
 * sensor no output reports is left alone and listed by
 * {@link #getSensorsNotReported()}. The default layout, and any made
 * with the public constructor, also takes commands from the Internal
 * connection's throttles ({@link InternalThrottleSpeedSource}), so in a
 * profile with an Internal connection placed trains obey Dispatcher, Warrants,
 * throttle windows and scripts with no further set-up.
 * <h2>Threads</h2>
 * The mover's thread never reads layout objects. The layout's configuration
 * (the Layout Editor drawing, Blocks with their paths, lengths and sensors,
 * OBlocks and Portals, and which output reports each sensor) is copied on the
 * layout thread (Swing thread) when a train is placed and when detector
 * outputs change; turnout and other bean states reach the mover through
 * listeners. A change to the drawing or to Block paths while trains are
 * placed is used from the next placement, as Layout Editor gives no notice
 * of such a change.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
@javax.annotation.concurrent.ThreadSafe
public class SimulatedLayout implements InstanceManagerAutoDefault, Disposable {

    /** Step length, ms. */
    public static final int STEP_MS = 50;
    static final long STEP_NANOS = STEP_MS * 1_000_000L;
    static final double STEP_SECONDS = STEP_MS / 1000.0;
    /**
     * The longest the mover catches up on, ns. A thread can be held up by a
     * busy machine: for a second or two on a loaded test runner (stalls of
     * 1.6 and 2.3 s have been seen), and for longer while JMRI loads a large
     * panel (13.6 s has been seen at start-up). Catching up moves the trains
     * as far as they would have gone. A longer gap, as after the computer has
     * slept, is skipped instead, with a warning, so the trains don't run on
     * for all that time at once.
     */
    static final long MAX_CATCH_UP_NANOS = 60_000_000_000L;
    /**
     * Does the mover skip time it has fallen behind, rather than catch up?
     *
     * @param behindNanos how far behind it is, ns
     * @return true if more than {@link #MAX_CATCH_UP_NANOS}
     */
    static boolean skipsTime(long behindNanos) {
        return behindNanos > MAX_CATCH_UP_NANOS;
    }

    /** Name of the mover's thread. */
    public static final String THREAD_NAME = "Simulated trains";

    private final boolean manual;
    @GuardedBy("this")
    private long manualClock;

    private final TrackModels models = new TrackModels();
    @GuardedBy("this")
    private final Map<VirtualTrain, TrainState> trains = new LinkedHashMap<>();
    @GuardedBy("this")
    private final List<SimulationTruth.Collision> collisions = new ArrayList<>();
    /** Pairs of trains, one of them stock, that couple when they next touch. */
    @GuardedBy("this")
    private final Set<Set<VirtualTrain>> toCouple = new HashSet<>();
    @GuardedBy("this")
    private final Map<Block, Integer> occupancy = new HashMap<>();
    private final SimulatedFaults faults = new SimulatedFaults(this);
    /** The Blocks whose sensors are shown occupied: occupancy as the detectors see it, faults included. */
    @GuardedBy("this")
    private final Set<Block> shown = new HashSet<>();
    /** For each Block, the trains whose front is in a drop-out stretch of it, and in how many. */
    @GuardedBy("this")
    private final Map<Block, Map<TrainState, Integer>> dropping = new HashMap<>();
    /** The sensors at a point each train is over, and how many trains are over each. */
    @GuardedBy("this")
    private final Map<TrainState, Set<TrackSnapshot.SpotSensor>> overSpots = new HashMap<>();
    @GuardedBy("this")
    private final Map<Sensor, Integer> spotCount = new HashMap<>();
    @GuardedBy("this")
    private final List<SimulationTruth.DropOut> dropOutRecords = new ArrayList<>();
    /** Random drop-out stretches decided for a train's way through a Block: {from, to} from its start, or none. */
    @GuardedBy("this")
    private final Map<List<Object>, double[]> randomStretches = new HashMap<>();
    private final List<SimulatedSpeedSource> sources = new CopyOnWriteArrayList<>();
    /**
     * Held while telling the speed sources which addresses to watch, so they
     * are told one at a time and in order; never taken with this layout's lock
     * held.
     */
    private final Object watching = new Object();
    /** Held while taking up the adapters' sources and outputs. */
    private final Object adapting = new Object();
    /** The sources and outputs taken from adapters, so those dropped can be removed. */
    @GuardedBy("adapting")
    private final List<SimulatedSpeedSource> adapterSources = new ArrayList<>();
    @GuardedBy("adapting")
    private final List<SimulatedDetectorOutput> adapterOutputs = new ArrayList<>();
    @GuardedBy("adapting")
    private final List<SimulatedReporterOutput> adapterReporters = new ArrayList<>();
    private final List<SimulatedDetectorOutput> outputs = new CopyOnWriteArrayList<>();
    private final List<SimulatedReporterOutput> reporterOutputs = new CopyOnWriteArrayList<>();
    /** For each Block, the trains with an ID tag in it, in the order they came in. */
    @GuardedBy("this")
    private final Map<Block, List<TrainState>> taggedIn = new HashMap<>();
    /** Sensors already warned about as having no output. */
    @GuardedBy("this")
    private final Set<Sensor> warnedNotReported = new HashSet<>();
    @GuardedBy("this")
    private boolean pointsGivenPositions = false;
    /**
     * Sensor reports, queued in order under this layout's lock and delivered
     * after it is released, so an output is never called with the lock held.
     */
    private final Queue<Runnable> reports = new ConcurrentLinkedQueue<>();
    /** Held while delivering reports, so they are delivered in the order queued. */
    private final Object delivering = new Object();
    @GuardedBy("this")
    private long lastTick;
    @GuardedBy("this")
    @CheckForNull
    private Thread thread;
    @GuardedBy("this")
    @CheckForNull
    private ConnectionConfigManager watchedConnections;

    private final SimulatedSpeedSource.CommandListener commandListener = address -> wake();
    private final SimulatedSpeedSource.CvListener cvListener = this::cvWritten;
    /**
     * Set when a CV written on the main changed the address a loco obeys, so
     * the speed sources are told again; done outside this layout's lock and
     * outside the source's call, by whichever thread moves the trains next.
     */
    private final AtomicBoolean rewatch = new AtomicBoolean(false);
    /** The consists JMRI has made, followed from the first placement on. */
    private final ConsistFollower consistFollower = new ConsistFollower(this::consistsRead);
    private boolean followingConsists;
    /**
     * Each loco in a consist, by its own address, as last read. Replaced
     * whole, never changed, so a read sees one reading.
     */
    @Nonnull
    private volatile Map<DccLocoAddress, ConsistFollower.Member> consistMembers = Map.of();
    private final PropertyChangeListener connectionListener = this::connectionsChanged;

    /**
     * A simulated layout with its own mover thread, taking speed commands from
     * the Internal connection's throttles.
     */
    @InvokeOnAnyThread
    public SimulatedLayout() {
        this(false);
        InternalThrottleSpeedSource internal = new InternalThrottleSpeedSource();
        sources.add(internal);
        internal.addCommandListener(commandListener);
        internal.addCvListener(cvListener);
    }

    /**
     * @param manual true for a layout whose time only moves when
     *               {@link #runFor(double)} is called, with no thread, so
     *               tests can run it step by step
     */
    SimulatedLayout(boolean manual) {
        this.manual = manual;
        this.manualClock = System.nanoTime();
        outputs.add(new InternalSensorOutput());
        // last, so an output a connection adds for its own sensors comes first
        outputs.add(new SimulatorConnectionSensorOutput());
        reporterOutputs.add(new InternalReporterOutput());
    }

    /**
     * @return the default simulated layout
     */
    @InvokeOnAnyThread
    public static SimulatedLayout getDefault() {
        return InstanceManager.getDefault(SimulatedLayout.class);
    }

    /**
     * @return the faults that can be set on this layout; none is set unless
     *         asked for
     */
    @Nonnull
    @InvokeOnAnyThread
    public SimulatedFaults getFaults() {
        return faults;
    }

    TrackModels models() {
        return models;
    }

    @GuardedBy("this")
    void checkNoTrains() {
        if (!trains.isEmpty()) {
            throw new IllegalStateException(Bundle.getMessage("FaultBeforePlacing"));
        }
    }

    /**
     * @return the current time on the {@link System#nanoTime()} scale, or the
     *         simulated clock of a manual layout
     */
    synchronized long now() {
        return manual ? manualClock : System.nanoTime();
    }

    // ---------------------------------------------------------------------
    // Sources and outputs

    /**
     * @param source where to get speed commands from
     */
    @InvokeOnAnyThread
    public void addSpeedSource(@Nonnull SimulatedSpeedSource source) {
        synchronized (watching) {
            sources.add(source);
            source.addCommandListener(commandListener);
            source.addCvListener(cvListener);
            source.watch(respondingAddresses());
        }
    }

    /**
     * @param source a speed source to stop using
     */
    @InvokeOnAnyThread
    public void removeSpeedSource(@Nonnull SimulatedSpeedSource source) {
        synchronized (watching) {
            source.removeCommandListener(commandListener);
            source.removeCvListener(cvListener);
            if (sources.remove(source)) {
                source.watch(Set.of());
            }
        }
    }

    /**
     * @return the addresses the placed trains' locos obey
     */
    private synchronized Set<DccLocoAddress> respondingAddresses() {
        Set<DccLocoAddress> set = new HashSet<>();
        for (TrainState t : trains.values()) {
            for (SimulatedLoco l : t.locos) {
                set.add(l.getRespondingAddress());
            }
        }
        return set;
    }

    /**
     * Tell the speed sources which addresses the placed trains obey, after a
     * placement or removal. Called without this layout's lock.
     */
    private void watchAddresses() {
        synchronized (watching) {
            Set<DccLocoAddress> addresses = respondingAddresses();
            for (SimulatedSpeedSource s : sources) {
                s.watch(addresses);
            }
        }
    }

    /**
     * @param output a detector output for the sensors it reports
     */
    @InvokeOnAnyThread
    public void addDetectorOutput(@Nonnull SimulatedDetectorOutput output) {
        outputs.add(0, output);
        refreshSnapshot();
    }

    /**
     * @param output a detector output to stop using
     */
    @InvokeOnAnyThread
    public void removeDetectorOutput(@Nonnull SimulatedDetectorOutput output) {
        outputs.remove(output);
        refreshSnapshot();
    }

    /**
     * @param output a reporter output for the reporters it reports to
     * @since 5.19.1
     */
    @InvokeOnAnyThread
    public void addReporterOutput(@Nonnull SimulatedReporterOutput output) {
        reporterOutputs.add(0, output);
        refreshSnapshot();
    }

    /**
     * @param output a reporter output to stop using
     * @since 5.19.1
     */
    @InvokeOnAnyThread
    public void removeReporterOutput(@Nonnull SimulatedReporterOutput output) {
        reporterOutputs.remove(output);
        refreshSnapshot();
    }

    /**
     * Copy the layout's configuration again, while trains are placed, so the
     * sensors' outputs are chosen again. Copied on the layout thread (Swing
     * thread), without holding this layout's lock.
     */
    private void refreshSnapshot() {
        synchronized (this) {
            if (trains.isEmpty()) {
                return;
            }
        }
        TrackSnapshot fresh = TrackSnapshot.take(new ArrayList<>(outputs), new ArrayList<>(reporterOutputs), models.bridgeEnds());
        TrackSnapshot old;
        synchronized (this) {
            if (trains.isEmpty()) {
                old = fresh;
            } else {
                old = models.use(fresh);
            }
        }
        old.dispose();
    }

    /**
     * Use a new copy of the layout's configuration for a placement. It is
     * copied on the layout thread (Swing thread), before taking this layout's
     * lock, so a placement from any thread can't deadlock with the layout
     * thread.
     *
     * @param placing the placement, run under this layout's lock
     */
    private void withFreshSnapshot(Runnable placing) {
        TrackSnapshot fresh = TrackSnapshot.take(new ArrayList<>(outputs), new ArrayList<>(reporterOutputs), models.bridgeEnds());
        if (givePointsPositions(fresh)) {
            fresh.dispose();
            fresh = TrackSnapshot.take(new ArrayList<>(outputs), new ArrayList<>(reporterOutputs), models.bridgeEnds());
        }
        TrackSnapshot old;
        synchronized (this) {
            old = models.use(fresh);
            try {
                placing.run();
            } finally {
                if (trains.isEmpty()) {
                    // nothing placed: keep no listeners
                    old.dispose();
                    old = models.use(TrackSnapshot.empty());
                }
            }
        }
        old.dispose();
    }

    /**
     * A CV written on the main, as a speed source saw it: the placed locos
     * with that address take it. If a loco now obeys another address, the
     * sources are told again before the trains next move.
     */
    private void cvWritten(DccLocoAddress address, int cv, int value) {
        if (!SimulatedLoco.isModelled(cv)) {
            return;
        }
        synchronized (this) {
            Set<DccLocoAddress> before = respondingAddresses();
            boolean taken = false;
            for (TrainState t : trains.values()) {
                taken |= t.cvWritten(address, cv, value);
            }
            if (!taken) {
                return;
            }
            log.debug("CV{} = {} written to {}", cv, value, address);
            if (!respondingAddresses().equals(before)) {
                rewatch.set(true);
            }
        }
        wake();
    }

    /**
     * The consists, as the consist managers now have them: each placed loco
     * in one follows it, and one taken out obeys its own address again.
     */
    private void consistsRead(Map<DccLocoAddress, ConsistFollower.Member> members) {
        synchronized (this) {
            consistMembers = Map.copyOf(members);
            Set<DccLocoAddress> before = respondingAddresses();
            boolean changed = false;
            for (TrainState t : trains.values()) {
                changed |= t.consistsRead(consistMembers);
            }
            if (!changed) {
                return;
            }
            log.debug("Consists now {}", consistMembers);
            if (!respondingAddresses().equals(before)) {
                rewatch.set(true);
            }
        }
        wake();
    }

    /** Tell the sources again which addresses are obeyed, if a CV write changed them. */
    private void rewatchIfNeeded() {
        if (rewatch.getAndSet(false)) {
            watchAddresses();
        }
    }

    /**
     * The command for an address: the one received last, from whichever
     * source, as a decoder obeys the last packet it is sent.
     *
     * @param address the address
     * @return the command, or null
     */
    @CheckForNull
    SimulatedSpeedSource.Command commandFor(@Nonnull DccLocoAddress address) {
        SimulatedSpeedSource.Command latest = null;
        for (SimulatedSpeedSource s : sources) {
            SimulatedSpeedSource.Command c = s.getCommand(address);
            if (c != null && (latest == null || c.getTimeNanos() - latest.getTimeNanos() > 0)) {
                latest = c;
            }
        }
        return latest;
    }

    /**
     * @return the sensors of Blocks that no detector output reports, so are
     *         left alone, as known when a train was last placed; empty until
     *         a train is placed
     */
    @Nonnull
    @InvokeOnAnyThread
    public Set<Sensor> getSensorsNotReported() {
        return new HashSet<>(models.snapshot().unreported().keySet());
    }

    // ---------------------------------------------------------------------
    // Placing and removing

    /**
     * Place a train with its front in a Block.
     *
     * @param train   the train
     * @param block   the Block its front is in
     * @param from    the neighbouring Block the train came from (the way its
     *                rear is), or null if it came from the end of the track
     * @param frontMm how far its front is into the Block, from where it came
     *                in
     * @throws IllegalStateException    if the profile is not fully simulated,
     *                                  or the train is already placed
     * @throws IllegalArgumentException if the train can't be placed there,
     *                                  with the reason
     */
    @InvokeOnAnyThread
    public void place(@Nonnull VirtualTrain train, @Nonnull Block block, @CheckForNull Block from,
            double frontMm) {
        checkCanPlace(train);
        useAdapters();
        withFreshSnapshot(() -> {
            checkCanPlace(train);
            TrackEntry entry = models.entryInto(block, from);
            placeAt(train, entry, frontMm);
        });
        deliver();
        watchAddresses();
    }

    /**
     * Place a train behind one already placed, running the same way, with its
     * front just touching the other's rear.
     *
     * @param train the train
     * @param ahead the train already there
     * @throws IllegalStateException    if the profile is not fully simulated,
     *                                  or the train is already placed or the
     *                                  other is not
     * @throws IllegalArgumentException if the train can't be placed there
     */
    @InvokeOnAnyThread
    public void placeBehind(@Nonnull VirtualTrain train, @Nonnull VirtualTrain ahead) {
        checkCanPlace(train);
        useAdapters();
        withFreshSnapshot(() -> {
            checkCanPlace(train);
            TrainState other = trains.get(ahead);
            if (other == null) {
                throw new IllegalStateException(Bundle.getMessage("TrainNotPlaced", ahead.getName()));
            }
            double rear = other.rearPosition();
            TrainState.Span span = other.spans.get(0);
            for (TrainState.Span s : other.spans) {
                if (rear >= s.start && rear < s.end) {
                    span = s;
                    break;
                }
            }
            placeAt(train, span.passage.entry, rear - span.start);
        });
        deliver();
        watchAddresses();
    }

    /**
     * Real turnouts are always in one position or the other. When the first
     * train is placed, every turnout or slip drawn on a Layout Editor panel
     * that JMRI doesn't yet know to be closed or thrown, as none has been set
     * since start-up, is set closed; otherwise a simulated train stops at
     * a turnout nobody has touched.
     *
     * @param snapshot the layout's track, as drawn
     * @return true if any was set
     */
    private boolean givePointsPositions(TrackSnapshot snapshot) {
        synchronized (this) {
            if (pointsGivenPositions) {
                return false;
            }
            pointsGivenPositions = true;
        }
        List<String> set = new ArrayList<>();
        ThreadingUtil.runOnLayout(() -> {
            for (jmri.Turnout t : snapshot.turnouts()) {
                if (t.getKnownState() == jmri.Turnout.UNKNOWN) {
                    t.setCommandedState(jmri.Turnout.CLOSED);
                    set.add(t.getDisplayName());
                }
            }
        });
        if (!set.isEmpty()) {
            log.info("Simulated trains: {} turnouts not yet set since start-up were set closed, as real turnouts are always "
                    + "one way or the other: {}", set.size(), String.join(", ", set));
        }
        return !set.isEmpty();
    }

    private synchronized void checkCanPlace(VirtualTrain train) {
        if (!SimulationCheck.isFullySimulated()) {
            throw new IllegalStateException(Bundle.getMessage("PlacementNotSimulated"));
        }
        if (trains.containsKey(train)) {
            throw new IllegalStateException(Bundle.getMessage("TrainAlreadyPlaced", train.getName()));
        }
    }

    private void placeAt(VirtualTrain train, TrackEntry entry, double frontMm) {
        Passage p = entry.follow();
        if (p.stop == Passage.Stop.BLOCKED) {
            Message reason = p.reason;
            throw new IllegalArgumentException(reason == null ? null : reason.text());
        }
        if (frontMm < 0 || frontMm > p.length) {
            throw new IllegalArgumentException(Bundle.getMessage("FrontOutsideBlock", models.name(entry.getBlock()),
                    p.length));
        }
        long now = now();
        TrainState t = new TrainState(train, now);
        t.spans.add(new TrainState.Span(p, 0.0, p.length));
        t.position = frontMm;
        while (t.rear().start > t.rearPosition()) {
            if (!t.extendRear(models)) {
                Message reason = t.rearReason;
                throw new IllegalArgumentException(Bundle.getMessage("TrainDoesNotFit", train.getName(),
                        reason == null ? "" : reason.text()));
            }
        }
        for (TrainState other : trains.values()) {
            Block where = Collisions.overlapAt(t, t.position, other, other.position);
            if (where != null) {
                throw new IllegalArgumentException(Bundle.getMessage("PlacedOnTrain", train.getName(),
                        other.train.getName(), models.name(where)));
            }
        }
        watchConnections();
        if (!followingConsists) {
            followingConsists = true;
            consistFollower.start();
        }
        t.consistsRead(consistMembers);
        trains.put(train, t);
        // the detected stretches already in Blocks
        apply(enteredBy(t), now);
        log.debug("Placed {} in {}", train.getName(), entry.describe());
        for (Map.Entry<Sensor, String> e : models.snapshot().unreported().entrySet()) {
            if (warnedNotReported.add(e.getKey())) {
                log.warn("Sensor \"{}\" of Block \"{}\" is not on a connection simulated trains can report on, so it is left alone.",
                        e.getKey().getSystemName(), e.getValue());
            }
        }
        startMover();
        wake();
    }

    /**
     * Remove a train. Its Blocks' sensors go inactive where no other train is
     * detected in them.
     *
     * @param train the train
     */
    @InvokeOnAnyThread
    public void remove(@Nonnull VirtualTrain train) {
        synchronized (this) {
            removeLocked(train);
        }
        deliver();
        watchAddresses();
    }

    private synchronized void removeLocked(VirtualTrain train) {
        TrainState t = trains.remove(train);
        if (t == null) {
            return;
        }
        List<Event> events = new ArrayList<>();
        for (TrainState.Membership m : new ArrayList<>(t.in)) {
            events.add(new Event(0.0, t, m, false));
        }
        long when = now();
        apply(events, when);
        endDropOuts(t, when);
        endSpots(t, when);
        randomStretches.keySet().removeIf(k -> k.get(0) == t);
        toCouple.removeIf(pair -> pair.contains(train));
        if (trains.isEmpty()) {
            for (Block b : new ArrayList<>(faults.phantoms)) {
                faults.phantoms.remove(b);
                detectionChanged(b, when);
            }
            collisions.clear();
            dropOutRecords.clear();
            shown.clear();
            taggedIn.clear();
            overSpots.clear();
            spotCount.clear();
            unwatchConnections();
            models.use(TrackSnapshot.empty()).dispose();
        } else {
            collisions.removeIf(c -> c.involves(train) && !trains.containsKey(c.getFirst() == train
                    ? c.getSecond() : c.getFirst()));
        }
        wake();
    }

    /**
     * Remove every train.
     */
    @InvokeOnAnyThread
    public void removeAll() {
        synchronized (this) {
            removeAllLocked();
        }
        deliver();
        watchAddresses();
    }

    private synchronized void removeAllLocked() {
        for (VirtualTrain t : new ArrayList<>(trains.keySet())) {
            removeLocked(t);
        }
    }

    /**
     * @return the trains placed
     */
    @Nonnull
    @InvokeOnAnyThread
    public synchronized List<VirtualTrain> getTrains() {
        return new ArrayList<>(trains.keySet());
    }

    /**
     * Remove every train and stop using the speed sources.
     */
    @Override
    @InvokeOnAnyThread
    public void dispose() {
        removeAll();
        synchronized (this) {
            if (followingConsists) {
                followingConsists = false;
                consistFollower.stop();
            }
        }
        synchronized (watching) {
            for (SimulatedSpeedSource s : sources) {
                s.removeCommandListener(commandListener);
                s.removeCvListener(cvListener);
            }
            sources.clear();
        }
        synchronized (adapting) {
            adapterSources.clear();
            adapterOutputs.clear();
            adapterReporters.clear();
        }
    }

    private synchronized void watchConnections() {
        if (watchedConnections == null) {
            watchedConnections = InstanceManager.getNullableDefault(ConnectionConfigManager.class);
            if (watchedConnections != null) {
                watchedConnections.addPropertyChangeListener(ConnectionConfigManager.CONNECTIONS, connectionListener);
            }
        }
    }

    private synchronized void unwatchConnections() {
        if (watchedConnections != null) {
            watchedConnections.removePropertyChangeListener(ConnectionConfigManager.CONNECTIONS, connectionListener);
            watchedConnections = null;
        }
    }

    private void connectionsChanged(PropertyChangeEvent e) {
        synchronized (this) {
            if (!trains.isEmpty() && !SimulationCheck.isFullySimulated()) {
                log.warn("A connection that is not a simulator was added, so the simulated trains have been removed.");
                removeAllLocked();
            }
        }
        deliver();
        useAdapters();
        watchAddresses();
    }

    /**
     * Take up the speed sources and detector outputs the systems' adapters
     * offer now, and drop those they no longer offer. Not for a layout on a
     * manual clock, whose tests give it their own sources and outputs.
     * Called without this layout's lock.
     */
    private void useAdapters() {
        if (manual) {
            return;
        }
        List<SimulatedSpeedSource> offeredSources = new ArrayList<>();
        List<SimulatedDetectorOutput> offeredOutputs = new ArrayList<>();
        List<SimulatedReporterOutput> offeredReporters = new ArrayList<>();
        for (SimulationAdapter a : ServiceLoader.load(SimulationAdapter.class)) {
            offeredSources.addAll(a.getSpeedSources());
            offeredOutputs.addAll(a.getDetectorOutputs());
            offeredReporters.addAll(a.getReporterOutputs());
        }
        List<SimulatedSpeedSource> dropSources = new ArrayList<>();
        List<SimulatedSpeedSource> newSources = new ArrayList<>();
        List<SimulatedDetectorOutput> dropOutputs = new ArrayList<>();
        List<SimulatedDetectorOutput> newOutputs = new ArrayList<>();
        // only the bookkeeping under the lock: adding an output copies the configuration on the
        // layout thread (Swing thread), which may itself be waiting to take up adapters
        synchronized (adapting) {
            for (SimulatedSpeedSource s : new ArrayList<>(adapterSources)) {
                if (!offeredSources.contains(s)) {
                    adapterSources.remove(s);
                    dropSources.add(s);
                }
            }
            for (SimulatedSpeedSource s : offeredSources) {
                if (!adapterSources.contains(s)) {
                    adapterSources.add(s);
                    newSources.add(s);
                }
            }
            for (SimulatedDetectorOutput o : new ArrayList<>(adapterOutputs)) {
                if (!offeredOutputs.contains(o)) {
                    adapterOutputs.remove(o);
                    dropOutputs.add(o);
                }
            }
            for (SimulatedDetectorOutput o : offeredOutputs) {
                if (!adapterOutputs.contains(o)) {
                    adapterOutputs.add(o);
                    newOutputs.add(o);
                }
            }
        }
        List<SimulatedReporterOutput> dropReporters = new ArrayList<>();
        List<SimulatedReporterOutput> newReporters = new ArrayList<>();
        synchronized (adapting) {
            for (SimulatedReporterOutput o : new ArrayList<>(adapterReporters)) {
                if (!offeredReporters.contains(o)) {
                    adapterReporters.remove(o);
                    dropReporters.add(o);
                }
            }
            for (SimulatedReporterOutput o : offeredReporters) {
                if (!adapterReporters.contains(o)) {
                    adapterReporters.add(o);
                    newReporters.add(o);
                }
            }
        }
        dropSources.forEach(this::removeSpeedSource);
        newSources.forEach(this::addSpeedSource);
        dropOutputs.forEach(this::removeDetectorOutput);
        newOutputs.forEach(this::addDetectorOutput);
        dropReporters.forEach(this::removeReporterOutput);
        newReporters.forEach(this::addReporterOutput);
    }

    // ---------------------------------------------------------------------
    // Ground truth

    /**
     * Where every train is now. Taken under a lock held only for copying.
     * <p>
     * While trains move, positions change a step at a time, so the truth is
     * for the end of the last step, and its time says so; it can be up to
     * one step ({@value #STEP_MS} ms) before this is called. While none can
     * move, it is for now.
     *
     * @return the truth
     */
    @Nonnull
    @InvokeOnAnyThread
    public synchronized SimulationTruth getTruth() {
        List<SimulationTruth.TrainTruth> list = new ArrayList<>();
        for (TrainState t : trains.values()) {
            TrainState.Span front = t.spanAt(t.position);
            Message held = t.held;
            list.add(new SimulationTruth.TrainTruth(t.train, t.blocks(), t.position - front.start, t.speed,
                    t.crashed, t.stalled, t.derailed, held == null ? null : held.text()));
        }
        long when = manual || thread == null || idle() ? now() : lastTick; // positions are as of the last step
        return new SimulationTruth(when, list, new ArrayList<>(collisions), new ArrayList<>(dropOutRecords),
                faults.describe());
    }

    // ---------------------------------------------------------------------
    // The mover

    private synchronized void startMover() {
        if (manual || thread != null) {
            return;
        }
        lastTick = System.nanoTime();
        Thread t = ThreadingUtil.newThread(this::run, THREAD_NAME);
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    private void wake() {
        synchronized (this) {
            notifyAll();
        }
    }

    /**
     * @return the received time of the earliest command a train's decoder
     *         has not yet obeyed, or Long.MAX_VALUE if none
     */
    private long earliestNewCommand() {
        long earliest = Long.MAX_VALUE;
        for (TrainState t : trains.values()) {
            for (int i = 0; i < t.decoders.length; i++) {
                SimulatedSpeedSource.Command c = commandFor(t.locos[i].getRespondingAddress());
                if (c != null && !c.equals(t.latched[i])) {
                    earliest = Math.min(earliest, Math.max(c.getTimeNanos(), t.placedNanos));
                }
            }
        }
        return earliest;
    }

    private boolean idle() {
        for (TrainState t : trains.values()) {
            if (!t.idle(this)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The mover thread: a step every {@value #STEP_MS} ms of the clock while
     * any train can move; waiting, at no cost, while none can.
     */
    private void run() {
        try {
            long next;
            synchronized (this) {
                next = lastTick + STEP_NANOS;
            }
            while (true) {
                rewatchIfNeeded();
                synchronized (this) {
                    if (trains.isEmpty()) {
                        thread = null; // in the same lock as the check, so a new placement starts a new thread
                        return;
                    }
                    if (idle()) {
                        long idleSince = lastTick;
                        wait();
                        // nothing moved while idle, so start from when the first new command
                        // was received, so that it takes effect from then
                        lastTick = Math.max(idleSince, Math.min(System.nanoTime(), earliestNewCommand()));
                        next = lastTick + STEP_NANOS;
                        continue;
                    }
                    long now = System.nanoTime();
                    if (now < next) {
                        long wait = next - now;
                        wait(wait / 1_000_000L, (int) (wait % 1_000_000L));
                        continue;
                    }
                    if (skipsTime(now - next)) {
                        log.warn("Simulated trains fell {} ms behind; time skipped", (now - next) / 1_000_000L);
                        lastTick = now - STEP_NANOS;
                        next = now;
                    }
                    step(lastTick);
                    lastTick = next;
                    next += STEP_NANOS;
                }
                deliver();
            }
        } catch (InterruptedException e) {
            log.debug("Simulated trains interrupted");
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.error("Simulated trains stopped by an error", e);
        } finally {
            synchronized (this) {
                if (thread == Thread.currentThread()) {
                    thread = null;
                }
            }
        }
    }

    /**
     * Run a manual layout for a time, step by step, on the calling thread.
     *
     * @param seconds how long
     */
    void runFor(double seconds) {
        if (!manual) {
            throw new IllegalStateException("only a manual layout can be run step by step");
        }
        long steps = Math.round(seconds / STEP_SECONDS);
        for (long i = 0; i < steps; i++) {
            rewatchIfNeeded();
            synchronized (this) {
                step(manualClock);
                manualClock += STEP_NANOS;
            }
            deliver();
        }
    }

    /** A detected stretch going into or out of a span. */
    private static final class Event {

        final double time;
        final TrainState train;
        /** The detected stretch going into or out of a span, or null for a drop-out. */
        @CheckForNull
        final TrainState.Membership membership;
        /** For a drop-out: the Block. */
        @CheckForNull
        final Block dropBlock;
        /** For a sensor at a point: the sensor. */
        @CheckForNull
        final TrackSnapshot.SpotSensor spot;
        /** Into the span, into the drop-out stretch, or over the point. */
        final boolean enter;

        Event(double time, TrainState train, TrainState.Membership membership, boolean enter) {
            this.time = time;
            this.train = train;
            this.membership = membership;
            this.dropBlock = null;
            this.spot = null;
            this.enter = enter;
        }

        Event(double time, TrainState train, Block dropBlock, boolean enter) {
            this.time = time;
            this.train = train;
            this.membership = null;
            this.dropBlock = dropBlock;
            this.spot = null;
            this.enter = enter;
        }

        Event(double time, TrainState train, TrackSnapshot.SpotSensor spot, boolean enter) {
            this.time = time;
            this.train = train;
            this.membership = null;
            this.dropBlock = null;
            this.spot = spot;
            this.enter = enter;
        }
    }

    private static boolean memberAt(double position, double[] marker, TrainState.Span s) {
        double front = position - marker[0];
        double rear = front - marker[1];
        return front > s.start && rear < s.end;
    }

    /**
     * One step of every train, from a time.
     *
     * @param start when the step starts, nanoseconds
     */
    private void step(long start) {
        double dt = STEP_SECONDS;
        List<TrainState> list = new ArrayList<>(trains.values());
        Map<TrainState, Motion> motions = new HashMap<>();
        Map<TrainState, Velocity> velocities = new HashMap<>();
        for (TrainState t : list) {
            double[] locoSpeeds = new double[t.decoders.length];
            Velocity v = t.velocity(this, start, dt, locoSpeeds);
            checkLocosAgree(t, locoSpeeds);
            double reach = 0;
            for (Velocity.Part p : v.parts) {
                reach += Math.max(Math.abs(p.v0), Math.abs(p.v1)) * (p.t1 - p.t0);
            }
            if (reach > 0) {
                t.planAhead(models, reach + 1.0);
            } else {
                t.frontLimit = t.front().end;
                t.rearLimit = t.rear().start;
            }
            velocities.put(t, v);
            motions.put(t, Motion.of(v, t.position, t.rearLimit + t.length, t.frontLimit));
        }
        stallPoints(list, motions);
        List<Coupled> coupled = findCollisions(list, motions, start);
        List<Event> events = new ArrayList<>();
        for (TrainState t : list) {
            crossings(t, motions.get(t), events);
            dropOutCrossings(t, motions.get(t), events);
            spotCrossings(t, motions.get(t), events);
        }
        events.sort((a, b) -> a.time != b.time ? Double.compare(a.time, b.time) : Boolean.compare(b.enter, a.enter));
        apply(events, start);
        for (TrainState t : list) {
            Motion m = motions.get(t);
            t.position = m.endPosition();
            t.speed = m.velocity(dt - 1e-9);
            noteHeld(t, velocities.get(t).after(dt - 1e-9));
            forgetPassed(t);
        }
        for (Coupled c : coupled) {
            join(c, start + Math.round(dt * 1e9));
        }
        for (TrainState t : trains.values()) {
            t.trim();
        }
    }

    private void checkLocosAgree(TrainState t, double[] speeds) {
        if (speeds.length < 2) {
            return;
        }
        double lo = Double.MAX_VALUE;
        double hi = 0;
        boolean forward = false;
        boolean backward = false;
        for (double s : speeds) {
            lo = Math.min(lo, Math.abs(s));
            hi = Math.max(hi, Math.abs(s));
            forward |= s > 0;
            backward |= s < 0;
        }
        String name = t.train.getName();
        if (forward && backward) {
            if (models.firstWarning(t.train, "opposite ways", name)) {
                log.warn("The locos of train \"{}\" are driving it opposite ways, so it does not move.", name);
            }
        } else if (hi > 0 && hi > lo * 1.1) {
            if (models.firstWarning(t.train, "speeds differ", name)) {
                log.warn("The locos of train \"{}\" differ in speed by more than 10%; it moves at the slowest one's speed.",
                        name);
            }
        }
    }

    private void noteHeld(TrainState t, double pushing) {
        Message reason = null;
        if (t.stalled || t.derailed) {
            // it can't move at all: held by the fault for as long as its locos drive it
            if (!t.crashed && t.drivenSpeed != 0.0) {
                reason = t.faultReason;
            }
        } else if (!t.crashed && pushing > 0 && t.position >= t.frontLimit) {
            reason = t.frontReason;
        } else if (!t.crashed && pushing < 0 && t.rearPosition() <= t.rearLimit) {
            reason = t.rearReason;
        }
        if (reason != null && !reason.equals(t.held)) {
            log.warn("Simulated train \"{}\" has stopped: {}", t.train.getName(), reason.english());
        }
        t.held = reason;
    }

    /** How far apart two trains that collided must move before touching again is a new collision, mm. */
    static final double APART_MM = 20.0;

    /** Two trains that have come together, to couple, and the Block where. */
    private static final class Coupled {

        final TrainState a;
        final TrainState b;
        final Block block;

        Coupled(TrainState a, TrainState b, Block block) {
            this.a = a;
            this.b = b;
            this.block = block;
        }
    }

    /**
     * Stop trains that touch, and note those that have collided.
     *
     * @return the pairs that have come together to couple, which is not a
     *         collision
     */
    @GuardedBy("this")
    private List<Coupled> findCollisions(List<TrainState> list, Map<TrainState, Motion> motions, long start) {
        List<Coupled> coupled = new ArrayList<>();
        Set<TrainState> coupling = new HashSet<>();
        for (TrainState t : list) {
            TrainState h = t.hit;
            if (h != null && Math.abs(t.position - t.hitAt) + Math.abs(h.position - h.hitAt) > APART_MM) {
                t.hit = null;
                h.hit = null;
            }
        }
        while (true) {
            Collisions.Found first = null;
            TrainState fa = null;
            TrainState fb = null;
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    TrainState a = list.get(i);
                    TrainState b = list.get(j);
                    if ((a.crashed && b.crashed) || (coupling.contains(a) && coupling.contains(b))) {
                        continue;
                    }
                    Collisions.Found f = Collisions.first(a, motions.get(a), b, motions.get(b));
                    if (f != null && (first == null || f.time < first.time)) {
                        first = f;
                        fa = a;
                        fb = b;
                    }
                }
            }
            if (first == null || fa == null || fb == null) {
                return coupled;
            }
            motions.put(fa, motions.get(fa).stoppedAt(first.time));
            motions.put(fb, motions.get(fb).stoppedAt(first.time));
            if (!coupling.contains(fa) && !coupling.contains(fb) && fa.offsetOf(fb, first.block) != null
                    && toCouple.remove(Set.of(fa.train, fb.train))) {
                coupling.add(fa);
                coupling.add(fb);
                coupled.add(new Coupled(fa, fb, first.block));
                continue;
            }
            fa.crashed = true;
            fb.crashed = true;
            if (fa.hit == fb && fb.hit == fa) {
                continue; // still against the train it hit: stopped again, not a new collision
            }
            fa.hit = fb;
            fb.hit = fa;
            fa.hitAt = motions.get(fa).position(first.time);
            fb.hitAt = motions.get(fb).position(first.time);
            long when = start + Math.round(first.time * 1e9);
            collisions.add(new SimulationTruth.Collision(fa.train, fb.train, first.block, when));
            log.warn("Simulated trains \"{}\" and \"{}\" have collided in \"{}\".", fa.train.getName(),
                    fb.train.getName(), models.name(first.block));
        }
    }

    /**
     * The times in a step when the train's detected stretches go into or out
     * of its spans.
     */
    private static void crossings(TrainState t, Motion m, List<Event> out) {
        for (int i = 0; i < t.markers.size(); i++) {
            double[] mk = t.markers.get(i);
            for (TrainState.Span s : t.spans) {
                TrainState.Membership key = new TrainState.Membership(i, s);
                List<Motion.Crossing> fronts = m.crossings(-mk[0], s.start, true);
                List<Motion.Crossing> rears = m.crossings(-mk[0] - mk[1], s.end, false);
                boolean frontIn = m.position(m.startTime()) - mk[0] > s.start;
                boolean rearIn = m.position(m.startTime()) - mk[0] - mk[1] < s.end;
                boolean member = frontIn && rearIn;
                int a = 0;
                int b = 0;
                while (a < fronts.size() || b < rears.size()) {
                    double time;
                    if (b >= rears.size() || (a < fronts.size() && fronts.get(a).time <= rears.get(b).time)) {
                        time = fronts.get(a).time;
                        frontIn = fronts.get(a).inside;
                        a++;
                    } else {
                        time = rears.get(b).time;
                        rearIn = rears.get(b).inside;
                        b++;
                    }
                    boolean now = frontIn && rearIn;
                    if (now != member) {
                        out.add(new Event(time, t, key, now));
                        member = now;
                    }
                }
            }
        }
    }

    /**
     * Apply detection changes in order, reporting each Block's sensor when
     * its count of detected stretches goes from 0 to 1 or 1 to 0.
     */
    private void apply(List<Event> events, long start) {
        for (Event e : events) {
            long when = start + Math.round(e.time * 1e9);
            TrainState.Membership member = e.membership;
            if (e.spot != null) {
                spotChanged(e.spot, e.train, e.enter, when);
                continue;
            }
            if (member == null) {
                dropOutChanged(Objects.requireNonNull(e.dropBlock), e.train, e.enter, when);
                continue;
            }
            Block block = member.span.block();
            int count = occupancy.getOrDefault(block, 0);
            boolean wasIn = isIn(e.train, block);
            if (e.enter) {
                if (!e.train.in.add(member)) {
                    continue;
                }
                occupancy.put(block, count + 1);
            } else {
                if (!e.train.in.remove(member)) {
                    continue;
                }
                if (count <= 1) {
                    occupancy.remove(block);
                } else {
                    occupancy.put(block, count - 1);
                }
            }
            detectionChanged(block, when);
            boolean nowIn = isIn(e.train, block);
            if (nowIn != wasIn) {
                trainInBlockChanged(block, e.train, nowIn, when);
            }
        }
    }

    // ---------------------------------------------------------------------
    // Who is in a Block, as its reporter reads it

    private static boolean isIn(TrainState t, Block block) {
        for (TrainState.Membership m : t.in) {
            if (m.span.block() == block) {
                return true;
            }
        }
        return false;
    }

    /**
     * A train with an ID tag has come into a Block, or left it: report the
     * tag of the train that came in, or when it leaves, of the one that came
     * in last of those still there, or none.
     */
    @GuardedBy("this")
    private void trainInBlockChanged(Block block, TrainState t, boolean in, long when) {
        if (t.train.getIdTag() == null) {
            return;
        }
        List<TrainState> list = taggedIn.computeIfAbsent(block, b -> new ArrayList<>());
        // a train that has parted is there already, as its front part: not read again
        boolean already = list.stream().anyMatch(x -> x.train == t.train);
        if (in) {
            list.add(t);
            if (!already) {
                reportTag(block, t.train.getIdTag(), when);
            }
        } else {
            boolean last = !list.isEmpty() && list.get(list.size() - 1) == t;
            list.remove(t);
            boolean stillThere = list.stream().anyMatch(x -> x.train == t.train);
            if (last && !stillThere) {
                reportTag(block, list.isEmpty() ? null : list.get(list.size() - 1).train.getIdTag(), when);
            }
            if (list.isEmpty()) {
                taggedIn.remove(block);
            }
        }
    }

    @GuardedBy("this")
    private void reportTag(Block block, @CheckForNull String tagId, long when) {
        TrackSnapshot snap = models.snapshot();
        jmri.Reporter r = snap.reportedReporter(block);
        SimulatedReporterOutput o = snap.reporterOutput(block);
        if (r != null && o != null) {
            reports.add(() -> o.report(r, tagId, when));
        }
    }

    // ---------------------------------------------------------------------
    // Detection as the detectors see it, with faults

    /**
     * Report a Block's sensor if what its detector sees has changed: a train
     * detected there and not dropped out, or a phantom.
     */
    @GuardedBy("this")
    private void detectionChanged(Block block, long when) {
        boolean on = faults.phantoms.contains(block) || (occupancy.getOrDefault(block, 0) > 0 && !droppedOut(block));
        on &= !(faults.powerOff && faults.emptyWithoutPower);
        if (on != shown.contains(block)) {
            if (on) {
                shown.add(block);
            } else {
                shown.remove(block);
            }
            report(block, on ? Sensor.ACTIVE : Sensor.INACTIVE, when);
        }
    }

    /**
     * Is every train detected in a Block one whose front is in a drop-out
     * stretch of it?
     */
    @GuardedBy("this")
    private boolean droppedOut(Block block) {
        Map<TrainState, Integer> d = dropping.get(block);
        if (d == null || d.isEmpty()) {
            return false;
        }
        for (TrainState t : trains.values()) {
            if (!d.containsKey(t)) {
                for (TrainState.Membership m : t.in) {
                    if (m.span.block() == block) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    @GuardedBy("this")
    private void dropOutChanged(Block block, TrainState t, boolean into, long when) {
        Map<TrainState, Integer> d = dropping.computeIfAbsent(block, b -> new HashMap<>());
        boolean wasOut = droppedOut(block) && occupancy.getOrDefault(block, 0) > 0;
        int n = d.getOrDefault(t, 0) + (into ? 1 : -1);
        if (n > 0) {
            d.put(t, n);
        } else {
            d.remove(t);
        }
        boolean isOut = droppedOut(block) && occupancy.getOrDefault(block, 0) > 0;
        if (isOut && !wasOut) {
            dropOutRecords.add(new SimulationTruth.DropOut(block, t.train, when, 0));
        } else if (wasOut && !isOut) {
            endDropOutRecord(block, when);
        }
        detectionChanged(block, when);
    }

    @GuardedBy("this")
    private void endDropOutRecord(Block block, long when) {
        for (int i = dropOutRecords.size() - 1; i >= 0; i--) {
            SimulationTruth.DropOut r = dropOutRecords.get(i);
            if (r.getBlock() == block && r.getEndNanos() == 0) {
                dropOutRecords.set(i, r.ended(when));
                return;
            }
        }
    }

    /** A train removed or replaced: its front is in no drop-out stretch. */
    @GuardedBy("this")
    private void endDropOuts(TrainState t, long when) {
        for (Map.Entry<Block, Map<TrainState, Integer>> e : new ArrayList<>(dropping.entrySet())) {
            Integer n = e.getValue().get(t);
            for (int i = 0; n != null && i < n; i++) {
                dropOutChanged(e.getKey(), t, false, when);
            }
        }
    }

    /** A Block's neighbour at the end of a span the train went into it from. */
    @CheckForNull
    private static Block startSide(TrainState.Span s) {
        TrackEntry back = s.passage.entry.reverse();
        return back == null ? null : back.getBlock();
    }

    /** A Block's neighbour at the end of a span the train goes on towards. */
    @CheckForNull
    private static Block endSide(TrainState.Span s) {
        TrackEntry next = s.passage.next;
        return next == null ? null : next.getBlock();
    }

    /**
     * Where a stretch of a Block lies in a span through it, in the train's
     * positions: {from, to}, or nothing if the span doesn't run from the end
     * the stretch is measured from or to.
     */
    private static double[] place(TrainState.Span s, SimulatedFaults.Stretch st) {
        if (st.from == startSide(s)) {
            return new double[]{s.start + st.fromMm, s.start + st.toMm};
        }
        if (st.from == endSide(s)) {
            return new double[]{s.end - st.toMm, s.end - st.fromMm};
        }
        return new double[0];
    }

    /** The drop-out stretches of a train's span, set or at random, in the train's positions. */
    @GuardedBy("this")
    private List<double[]> dropOutStretches(TrainState t, TrainState.Span s) {
        List<double[]> list = new ArrayList<>();
        for (SimulatedFaults.Stretch st : faults.dropOuts) {
            if (st.block == s.block()) {
                double[] p = place(s, st);
                if (p.length == 2) {
                    list.add(p);
                }
            }
        }
        java.util.Random random = faults.random;
        if (random != null) {
            List<Object> key = java.util.Arrays.asList(t, s.passage.entry);
            double[] r = randomStretches.get(key);
            if (r == null) {
                if (random.nextDouble() < faults.randomProbability) {
                    double room = Math.max(0.0, s.length() - faults.randomLengthMm);
                    double from = random.nextDouble() * room;
                    r = new double[]{from, Math.min(s.length(), from + faults.randomLengthMm)};
                } else {
                    r = new double[0];
                }
                randomStretches.put(key, r);
            }
            if (r.length == 2) {
                list.add(new double[]{s.start + r[0], s.start + r[1]});
            }
        }
        return list;
    }

    /** Drop the random stretches of the Blocks a train has wholly left behind. */
    @GuardedBy("this")
    private void forgetPassed(TrainState t) {
        double r = t.rearPosition();
        for (TrainState.Span s : t.spans) {
            if (s.end <= r) {
                randomStretches.remove(java.util.Arrays.asList(t, s.passage.entry));
            }
        }
    }

    /**
     * The times in a step when the train's front goes into or out of a
     * drop-out stretch.
     */
    @GuardedBy("this")
    private void dropOutCrossings(TrainState t, Motion m, List<Event> out) {
        double p0 = m.position(m.startTime());
        Map<Block, Integer> insideAtStart = new HashMap<>();
        Map<TrainState.Span, List<double[]>> all = new java.util.LinkedHashMap<>();
        for (TrainState.Span s : t.spans) {
            List<double[]> stretches = dropOutStretches(t, s);
            all.put(s, stretches);
            for (double[] st : stretches) {
                if (p0 > st[0] && p0 < st[1]) {
                    insideAtStart.merge(s.block(), 1, Integer::sum);
                }
            }
        }
        // bring the record into line with where the front is now: a train placed, or parted, in a stretch
        java.util.Set<Block> blocks = new HashSet<>(insideAtStart.keySet());
        for (Map.Entry<Block, Map<TrainState, Integer>> e : dropping.entrySet()) {
            if (e.getValue().containsKey(t)) {
                blocks.add(e.getKey());
            }
        }
        for (Block b : blocks) {
            Map<TrainState, Integer> d = dropping.get(b);
            int recorded = (d == null) ? 0 : d.getOrDefault(t, 0);
            int now = insideAtStart.getOrDefault(b, 0);
            for (int i = recorded; i < now; i++) {
                out.add(new Event(0.0, t, b, true));
            }
            for (int i = now; i < recorded; i++) {
                out.add(new Event(0.0, t, b, false));
            }
        }
        for (Map.Entry<TrainState.Span, List<double[]>> e : all.entrySet()) {
            TrainState.Span s = e.getKey();
            for (double[] st : e.getValue()) {
                List<Motion.Crossing> ins = m.crossings(0.0, st[0], true);
                List<Motion.Crossing> outs = m.crossings(0.0, st[1], false);
                boolean aboveFrom = p0 > st[0];
                boolean belowTo = p0 < st[1];
                boolean inside = aboveFrom && belowTo;
                int a = 0;
                int b = 0;
                while (a < ins.size() || b < outs.size()) {
                    double time;
                    if (b >= outs.size() || (a < ins.size() && ins.get(a).time <= outs.get(b).time)) {
                        time = ins.get(a).time;
                        aboveFrom = ins.get(a).inside;
                        a++;
                    } else {
                        time = outs.get(b).time;
                        belowTo = outs.get(b).inside;
                        b++;
                    }
                    boolean now = aboveFrom && belowTo;
                    if (now != inside) {
                        out.add(new Event(time, t, s.block(), now));
                        inside = now;
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Sensors at a point

    /**
     * Where a sensor's point lies in a span through its Block, in the
     * train's positions, or NaN if the span doesn't run from the end it is
     * measured from or to.
     */
    private static double point(TrainState.Span s, TrackSnapshot.SpotSensor spot) {
        if (spot.from == startSide(s)) {
            return s.start + spot.mm;
        }
        if (spot.from == endSide(s)) {
            return s.end - spot.mm;
        }
        return Double.NaN;
    }

    /**
     * The times in a step when any part of a train goes over, or off, each
     * sensor at a point in a Block it is in or runs into: over while its
     * front is past the point and its rear short of it.
     */
    @GuardedBy("this")
    private void spotCrossings(TrainState t, Motion m, List<Event> out) {
        List<TrackSnapshot.SpotSensor> spots = models.snapshot().spotSensors();
        Set<TrackSnapshot.SpotSensor> was = overSpots.getOrDefault(t, Set.of());
        if (spots.isEmpty() && was.isEmpty()) {
            return;
        }
        double p0 = m.position(m.startTime());
        Set<TrackSnapshot.SpotSensor> overAtStart = new HashSet<>();
        Map<TrackSnapshot.SpotSensor, Double> points = new java.util.LinkedHashMap<>();
        for (TrainState.Span s : t.spans) {
            for (TrackSnapshot.SpotSensor spot : spots) {
                if (spot.block != s.block() || spot.mm > s.length()) {
                    continue;
                }
                double x = point(s, spot);
                if (Double.isNaN(x) || points.containsKey(spot)) {
                    continue;
                }
                points.put(spot, x);
                if (p0 > x && p0 - t.length < x) {
                    overAtStart.add(spot);
                }
            }
        }
        // bring the record into line with where the train is now: placed, parted, or its plan changed
        for (TrackSnapshot.SpotSensor spot : was) {
            if (!overAtStart.contains(spot)) {
                out.add(new Event(0.0, t, spot, false));
            }
        }
        for (TrackSnapshot.SpotSensor spot : overAtStart) {
            if (!was.contains(spot)) {
                out.add(new Event(0.0, t, spot, true));
            }
        }
        for (Map.Entry<TrackSnapshot.SpotSensor, Double> e : points.entrySet()) {
            double x = e.getValue();
            List<Motion.Crossing> fronts = m.crossings(0.0, x, true);
            List<Motion.Crossing> rears = m.crossings(-t.length, x, false);
            boolean frontPast = p0 > x;
            boolean rearShort = p0 - t.length < x;
            boolean over = frontPast && rearShort;
            int a = 0;
            int b = 0;
            while (a < fronts.size() || b < rears.size()) {
                double time;
                if (b >= rears.size() || (a < fronts.size() && fronts.get(a).time <= rears.get(b).time)) {
                    time = fronts.get(a).time;
                    frontPast = fronts.get(a).inside;
                    a++;
                } else {
                    time = rears.get(b).time;
                    rearShort = rears.get(b).inside;
                    b++;
                }
                boolean now = frontPast && rearShort;
                if (now != over) {
                    out.add(new Event(time, t, e.getKey(), now));
                    over = now;
                }
            }
        }
    }

    /** A train goes over a sensor's point, or off it: report the sensor when the first comes or the last goes. */
    @GuardedBy("this")
    private void spotChanged(TrackSnapshot.SpotSensor spot, TrainState t, boolean over, long when) {
        Set<TrackSnapshot.SpotSensor> mine = overSpots.computeIfAbsent(t, x -> new HashSet<>());
        if (over ? !mine.add(spot) : !mine.remove(spot)) {
            return; // already so
        }
        if (mine.isEmpty()) {
            overSpots.remove(t);
        }
        int before = spotCount.getOrDefault(spot.sensor, 0);
        int after = before + (over ? 1 : -1);
        if (after > 0) {
            spotCount.put(spot.sensor, after);
        } else {
            spotCount.remove(spot.sensor);
        }
        if ((before == 0) != (after == 0)) {
            SimulatedDetectorOutput o = spot.output;
            if (o != null) {
                int state = after > 0 ? Sensor.ACTIVE : Sensor.INACTIVE;
                reports.add(() -> o.report(spot.sensor, state, when));
            }
        }
    }

    /** A train removed or replaced: it is over no sensor's point. */
    @GuardedBy("this")
    private void endSpots(TrainState t, long when) {
        for (TrackSnapshot.SpotSensor spot : new ArrayList<>(overSpots.getOrDefault(t, Set.of()))) {
            spotChanged(spot, t, false, when);
        }
    }

    /** Stop each train whose front reaches a stall point this step. */
    @GuardedBy("this")
    private void stallPoints(List<TrainState> list, Map<TrainState, Motion> motions) {
        if (faults.stallPoints.isEmpty()) {
            return;
        }
        for (TrainState t : list) {
            if (t.stalled || t.unpowered) {
                continue;
            }
            Motion m = motions.get(t);
            double first = Double.POSITIVE_INFINITY;
            Block where = null;
            List<Object> whereKey = null;
            for (TrainState.Span s : t.spans) {
                for (SimulatedFaults.Stretch st : faults.stallPoints) {
                    if (st.block != s.block()) {
                        continue;
                    }
                    double[] p = place(s, st);
                    List<Object> key = java.util.Arrays.asList(st, s.passage.entry);
                    if (p.length != 2 || t.stallsPassed.contains(key)) {
                        continue; // a train stalls once at a point on its way through a Block
                    }
                    for (Motion.Crossing c : m.crossings(0.0, p[0], true)) {
                        if (c.inside && c.time < first) {
                            first = c.time;
                            where = s.block();
                            whereKey = key;
                        }
                    }
                }
            }
            if (where != null) {
                motions.put(t, m.stoppedAt(first));
                t.stallsPassed.add(whereKey);
                t.stalled = true;
                t.faultReason = models.message("StalledAt", models.name(where));
            }
        }
    }

    /**
     * Set or clear a phantom: a Block's sensor shown occupied with no train.
     *
     * @param block the Block
     * @param on    true to set, false to clear
     */
    void phantom(Block block, boolean on) {
        synchronized (this) {
            if (on && trains.isEmpty()) {
                throw new IllegalStateException(Bundle.getMessage("FaultNeedsTrain"));
            }
            if (on) {
                faults.phantoms.add(block);
            } else {
                faults.phantoms.remove(block);
            }
            if (!trains.isEmpty()) {
                detectionChanged(block, now());
            }
        }
        deliver();
    }

    /**
     * Switch track power off or on.
     *
     * @param on             true for power on
     * @param detectorsEmpty whether the detectors show empty while it is off
     */
    void trackPower(boolean on, boolean detectorsEmpty) {
        synchronized (this) {
            faults.powerOff = !on;
            faults.emptyWithoutPower = detectorsEmpty;
            Set<Block> changed = new HashSet<>(occupancy.keySet());
            changed.addAll(shown);
            for (Block b : changed) {
                detectionChanged(b, now());
            }
            wake();
        }
        deliver();
    }

    /**
     * Stall a train, or let it move again.
     *
     * @param train the train
     * @param on    true to stall it, false to let it move
     */
    void stall(VirtualTrain train, boolean on) {
        synchronized (this) {
            TrainState t = placed(train);
            t.stalled = on;
            t.faultReason = on ? models.message("Stalled")
                    : (t.derailed ? t.faultReason : null);
            wake();
        }
    }

    /**
     * Put a derailed train back on the track.
     *
     * @param train the train
     */
    void rerail(VirtualTrain train) {
        synchronized (this) {
            TrainState t = placed(train);
            t.derailed = false;
            t.faultReason = t.stalled ? models.message("Stalled") : null;
            wake();
        }
    }

    @GuardedBy("this")
    private TrainState placed(VirtualTrain train) {
        TrainState t = trains.get(train);
        if (t == null) {
            throw new IllegalStateException(Bundle.getMessage("TrainNotPlaced", train.getName()));
        }
        return t;
    }

    /**
     * Uncouple a train. The part with its locos is the same train still; the
     * other is stock with no loco, which stays where it is, or coasts to a
     * stand if the train was moving. Each part keeps the detected stretches on
     * it.
     *
     * @param train       the train
     * @param fromFrontMm where it parts, mm from its front
     * @return the part left without a loco
     * @throws IllegalStateException    if the train is not placed
     * @throws IllegalArgumentException if it can't be parted there: the point
     *                                  must be within the train, and not
     *                                  between locos that have coupled to the
     *                                  rear of stock
     * @since 5.19.4
     */
    @Nonnull
    @InvokeOnAnyThread
    public VirtualTrain uncouple(@Nonnull VirtualTrain train, double fromFrontMm) {
        return breakaway(Objects.requireNonNull(train), fromFrontMm);
    }

    /**
     * Have a train couple to stock when they next touch, rather than collide
     * with it. The two are then one train, the one with the locos, as long as
     * both together, and stop where they came together. The locos can be at
     * either end of it: as after they have run round it. It is for a train
     * and stock that face the same way, as stock does the train it was
     * uncoupled from until one of them has gone round a reverse loop or been
     * turned; others collide as ever.
     *
     * @param train the train
     * @param stock the stock, as {@link #uncouple} gave it; the two can be
     *              given either way round
     * @throws IllegalStateException    if either is not placed
     * @throws IllegalArgumentException unless just one of them is stock
     * @since 5.19.4
     */
    @InvokeOnAnyThread
    public void coupleWhenTouching(@Nonnull VirtualTrain train, @Nonnull VirtualTrain stock) {
        synchronized (this) {
            if (placed(train).unpowered == placed(stock).unpowered) {
                throw new IllegalArgumentException(Bundle.getMessage("CoupleOneStock", train.getName(), stock.getName()));
            }
            toCouple.add(Set.of(train, stock));
        }
    }

    /** Make one train of two that have come together. */
    @GuardedBy("this")
    private void join(Coupled c, long when) {
        TrainState a = c.a;
        TrainState b = c.b;
        double offset = Objects.requireNonNull(a.offsetOf(b, c.block), "facing the same way, or they collided");
        boolean aAhead = a.position > b.position + offset;
        TrainState whole = aAhead ? new TrainState(a, b, offset) : new TrainState(b, a, -offset);
        TrainState powered = a.unpowered ? b : a;
        TrainState stock = a.unpowered ? a : b;
        // in the whole train's stretches first, so no Block shows empty between
        List<Event> events = enteredBy(whole);
        for (TrainState part : List.of(a, b)) {
            for (TrainState.Membership m : new ArrayList<>(part.in)) {
                events.add(new Event(0.0, part, m, false));
            }
        }
        trains.remove(stock.train);
        trains.put(powered.train, whole);
        toCouple.removeIf(pair -> pair.contains(stock.train));
        apply(events, when);
        for (TrainState part : List.of(a, b)) {
            endDropOuts(part, when);
            randomStretches.keySet().removeIf(k -> k.get(0) == part);
        }
        Set<TrackSnapshot.SpotSensor> over = new HashSet<>();
        for (TrainState part : List.of(a, b)) {
            for (TrackSnapshot.SpotSensor spot : new ArrayList<>(overSpots.getOrDefault(part, Set.of()))) {
                if (over.add(spot)) {
                    spotChanged(spot, whole, true, when);
                }
            }
            endSpots(part, when);
        }
        log.debug("Train {} coupled to {}: now {} mm long", powered.train.getName(), stock.train.getName(), whole.length);
    }

    /** The detected stretches of a train that are in a Block as it stands, each gone into now. */
    private static List<Event> enteredBy(TrainState t) {
        List<Event> events = new ArrayList<>();
        for (int i = 0; i < t.markers.size(); i++) {
            double[] mk = t.markers.get(i);
            for (TrainState.Span s : t.spans) {
                if (memberAt(t.position, mk, s)) {
                    events.add(new Event(0.0, t, new TrainState.Membership(i, s), true));
                }
            }
        }
        return events;
    }

    /**
     * Part a train: the part with its locos runs on as the same train, the
     * other becomes stock of its own.
     *
     * @param train the train
     * @param cut   where it parts, mm from its front
     * @return the part with no loco: the rear, unless the locos are there
     */
    VirtualTrain breakaway(VirtualTrain train, double cut) {
        VirtualTrain stock;
        synchronized (this) {
            TrainState t = placed(train);
            if (cut <= 0 || cut >= t.length) {
                throw new IllegalArgumentException(Bundle.getMessage("BreakawayOutsideTrain", t.length));
            }
            // with its locos behind stock, all of them go with the rear part
            boolean locosBehind = t.locosFrom > 0 && cut <= t.locosFrom;
            double locosTo = t.locosFrom + train.getLocos().stream().mapToDouble(SimulatedLoco::getLengthMm).sum();
            if (t.locosFrom > 0 && !locosBehind && cut < locosTo) {
                throw new IllegalArgumentException(
                        Bundle.getMessage("UncoupleInLocos", train.getName(), t.locosFrom, locosTo));
            }
            stock = locosBehind
                    ? VirtualTrain.stock(Bundle.getMessage("UncoupledFrontName", train.getName()), cut)
                    : VirtualTrain.stock(Bundle.getMessage("BreakawayRearName", train.getName()), t.length - cut);
            TrainState f = new TrainState(t, locosBehind ? stock : train, 0.0, cut);
            TrainState r = new TrainState(t, locosBehind ? train : stock, cut, t.length);
            f.crashed = t.crashed;
            f.stalled = t.stalled;
            f.derailed = t.derailed;
            f.faultReason = t.faultReason;
            r.crashed = t.crashed;
            r.derailed = t.derailed;
            r.faultReason = t.derailed ? t.faultReason : null;
            long when = now();
            List<Event> events = enteredBy(f);
            events.addAll(enteredBy(r));
            for (TrainState.Membership m : new ArrayList<>(t.in)) {
                events.add(new Event(0.0, t, m, false)); // after the parts' entries, so no Block shows empty between
            }
            trains.remove(train);
            trains.put(f.train, f);
            trains.put(r.train, r);
            // what the whole was over is brought into line with its parts at the next step
            Set<TrackSnapshot.SpotSensor> over = overSpots.remove(t);
            if (over != null) {
                overSpots.put(f, over);
            }
            // the front part's front is where the whole train's was
            for (Map<TrainState, Integer> d : dropping.values()) {
                Integer n = d.remove(t);
                if (n != null) {
                    d.put(f, n);
                }
            }
            randomStretches.keySet().removeIf(k -> k.get(0) == t);
            apply(events, when);
            f.trim();
            r.trim();
            startMover();
            wake();
        }
        deliver();
        log.debug("Train {} parted from {}", train.getName(), stock.getName());
        return stock;
    }

    /**
     * Queue a sensor report, to be delivered once this layout's lock is
     * released.
     */
    @GuardedBy("this")
    private void report(Block shownBlock, int state, long timeNanos) {
        TrackSnapshot snap = models.snapshot();
        Block block = faults.reportedOn(shownBlock); // a swapped sensor shows another Block's occupancy
        Sensor sensor = snap.sensor(block);
        if (sensor == null) {
            return; // a dark Block: reported to nobody, as on a real layout
        }
        Optional<SimulatedDetectorOutput> output = snap.output(block);
        if (output.isPresent()) {
            SimulatedDetectorOutput o = output.get();
            reports.add(() -> o.report(sensor, state, timeNanos));
        } else {
            log.debug("Sensor {} of Block {} is not reported", sensor.getSystemName(), snap.name(block));
        }
    }

    /**
     * Deliver the queued sensor reports, in the order they were queued.
     * Called without this layout's lock, so an output can't deadlock with a
     * thread waiting for that lock; outputs must not wait for the layout
     * thread either (see {@link SimulatedDetectorOutput#report}).
     */
    private void deliver() {
        synchronized (delivering) {
            Runnable r = reports.poll();
            while (r != null) {
                r.run();
                r = reports.poll();
            }
        }
    }

    /**
     * @return true if the mover thread is running
     */
    synchronized boolean isMoverRunning() {
        return thread != null;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SimulatedLayout.class);
}
