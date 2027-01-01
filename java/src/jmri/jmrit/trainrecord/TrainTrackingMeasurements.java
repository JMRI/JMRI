package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.BlockManager;
import jmri.Disposable;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.InstanceManagerAutoDefault;
import jmri.InstanceManagerAutoInitialize;
import jmri.LocoAddress;
import jmri.TrainRecord;
import jmri.TrainRecord.Reason;
import jmri.TrainRecord.TrailEntry;
import jmri.TrainRecordManager;
import jmri.beans.PropertyChangeSupport;
import jmri.jmrit.roster.RosterEntry;
import jmri.Sensor;
import jmri.jmrit.roster.RosterSpeedProfile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * What train tracking measures as trains run, for each Block and each way
 * through it (the Blocks it was entered from and left for): how many times
 * a train's leading end has crossed it from one boundary to the other, how
 * fast, how that compares with the train's speed profile, and how often the
 * Block's detector dropped out under a train it was sure of.
 * <p>
 * A crossing is measured when a train's leading end enters a Block and then
 * the next: the time between the two, and the length of that way through
 * the Block (its route length, or the Block's length where none is set),
 * give its average speed. Where the train's lead loco has a speed profile
 * and its speed command didn't change during the crossing, nor since its
 * leading end entered the Block before, the speed the profile gives for
 * that command is kept too, so the two can be compared. A train whose speed
 * command has just changed is still changing speed, as its decoder's
 * momentum lets it: it is given the length of a Block to reach the speed
 * commanded before it is compared, and a train that was not seen to enter
 * the Block before, as one placed there, is not compared in the next.
 * <p>
 * A train's entry into a Block is only measured from when its time is the
 * time the train got there. Where train tracking worked out only later that
 * a train had entered a Block, it took the time it worked that out (see
 * {@link jmri.TrainRecord.Reason.Rule#ENTERED_UNEXPLAINED} and
 * {@link jmri.TrainRecord.Reason.Rule#ENTERED_UNEXPLAINED_BEYOND}): no crossing or boundary is
 * measured from that entry.
 * <p>
 * Only detectors are measured from (see {@link TrainTrackingDetectors}): a
 * crossing needs one on the Block crossed and on the Block left for, and a
 * drop-out is a detector's. With no layout hardware, what is measured is of
 * simulated trains.
 * <p>
 * A drop-out is counted when train tracking keeps a train in a Block that
 * went empty under it because the train can't have left it. Where the train
 * could have gone on into a Block with no detector, it is only counted once
 * the train is seen again in the Block that went empty.
 * <p>
 * Where a way through has been crossed at different steady speeds, the
 * measured times are fitted against the times the profile gives, which
 * separates a fixed time added to every crossing, such as a detector that is
 * slow to report or a debounce delay, from a profile that is out by a
 * proportion at every speed (see {@link Measurement#getDetectorOffset()}).
 * <p>
 * When a train's rear end leaves a Block, the time since its leading end
 * crossed the same boundary, less the time the train's detected part took
 * to pass it at its speed, is how much later JMRI knew
 * the Block behind was empty than it knew the Block ahead was occupied (see
 * {@link Boundary}). Detectors usually report empty later than occupied,
 * and many delay it on purpose, so this is the time a Block is held after a
 * train has gone. It is measured only of a train running at a steady speed,
 * as a crossing is.
 * <p>
 * Each crossing compared with a profile is also a prediction: the time the
 * profile gives for it against the time it took. Kept for each train (see
 * {@link Arrivals}), this says how far that train's speed model can be
 * trusted.
 * <p>
 * The fitted offsets are differences between two detectors. Joined up,
 * they give each detector's delay relative to the others, and given one
 * detector's own delay (an anchor, see {@link #setDetectorDelay}), every
 * other's outright (see {@link #getDetectorDelays()}). How late a detector
 * reports its Block empty can be given too (see
 * {@link #setDetectorEmptyDelay}), or is had from the Block's boundaries
 * (see {@link #getEmptyLateness}).
 * <p>
 * What is measured is kept between sessions, per profile (see
 * {@link TrainTrackingMeasurementsStore}). A figure is kept against the
 * system names of its Blocks and of their sensors. It comes back when its
 * Blocks are loaded with the same sensors, and is dropped where a Block's
 * sensor is now another one (a new detector, or one on another connection),
 * since the figure was that detector's.
 * <p>
 * A train's arrivals set the speed its position is estimated at (see
 * {@link TrainPositionEstimator#speedRatio}); train tracking's advice and
 * set-up checks read the rest.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class TrainTrackingMeasurements extends PropertyChangeSupport
        implements InstanceManagerAutoDefault, InstanceManagerAutoInitialize, Disposable {

    /** Property name for a new measurement; the new value is the {@link Measurement}. */
    public static final String PROPERTY_MEASUREMENT = "measurement"; // NOI18N

    private final TrainRecordManager manager;
    private final Map<Key, Measurement> measurements = new LinkedHashMap<>();
    private final Map<Block, Integer> dropOuts = new HashMap<>();
    private final Map<Key, Boundary> boundaries = new LinkedHashMap<>();
    private final Map<TrainRecord, Arrivals> arrivals = new LinkedHashMap<>();
    /** The Block each train was last not seen in, until it is seen again or does something else. */
    private final Map<TrainRecord, Block> notSeenIn = new HashMap<>();
    /** Trail entries whose time was guessed: not measured from. Trail entries are only equal to themselves. */
    private final Set<TrailEntry> guessed = Collections.newSetFromMap(new WeakHashMap<>());
    /** Detectors whose own delay in reporting a train arriving is known some other way, in seconds. */
    private final Map<Block, Double> anchors = new LinkedHashMap<>();
    /** Detectors whose own delay in reporting their Block empty has been given, in seconds. */
    private final Map<Block, Double> emptyAnchors = new LinkedHashMap<>();
    /** The Blocks trains have entered: those listened to. */
    private final Set<Block> followed = new HashSet<>();
    /** When each of those that is empty went empty, on the {@link System#nanoTime()} scale. */
    private final Map<Block, Long> emptied = new ConcurrentHashMap<>();
    private final PropertyChangeListener blockListener = this::blockChanged;
    /** Figures from an earlier session whose Blocks haven't been loaded yet, as stored. */
    private final List<ObjectNode> pending = new ArrayList<>();
    private final PropertyChangeListener managerListener = this::managerChanged;
    private final PropertyChangeListener recordListener = this::recordChanged;
    // another loco, or another train behind it: what its arrivals said was of the train before
    private final PropertyChangeListener makeUpListener = e -> arrivals.remove(e.getSource());

    /**
     * Measure the default {@link TrainRecordManager}'s records.
     */
    public TrainTrackingMeasurements() {
        this(InstanceManager.getDefault(TrainRecordManager.class));
    }

    /**
     * Measure a manager's records.
     *
     * @param manager the manager
     */
    public TrainTrackingMeasurements(@Nonnull TrainRecordManager manager) {
        this.manager = Objects.requireNonNull(manager, "manager");
        manager.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        for (TrainRecord r : manager.getRecords()) {
            listenTo(r);
        }
    }

    /**
     * Made as the default: kept between sessions from now on, where the
     * profile's store has started (see {@link TrainTrackingMeasurementsStore}).
     */
    @Override
    public void initialize() {
        for (TrainTrackingMeasurementsStore store : InstanceManager.getList(TrainTrackingMeasurementsStore.class)) {
            store.measurementsMade();
        }
    }

    private void listenTo(TrainRecord r) {
        r.addPropertyChangeListener(TrainRecord.PROPERTY_TRAIL, recordListener);
        r.addPropertyChangeListener(TrainRecord.PROPERTY_HISTORY, recordListener);
        r.addPropertyChangeListener(TrainRecord.PROPERTY_ROSTER_ENTRIES, makeUpListener);
        r.addPropertyChangeListener(TrainRecord.PROPERTY_TRAIN_COMPONENTS, makeUpListener);
    }

    private void managerChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof TrainRecord) {
            listenTo((TrainRecord) e.getNewValue());
        }
        if (e.getOldValue() instanceof TrainRecord) {
            TrainRecord r = (TrainRecord) e.getOldValue();
            notSeenIn.remove(r);
            arrivals.remove(r);
            r.removePropertyChangeListener(TrainRecord.PROPERTY_TRAIL, recordListener);
            r.removePropertyChangeListener(TrainRecord.PROPERTY_HISTORY, recordListener);
            r.removePropertyChangeListener(TrainRecord.PROPERTY_ROSTER_ENTRIES, makeUpListener);
            r.removePropertyChangeListener(TrainRecord.PROPERTY_TRAIN_COMPONENTS, makeUpListener);
        }
    }

    // records change, and tell their listeners, on the layout thread
    private void recordChanged(PropertyChangeEvent e) {
        TrainRecord r = (TrainRecord) e.getSource();
        Object v = e.getNewValue();
        if (v instanceof TrailEntry) {
            entered(r, (TrailEntry) v);
        } else if (v instanceof Reason) {
            reason(r, (Reason) v);
        }
    }

    /**
     * Something happened to a train. A drop-out is a Block that went empty
     * under a train that can't have left it, or, where it could have gone
     * on into a Block with no detector, one that it is then seen in again.
     *
     * @param r      the train's record
     * @param reason what happened, as its record's history has it
     */
    void reason(@Nonnull TrainRecord r, @Nonnull Reason reason) {
        Block b = reason.getBlock();
        Block notSeen = notSeenIn.remove(r);
        switch (reason.getRule()) {
            case KEPT_AFTER_DROPOUT:
                droppedOut(b);
                break;
            case NOT_SEEN:
                if (b != null) {
                    notSeenIn.put(r, b);
                }
                break;
            case SEEN_AGAIN:
                if (b != null && b == notSeen) {
                    droppedOut(b);
                }
                break;
            case LEFT:
                if (b != null && b.getState() != Block.OCCUPIED) {
                    // told as it happens, unless the Block was seen empty before and the train was kept in it, as
                    // one still seen behind it is: measured on the trail's steady clock, as crossings are, not
                    // the reason's wall-clock time, which can be adjusted and on some systems moves in
                    // steps of a millisecond or more. (A Block still shown occupied, for its sensor's delay going
                    // inactive, isn't known empty yet.)
                    Long before = emptied.get(b);
                    left(r, b, before == null ? System.nanoTime() : before);
                }
                break;
            default:
                break;
        }
    }

    /**
     * A Block a train has entered went occupied or empty. The train's record
     * may hear of it before this does: no time is known yet then, and it is
     * the present.
     */
    private void blockChanged(PropertyChangeEvent e) {
        Block b = (Block) e.getSource();
        if (b.getState() == Block.UNOCCUPIED) {
            emptied.put(b, System.nanoTime());
        } else {
            emptied.remove(b);
        }
    }

    private void droppedOut(@CheckForNull Block b) {
        bindPending();
        if (b != null && TrainTrackingDetectors.isDetector(b)) {
            dropOuts.merge(b, 1, Integer::sum);
            firePropertyChange(PROPERTY_MEASUREMENT, null, null);
        }
    }

    /**
     * A train's end entered a Block: if the same end entered the Block it
     * came from at that Block's other boundary, it has crossed that Block.
     */
    private void entered(TrainRecord r, TrailEntry now) {
        if (followed.add(now.getBlock())) {
            now.getBlock().addPropertyChangeListener(Block.PROPERTY_STATE, blockListener);
        }
        // the record sets the Block's reason before it tells of the trail entry
        Reason why = r.getReason(now.getBlock());
        if (why != null && isGuessedTime(why.getRule())) {
            guessed.add(now);
            return;
        }
        Block crossed = now.getFrom();
        if (crossed == null || now.getEnd() == null) {
            return;
        }
        List<TrailEntry> trail = r.getTrail();
        TrailEntry before = null;
        for (int i = trail.size() - 1; i >= 0; i--) {
            TrailEntry t = trail.get(i);
            if (t == now) {
                continue;
            }
            if (t.getBlock() == crossed && t.getEnd() == now.getEnd()) {
                before = t;
                break;
            }
        }
        Block from = before == null ? null : before.getFrom();
        if (before == null || from == null || from == now.getBlock() || guessed.contains(before)) {
            return;
        }
        measure(r, crossed, from, now.getBlock(), before.getTimeNanos(), now.getTimeNanos(),
                steadyFrom(r, trail, before));
    }

    /**
     * Since when a train's speed command must not have changed for the train
     * to have been at the speed commanded as its end entered a Block: since
     * that end entered the Block before, so that the train has had a Block's
     * length to reach it, or since a moment before, where its decoder had
     * brought it there sooner.
     *
     * @param r     the train's record
     * @param trail its trail
     * @param entry the entry into the Block
     * @return the moment, on the {@link System#nanoTime()} scale;
     *         {@link Long#MIN_VALUE}, when no command is known to have been
     *         in force, where its end wasn't seen to enter the Block before
     */
    private long steadyFrom(TrainRecord r, List<TrailEntry> trail, TrailEntry entry) {
        TrailEntry earlier = null;
        for (int i = trail.indexOf(entry) - 1; i >= 0; i--) {
            TrailEntry t = trail.get(i);
            if (t.getBlock() == entry.getFrom() && t.getEnd() == entry.getEnd()) {
                earlier = t;
                break;
            }
        }
        long steadyFrom = earlier == null || guessed.contains(earlier) ? Long.MIN_VALUE : earlier.getTimeNanos();
        if (wasAtCommandedSpeed(r, entry.getTimeNanos())) {
            // at that speed since then: its command must not have changed after
            steadyFrom = Math.max(steadyFrom, entry.getTimeNanos() - (long) (SETTLED_SECONDS * 1e9));
        }
        return steadyFrom;
    }

    /**
     * A train's leading end crossed a Block.
     *
     * @param r         the train's record
     * @param crossed   the Block
     * @param from      the Block it entered it from
     * @param to        the Block it left it for
     * @param fromNanos when it entered it
     * @param toNanos   when it entered the next
     * @return the Block's measurement for that way through it, or null if
     *         nothing could be measured: no time passed, the way through has
     *         no length, or the Block or the next has no detector
     */
    @CheckForNull
    Measurement measure(@Nonnull TrainRecord r, @Nonnull Block crossed, @Nonnull Block from, @Nonnull Block to,
            long fromNanos, long toNanos) {
        return measure(r, crossed, from, to, fromNanos, toNanos, fromNanos);
    }

    /**
     * A train's leading end crossed a Block, having run at one speed command
     * since a moment before it entered it.
     *
     * @param r               the train's record
     * @param crossed         the Block
     * @param from            the Block it entered it from
     * @param to              the Block it left it for
     * @param fromNanos       when it entered it
     * @param toNanos         when it entered the next
     * @param steadyFromNanos the moment since when its speed command must
     *                        not have changed for the crossing to be compared
     *                        with its speed profile: when it entered the
     *                        Block before, so that it has had a Block's
     *                        length to reach the speed commanded
     * @return the Block's measurement for that way through it, or null if
     *         nothing could be measured: no time passed, the way through has
     *         no length, or the Block or the next has no detector
     */
    @CheckForNull
    Measurement measure(@Nonnull TrainRecord r, @Nonnull Block crossed, @Nonnull Block from, @Nonnull Block to,
            long fromNanos, long toNanos, long steadyFromNanos) {
        if (!TrainTrackingDetectors.isDetector(crossed) || !TrainTrackingDetectors.isDetector(to)) {
            return null; // one of the two moments wasn't a detector's
        }
        if (PowerCuts.anyBetween(List.of(from, crossed, to), fromNanos, toNanos)) {
            return null; // it stood without power for some of the time
        }
        bindPending();
        double seconds = (toNanos - fromNanos) / 1e9;
        double length = crossed.getRouteLengthMm(from, to);
        if (seconds <= 0 || length <= 0) {
            return null;
        }
        Double profile = profileSpeed(r, Math.min(steadyFromNanos, fromNanos), toNanos);
        Measurement m = measurements.computeIfAbsent(new Key(crossed, from, to),
                k -> new Measurement(k.block, k.from, k.to));
        m.add(seconds, length, profile);
        // the train itself took that long less how much later the next detector reports than this one, where given
        double took = seconds - givenDifference(to, crossed);
        if (profile != null && took > 0) {
            arrivals.computeIfAbsent(r, Arrivals::new).add(crossed, length / profile, took);
        }
        firePropertyChange(PROPERTY_MEASUREMENT, null, m);
        return m;
    }

    /**
     * @return how much later one detector reports a train arriving than
     *         another, in seconds, where both their own delays have been
     *         given; otherwise 0: what is worked out from crossings isn't
     *         sure enough to set a train's speed by
     */
    private double givenDifference(Block later, Block earlier) {
        Double a = anchors.get(later);
        Double b = anchors.get(earlier);
        return a == null || b == null ? 0 : a - b;
    }

    /**
     * A train's rear end left a Block: if its leading end crossed the same
     * boundary out of it, measure how much later the Block went empty than
     * the train's passing explains.
     *
     * @param r         the train's record
     * @param behind    the Block left
     * @param leftNanos when JMRI knew it was left, on the
     *                  {@link System#nanoTime()} scale
     * @return the boundary's measurement, or null if nothing could be
     *         measured: the leading end wasn't seen to cross out of the
     *         Block, or was only taken later to have crossed, one of the
     *         two Blocks has no detector, the train's
     *         detected length isn't known, or its speed can't be had from
     *         its profile and a command it had reached before it crossed
     *         and kept to until the Block was left
     */
    @CheckForNull
    Boundary left(@Nonnull TrainRecord r, @Nonnull Block behind, long leftNanos) {
        TrailEntry crossing = null;
        List<TrailEntry> trail = r.getTrail();
        for (int i = trail.size() - 1; i >= 0; i--) {
            TrailEntry t = trail.get(i);
            if (t.getFrom() == behind && t.getEnd() != null) {
                crossing = t;
                break;
            }
        }
        if (crossing == null || guessed.contains(crossing)
                || PowerCuts.anyBetween(r.getBlocks(), crossing.getTimeNanos(), leftNanos)
                || PowerCuts.anyBetween(List.of(behind), crossing.getTimeNanos(), leftNanos)) {
            return null;
        }
        Block ahead = crossing.getBlock();
        if (!TrainTrackingDetectors.isDetector(behind) || !TrainTrackingDetectors.isDetector(ahead)) {
            return null;
        }
        long passNanos = leftNanos - crossing.getTimeNanos();
        Double detected = detectedLength(r);
        if (passNanos <= 0 || detected == null) {
            return null;
        }
        Double profile = profileSpeed(r, Math.min(steadyFrom(r, trail, crossing), crossing.getTimeNanos()), leftNanos);
        if (profile == null) {
            return null;
        }
        // its own speed, where it has been measured against its profile
        double speed = profile * TrainPositionEstimator.speedRatio(arrivals.get(r));
        bindPending();
        Boundary m = boundaries.computeIfAbsent(new Key(null, behind, ahead), k -> new Boundary(k.from, k.to));
        m.add(passNanos / 1e9 - detected / speed, emptyDebounceSeconds(behind));
        firePropertyChange(PROPERTY_MEASUREMENT, null, m);
        return m;
    }

    /**
     * The length of a train's detected part, from its first detected wheel to
     * its last: its length less the overhang at each end, where both
     * overhangs are known exactly. That needs the end components' own wheel
     * overhangs: an overhang that rests on the default for one not entered
     * isn't known, nor is one that is only a range, as for a train detected
     * only at its head.
     *
     * @param r the train's record
     * @return the length in millimetres, or null if not known
     */
    @CheckForNull
    static Double detectedLength(@Nonnull TrainRecord r) {
        Double length = r.getPlacingLength();
        Double front = exactOverhang(r, TrainRecord.End.FRONT);
        Double rear = exactOverhang(r, TrainRecord.End.REAR);
        if (length == null || front == null || rear == null) {
            return null;
        }
        double detected = length - front - rear;
        return detected > 0 ? detected : null;
    }

    @CheckForNull
    private static Double exactOverhang(TrainRecord r, TrainRecord.End end) {
        // the same with no default and with a large one: it doesn't rest on the default
        TrainOverhang without = TrainOverhang.of(r, end, 0);
        TrainOverhang with = TrainOverhang.of(r, end, NOT_A_DEFAULT_MM);
        if (without == null || with == null || Math.abs(without.getMaxMm() - with.getMaxMm()) > EXACT_MM
                || without.getMaxMm() - without.getMinMm() > EXACT_MM) {
            return null;
        }
        return without.getMaxMm();
    }

    /**
     * Whether a train's lead loco was running at the speed commanded as it
     * entered a Block: its decoder, by its momentum in its roster file, had
     * brought it there {@link #SETTLED_SECONDS} or more before. Its crossing
     * of the Block can then be compared with its speed profile though it
     * hasn't run a Block's length at that command.
     *
     * @param r            the train's record
     * @param enteredNanos when it entered the Block
     * @return true if it was; false if it was still picking up or losing
     *         speed, or that can't be told: its loco has no roster file to
     *         give its decoder's momentum, or no command before the one it
     *         ran at is known
     */
    private boolean wasAtCommandedSpeed(TrainRecord r, long enteredNanos) {
        BasicRosterEntry entry = r.getFirstRosterEntry();
        if (!(entry instanceof RosterEntry)) {
            return false;
        }
        String file = ((RosterEntry) entry).getFileName();
        LocoAddress lead = entry.getDccLocoAddress();
        return file != null && !file.isEmpty() && lead != null
                && TrainPositionEstimator.isAtCommandedSpeed(r.getCommands(lead), momenta.of(entry),
                        enteredNanos - (long) (SETTLED_SECONDS * 1e9));
    }

    /**
     * How long before it enters a Block a loco must have been at the speed
     * commanded, by its decoder's momentum, for its crossing of the Block to
     * be compared with its speed profile, in seconds: decoders don't all
     * pick up speed just as their CVs say.
     *
     * @since 5.19.4
     */
    public static final double SETTLED_SECONDS = 1.0;

    // each loco's decoder momentum, from its roster file
    private final RosterMomentum momenta = new RosterMomentum();

    /**
     * The speed the lead loco's profile gives for the one command to it in
     * force from one moment to another.
     *
     * @param r         the train's record
     * @param fromNanos the first moment
     * @param toNanos   the second
     * @return the speed in millimetres per second, or null if the lead loco
     *         has no profile or address, no command to it was in force, or
     *         its command changed
     */
    @CheckForNull
    static Double profileSpeed(TrainRecord r, long fromNanos, long toNanos) {
        BasicRosterEntry entry = r.getFirstRosterEntry();
        if (!(entry instanceof RosterEntry)) {
            return null;
        }
        RosterSpeedProfile profile = ((RosterEntry) entry).getSpeedProfile();
        LocoAddress lead = entry.getDccLocoAddress();
        if (profile == null || lead == null) {
            return null;
        }
        List<Block> way = new ArrayList<>();
        r.getTrail().forEach(t -> way.add(t.getBlock()));
        if (PowerCuts.anyBetween(way, fromNanos, toNanos)) {
            return null; // it didn't run at that speed all the time
        }
        TrainRecord.SpeedCommand inForce = null;
        for (TrainRecord.SpeedCommand c : r.getCommands(lead)) {
            if (c.getTimeNanos() <= fromNanos) {
                inForce = c;
            } else if (c.getTimeNanos() < toNanos) {
                return null; // it changed during the crossing
            }
        }
        if (inForce == null || inForce.isRelease() || inForce.getSpeedSetting() <= 0) {
            return null;
        }
        float speed = profile.getSpeed(inForce.getSpeedSetting(), inForce.isForward());
        return speed > 0 ? (double) speed : null;
    }

    /**
     * @return every Block and way through it measured so far, in the order
     *         first measured; a copy
     */
    @Nonnull
    public List<Measurement> getMeasurements() {
        bindPending();
        return new ArrayList<>(measurements.values());
    }

    /**
     * @param block a Block
     * @return its measurements, one for each way through it; a copy
     */
    @Nonnull
    public List<Measurement> getMeasurements(@Nonnull Block block) {
        bindPending();
        List<Measurement> list = new ArrayList<>();
        for (Measurement m : measurements.values()) {
            if (m.getBlock() == block) {
                list.add(m);
            }
        }
        return list;
    }

    /**
     * @return every boundary whose emptying delay has been measured, in the
     *         order first measured; a copy
     * @since 5.19.2
     */
    @Nonnull
    public List<Boundary> getBoundaries() {
        bindPending();
        return new ArrayList<>(boundaries.values());
    }

    /**
     * @return each train whose arrivals have been compared with its speed
     *         profile, in the order first compared; a copy
     * @since 5.19.2
     */
    @Nonnull
    public List<Arrivals> getArrivals() {
        return new ArrayList<>(arrivals.values());
    }

    /**
     * @param r a train's record
     * @return its arrivals compared with its speed profile, or null if none
     * @since 5.19.2
     */
    @CheckForNull
    public Arrivals getArrivals(@Nonnull TrainRecord r) {
        return arrivals.get(r);
    }

    /**
     * @param block a Block
     * @return how many times its detector has dropped out under a train
     */
    public int getDropOuts(@Nonnull Block block) {
        bindPending();
        return dropOuts.getOrDefault(block, 0);
    }

    /**
     * @return the Blocks whose detector has dropped out under a train, in no
     *         particular order; a copy
     */
    @Nonnull
    public List<Block> getDropOutBlocks() {
        bindPending();
        return new ArrayList<>(dropOuts.keySet());
    }

    /**
     * Give a detector's own delay in reporting a train arriving, found some
     * other way than by crossings: entered by the user, or timed against a
     * source with its own timing. It anchors the delays of every detector
     * joined to it by ways through measured (see {@link DetectorDelays}).
     *
     * @param block   the Block whose detector it is
     * @param seconds the delay, 0 or more
     * @throws IllegalArgumentException if the delay is negative or not a
     *                                  number
     * @since 5.19.3
     */
    public void setDetectorDelay(@Nonnull Block block, double seconds) {
        Objects.requireNonNull(block, "block");
        if (!(seconds >= 0) || Double.isInfinite(seconds)) {
            throw new IllegalArgumentException("a detector's delay must be 0 or more seconds: " + seconds);
        }
        bindPending();
        anchors.put(block, seconds);
        firePropertyChange(PROPERTY_MEASUREMENT, null, null);
    }

    /**
     * Forget a detector's own delay given with {@link #setDetectorDelay}.
     *
     * @param block the Block whose detector it is
     * @since 5.19.3
     */
    public void clearDetectorDelay(@Nonnull Block block) {
        bindPending();
        if (anchors.remove(block) != null) {
            firePropertyChange(PROPERTY_MEASUREMENT, null, null);
        }
    }

    /**
     * @return the detectors whose own delay has been given, and the delay in
     *         seconds; a copy
     * @since 5.19.3
     */
    @Nonnull
    public Map<Block, Double> getGivenDetectorDelays() {
        bindPending();
        return new LinkedHashMap<>(anchors);
    }

    /**
     * Give a detector's own delay in reporting its Block empty: how long
     * after a train's last detected wheels have left the Block the detector
     * says so. Many detectors hold a Block occupied for a time on purpose, so
     * that a moment's poor contact doesn't show it empty. It doesn't include
     * the debounce of the Block's Sensor in JMRI, which JMRI knows.
     *
     * @param block   the Block whose detector it is
     * @param seconds the delay, 0 or more
     * @throws IllegalArgumentException if the delay is negative or not a
     *                                  number
     * @since 5.19.4
     */
    public void setDetectorEmptyDelay(@Nonnull Block block, double seconds) {
        Objects.requireNonNull(block, "block");
        if (!(seconds >= 0) || Double.isInfinite(seconds)) {
            throw new IllegalArgumentException("a detector's delay must be 0 or more seconds: " + seconds);
        }
        bindPending();
        emptyAnchors.put(block, seconds);
        firePropertyChange(PROPERTY_MEASUREMENT, null, null);
    }

    /**
     * Forget a detector's own delay given with
     * {@link #setDetectorEmptyDelay}.
     *
     * @param block the Block whose detector it is
     * @since 5.19.4
     */
    public void clearDetectorEmptyDelay(@Nonnull Block block) {
        bindPending();
        if (emptyAnchors.remove(block) != null) {
            firePropertyChange(PROPERTY_MEASUREMENT, null, null);
        }
    }

    /**
     * @return the detectors whose own delay in reporting their Block empty
     *         has been given, and the delay in seconds; a copy
     * @since 5.19.4
     */
    @Nonnull
    public Map<Block, Double> getGivenDetectorEmptyDelays() {
        bindPending();
        return new LinkedHashMap<>(emptyAnchors);
    }

    /**
     * How much later JMRI knows a Block is empty than a train's last
     * detected wheels left it, as far as that is known: its detector's own
     * delay and the debounce of its Sensor in JMRI together. Whatever acts on
     * a Block going empty, such as a train's place worked out from its tail
     * leaving the Block, is that late.
     * <p>
     * The detector's own delay is the one given (see
     * {@link #setDetectorEmptyDelay}). With none given it is the one measured
     * at the boundary with the Block ahead, or, where that hasn't been
     * measured enough, at another of the Block's boundaries, since it is the
     * same detector whichever way the train went on (see
     * {@link #getMeasuredDetectorEmptyDelay}).
     *
     * @param behind the Block that went empty
     * @param ahead  the Block the train went on into; null if not known
     * @return the lateness in seconds, 0 or more; null if neither given nor
     *         measured
     * @since 5.19.4
     */
    @CheckForNull
    public Double getEmptyLateness(@Nonnull Block behind, @CheckForNull Block ahead) {
        bindPending();
        Double own = emptyAnchors.get(behind);
        if (own == null) {
            Boundary m = ahead == null ? null : boundaries.get(new Key(null, behind, ahead));
            own = m != null && m.isConsistent() ? Double.valueOf(measuredOwnDelay(m))
                    : getMeasuredDetectorEmptyDelay(behind);
        }
        return own == null ? null : own + emptyDebounceSeconds(behind);
    }

    /**
     * A detector's own delay in reporting its Block empty, as measured at
     * the Block's boundaries. At each boundary out of the Block whose
     * measurements agree (see {@link Boundary#isConsistent()}), it is the
     * boundary's emptying delay, less the delay of the Block's Sensor going
     * inactive, which that includes, and with the neighbour's own delay in
     * reporting a train arriving, which the boundary was timed from, as far
     * as that is known (see {@link DetectorDelays#getUsableDelay}). Of
     * several boundaries, the least, so one measured long doesn't put the
     * delay up.
     *
     * @param block the Block whose detector it is
     * @return the delay in seconds, 0 or more: the least it can be, unless
     *         the neighbour's delay is known outright; null if none of the
     *         Block's boundaries has been measured enough
     * @since 5.19.4
     */
    @CheckForNull
    public Double getMeasuredDetectorEmptyDelay(@Nonnull Block block) {
        Boundary m = leastMeasured(block);
        return m == null ? null : measuredOwnDelay(m);
    }

    /**
     * @param block a Block
     * @return true if {@link #getMeasuredDetectorEmptyDelay} is its
     *         detector's own delay, the delay of the neighbour's detector it
     *         was timed from being known outright; false if it is the least
     *         it can be, or hasn't been measured
     * @since 5.19.4
     */
    public boolean isMeasuredEmptyDelayOutright(@Nonnull Block block) {
        Boundary m = leastMeasured(block);
        return m != null && getDetectorDelays().isKnownOutright(m.getAhead());
    }

    /** The boundary out of a Block that shows its detector the least late, of those that agree; null if none. */
    @CheckForNull
    private Boundary leastMeasured(Block block) {
        bindPending();
        Boundary least = null;
        for (Boundary m : boundaries.values()) {
            if (m.getBehind() == block && m.isConsistent()
                    && (least == null || measuredOwnDelay(m) < measuredOwnDelay(least))) {
                least = m;
            }
        }
        return least;
    }

    /** The own delay of the detector of the Block behind a boundary, as measured there: 0 or more. */
    private double measuredOwnDelay(Boundary m) {
        Double arriving = getDetectorDelays().getUsableDelay(m.getAhead());
        return Math.max(0, m.ownDelay() + (arriving == null ? 0 : arriving));
    }

    private static double emptyDebounceSeconds(Block block) {
        Sensor sensor = block.getSensor();
        return sensor == null ? 0 : Math.max(0, sensor.getSensorDebounceGoingInActiveTimer()) / 1000.0;
    }

    /**
     * Each detector's delay in reporting a train arriving, from the fitted
     * offsets and any delays given.
     *
     * @return the delays, as measured now
     * @since 5.19.3
     */
    @Nonnull
    public DetectorDelays getDetectorDelays() {
        bindPending();
        DetectorDelays delays = detectorDelays;
        if (delays == null) {
            delays = new DetectorDelays(getMeasurements(), anchors);
            detectorDelays = delays;
        }
        return delays;
    }

    // worked out when first asked for, and again after anything measured or given changes
    private DetectorDelays detectorDelays = null;

    /**
     * Tell the listeners of a change. Whatever changes here was measured or
     * given, so the detector delays worked out from it are dropped first.
     */
    @Override
    public void firePropertyChange(String propertyName, Object oldValue, Object newValue) {
        detectorDelays = null;
        super.firePropertyChange(propertyName, oldValue, newValue);
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        manager.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        for (TrainRecord r : manager.getRecords()) {
            r.removePropertyChangeListener(TrainRecord.PROPERTY_TRAIL, recordListener);
            r.removePropertyChangeListener(TrainRecord.PROPERTY_HISTORY, recordListener);
            r.removePropertyChangeListener(TrainRecord.PROPERTY_ROSTER_ENTRIES, makeUpListener);
            r.removePropertyChangeListener(TrainRecord.PROPERTY_TRAIN_COMPONENTS, makeUpListener);
        }
        followed.forEach(b -> b.removePropertyChangeListener(Block.PROPERTY_STATE, blockListener));
        followed.clear();
        emptied.clear();
        measurements.clear();
        dropOuts.clear();
        boundaries.clear();
        arrivals.clear();
        notSeenIn.clear();
        guessed.clear();
        anchors.clear();
        emptyAnchors.clear();
        pending.clear();
        detectorDelays = null;
    }

    // Kept between sessions: see TrainTrackingMeasurementsStore

    /** The version of the stored form written. */
    static final int STORED_VERSION = 1;

    private static final String KIND = "kind"; // NOI18N
    private static final String CROSSING = "crossing"; // NOI18N
    private static final String BOUNDARY = "boundary"; // NOI18N
    private static final String DROP_OUTS = "dropOuts"; // NOI18N
    private static final String GIVEN_DELAY = "givenDelay"; // NOI18N
    private static final String GIVEN_EMPTY_DELAY = "givenEmptyDelay"; // NOI18N
    private static final String BLOCK = "block"; // NOI18N
    private static final String FROM = "from"; // NOI18N
    private static final String TO = "to"; // NOI18N
    private static final String SENSORS = "sensors"; // NOI18N

    /**
     * Everything measured, and every figure from an earlier session whose
     * Blocks haven't been loaded in this one, in the stored form.
     *
     * @return the figures
     */
    @Nonnull
    ObjectNode toStored() {
        bindPending();
        JsonNodeFactory f = JsonNodeFactory.instance;
        ObjectNode root = f.objectNode();
        root.put("version", STORED_VERSION); // NOI18N
        ArrayNode list = root.putArray("figures"); // NOI18N
        for (Measurement m : measurements.values()) {
            ObjectNode n = named(list, CROSSING, m.block, m.from, m.to, m.block, m.to);
            if (n != null) {
                m.store(n);
            }
        }
        for (Boundary b : boundaries.values()) {
            ObjectNode n = named(list, BOUNDARY, null, b.behind, b.ahead, b.behind, b.ahead);
            if (n != null) {
                b.store(n);
            }
        }
        for (Map.Entry<Block, Integer> e : dropOuts.entrySet()) {
            ObjectNode n = named(list, DROP_OUTS, e.getKey(), null, null, e.getKey());
            if (n != null) {
                n.put("count", e.getValue()); // NOI18N
            }
        }
        for (Map.Entry<Block, Double> e : anchors.entrySet()) {
            ObjectNode n = named(list, GIVEN_DELAY, e.getKey(), null, null, e.getKey());
            if (n != null) {
                n.put("seconds", e.getValue()); // NOI18N
            }
        }
        for (Map.Entry<Block, Double> e : emptyAnchors.entrySet()) {
            ObjectNode n = named(list, GIVEN_EMPTY_DELAY, e.getKey(), null, null, e.getKey());
            if (n != null) {
                n.put("seconds", e.getValue()); // NOI18N
            }
        }
        for (ObjectNode n : pending) {
            list.add(n.deepCopy());
        }
        return root;
    }

    /**
     * A stored figure's names: its Blocks', and the sensors of the Blocks
     * whose detectors it measures.
     *
     * @return the figure, added to the list, or null if one of those Blocks
     *         has no sensor now
     */
    @CheckForNull
    private static ObjectNode named(ArrayNode list, String kind, @CheckForNull Block block, @CheckForNull Block from,
            @CheckForNull Block to, Block... detectors) {
        ObjectNode n = JsonNodeFactory.instance.objectNode();
        n.put(KIND, kind);
        if (block != null) {
            n.put(BLOCK, block.getSystemName());
        }
        if (from != null) {
            n.put(FROM, from.getSystemName());
        }
        if (to != null) {
            n.put(TO, to.getSystemName());
        }
        ObjectNode sensors = n.putObject(SENSORS);
        for (Block d : detectors) {
            Sensor s = d.getSensor();
            if (s == null) {
                return null;
            }
            sensors.put(d.getSystemName(), s.getSystemName());
        }
        list.add(n);
        return n;
    }

    /**
     * Take back what was measured in an earlier session. Figures whose Blocks
     * are loaded with the same sensors join this session's; those whose
     * Blocks aren't loaded yet join them when they are; those whose Block now
     * has another sensor are dropped.
     *
     * @param root the figures, as {@link #toStored()} gave them
     * @throws IllegalArgumentException if they aren't in a stored form this
     *                                  version can read
     */
    void restore(@Nonnull JsonNode root) {
        int version = root.path("version").asInt(-1); // NOI18N
        if (version != STORED_VERSION) {
            throw new IllegalArgumentException("not a stored form this version can read: version " + version);
        }
        for (JsonNode n : root.path("figures")) { // NOI18N
            if (n instanceof ObjectNode) {
                pending.add((ObjectNode) n.deepCopy());
            }
        }
        bindPending();
    }

    /** What became of a stored figure when its Blocks were looked for. */
    private enum Binding {
        /** its Blocks are loaded with the same sensors */
        BOUND,
        /** a Block isn't loaded yet, or has no sensor yet */
        WAIT,
        /** a Block has another sensor now, or the figure can't be read */
        DROP
    }

    private void bindPending() {
        if (pending.isEmpty()) {
            return;
        }
        BlockManager bm = InstanceManager.getNullableDefault(BlockManager.class);
        if (bm == null) {
            return;
        }
        boolean changed = false;
        for (Iterator<ObjectNode> i = pending.iterator(); i.hasNext();) {
            ObjectNode n = i.next();
            Binding b = bind(n, bm);
            if (b == Binding.BOUND) {
                changed = true;
            } else if (b == Binding.DROP) {
                log.debug("Train tracking dropped a stored measurement whose Block has another sensor now: {}", n);
            }
            if (b != Binding.WAIT) {
                i.remove();
            }
        }
        if (changed) {
            firePropertyChange(PROPERTY_MEASUREMENT, null, null);
        }
    }

    private Binding bind(ObjectNode n, BlockManager bm) {
        // every detector it measures must be loaded with the sensor it had
        for (Map.Entry<String, JsonNode> e : n.path(SENSORS).properties()) {
            Block d = bm.getBySystemName(e.getKey());
            Sensor s = d == null ? null : d.getSensor();
            if (s == null) {
                return Binding.WAIT;
            }
            if (!s.getSystemName().equals(e.getValue().asText())) {
                return Binding.DROP;
            }
        }
        Block block = block(n, BLOCK, bm);
        Block from = block(n, FROM, bm);
        Block to = block(n, TO, bm);
        switch (n.path(KIND).asText()) {
            case CROSSING:
                if (block == null || from == null || to == null) {
                    return n.has(BLOCK) && n.has(FROM) && n.has(TO) ? Binding.WAIT : Binding.DROP;
                }
                measurements.computeIfAbsent(new Key(block, from, to), k -> new Measurement(block, from, to))
                        .restore(n);
                return Binding.BOUND;
            case BOUNDARY:
                if (from == null || to == null) {
                    return n.has(FROM) && n.has(TO) ? Binding.WAIT : Binding.DROP;
                }
                boundaries.computeIfAbsent(new Key(null, from, to), k -> new Boundary(from, to)).restore(n);
                return Binding.BOUND;
            case DROP_OUTS:
                if (block == null) {
                    return n.has(BLOCK) ? Binding.WAIT : Binding.DROP;
                }
                dropOuts.merge(block, Math.max(0, n.path("count").asInt()), Integer::sum); // NOI18N
                return Binding.BOUND;
            case GIVEN_DELAY:
                if (block == null) {
                    return n.has(BLOCK) ? Binding.WAIT : Binding.DROP;
                }
                double seconds = n.path("seconds").asDouble(-1); // NOI18N
                if (seconds < 0 || Double.isInfinite(seconds)) {
                    return Binding.DROP;
                }
                anchors.putIfAbsent(block, seconds); // one given in this session stands
                return Binding.BOUND;
            case GIVEN_EMPTY_DELAY:
                if (block == null) {
                    return n.has(BLOCK) ? Binding.WAIT : Binding.DROP;
                }
                double emptySeconds = n.path("seconds").asDouble(-1); // NOI18N
                if (emptySeconds < 0 || Double.isInfinite(emptySeconds)) {
                    return Binding.DROP;
                }
                emptyAnchors.putIfAbsent(block, emptySeconds); // one given in this session stands
                return Binding.BOUND;
            default:
                return Binding.DROP;
        }
    }

    @CheckForNull
    private static Block block(ObjectNode n, String field, BlockManager bm) {
        JsonNode name = n.get(field);
        return name == null ? null : bm.getBySystemName(name.asText());
    }

    /** The rules by which a train is taken to have entered a Block some time after it did. */
    private static final Set<Reason.Rule> GUESSED_TIME = Collections.unmodifiableSet(
            EnumSet.of(Reason.Rule.ENTERED_UNEXPLAINED, Reason.Rule.ENTERED_UNEXPLAINED_BEYOND));

    /**
     * @param rule why a train was taken to have entered a Block
     * @return true if the time it was taken to have entered is when that was
     *         worked out, not when it got there
     */
    static boolean isGuessedTime(@CheckForNull Reason.Rule rule) {
        return rule != null && GUESSED_TIME.contains(rule);
    }

    /**
     * @param entry an entry of a train's trail
     * @return true if when the train entered was guessed, not seen
     */
    @InvokeOnLayoutThread
    boolean isGuessed(@Nonnull TrailEntry entry) {
        return guessed.contains(entry);
    }

    /** How close, in millimetres, the two ends of an overhang's range are for it to count as known. */
    static final double EXACT_MM = 1.0;
    /** A default wheel overhang no component has, to tell whether an overhang rests on the default. */
    private static final double NOT_A_DEFAULT_MM = 1e6;

    /** The fewest crossings compared with a profile to fit a detector offset from. */
    static final int MIN_FIT_CROSSINGS = 3;
    /** How many times the longest profile time must be of the shortest, to fit from. */
    static final double MIN_FIT_SPREAD = 1.5;
    /**
     * How many of a way through's latest crossings compared with a profile
     * its fit is made from: older crossings are forgotten, so a detector
     * replaced or a debounce changed is learned again.
     *
     * @since 5.19.4
     */
    public static final int FIT_CROSSINGS_KEPT = 40;
    /**
     * How many of a train's latest crossings its speed against its profile is
     * taken from: older ones are forgotten, so a loco that has warmed up, or
     * a train made heavier, is learned again.
     *
     * @since 5.19.4
     */
    public static final int ARRIVALS_KEPT = 20;
    /**
     * How many of a train's latest crossings are looked at for whether it
     * has started to run faster.
     *
     * @since 5.19.4
     */
    public static final int ARRIVALS_LATEST = 5;
    /**
     * How many of a boundary's latest measurements its emptying delay is
     * taken from: older ones are forgotten, so a detector replaced is learned
     * again.
     *
     * @since 5.19.4
     */
    public static final int BOUNDARY_KEPT = 20;
    /**
     * How many of those a boundary needs before its emptying delay is relied
     * on (see {@link Boundary#isConsistent()}).
     *
     * @since 5.19.4
     */
    public static final int BOUNDARY_MIN = 3;
    /**
     * The largest scatter, in seconds, of a way through's crossings about
     * its fit, once crossings far off it have been left out, at which its
     * detector offset is taken to be measured: the same as a group's in
     * {@link DetectorDelays#CONSISTENT_RESIDUAL_SECONDS}.
     *
     * @since 5.19.4
     */
    public static final double FIT_SCATTER_SECONDS = DetectorDelays.CONSISTENT_RESIDUAL_SECONDS;
    /** A crossing further than this many robust deviations off the fit is left out of it. */
    static final double OUTLIER_DEVIATIONS = 3.0;
    /** Nor is one within this many seconds of the fit taken as off it, however close the others are. */
    static final double OUTLIER_FLOOR_SECONDS = 0.05;
    /** The standard deviation of normally scattered values over their median absolute deviation. */
    private static final double MAD_TO_SD = 1.4826;
    /** The standard error of the median of normally scattered values over that of their mean. */
    private static final double MEDIAN_TO_MEAN_ERROR = 1.2533;

    private static final class Key {

        private final Block block;
        private final Block from;
        private final Block to;

        Key(Block block, Block from, Block to) {
            this.block = block;
            this.from = from;
            this.to = to;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key && ((Key) o).block == block && ((Key) o).from == from && ((Key) o).to == to;
        }

        @Override
        public int hashCode() {
            return (System.identityHashCode(block) * 31 + System.identityHashCode(from)) * 31
                    + System.identityHashCode(to);
        }
    }

    /**
     * The crossings of one Block, entered from one other and left for a
     * third.
     */
    public static final class Measurement {

        private final Block block;
        private final Block from;
        private final Block to;
        private int crossings = 0;
        private double speedSum = 0;
        private int compared = 0;
        private double ratioSum = 0;
        // the latest crossings compared, as the profile's time and the time taken, for the fit
        private final ArrayDeque<double[]> recent = new ArrayDeque<>();
        private Fit fit = null;

        Measurement(Block block, Block from, Block to) {
            this.block = block;
            this.from = from;
            this.to = to;
        }

        /**
         * One crossing.
         *
         * @param seconds  how long it took
         * @param lengthMm the length of the way through
         * @param profile  the speed the lead loco's profile gives for its
         *                 command, in millimetres per second, or null if
         *                 none can be compared
         */
        void add(double seconds, double lengthMm, @CheckForNull Double profile) {
            double speed = lengthMm / seconds;
            crossings++;
            speedSum += speed;
            if (profile != null) {
                compared++;
                ratioSum += speed / profile;
                keep(lengthMm / profile, seconds); // the time the profile gives, and the time taken
            }
        }

        private void keep(double x, double seconds) {
            recent.addLast(new double[]{x, seconds});
            while (recent.size() > FIT_CROSSINGS_KEPT) {
                recent.removeFirst();
            }
            fit = null;
        }

        void store(ObjectNode n) {
            n.put("crossings", crossings).put("speedSum", speedSum).put("compared", compared) // NOI18N
                    .put("ratioSum", ratioSum); // NOI18N
            ArrayNode a = n.putArray("recent"); // NOI18N
            for (double[] c : recent) {
                a.addArray().add(c[0]).add(c[1]);
            }
        }

        /**
         * Add crossings measured in an earlier session.
         *
         * @param n the crossings, as {@link #store} gave them
         */
        void restore(JsonNode n) {
            int c = n.path("crossings").asInt(); // NOI18N
            int k = n.path("compared").asInt(); // NOI18N
            if (c <= 0 || k < 0 || k > c) {
                return;
            }
            crossings += c;
            speedSum += n.path("speedSum").asDouble(); // NOI18N
            if (k > 0) {
                compared += k;
                ratioSum += n.path("ratioSum").asDouble(); // NOI18N
                // the latest crossings, older than this session's: kept before any made since
                List<double[]> earlier = new ArrayList<>();
                for (JsonNode crossing : n.path("recent")) { // NOI18N
                    double x = crossing.path(0).asDouble();
                    double y = crossing.path(1).asDouble();
                    if (x > 0 && y > 0) {
                        earlier.add(new double[]{x, y});
                    }
                }
                List<double[]> since = new ArrayList<>(recent);
                recent.clear();
                earlier.forEach(e -> keep(e[0], e[1]));
                since.forEach(e -> keep(e[0], e[1]));
            }
        }

        /**
         * The fit of the latest crossings' times against the profile's
         * times, with any crossing far off it left out: one that a stall, a
         * slipping loco or a train held up made slow must not move it.
         */
        private Fit fit() {
            if (fit == null) {
                fit = Fit.of(new ArrayList<>(recent));
            }
            return fit;
        }

        /**
         * Whether the crossings compared with a profile were at speeds far
         * enough apart, and enough of them, to tell a fixed time offset
         * from a speed that differs from the profile, and agree. The fit is
         * made from the latest {@link #FIT_CROSSINGS_KEPT} crossings, leaving
         * out any far off it, as a stall or a train held up makes one; the
         * rest must lie within {@link #FIT_SCATTER_SECONDS} of it.
         *
         * @return true if {@link #getDetectorOffset()} and
         *         {@link #getAgainstProfileWithoutOffset()} have values
         * @since 5.19.2
         */
        public boolean isFitted() {
            Fit f = fit();
            return f != null && f.scatter <= FIT_SCATTER_SECONDS;
        }

        /**
         * How far the latest crossings, less any far off it, scatter about
         * the fit: their root mean square distance from it, in seconds.
         * Above {@link #FIT_SCATTER_SECONDS} the crossings disagree, as they
         * do where trains' profiles are out by different amounts, and no
         * detector offset is given.
         *
         * @return the scatter in seconds; NaN if too few crossings, or at too
         *         few speeds, have been compared to fit
         * @since 5.19.4
         */
        public double getFitScatter() {
            Fit f = fit();
            return f == null ? Double.NaN : f.scatter;
        }

        /**
         * @return how many of the latest crossings compared the fit is made
         *         from, those far off it left out; 0 if too few, or at too
         *         few speeds, to fit
         * @since 5.19.4
         */
        public int getFitCrossings() {
            Fit f = fit();
            return f == null ? 0 : f.n;
        }

        private double slope() {
            return fit().slope;
        }

        /**
         * How much later the detector of the Block left for reports a train
         * than the detector of this Block did, beyond the time the train
         * took: a fixed time added to every crossing, whatever the speed, as
         * a slow detector or a debounce delay adds. Found by fitting the
         * measured times against the times the speed profile gives, over
         * crossings at different speeds: the measured time is taken to be
         * the profile's time, scaled, plus this offset.
         *
         * @return the offset in seconds, positive where the far detector is
         *         the later; NaN unless {@link #isFitted()}
         * @since 5.19.2
         */
        public double getDetectorOffset() {
            if (!isFitted()) {
                return Double.NaN;
            }
            return fit().intercept;
        }

        /**
         * How much of {@link #getDetectorOffset()} its crossings are sure of,
         * for whatever acts on it. The offset is where the line fitted to
         * the crossings meets a crossing that takes no time, a long way from
         * any made, so detectors that vary by a few hundredths of a second
         * from one train to the next can move it by a tenth. Used as it is,
         * that would put a train where it isn't, on a layout whose detectors
         * are all alike. So the part that chance could account for is left
         * out (see {@link #sure}): less of it is, the more crossings there
         * are, the closer they lie to the line, and the more their speeds
         * differ.
         *
         * @return the offset to use, in seconds, between 0 and the offset
         *         measured; NaN unless {@link #isFitted()}
         * @since 5.19.4
         */
        public double getSureDetectorOffset() {
            double offset = getDetectorOffset();
            return Double.isNaN(offset) ? offset : offset * sure(offset, fit().interceptError);
        }

        /**
         * The trains' speed through the Block, as a fraction of the speed
         * the profile gives, with {@link #getDetectorOffset()} taken out: how
         * far the profile itself is out here.
         *
         * @return the fraction, such as 0.95 for 5% slower than the
         *         profile; NaN unless {@link #isFitted()}
         * @since 5.19.2
         */
        public double getAgainstProfileWithoutOffset() {
            if (!isFitted()) {
                return Double.NaN;
            }
            double slope = slope();
            return slope > 0 ? 1 / slope : Double.NaN;
        }

        /**
         * @return the Block crossed
         */
        @Nonnull
        public Block getBlock() {
            return block;
        }

        /**
         * @return the Block it was entered from
         */
        @Nonnull
        public Block getFrom() {
            return from;
        }

        /**
         * @return the Block it was left for
         */
        @Nonnull
        public Block getTo() {
            return to;
        }

        /**
         * @return how many crossings were measured
         */
        public int getCrossings() {
            return crossings;
        }

        /**
         * @return the average speed of the crossings, in millimetres per
         *         second
         */
        public double getAverageSpeed() {
            return crossings == 0 ? 0 : speedSum / crossings;
        }

        /**
         * @return how many crossings could be compared with a speed profile
         */
        public int getCompared() {
            return compared;
        }

        /**
         * @return the average of measured speed divided by the profile's
         *         speed, over the crossings compared; 0 if none
         */
        public double getAgainstProfile() {
            return compared == 0 ? 0 : ratioSum / compared;
        }
    }

    /**
     * The spread of a set of values: their standard deviation.
     */
    private static double spread(int n, double sum, double sumSquares) {
        if (n < 2) {
            return 0;
        }
        double mean = sum / n;
        return Math.sqrt(Math.max(0, (sumSquares - n * mean * mean) / (n - 1)));
    }

    /** The median of some values; NaN if there are none. */
    static double median(@Nonnull List<Double> values) {
        if (values.isEmpty()) {
            return Double.NaN;
        }
        List<Double> v = new ArrayList<>(values);
        Collections.sort(v);
        int n = v.size();
        return n % 2 == 1 ? v.get(n / 2) : (v.get(n / 2 - 1) + v.get(n / 2)) / 2;
    }

    /**
     * How much some values spread, unmoved by a few far off the rest: their
     * median absolute deviation from their median, scaled to be the standard
     * deviation for values normally scattered.
     */
    static double robustSpread(@Nonnull List<Double> values) {
        if (values.size() < 2) {
            return 0;
        }
        double m = median(values);
        List<Double> deviations = new ArrayList<>();
        values.forEach(v -> deviations.add(Math.abs(v - m)));
        return MAD_TO_SD * median(deviations);
    }

    /**
     * A straight line fitted to crossings, the time taken against the time
     * the profile gives, by least squares, then again without the crossings
     * far off the first line.
     */
    private static final class Fit {

        private final int n;
        private final double slope;
        private final double intercept;
        private final double scatter;
        private final double interceptError; // how far out the intercept may be

        private Fit(int n, double slope, double intercept, double scatter, double interceptError) {
            this.n = n;
            this.slope = slope;
            this.intercept = intercept;
            this.scatter = scatter;
            this.interceptError = interceptError;
        }

        /**
         * @param crossings each the profile's time and the time taken
         * @return the fit, or null if there are too few crossings, or they
         *         are at too few speeds, once those far off are left out
         */
        @CheckForNull
        static Fit of(@Nonnull List<double[]> crossings) {
            List<double[]> kept = crossings;
            Fit fit = line(kept);
            // a crossing far off pulls the line towards it, so look again once it is left out
            for (int round = 0; round < 3 && fit != null; round++) {
                Fit f = fit;
                List<Double> misses = new ArrayList<>();
                kept.forEach(c -> misses.add(c[1] - f.slope * c[0] - f.intercept));
                double centre = median(misses);
                double limit = Math.max(OUTLIER_FLOOR_SECONDS, OUTLIER_DEVIATIONS * robustSpread(misses));
                List<double[]> closer = new ArrayList<>();
                for (int i = 0; i < kept.size(); i++) {
                    if (Math.abs(misses.get(i) - centre) <= limit) {
                        closer.add(kept.get(i));
                    }
                }
                if (closer.size() == kept.size()) {
                    break;
                }
                kept = closer;
                fit = line(kept);
            }
            return fit;
        }

        @CheckForNull
        private static Fit line(@Nonnull List<double[]> crossings) {
            int n = crossings.size();
            double sx = 0;
            double sy = 0;
            double sxx = 0;
            double sxy = 0;
            double lo = Double.MAX_VALUE;
            double hi = 0;
            for (double[] c : crossings) {
                sx += c[0];
                sy += c[1];
                sxx += c[0] * c[0];
                sxy += c[0] * c[1];
                lo = Math.min(lo, c[0]);
                hi = Math.max(hi, c[0]);
            }
            double d = n * sxx - sx * sx;
            if (n < MIN_FIT_CROSSINGS || hi < MIN_FIT_SPREAD * lo || !(d > 0)) {
                return null;
            }
            double slope = (n * sxy - sx * sy) / d;
            double intercept = (sy - slope * sx) / n;
            double squares = 0;
            for (double[] c : crossings) {
                double miss = c[1] - slope * c[0] - intercept;
                squares += miss * miss;
            }
            // the intercept's standard error, and more where few crossings show the scatter it comes from:
            // three can lie close to a line by chance
            int spare = n - 2;
            double error = Math.sqrt(squares / spare * sxx / d) * (spare + 1) / spare;
            return new Fit(n, slope, intercept, Math.sqrt(squares / n), error);
        }
    }

    /**
     * How much later a Block was known to be empty, after trains left it for
     * one neighbour, than the train's passing explains: the time from its
     * leading end entering the neighbour to the Block going empty, less the
     * time its detected part took to pass the boundary at the speed its
     * profile gives.
     * <p>
     * What remains is how much later the Block's detector reports empty than
     * the neighbour's reports occupied, debounce included, plus any error in
     * the train's length or profile; over several trains and speeds those
     * errors show as the spread.
     * <p>
     * The delay and its spread are taken from the latest
     * {@link #BOUNDARY_KEPT} measurements, the middle one rather than the
     * average, so that a train that stalled across the boundary doesn't move
     * them, and a detector replaced is learned again. They are kept without
     * the debounce of the Block's Sensor going inactive at the time, so a
     * change of that counts at once.
     *
     * @since 5.19.2
     */
    public static final class Boundary {

        private final Block behind;
        private final Block ahead;
        private int count = 0;
        private double sum = 0;
        private double sumSquares = 0;
        // the latest measurements, each less the debounce of the Block's Sensor going inactive at the time
        private final ArrayDeque<Double> recent = new ArrayDeque<>();

        Boundary(Block behind, Block ahead) {
            this.behind = behind;
            this.ahead = ahead;
        }

        /**
         * One train.
         *
         * @param seconds  how much later the Block behind was known empty
         *                 than its passing explains
         * @param debounce how much of that is the debounce of the Block's
         *                 Sensor going inactive
         */
        void add(double seconds, double debounce) {
            count++;
            sum += seconds;
            sumSquares += seconds * seconds;
            recent.addLast(seconds - debounce);
            while (recent.size() > BOUNDARY_KEPT) {
                recent.removeFirst();
            }
        }

        void store(ObjectNode n) {
            // the sums as well as the latest measurements: a version from before 5.19.4 reads only the sums
            n.put("count", count).put("sum", sum).put("sumSquares", sumSquares); // NOI18N
            ArrayNode latest = n.putArray("recent"); // NOI18N
            recent.forEach(latest::add);
        }

        /**
         * Add measurements made in an earlier session.
         *
         * @param n the measurements, as {@link #store} gave them
         */
        void restore(JsonNode n) {
            int c = n.path("count").asInt(); // NOI18N
            if (c <= 0) {
                return;
            }
            count += c;
            sum += n.path("sum").asDouble(); // NOI18N
            sumSquares += n.path("sumSquares").asDouble(); // NOI18N
            // they were made before this session's: put them first
            List<Double> earlier = new ArrayList<>();
            for (JsonNode v : n.path("recent")) { // NOI18N
                if (v.isNumber() && Double.isFinite(v.asDouble())) {
                    earlier.add(v.asDouble());
                }
            }
            for (int i = earlier.size() - 1; i >= 0 && recent.size() < BOUNDARY_KEPT; i--) {
                recent.addFirst(earlier.get(i));
            }
        }

        /**
         * @return the Block left, whose going empty is timed
         */
        @Nonnull
        public Block getBehind() {
            return behind;
        }

        /**
         * @return the Block it was left for, whose going occupied is timed
         */
        @Nonnull
        public Block getAhead() {
            return ahead;
        }

        /**
         * @return how many times it was measured
         */
        public int getCount() {
            return count;
        }

        /**
         * @return the delay, in seconds: the middle one of the latest
         *         {@link #BOUNDARY_KEPT} measurements, with the debounce the
         *         Block's Sensor has now; positive where the
         *         Block behind is known empty later than the passing
         *         explains. Of measurements kept by a version before 5.19.4,
         *         of which only sums were kept, their average.
         */
        public double getEmptyDelay() {
            if (!recent.isEmpty()) {
                return ownDelay() + emptyDebounceSeconds(behind);
            }
            return count == 0 ? 0 : sum / count;
        }

        /** The middle one of the latest measurements, without the Sensor's debounce; NaN if none is kept. */
        double ownDelay() {
            return median(new ArrayList<>(recent));
        }

        /**
         * @return how much the delay varies, in seconds, unmoved by a few
         *         measurements far from the rest; 0 with fewer than two
         *         measurements
         */
        public double getSpread() {
            if (!recent.isEmpty()) {
                return robustSpread(new ArrayList<>(recent));
            }
            return spread(count, sum, sumSquares);
        }

        /**
         * @return true if the delay can be relied on: at least
         *         {@link #BOUNDARY_MIN} of its latest measurements are
         *         kept, and they agree to within
         *         {@link #FIT_SCATTER_SECONDS}
         * @since 5.19.4
         */
        public boolean isConsistent() {
            return recent.size() >= BOUNDARY_MIN && getSpread() <= FIT_SCATTER_SECONDS;
        }
    }

    /**
     * A train's crossings compared with its speed profile, as predictions:
     * how much longer each crossing took than the profile gives, as a
     * fraction of the time it gives.
     *
     * @since 5.19.2
     */
    public static final class Arrivals {

        private final TrainRecord record;
        private int count = 0;
        private final ArrayDeque<Double> recent = new ArrayDeque<>(); // the latest crossings' lateness
        private final ArrayDeque<Block> recentBlocks = new ArrayDeque<>(); // and the Blocks they were of
        private final Map<Block, double[]> byBlock = new LinkedHashMap<>(); // how many, and their lateness summed

        Arrivals(TrainRecord record) {
            this.record = record;
        }

        /**
         * One crossing.
         *
         * @param crossed   the Block crossed
         * @param predicted the time the profile gives, in seconds
         * @param actual    the time it took, in seconds
         */
        void add(@Nonnull Block crossed, double predicted, double actual) {
            double late = actual / predicted - 1;
            double[] block = byBlock.computeIfAbsent(crossed, b -> new double[2]);
            block[0]++;
            block[1] += late;
            count++;
            recent.addLast(late);
            recentBlocks.addLast(crossed);
            while (recent.size() > ARRIVALS_KEPT) {
                recent.removeFirst();
                recentBlocks.removeFirst();
            }
        }

        /**
         * @return the train's record
         */
        @Nonnull
        public TrainRecord getRecord() {
            return record;
        }

        /**
         * @return how many crossings were compared
         */
        public int getCount() {
            return count;
        }

        /**
         * @return how many different Blocks its latest
         *         {@link #ARRIVALS_KEPT} crossings were of
         * @since 5.19.4
         */
        public int getRecentBlocks() {
            return new HashSet<>(recentBlocks).size();
        }

        /**
         * How late the train arrives: the median of its latest
         * {@link #ARRIVALS_KEPT} crossings, so that a crossing a stall or a
         * slipping loco made late doesn't move it, and a train that now runs
         * differently is soon learned again.
         *
         * @return how late, as a fraction of the time predicted: 0.1 for 10%
         *         later, -0.1 for 10% earlier; 0 if none
         */
        public double getLate() {
            return count == 0 ? 0 : median(new ArrayList<>(recent));
        }

        /**
         * @return the Blocks crossed, in the order first crossed; a copy
         * @since 5.19.3
         */
        @Nonnull
        public List<Block> getBlocks() {
            return new ArrayList<>(byBlock.keySet());
        }

        /**
         * @param block a Block
         * @return how many of the crossings compared were of that Block
         * @since 5.19.3
         */
        public int getCount(@Nonnull Block block) {
            double[] b = byBlock.get(block);
            return b == null ? 0 : (int) b[0];
        }

        /**
         * @param block a Block
         * @return how late the train arrived on average after crossing that
         *         Block, as a fraction of the time predicted; 0 if it hasn't
         *         crossed it
         * @since 5.19.3
         */
        public double getLate(@Nonnull Block block) {
            double[] b = byBlock.get(block);
            return b == null ? 0 : b[1] / b[0];
        }

        /**
         * How much the lateness of the latest {@link #ARRIVALS_KEPT}
         * crossings varies, unmoved by a few far off the rest (see
         * {@link #getLate()}): their median absolute deviation, scaled to a
         * standard deviation. A crossing far off the rest, as a stall or a
         * slipping loco makes one, doesn't count in it.
         *
         * @return the spread as a fraction; 0 with fewer than two crossings.
         *         A train whose arrivals vary widely is one whose speed model
         *         can't be trusted far between fixes
         */
        public double getSpread() {
            return robustSpread(new ArrayList<>(recent));
        }

        /**
         * How late the train is taken to arrive now. This is
         * {@link #getLate()}, unless the median of its latest
         * {@link #ARRIVALS_LATEST} crossings is earlier than that by more
         * than a median of so few crossings may be out (as
         * {@link #getLateError()}, for the Blocks they were of), when it is
         * earlier too, by the part of the difference that error can't
         * account for. So a train that starts to run faster is taken to
         * within a few crossings, while one that starts to run slower is
         * only as most of its latest {@link #ARRIVALS_KEPT} crossings come
         * to say so. A crossing or two made late is what a stall looks like,
         * and a train taken to be slower than it is runs past where it is to
         * stop; one taken to be faster stops short.
         *
         * @return how late, as a fraction of the time predicted, as
         *         {@link #getLate()} gives it
         * @since 5.19.4
         */
        public double getLateNow() {
            double late = getLate();
            if (recent.size() <= ARRIVALS_LATEST) {
                return late;
            }
            List<Double> all = new ArrayList<>(recent);
            double latest = median(all.subList(all.size() - ARRIVALS_LATEST, all.size()));
            if (latest >= late) {
                return late;
            }
            List<Block> blocks = new ArrayList<>(recentBlocks);
            double earlier = late - latest;
            double error = medianError(blocks.subList(blocks.size() - ARRIVALS_LATEST, blocks.size()));
            return late - earlier * sure(earlier, error);
        }

        /**
         * How far {@link #getLate()} may be from how late the train really
         * runs: the standard error of a median, from {@link #getSpread()} and
         * how many Blocks the latest crossings were of. It is the Blocks that
         * count and not the crossings: crossings of one Block share whatever
         * is wrong with it, its length or its detector's delay.
         *
         * @return the error as a fraction; 0 with fewer than two crossings
         * @since 5.19.4
         */
        public double getLateError() {
            return medianError(recentBlocks);
        }

        private double medianError(Collection<Block> crossed) {
            int blocks = new HashSet<>(crossed).size();
            return blocks == 0 ? 0 : MEDIAN_TO_MEAN_ERROR * getSpread() / Math.sqrt(blocks);
        }
    }

    /**
     * How much of a measured difference to go by, given how far out the
     * measurement may be. A difference no bigger than its error is no
     * difference, and none of it is used; of a bigger one, the part its
     * error could account for is left out: three quarters of one twice its
     * error is used, and nearly all of one many times it. Used in place of a
     * limit that a measurement either passes or fails, which makes a figure
     * near the limit come and go from one crossing to the next.
     *
     * @param difference the difference measured
     * @param error      its standard error
     * @return the share of the difference to use, 0 to 1: 1 less the square
     *         of the error over the difference
     */
    static double sure(double difference, double error) {
        double d = difference * difference;
        double e = error * error;
        return d > e ? 1 - e / d : 0;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainTrackingMeasurements.class);
}
