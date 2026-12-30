package jmri.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockHolders;
import jmri.ConsistManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.LocoAddress;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.display.layoutEditor.LayoutCrossings;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.trainrecord.RosterMomentum;
import jmri.jmrit.trainrecord.TrainExtent;
import jmri.jmrit.trainrecord.TrainPositionEstimate;
import jmri.jmrit.trainrecord.TrainPositionEstimator;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.util.ThreadingUtil;

/**
 * Manual trains hold track as they go: a train no one runs automatically
 * holds the Blocks it is in and, on the move, the Block ahead of it, if no
 * one else holds that Block, and is stopped before track another holds.
 * <p>
 * A <em>manual train</em> is a train record that is placed, knows which end is
 * its front, and is not kept to reserved Blocks (so Dispatcher isn't running
 * it automatically): a train placed by dropping its loco marker on a Block and
 * driven with a throttle, for example. A train Dispatcher stops running
 * automatically becomes one at once ({@link TrainRecord#PROPERTY_RESERVED_BLOCKS}),
 * before Dispatcher gives any track it needs to another. One it runs again
 * keeps track ahead that isn't reserved for it until it has had time to stop.
 * <ul>
 * <li>It holds every Block it is in, and every Block a part of it that
 * detection can't see may still be in ({@link TrainExtent}): the stock behind
 * a loco that is all its detectors see, for example.</li>
 * <li>On the move, it holds the Block ahead, each Block joined to its leading
 * end by a Path that is set, other than the Block it came from, when no one
 * else holds that track and no other train is in it; both ways where it isn't
 * known which way it is going. A Block it already holds stays held. One held
 * for this same train, as a Section Dispatcher has allocated to it and not
 * released yet, is its own ({@link BlockHolders.Holding#isFor}). Standing, it holds
 * no track but what it is on, so that a train parked in a loop doesn't keep
 * others off the way past it; it takes the Block ahead as its loco is told to
 * move.</li>
 * <li>When the Block ahead is held by another, or track that crosses it on the
 * level is ({@link LayoutCrossings}), the train is refused it, and its locos
 * are limited to speed 0 through {@link ThrottleSpeedLimits}, with the reason,
 * so a throttle JMRI holds can't drive it on. The limit is lifted when the way
 * ahead is free and held for it. So it is before a turnout set against it,
 * where another holds the track it would run out onto, and in a Block it is in
 * that another holds or has come into: it can go back, not on. Until it has
 * been seen to move into a Block, which way its throttle takes it isn't known,
 * so where only one way is another's it can creep ({@link #CREEP}), until none
 * of its Blocks shows it any more: it has then gone where another train was
 * already, and is stopped, but can creep back.</li>
 * <li>A train partly in track another holds, with another's track beyond its
 * other end too, can creep back out of it.</li>
 * <li>A train whose place in its Block is known, from its lead loco's speed
 * profile ({@link TrainPositionEstimator}), is stopped in time rather than at
 * once. On the move it holds ahead, Block after Block, as far as it needs to
 * stop from the speed it is going or has been sent, and half as far again.
 * Where a Block within the distance it would need to stop from full speed is
 * held by another, its locos are limited to the highest speed from which it
 * can still stop {@link #STOP_SHORT_MM} short of that Block, allowing for
 * its decoder's momentum ({@link Braking}), and to 0 once it must stop to do
 * so: it is brought to a stand close to that Block, not wherever it was
 * when it was refused, and held there until the Block is free.</li>
 * <li>A train whose place isn't known may be anywhere in its Block. It is taken
 * to be at the far end, and is limited to the speed from which it can stop in
 * the free Blocks beyond, so that it isn't still going fast when it comes into
 * the last of them and is stopped.</li>
 * <li>The turnouts on its way are held as they lie, so that none is changed
 * under it, or ahead of it once it can no longer stop short of it
 * ({@link ManualTrainTurnouts}).</li>
 * <li>A Block is let go of once the train is no longer in it and it is not
 * ahead, and the other systems are told, through
 * {@link BlockHolders#released(Iterable)}.</li>
 * </ul>
 * Its holdings are {@link jmri.BlockHolders.Kind#MANUAL_TRAIN} holdings,
 * which Dispatcher, Warrants and Entry/Exit keep off.
 * <p>
 * Off unless chosen: {@link TrainTrackingPreferences#isManualTrainsHoldTrack()}.
 * Everything here runs on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class ManualTrainHolds implements BlockHolders.Source, InstanceManagerAutoDefault {

    /**
     * How often each manual train's holdings are looked at again, for
     * turnouts changed ahead of it and track let go of, in milliseconds.
     */
    static final int RECHECK_INTERVAL = 500;
    /**
     * How often they are looked at while a train is closing on track it is
     * refused, in milliseconds.
     */
    static final int CLOSING_INTERVAL = 100;
    /**
     * How long a train is taken to run on before a stop takes hold: the time
     * between looks while it is closing, and its command on the way, in
     * seconds.
     */
    static final double REACTION_SECONDS = 0.3;
    /** How far short of track it is refused a train is brought to a stand, in millimetres. */
    static final double STOP_SHORT_MM = 40.0;
    /**
     * How far ahead a train on the move holds: this many times the distance
     * it needs to stop, and {@link #HOLD_SECONDS} at its speed.
     */
    static final double HOLD_FACTOR = 1.5;
    /** See {@link #HOLD_FACTOR}. */
    static final double HOLD_SECONDS = 1.0;
    /**
     * A Block held ahead is kept while it is within this many times the
     * distance a train holds ahead, so that track isn't let go of and taken
     * again as its speed varies.
     */
    static final double KEEP_FACTOR = 2.0;
    /**
     * How long after it was seen to go into a Block a train JMRI doesn't hear
     * the speed of is taken to be on the move, in seconds: as long as a train
     * at a crawl, 10 mm/s, takes over a Block 1.2 m long.
     */
    static final double UNHEARD_SECONDS = 120.0;
    /**
     * The speed a loco with no speed profile is taken to run at at full
     * speed, in mm/s, where it has to be known how far it needs to stop: about
     * 100 mph in HO.
     */
    static final float ASSUMED_SPEED_MMS = 500.0f;
    /**
     * The speed setting a train is limited to while it isn't known which way
     * its throttle takes it and another holds the track one way.
     */
    static final float CREEP = 0.15f;
    /** A limit this high is no limit. */
    private static final float NO_LIMIT = 1.0f;

    // for a train that has left its Block without being seen to come into another: the way each loco was driven then
    private final Map<TrainRecord, Map<LocoAddress, Boolean>> leftGoing = new HashMap<>();
    // read by other systems on any thread through getHoldings: each value is an unmodifiable copy
    private final Map<TrainRecord, Set<Block>> held = new java.util.concurrent.ConcurrentHashMap<>();
    // the Blocks each manual train is in, or a part of it that can't be seen may be in
    private final Map<TrainRecord, Set<Block>> mayBeIn = new HashMap<>();
    private final Map<TrainRecord, String> refused = new HashMap<>();
    private final Map<TrainRecord, Set<LocoAddress>> limited = new HashMap<>();
    // each loco's decoder momentum, from its roster file
    private final RosterMomentum momenta = new RosterMomentum();
    // the Block each train has had to be stopped for: it is held at 0 until that Block is free
    private final Map<TrainRecord, Block> stoppedFor = new HashMap<>();
    // the trains Dispatcher runs again that still keep track they held when driven by hand, and since when
    private final Map<TrainRecord, Long> takenOver = new HashMap<>();
    // the trains whose holdings couldn't be worked out at the last look, so that it is logged once
    private final Set<TrainRecord> failed = new HashSet<>();
    private final Set<TrainRecord> watched = new HashSet<>();
    private final PropertyChangeListener recordListener = this::recordChanged;
    private final PropertyChangeListener managerListener = e -> update();
    private javax.swing.Timer timer;
    private volatile boolean started = false; // asked on any thread
    private boolean updating = false;
    // true if the last look found a train closing on track it is refused
    private boolean closing = false;
    // the turnouts on each train's way, held as they lie
    private final ManualTrainTurnouts turnouts = new ManualTrainTurnouts();

    /**
     * Start or stop holding track for manual trains.
     *
     * @param on true to start, false to stop and let go of everything held
     */
    public void setActive(boolean on) {
        ThreadingUtil.runOnLayout(() -> {
            if (on) {
                start();
            } else {
                stop();
            }
        });
    }

    public boolean isActive() {
        return started;
    }

    private void start() {
        if (started) {
            return;
        }
        started = true;
        InstanceManager.getDefault(BlockHolders.class).addSource(this);
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (trm != null) {
            trm.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        }
        timer = new javax.swing.Timer(RECHECK_INTERVAL, e -> update());
        timer.setRepeats(true);
        timer.start();
        update();
    }

    private void stop() {
        if (!started) {
            return;
        }
        started = false;
        if (timer != null) {
            timer.stop();
            timer = null;
        }
        InstanceManager.getDefault(BlockHolders.class).removeSource(this);
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (trm != null) {
            trm.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        }
        for (TrainRecord r : watched) {
            r.removePropertyChangeListener(recordListener);
        }
        watched.clear();
        List<Block> letGo = new ArrayList<>();
        for (Set<Block> blocks : held.values()) {
            letGo.addAll(blocks);
        }
        Set<TrainRecord> trains = new HashSet<>(held.keySet());
        trains.addAll(limited.keySet());
        held.clear();
        trains.forEach(this::forget);
        if (!letGo.isEmpty()) {
            InstanceManager.getDefault(BlockHolders.class).released(letGo);
        }
    }

    private void recordChanged(PropertyChangeEvent e) {
        ThreadingUtil.runOnLayoutEventually(this::update);
    }

    /** @return true if the last look found a train closing on track it is refused, so that the next is sooner */
    boolean isClosing() {
        return closing;
    }

    /**
     * Look at every train's holdings again. Called when a record changes, on a
     * timer, and when another system lets go of track.
     */
    void update() {
        if (!started || updating) {
            return;
        }
        updating = true;
        List<Block> letGo = new ArrayList<>();
        try {
            TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
            List<TrainRecord> records = trm == null ? List.of() : trm.getRecords();
            for (TrainRecord r : records) {
                if (watched.add(r)) {
                    r.addPropertyChangeListener(recordListener);
                }
            }
            watched.removeIf(r -> {
                if (records.contains(r)) {
                    return false;
                }
                r.removePropertyChangeListener(recordListener);
                return true;
            });
            for (TrainRecord r : new ArrayList<>(held.keySet())) {
                if (!records.contains(r)) {
                    letGo.addAll(held.remove(r));
                    forget(r);
                }
            }
            closing = false;
            for (TrainRecord r : records) {
                letGo.addAll(lookAt(r));
            }
            int interval = closing ? CLOSING_INTERVAL : RECHECK_INTERVAL;
            if (timer != null && timer.getDelay() != interval) {
                timer.setInitialDelay(interval);
                timer.setDelay(interval);
                timer.restart();
            }
        } finally {
            updating = false;
        }
        if (!letGo.isEmpty()) {
            InstanceManager.getDefault(BlockHolders.class).released(letGo);
        }
    }

    /**
     * Look at one train's holdings again. Should working out where it may be
     * fail, that is logged once, and the other trains are looked after as
     * ever. The train itself is then treated as one whose place isn't known:
     * it keeps all the track it holds, takes the Block ahead if no one else
     * holds it, and is stopped at once before track another holds.
     *
     * @return the Blocks the train has let go of
     */
    private List<Block> lookAt(TrainRecord r) {
        try {
            List<Block> letGo = update(r, true);
            failed.remove(r);
            return letGo;
        } catch (RuntimeException ex) {
            sayFailed(r, ex);
        }
        try {
            return update(r, false);
        } catch (RuntimeException ex) {
            log.debug("Manual train {} left as it was at the last look", r.getName(), ex);
            return List.of();
        }
    }

    private void sayFailed(TrainRecord r, RuntimeException ex) {
        if (failed.add(r)) {
            log.error("Manual train {}: where it may be could not be worked out. It keeps the track it holds"
                    + " until it can be, and is stopped at once before track another holds.", r.getName(), ex);
        }
    }

    /**
     * Let go of everything but its Blocks that is kept for a train.
     */
    private void forget(TrainRecord r) {
        mayBeIn.remove(r);
        refused.remove(r);
        stoppedFor.remove(r);
        failed.remove(r);
        takenOver.remove(r);
        leftGoing.remove(r);
        try {
            turnouts.release(r);
            setLimited(r, null);
        } catch (RuntimeException ex) {
            log.error("Manual train {}: its limit or its turnouts could not be let go of", r.getName(), ex);
        }
    }

    /**
     * @param full true to work out where its unseen stock may be and its place
     *             in its Block; false for a train where that has failed
     * @return the Blocks this train has let go of
     */
    private List<Block> update(TrainRecord r, boolean full) {
        Set<Block> before = held.getOrDefault(r, Set.of());
        Set<Block> now = new LinkedHashSet<>();
        String frontRefusal = null;
        String rearRefusal = null;
        float frontLimit = 0.0f;
        float rearLimit = 0.0f;
        Ahead ahead = null;
        if (isManual(r)) {
            takenOver.remove(r);
            Sides sides = sides(r, full ? TrainExtent.of(r) : List.of());
            mayBeIn.put(r, sides.in);
            now.addAll(sides.in);
            if (!full) {
                now.addAll(before); // a part of it may still be in any of these
            }
            // on the move it holds the way it is going, or both ways where that isn't known; standing, neither, but
            // it is held back either way where another has the track, so that it isn't started into it
            long nanos = System.nanoTime();
            boolean going = isOnTheMove(r, nanos) || mayBeOnTheMove(r, nanos);
            Boolean frontFirst = goingFrontFirst(r, nanos);
            boolean front = going && !Boolean.FALSE.equals(frontFirst);
            boolean rear = going && !Boolean.TRUE.equals(frontFirst);
            frontRefusal = take(r, sides.front, front, before, now);
            rearRefusal = take(r, sides.rear, rear, before, now);
            // where its place in its Block is known: stopped in time, not at once
            ahead = full ? lookAhead(r, sides, before, now) : null;
            if (ahead != null && ahead.end == TrainRecord.End.FRONT) {
                frontRefusal = ahead.reason;
                frontLimit = ahead.limit;
            } else if (frontRefusal == null) {
                frontRefusal = take(r, sides.frontNotSet, front, before, now);
            }
            if (ahead != null && ahead.end == TrainRecord.End.REAR) {
                rearRefusal = ahead.reason;
                rearLimit = ahead.limit;
            } else if (rearRefusal == null) {
                rearRefusal = take(r, sides.rearNotSet, rear, before, now);
            }
            if (full && ahead == null) {
                // where it isn't: kept to a speed it can stop from in the free Blocks beyond its own, either way
                Ahead a = frontRefusal != null ? null
                        : lookAheadUnplaced(r, TrainRecord.End.FRONT, sides, front, nanos, before, now);
                if (a != null) {
                    frontRefusal = a.reason;
                    frontLimit = a.limit;
                }
                a = rearRefusal != null ? null
                        : lookAheadUnplaced(r, TrainRecord.End.REAR, sides, rear, nanos, before, now);
                if (a != null) {
                    rearRefusal = a.reason;
                    rearLimit = a.limit;
                }
            }
            // another's track it is in already: it has run on into it, or the other has, or it was put there; or
            // stock it pushes, that its detectors can't see, may be
            String inAtFront = inAnothers(r, sides, TrainRecord.End.FRONT);
            if (inAtFront != null) {
                frontRefusal = inAtFront;
                frontLimit = 0.0f;
            }
            String inAtRear = inAnothers(r, sides, TrainRecord.End.REAR);
            if (inAtRear != null) {
                rearRefusal = inAtRear;
                rearLimit = 0.0f;
            }
            boolean stopped = (frontRefusal != null && !(frontLimit > 0.0f)) || (rearRefusal != null && !(rearLimit > 0.0f));
            boolean leftUnseen = stopped && r.getLeadingEnd() == null && hasLeftItsBlocks(r);
            if (leftUnseen) {
                leftGoing.computeIfAbsent(r, ManualTrainHolds::drivenWays);
            } else {
                leftGoing.remove(r);
            }
            if (stopped && r.getLeadingEnd() == null && hasAWayOut(r, sides)) {
                // not seen to move yet, so which way its throttle takes it isn't known: it can creep, to show which
                String reason = Bundle.getMessage("ManualTrainWayNotKnown",
                        frontRefusal != null ? frontRefusal : rearRefusal);
                frontRefusal = reason;
                rearRefusal = reason;
                // seen to come into no Block as it leaves its own: into the one another train is in already
                float limit = leftUnseen ? 0.0f : CREEP;
                frontLimit = limit;
                rearLimit = limit;
            } else if (inAtFront != null && inAtRear == null && stoppedByTrackBeyond(ahead, TrainRecord.End.REAR,
                    rearRefusal, rearLimit) && noneOccupied(sides.rear, sides.rearNotSet)) {
                rearLimit = CREEP; // back out of it, into its own Block behind
            } else if (inAtRear != null && inAtFront == null && stoppedByTrackBeyond(ahead, TrainRecord.End.FRONT,
                    frontRefusal, frontLimit) && noneOccupied(sides.front, sides.frontNotSet)) {
                frontLimit = CREEP;
            }
            if (ahead != null && ahead.closing) {
                closing = true;
            }
            if (full) {
                turnouts.update(r, new LinkedHashSet<>(r.getBlocks()), sides.in, isOnTheMove(r, nanos),
                        ahead == null ? null : ahead.reach, now);
            }
        } else {
            mayBeIn.remove(r);
            leftGoing.remove(r);
            turnouts.release(r);
            now.addAll(keptWhenTakenOver(r, before));
        }
        if (ahead == null) {
            stoppedFor.remove(r);
        }
        if (now.isEmpty()) {
            held.remove(r);
        } else {
            held.put(r, java.util.Collections.unmodifiableSet(now));
        }
        String refusal = frontRefusal != null ? frontRefusal : rearRefusal;
        if (refusal == null) {
            refused.remove(r);
        } else if (!refusal.equals(refused.put(r, refusal))) {
            log.info("Manual train {}: {}", r.getName(), refusal);
        }
        setLimited(r, frontLimit, frontRefusal, rearLimit, rearRefusal);
        List<Block> letGo = new ArrayList<>();
        for (Block b : before) {
            if (!now.contains(b)) {
                letGo.add(b);
            }
        }
        return letGo;
    }

    /**
     * What a train keeps once it isn't a manual train any more, as Dispatcher
     * runs it again: if it was on the move it may run on into Blocks it held
     * that aren't reserved for it, though Dispatcher stops it, so it keeps
     * them until it has stopped, or has had the time to. After that, what
     * Dispatcher reserves for it is all it has, as for any other train
     * Dispatcher runs.
     *
     * @param before the Blocks it held before
     * @return the Blocks it keeps
     */
    private Set<Block> keptWhenTakenOver(TrainRecord r, Set<Block> before) {
        Set<Block> keep = new LinkedHashSet<>(before);
        keep.removeIf(b -> isReservedFor(r, b));
        long nanos = System.nanoTime();
        if (!keep.isEmpty() && !r.isDisposed() && r.isPlaced() && isOnTheMove(r, nanos)
                && (nanos - takenOver.computeIfAbsent(r, x -> nanos)) / 1.0e9
                        < decelerationSeconds(r) + HOLD_SECONDS) {
            return keep;
        }
        takenOver.remove(r);
        return Set.of();
    }

    /**
     * Take the Blocks beyond one end of a train that no one else holds, and
     * say why it is refused that way, if it is. One it holds already stays its
     * own, unless another train has got into it.
     *
     * @param hold   true to hold those Blocks for it: the way it is going
     * @param before the Blocks it held before
     * @param now    the Blocks it holds now, added to
     * @return why it is refused that way, or null if it isn't
     */
    @CheckForNull
    private String take(TrainRecord r, Set<Block> beyond, boolean hold, Set<Block> before, Set<Block> now) {
        String refusal = null;
        for (Block b : beyond) {
            BlockHolders.Holding other = before.contains(b) ? trainIn(r, b) : anothers(r, b);
            if (other == null) {
                if (hold) {
                    now.add(b);
                }
            } else if (refusal == null) {
                refusal = Bundle.getMessage("ManualTrainRefused", b.getDisplayName(), other.getDescription());
            }
        }
        return refusal;
    }

    /**
     * Why a train is held back at one end because a Block it is in at that end
     * is another's: it has run on into it, or another train has. It can be
     * driven out the other way. For a train wholly in one Block, that is the
     * end the other train came in at, if it came in later; otherwise the end
     * of this one that went in first; and either way where that isn't known.
     *
     * @param end the end
     * @return the reason, or null if it isn't held back there for that
     */
    @CheckForNull
    private String inAnothers(TrainRecord r, Sides sides, TrainRecord.End end) {
        boolean front = end == TrainRecord.End.FRONT;
        List<Block> blocks = r.getBlocks();
        Block atEnd = blocks.get(front ? 0 : blocks.size() - 1);
        Set<Block> all = new LinkedHashSet<>(List.of(atEnd));
        all.addAll(front ? sides.mayBeInAtFront : sides.mayBeInAtRear);
        for (Block b : all) {
            BlockHolders.Holding other = anothers(r, b);
            if (other != null && (blocks.size() > 1 || b != atEnd || isTowards(r, sides, end, other))) {
                return Bundle.getMessage("ManualTrainRefused", b.getDisplayName(), other.getDescription());
            }
        }
        return null;
    }

    /**
     * Whether what holds the one Block a train is in, too, is towards an end
     * of the train, as far as is known.
     */
    private static boolean isTowards(TrainRecord r, Sides sides, TrainRecord.End end, BlockHolders.Holding other) {
        boolean front = end == TrainRecord.End.FRONT;
        Block in = r.getBlocks().get(0);
        TrainRecord.TrailEntry mine = entryInto(r, in);
        TrainRecord.TrailEntry its = other.getHolder() instanceof TrainRecord
                ? entryInto((TrainRecord) other.getHolder(), in) : null;
        if (mine != null && its != null && its.getTimeNanos() - mine.getTimeNanos() > 0) {
            boolean atFront = sides.front.contains(its.getFrom()) || sides.frontNotSet.contains(its.getFrom());
            boolean atRear = sides.rear.contains(its.getFrom()) || sides.rearNotSet.contains(its.getFrom());
            if (atFront != atRear) {
                return atFront == front;
            }
        }
        return mine == null || mine.getEnd() == null || (mine.getEnd() == TrainRecord.End.FRONT) == front;
    }

    /**
     * @return true if the detectors of all the Blocks a train is in show them
     *         empty
     */
    private static boolean hasLeftItsBlocks(TrainRecord r) {
        List<Block> blocks = r.getBlocks();
        return !blocks.isEmpty() && blocks.stream().allMatch(b -> b.getState() == Block.UNOCCUPIED);
    }

    /**
     * Whether a train is stopped at an end only because the Block beyond it is
     * another's, with nothing known of how far off that is. A train partly in
     * another's track can still draw back out of that: it is in the Block
     * beyond only once that shows it.
     */
    private static boolean stoppedByTrackBeyond(@CheckForNull Ahead ahead, TrainRecord.End end,
            @CheckForNull String refusal, float limit) {
        return refusal != null && !(limit > 0.0f) && (ahead == null || ahead.end != end);
    }

    private static boolean noneOccupied(Set<Block> some, Set<Block> others) {
        return java.util.stream.Stream.concat(some.stream(), others.stream())
                .noneMatch(b -> b.getState() == Block.OCCUPIED);
    }

    /** @return the throttle direction each of a train's locos was last driven in, for those that were */
    private static Map<LocoAddress, Boolean> drivenWays(TrainRecord r) {
        Map<LocoAddress, Boolean> ways = new HashMap<>();
        for (LocoAddress a : r.getLocoAddresses()) {
            for (TrainRecord.SpeedCommand c : r.getCommands(a)) {
                if (c.isRelease()) {
                    ways.remove(a);
                } else if (c.getSpeedSetting() > 0.0f) {
                    ways.put(a, c.isForward());
                }
            }
        }
        return ways;
    }

    /** @return true if a Block beyond either end of a train is neither held by another nor has a train in it */
    private boolean hasAWayOut(TrainRecord r, Sides sides) {
        for (Set<Block> beyond : List.of(sides.front, sides.frontNotSet, sides.rear, sides.rearNotSet)) {
            for (Block b : beyond) {
                if (anothers(r, b) == null) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Limit each of the train's locos going the way that is refused, to 0 or
     * to the speed it can still stop from, and leave it free going the other,
     * so that it can be driven back away. Until the train has been seen to
     * move into a Block, which way a loco takes it isn't known, so a loco is
     * then limited either way. One that has left its Block without being seen
     * to come into another can creep back the way it came.
     *
     * @param frontLimit  the highest speed setting going front first
     * @param frontReason why it is limited going front first, or null if it
     *                    isn't
     * @param rearLimit   the highest speed setting going rear first
     * @param rearReason  why it is limited going rear first, or null if it
     *                    isn't
     */
    private void setLimited(TrainRecord r, float frontLimit, @CheckForNull String frontReason, float rearLimit,
            @CheckForNull String rearReason) {
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        Set<LocoAddress> was = limited.getOrDefault(r, Set.of());
        Set<LocoAddress> now = new LinkedHashSet<>();
        boolean front = frontReason != null && frontLimit < NO_LIMIT;
        boolean rear = rearReason != null && rearLimit < NO_LIMIT;
        if ((front || rear) && !r.isDisposed()) {
            for (LocoAddress a : drivenBy(r)) {
                Boolean frontWay = frontDirection(r, a);
                Boolean left = leftGoing.getOrDefault(r, Map.of()).get(a);
                now.add(a);
                if (left != null) {
                    limitEachWay(limits, r, a, left, 0.0f, front ? frontReason : rearReason, CREEP);
                } else if (frontWay == null) {
                    float limit = front && rear ? Math.min(frontLimit, rearLimit) : front ? frontLimit : rearLimit;
                    limits.setLimit(r, a, limit, front ? frontReason : rearReason, null);
                    limits.clearLimit(otherWay(r), a);
                } else {
                    if (rear) {
                        limits.setLimit(otherWay(r), a, rearLimit, rearReason, !frontWay);
                    }
                    if (front) {
                        limits.setLimit(r, a, frontLimit, frontReason, frontWay);
                    } else {
                        limits.clearLimit(r, a);
                    }
                    if (!rear) {
                        limits.clearLimit(otherWay(r), a);
                    }
                }
            }
        }
        for (LocoAddress a : was) {
            if (!now.contains(a)) {
                limits.clearLimit(r, a);
                limits.clearLimit(otherWay(r), a);
            }
        }
        if (now.isEmpty()) {
            limited.remove(r);
        } else {
            limited.put(r, now);
        }
    }

    private static void limitEachWay(ThrottleSpeedLimits limits, TrainRecord r, LocoAddress a, boolean way, float limit,
            String reason, float otherLimit) {
        limits.setLimit(otherWay(r), a, otherLimit, reason, !way);
        limits.setLimit(r, a, limit, reason, way);
    }

    /** @return what holds a train's limit going the other way, where it has one each way */
    private static Object otherWay(TrainRecord r) {
        return List.of(r, "other way"); // NOI18N
    }

    private void setLimited(TrainRecord r, @CheckForNull String reason) {
        setLimited(r, 0.0f, reason, 0.0f, reason);
    }

    /**
     * The addresses a throttle may drive a train by: each of its locos' own,
     * and that of each consist one of them is in. Train tracking doesn't hear
     * which way a consist is driven by its own address, so it is limited
     * either way.
     */
    private static Set<LocoAddress> drivenBy(TrainRecord r) {
        Set<LocoAddress> addresses = new LinkedHashSet<>(r.getLocoAddresses());
        if (InstanceManager.containsDefault(ConsistManager.class)) {
            ConsistManager consists = InstanceManager.getDefault(ConsistManager.class);
            for (LocoAddress consist : consists.getConsistList()) {
                for (LocoAddress loco : r.getLocoAddresses()) {
                    if (loco instanceof DccLocoAddress
                            && consists.getConsist(consist).contains((DccLocoAddress) loco)) {
                        addresses.add(consist);
                    }
                }
            }
        }
        return addresses;
    }

    /** What lies ahead of a train: how fast it may go, and why. */
    private static final class Ahead {

        /** The end of the train that leads. */
        final TrainRecord.End end;
        /** The highest speed setting it may go at that way; {@link #NO_LIMIT} if it needn't be held back. */
        final float limit;
        /** Why it is held back, or null if no Block it could need to stop for is refused it. */
        final String reason;
        /** True if it is on the move and near where it must slow. */
        final boolean closing;
        /** What it can't stop short of, for the turnouts there; null if its place isn't known. */
        final ManualTrainTurnouts.Reach reach;

        Ahead(TrainRecord.End end, float limit, @CheckForNull String reason, boolean closing,
                @CheckForNull ManualTrainTurnouts.Reach reach) {
            this.end = end;
            this.limit = limit;
            this.reason = reason;
            this.closing = closing;
            this.reach = reach;
        }
    }

    /** A Block on the way ahead of a train: how far its leading end has to go to reach it. */
    private static final class Step {

        final Block block;
        final Block from;
        final double toIt;
        /** False if the road isn't set to it: nothing beyond it is held. */
        final boolean set;

        Step(Block block, Block from, double toIt, boolean set) {
            this.block = block;
            this.from = from;
            this.toIt = toIt;
            this.set = set;
        }
    }

    /**
     * Look ahead of a train whose place in its Block is known. On the move,
     * hold the Blocks ahead that no one else holds as far as it needs to stop
     * ({@link #HOLD_FACTOR}). Find the nearest Block another holds within the
     * distance it would need to stop from full speed, and how fast it may go
     * to stop short of that.
     *
     * @param sides  where it is, and the Blocks beyond each end
     * @param before the Blocks it held before
     * @param now    the Blocks it holds now, added to
     * @return what lies ahead; null if its place isn't known (it has no speed
     *         profile, hasn't been seen to enter the Block it leads in, has
     *         turned back since, or leads with stock that can't be seen) or
     *         the length of that Block isn't, when it is stopped at once
     *         before track it is refused
     */
    @CheckForNull
    private Ahead lookAhead(TrainRecord r, Sides sides, Set<Block> before, Set<Block> now) {
        jmri.BasicRosterEntry first = r.getFirstRosterEntry();
        LocoAddress lead = first instanceof RosterEntry ? first.getDccLocoAddress() : null;
        RosterSpeedProfile profile = lead == null ? null : ((RosterEntry) first).getSpeedProfile();
        // the way its loco is driven: as it was last sent a speed
        TrainRecord.SpeedCommand driven = null;
        if (profile != null) {
            for (TrainRecord.SpeedCommand c : r.getCommands(lead)) {
                if (!c.isRelease() && c.getSpeedSetting() > 0.0f) {
                    driven = c;
                }
            }
        }
        if (profile == null || driven == null) {
            return null;
        }
        TrainPositionEstimator.Momentum momentum = momenta.of(first);
        TrainPositionEstimate est = TrainPositionEstimator.estimate(r, momentum, System.nanoTime());
        if (est == null) {
            return null;
        }
        boolean frontLeads = est.getEnd() == TrainRecord.End.FRONT;
        List<Block> blocks = r.getBlocks();
        Block in = frontLeads ? blocks.get(0) : blocks.get(blocks.size() - 1);
        Block from = cameFrom(r, in);
        if (est.getBlock() != in || from == null || !(in.getLengthMm() > 0.0f)
                || !(frontLeads ? sides.mayBeInAtFront : sides.mayBeInAtRear).isEmpty()) {
            return null;
        }
        Braking braking = new Braking(profile::getSpeed, driven.isForward(), TrainPositionEstimator.speedRatio(
                InstanceManager.getDefault(TrainTrackingMeasurements.class).getArrivals(r)), momentum);
        if (!(braking.speed(1.0) > 0.0)) {
            return null; // no speeds that way in its profile
        }
        TrainRecord.SpeedCommand last = r.getLastCommand(lead);
        double sent = last == null || last.isRelease() ? 0.0 : Math.max(0.0, Math.min(1.0, last.getSpeedSetting()));
        // the speed it is going, as its decoder's momentum has it: of the estimate's two speeds, the one that
        // isn't the speed its loco is sent, which it is still on its way to
        double sentSpeed = braking.speed(sent);
        double speed = Math.abs(est.getMaxSpeed() - sentSpeed) <= Math.abs(est.getMinSpeed() - sentSpeed)
                ? est.getMinSpeed() : est.getMaxSpeed();
        double settingNow = braking.setting(speed);
        double need = braking.from(settingNow);
        // the speed it is heading for: what its loco is sent, if that is more than it is going
        double heading = Math.max(settingNow, sent);
        double reach = heading > 0.0
                ? braking.from(heading) * HOLD_FACTOR + braking.speed(heading) * HOLD_SECONDS + STOP_SHORT_MM : 0.0;
        // the turnouts it can't stop short of, should one be changed just after this look
        ManualTrainTurnouts.Reach cannotStopShortOf = new ManualTrainTurnouts.Reach(in, from, est.getMaxMm(),
                braking.from(heading) + braking.speed(heading) * HOLD_SECONDS + STOP_SHORT_MM);
        // looked at: as far as it would need to stop from full speed, and as far as it holds or keeps
        double sight = Math.max(braking.from(1.0) + STOP_SHORT_MM, reach * KEEP_FACTOR);
        java.util.ArrayDeque<Step> way = new java.util.ArrayDeque<>();
        for (Block b : frontLeads ? sides.front : sides.rear) {
            way.add(new Step(b, in, Math.max(0.0, throughMm(in, from, b) - est.getMaxMm()), true));
        }
        for (Block b : frontLeads ? sides.frontNotSet : sides.rearNotSet) {
            way.add(new Step(b, in, Math.max(0.0, throughMm(in, from, b) - est.getMaxMm()), false));
        }
        Refused nearest = walk(r, way, sides.in, sight, reach, before, now);
        if (nearest == null) {
            stoppedFor.remove(r);
            return new Ahead(est.getEnd(), NO_LIMIT, null, false, cannotStopShortOf);
        }
        Block refusedBlock = nearest.block;
        double room = nearest.toIt - STOP_SHORT_MM;
        float limit;
        if (stoppedFor.get(r) == refusedBlock) {
            limit = 0.0f; // stopped for it already: held until it is free
        } else if (need >= room) {
            limit = 0.0f; // it must stop now to stop short of it
            log.debug("{}: {} mm to {}, {} mm to stop from {} mm/s: stopped", r.getName(), nearest.toIt,
                    refusedBlock.getDisplayName(), need, speed);
        } else {
            limit = braking.settingToStopWithin(room);
        }
        if (limit > 0.0f) {
            stoppedFor.remove(r);
        } else {
            stoppedFor.put(r, refusedBlock);
        }
        if (limit >= NO_LIMIT) {
            return new Ahead(est.getEnd(), NO_LIMIT, null, false, cannotStopShortOf); // nothing near enough to hold it back
        }
        // by the speed it is heading for: one that gathers speed quickly is there before the next look
        boolean near = heading > 0.0
                && room < braking.from(heading) * 2.0 + braking.speed(heading) * 2.0 * RECHECK_INTERVAL / 1000.0;
        return new Ahead(est.getEnd(), limit, nearest.reason(), near, cannotStopShortOf);
    }

    /** The nearest Block on the way ahead of a train that another holds. */
    private static final class Refused {

        final Block block;
        final double toIt;
        final BlockHolders.Holding holding;

        Refused(Block block, double toIt, BlockHolders.Holding holding) {
            this.block = block;
            this.toIt = toIt;
            this.holding = holding;
        }

        String reason() {
            return Bundle.getMessage("ManualTrainRefused", block.getDisplayName(), holding.getDescription());
        }
    }

    /**
     * Go along the way ahead of a train, as the turnouts lie, holding the
     * Blocks no one else holds as far as it is to hold.
     *
     * @param way    the Blocks just beyond its leading end
     * @param in     the Blocks it is in
     * @param sight  how far to look, mm
     * @param reach  how far to hold, mm
     * @param before the Blocks it held before
     * @param now    the Blocks it holds now, added to
     * @return the nearest Block another holds, or null if there is none
     */
    @CheckForNull
    private Refused walk(TrainRecord r, java.util.ArrayDeque<Step> way, Set<Block> in, double sight, double reach,
            Set<Block> before, Set<Block> now) {
        Refused nearest = null;
        List<Step> against = new ArrayList<>(); // those the road isn't set to
        Set<Block> seen = new HashSet<>(in);
        while (!way.isEmpty()) {
            Step step = way.poll();
            if (!seen.add(step.block)) {
                continue;
            }
            if (!now.contains(step.block)) { // not the Block ahead, taken already
                BlockHolders.Holding other = anothers(r, step.block);
                if (other != null) {
                    if (nearest == null || step.toIt < nearest.toIt) {
                        nearest = new Refused(step.block, step.toIt, other);
                    }
                    continue;
                }
                if (step.toIt < reach || (before.contains(step.block) && step.toIt < reach * KEEP_FACTOR)) {
                    now.add(step.block);
                }
            }
            if (!step.set) {
                against.add(step);
                continue;
            }
            for (Block on : joined(step.block, seen)) {
                double through = throughMm(step.block, step.from, on);
                // a Block with no length: how far on the next is isn't known, so it isn't looked at from here
                if (through > 0.0 && step.toIt + through < sight) {
                    way.add(new Step(on, step.block, step.toIt + through, true));
                }
            }
            for (Block on : notSet(step.block, seen)) {
                double through = throughMm(step.block, step.from, on);
                if (leadsOn(step.block, step.from, on) && through > 0.0 && step.toIt + through < sight) {
                    way.add(new Step(on, step.block, step.toIt + through, false));
                }
            }
        }
        for (Step step : against) {
            Refused beyond = beyondNotSet(r, step, in, sight);
            if (beyond != null && (nearest == null || beyond.toIt < nearest.toIt)) {
                nearest = beyond;
            }
        }
        return nearest;
    }

    /**
     * Look on past a Block the road isn't set to. The road may be set at any
     * moment, with the train at the turnout and its throttle open, and what is
     * beyond may then be too near to stop for. So the train is held back for
     * track another holds there, though nothing there is held for it.
     *
     * @param first the Block the road isn't set to
     * @param in    the Blocks the train is in
     * @param sight how far to look, mm
     * @return the nearest Block another holds, or null if there is none
     */
    @CheckForNull
    private Refused beyondNotSet(TrainRecord r, Step first, Set<Block> in, double sight) {
        Refused nearest = null;
        Set<Block> seen = new HashSet<>(in);
        seen.add(first.block);
        java.util.ArrayDeque<Step> way = new java.util.ArrayDeque<>();
        way.add(first);
        while (!way.isEmpty()) {
            Step step = way.poll();
            for (Path p : step.block.getPaths()) {
                Block on = p.getBlock();
                if (on == null || seen.contains(on) || !leadsOn(step.block, step.from, on)) {
                    continue;
                }
                double toIt = step.toIt + throughMm(step.block, step.from, on);
                if (!(toIt > step.toIt) || toIt >= sight) {
                    continue; // too far, or how far isn't known
                }
                seen.add(on);
                BlockHolders.Holding other = anothers(r, on);
                if (other == null) {
                    way.add(new Step(on, step.block, toIt, false));
                } else if (nearest == null || toIt < nearest.toIt) {
                    nearest = new Refused(on, toIt, other);
                }
            }
        }
        return nearest;
    }

    /**
     * Look ahead of one end of a train whose place in its Block isn't known,
     * or that has no speed profile, so that it isn't driven fast into a Block
     * too short to stop in with another's track beyond. It may be anywhere in
     * its Block, so it is taken to be at the far end of it, and a loco with no
     * speed profile to run at up to {@link #ASSUMED_SPEED_MMS}. It is limited
     * to the speed from which it can stop in the free Blocks from there to the
     * nearest another holds; and, going that way, holds as far from there as
     * one whose place is known does.
     *
     * @param end    the end that leads, or would
     * @param hold   true if it is, or may be, going that way
     * @param before the Blocks it held before
     * @param now    the Blocks it holds now, added to
     * @return what lies ahead that it is held back for, or null
     */
    @CheckForNull
    private Ahead lookAheadUnplaced(TrainRecord r, TrainRecord.End end, Sides sides, boolean hold, long nowNanos,
            Set<Block> before, Set<Block> now) {
        jmri.BasicRosterEntry first = r.getFirstRosterEntry();
        if (first == null) {
            return null; // no loco to hold back
        }
        TrainPositionEstimator.Momentum momentum = momenta.of(first);
        TrainRecord.SpeedCommand last = r.getLastCommand();
        boolean forward = last == null || last.isForward();
        RosterSpeedProfile profile = first instanceof RosterEntry ? ((RosterEntry) first).getSpeedProfile() : null;
        Braking braking = new Braking(profile != null && profile.getSpeed(1.0f, forward) > 0.0f ? profile::getSpeed
                : (setting, way) -> setting * ASSUMED_SPEED_MMS, forward, 1.0, momentum);
        double setting = hold ? highestSetting(r, nowNanos) : 0.0;
        double reach = setting <= 0.0 ? 0.0
                : braking.from(setting) * HOLD_FACTOR + braking.speed(setting) * HOLD_SECONDS + STOP_SHORT_MM;
        double sight = Math.max(braking.from(1.0) + STOP_SHORT_MM, reach * KEEP_FACTOR);
        java.util.ArrayDeque<Step> way = new java.util.ArrayDeque<>();
        for (Block b : end == TrainRecord.End.FRONT ? sides.front : sides.rear) {
            for (Path p : b.getPaths()) {
                if (sides.in.contains(p.getBlock()) && p.checkPathSet()) {
                    way.add(new Step(b, p.getBlock(), 0.0, true));
                }
            }
        }
        for (Block b : end == TrainRecord.End.FRONT ? sides.frontNotSet : sides.rearNotSet) {
            for (Path p : b.getPaths()) {
                if (sides.in.contains(p.getBlock())) {
                    way.add(new Step(b, p.getBlock(), 0.0, false));
                }
            }
        }
        Refused nearest = walk(r, way, sides.in, sight, reach, before, now);
        float limit = nearest == null ? NO_LIMIT : braking.settingToStopWithin(nearest.toIt - STOP_SHORT_MM);
        return nearest == null || limit >= NO_LIMIT ? null
                : new Ahead(end, limit, nearest.reason(), false, null);
    }

    /**
     * The highest speed setting any of a train's decoders may still be at, by
     * the commands heard for its locos and how fast each comes down from one
     * to a lower.
     */
    private double highestSetting(TrainRecord r, long nowNanos) {
        double seconds = decelerationSeconds(r);
        double highest = 0.0;
        for (LocoAddress a : r.getLocoAddresses()) {
            TrainRecord.SpeedCommand before = null;
            for (TrainRecord.SpeedCommand c : r.getCommands(a)) {
                if (before != null && seconds > 0.0) {
                    highest = Math.max(highest, before.getSpeedSetting()
                            - (nowNanos - c.getTimeNanos()) / 1.0e9 / seconds);
                }
                before = c;
            }
            if (before != null && !(before.isRelease() && !before.isHeardAfter())) {
                highest = Math.max(highest, before.getSpeedSetting());
            }
        }
        return Math.min(1.0, highest);
    }

    /**
     * How far a train runs on when it is told to stop: for
     * {@link #REACTION_SECONDS} at the speed it is going, then slowing as its
     * decoder's momentum has it, its speed setting falling evenly to 0, at
     * the speeds its lead loco's speed profile gives for each setting on the
     * way.
     */
    static final class Braking {

        private static final int STEPS = 20;
        private final TrainPositionEstimator.SpeedTable profile;
        private final boolean forward;
        private final double ratio;
        private final double decelerationSeconds;

        /**
         * @param profile  the lead loco's speeds, from its speed profile
         * @param forward  the direction the loco is driven
         * @param ratio    the train's speed as a fraction of the speed its
         *                 profile gives (see
         *                 {@link TrainPositionEstimator#speedRatio})
         * @param momentum the loco's decoder momentum
         */
        Braking(@Nonnull TrainPositionEstimator.SpeedTable profile, boolean forward, double ratio,
                @Nonnull TrainPositionEstimator.Momentum momentum) {
            this.profile = profile;
            this.forward = forward;
            this.ratio = ratio;
            this.decelerationSeconds = momentum.getDecelerationSeconds();
        }

        /**
         * @param setting a speed setting, 0 to 1
         * @return the train's speed at it, mm/s
         */
        double speed(double setting) {
            return setting <= 0.0 ? 0.0 : profile.getSpeed((float) Math.min(1.0, setting), forward) * ratio;
        }

        /**
         * @param speedMms a speed, mm/s
         * @return the lowest speed setting that gives it, to a thousandth; 1
         *         if none does
         */
        double setting(double speedMms) {
            if (speedMms <= 0.0) {
                return 0.0;
            }
            double low = 0.0;
            double high = 1.0;
            for (int i = 0; i < 10; i++) {
                double mid = (low + high) / 2.0;
                if (speed(mid) >= speedMms) {
                    high = mid;
                } else {
                    low = mid;
                }
            }
            return high;
        }

        /**
         * @param setting the speed setting the train is running at, 0 to 1
         * @return how far it runs on if it is told to stop now, mm
         */
        double from(double setting) {
            if (setting <= 0.0) {
                return 0.0;
            }
            double sum = 0.0;
            for (int i = 0; i < STEPS; i++) {
                sum += speed(setting * (i + 0.5) / STEPS);
            }
            return speed(setting) * REACTION_SECONDS + decelerationSeconds * setting * sum / STEPS;
        }

        /**
         * @param roomMm the distance there is to stop in, mm
         * @return the highest speed setting, to a hundredth, from which the
         *         train can still stop within that distance; 1 if it can
         *         from full speed
         */
        float settingToStopWithin(double roomMm) {
            if (roomMm <= 0.0) {
                return 0.0f;
            }
            if (from(1.0) <= roomMm) {
                return NO_LIMIT;
            }
            double low = 0.0;
            double high = 1.0;
            for (int i = 0; i < 10; i++) {
                double mid = (low + high) / 2.0;
                if (from(mid) <= roomMm) {
                    low = mid;
                } else {
                    high = mid;
                }
            }
            return (float) (Math.floor(low * 100.0) / 100.0);
        }
    }

    /**
     * @param r a train record
     * @return true if it is a manual train: placed, and not kept to reserved
     *         Blocks (so not run automatically by Dispatcher)
     */
    static boolean isManual(@Nonnull TrainRecord r) {
        return !r.isDisposed() && r.isPlaced() && !r.isKeptToReservedBlocks();
    }

    /**
     * Whether a train is on the move, by the speeds its locos have been
     * commanded: one now, or one until so lately that its decoder's momentum,
     * at its CV4, may still be running it on.
     *
     * @param r        a train record
     * @param nowNanos the moment, on the {@link System#nanoTime()} scale
     * @return true if it is or may be; false if it stands, or no command that
     *         tells has been heard for it
     */
    boolean isOnTheMove(@Nonnull TrainRecord r, long nowNanos) {
        for (LocoAddress a : r.getLocoAddresses()) {
            TrainRecord.SpeedCommand last = null;
            double was = 0.0; // the speed setting before it was told to stop
            for (TrainRecord.SpeedCommand c : r.getCommands(a)) {
                if (last != null && last.getSpeedSetting() > 0.0f) {
                    was = last.getSpeedSetting();
                }
                last = c;
            }
            if (last == null || (last.isRelease() && !last.isHeardAfter())) {
                continue; // what it is doing isn't known
            }
            if (last.getSpeedSetting() > 0.0f || (was > 0.0
                    && (nowNanos - last.getTimeNanos()) / 1.0e9 < was * decelerationSeconds(r) + HOLD_SECONDS)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a train JMRI doesn't hear the speed of may be on the move, as
     * when it is driven from a cab JMRI can't listen to: it is, for
     * {@link #UNHEARD_SECONDS} after it was seen to go into a Block.
     *
     * @param r        a train record
     * @param nowNanos the moment, on the {@link System#nanoTime()} scale
     * @return true if it may be; false if it hasn't been seen to move lately,
     *         or its speed is heard, and it wasn't seen to move after it
     *         should have stopped
     */
    boolean mayBeOnTheMove(@Nonnull TrainRecord r, long nowNanos) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        if (trail.isEmpty() || trail.get(trail.size() - 1).getFrom() == null) {
            return false; // not seen to move since it was placed
        }
        long moved = trail.get(trail.size() - 1).getTimeNanos();
        if ((nowNanos - moved) / 1.0e9 >= UNHEARD_SECONDS) {
            return false;
        }
        for (LocoAddress a : r.getLocoAddresses()) {
            TrainRecord.SpeedCommand last = r.getLastCommand(a);
            if (last != null && !(last.isRelease() && !last.isHeardAfter())
                    && (moved - last.getTimeNanos()) / 1.0e9 < decelerationSeconds(r) + HOLD_SECONDS) {
                return false;
            }
        }
        return true;
    }

    /** @return how long the slowest of a train's decoders takes from full speed to a stop, in seconds */
    private double decelerationSeconds(TrainRecord r) {
        double longest = 0.0;
        for (jmri.BasicRosterEntry e : r.getRosterEntries()) {
            longest = Math.max(longest, momenta.of(e).getDecelerationSeconds());
        }
        return longest;
    }

    /**
     * Where a train is, and the Blocks beyond each end of it.
     * <p>
     * It is in the Blocks its record has it in, and may be in those a part of
     * it that detection can't see reaches ({@link TrainExtent}). The Blocks
     * beyond an end are those joined, by a Path that is set, to the Block at
     * that end or to a Block that end's unseen part may be in, other than the
     * Blocks the train is or may be in. For a train in one Block, the others
     * are beyond the end that went in first, and the Block it came from beyond
     * its other end, or beyond both where that Block is at both ends of this
     * one; if it isn't known where it came from, all are beyond its front.
     * <p>
     * Where the road isn't set on from an end, as at a turnout set for another
     * track, the Blocks the train would run into there are kept apart.
     */
    static final class Sides {
        final Set<Block> in = new LinkedHashSet<>();
        final Set<Block> mayBeInAtFront = new LinkedHashSet<>();
        final Set<Block> mayBeInAtRear = new LinkedHashSet<>();
        final Set<Block> front = new LinkedHashSet<>();
        final Set<Block> rear = new LinkedHashSet<>();
        final Set<Block> frontNotSet = new LinkedHashSet<>();
        final Set<Block> rearNotSet = new LinkedHashSet<>();
    }

    @Nonnull
    static Sides sides(@Nonnull TrainRecord r) {
        return sides(r, TrainExtent.of(r));
    }

    private static Sides sides(TrainRecord r, List<TrainExtent.Entry> extent) {
        Sides sides = new Sides();
        List<Block> blocks = r.getBlocks(); // front first
        if (blocks.isEmpty()) {
            return sides;
        }
        sides.in.addAll(blocks);
        for (TrainExtent.Entry e : extent) {
            sides.in.add(e.getBlock());
            if (e.getKind() == TrainExtent.Kind.MAY_STILL_BE_HERE) {
                (e.getEnd() == TrainRecord.End.FRONT ? sides.mayBeInAtFront : sides.mayBeInAtRear).add(e.getBlock());
            }
        }
        if (blocks.size() > 1) {
            sides.front.addAll(joined(blocks.get(0), sides.in));
            sides.frontNotSet.addAll(notSet(blocks.get(0), sides.in));
            sides.rear.addAll(joined(blocks.get(blocks.size() - 1), sides.in));
            sides.rearNotSet.addAll(notSet(blocks.get(blocks.size() - 1), sides.in));
        } else {
            Block in = blocks.get(0);
            TrainRecord.TrailEntry into = entryInto(r, in);
            Block from = into == null ? null : into.getFrom();
            boolean rearFirst = into != null && into.getEnd() == TrainRecord.End.REAR;
            TrainRecord.TrailEntry out = from == null ? lastOutOf(r, in) : null;
            if (out != null) {
                // put down here, it has been into the next Block and back: the end that went there is at that end,
                // as the front is of a train that came in from there rear first
                from = out.getBlock();
                rearFirst = out.getEnd() == TrainRecord.End.FRONT;
            }
            for (Block b : joined(in, sides.in)) {
                boolean both = b == from && isAtBothEnds(in, b);
                if (both || (b == from) == rearFirst) {
                    sides.front.add(b);
                }
                if (both || (b == from) != rearFirst) {
                    sides.rear.add(b);
                }
            }
            for (Block b : notSet(in, sides.in)) {
                boolean whereItCameIn = b == from || (from != null && !leadsOn(in, from, b));
                (whereItCameIn == rearFirst ? sides.frontNotSet : sides.rearNotSet).add(b);
            }
        }
        for (Block b : sides.mayBeInAtFront) {
            sides.front.addAll(joined(b, sides.in));
            sides.frontNotSet.addAll(notSet(b, sides.in));
        }
        for (Block b : sides.mayBeInAtRear) {
            sides.rear.addAll(joined(b, sides.in));
            sides.rearNotSet.addAll(notSet(b, sides.in));
        }
        return sides;
    }

    /** The Blocks joined to a Block by a Path that is set, other than some. */
    private static Set<Block> joined(Block from, Set<Block> except) {
        Set<Block> found = new LinkedHashSet<>();
        for (Path p : from.getPaths()) {
            Block b = p.getBlock();
            if (b != null && !except.contains(b) && p.checkPathSet()) {
                found.add(b);
            }
        }
        return found;
    }

    /**
     * The Blocks a train would run into from a Block though the road isn't set
     * to them: those joined to it by a Path that isn't set, at an end of it
     * where no other is set. A train coming to a turnout from a leg it isn't
     * set for goes on into its Block; one coming to the turnout's throat goes
     * the way it is set.
     */
    private static Set<Block> notSet(Block from, Set<Block> except) {
        Set<Block> set = joined(from, Set.of());
        Set<Block> found = new LinkedHashSet<>();
        for (Path p : from.getPaths()) {
            Block b = p.getBlock();
            if (b != null && !except.contains(b) && !set.contains(b)
                    && set.stream().allMatch(other -> leadsOn(from, other, b))) {
                found.add(b);
            }
        }
        return found;
    }

    /** @return true if there is a way through a Block between two others, however its turnouts are set */
    private static boolean leadsOn(Block block, Block from, Block to) {
        return from != to && block.getWaysThrough().contains(new Block.WayThrough(from, to));
    }

    /**
     * Whether a Block is joined to the same neighbour at both its ends, as on
     * a circuit of two Blocks, or a reversing loop that is one Block.
     */
    static boolean isAtBothEnds(Block block, Block neighbour) {
        return block.getPaths().stream().filter(p -> p.getBlock() == neighbour && p.checkPathSet()).count() > 1;
    }

    /**
     * The length of the way through a Block from one neighbour to another; the
     * Block's own where one neighbour is at both its ends.
     */
    static double throughMm(Block block, Block from, Block to) {
        return from == to ? block.getLengthMm() : block.getRouteLengthMm(from, to);
    }

    /** @return when, and by which end, the train last went from a Block into another; null if that isn't known */
    @CheckForNull
    private static TrainRecord.TrailEntry lastOutOf(TrainRecord r, Block in) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        for (int i = trail.size() - 1; i >= 0 && trail.get(i).getBlock() != in; i--) {
            if (trail.get(i).getFrom() == in && trail.get(i).getEnd() != null) {
                return trail.get(i);
            }
        }
        return null;
    }

    @CheckForNull
    private static Block cameFrom(TrainRecord r, Block in) {
        TrainRecord.TrailEntry into = entryInto(r, in);
        return into == null ? null : into.getFrom();
    }

    /** @return when, and by which end, the train last went into a Block; null if that isn't in its trail */
    @CheckForNull
    private static TrainRecord.TrailEntry entryInto(TrainRecord r, Block in) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        for (int i = trail.size() - 1; i >= 0; i--) {
            if (trail.get(i).getBlock() == in) {
                return trail.get(i);
            }
        }
        return null;
    }

    /**
     * The throttle direction that takes a loco's train front first: the one
     * it was driven in when the train last moved, as its record has that move
     * (which end led), turned round if its rear led then.
     *
     * @param r the train's record
     * @param a one of its locos
     * @return true for forward, false for reverse, null if not known: its
     *         front isn't known, it hasn't been seen to move, or that loco
     *         wasn't driven then
     */
    @CheckForNull
    static Boolean frontDirection(@Nonnull TrainRecord r, @Nonnull LocoAddress a) {
        TrainRecord.End leading = r.isFrontKnown() ? r.getLeadingEnd() : null;
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        if (leading == null || trail.isEmpty()) {
            return null;
        }
        long moved = trail.get(trail.size() - 1).getTimeNanos();
        Boolean way = null;
        for (TrainRecord.SpeedCommand c : r.getCommands(a)) {
            if (c.getTimeNanos() > moved) {
                break;
            }
            if (c.isRelease()) {
                way = null;
            } else if (c.getSpeedSetting() > 0.0f) {
                way = c.isForward();
            }
        }
        if (way == null) {
            return null;
        }
        return leading == TrainRecord.End.FRONT ? way : !way;
    }

    /**
     * Which way a train on the move is going: as its loco is being driven or,
     * told to stop, was; where that isn't heard, as the train was last seen to
     * go.
     *
     * @param r        the train's record
     * @param nowNanos the moment, on the {@link System#nanoTime()} scale
     * @return true if front first, false if rear first, null if not known: as
     *         when its loco has been told to turn back so lately that its
     *         momentum may still be running it on the way it was going
     */
    @CheckForNull
    Boolean goingFrontFirst(@Nonnull TrainRecord r, long nowNanos) {
        TrainRecord.End leading = r.isFrontKnown() ? r.getLeadingEnd() : null;
        if (leading == null) {
            return null;
        }
        TrainRecord.SpeedCommand last = r.getLastCommand();
        List<TrainRecord.SpeedCommand> commands = last == null ? List.of() : r.getCommands(last.getAddress());
        TrainRecord.SpeedCommand driven = null;
        for (TrainRecord.SpeedCommand c : commands) {
            if (c.isRelease() && !c.isHeardAfter()) {
                driven = null; // something not heard may have driven it since
            } else if (!c.isRelease() && c.getSpeedSetting() > 0.0f) {
                driven = c;
            }
        }
        if (driven == null) {
            return leading == TrainRecord.End.FRONT;
        }
        double seconds = decelerationSeconds(r);
        TrainRecord.SpeedCommand before = null;
        for (TrainRecord.SpeedCommand c : commands) {
            if (before != null && before.getSpeedSetting() > 0.0f && before.isForward() != driven.isForward()
                    && (nowNanos - c.getTimeNanos()) / 1.0e9 < before.getSpeedSetting() * seconds + HOLD_SECONDS) {
                return null;
            }
            before = c;
        }
        Boolean frontWay = frontDirection(r, driven.getAddress());
        return frontWay == null ? null : frontWay == driven.isForward();
    }

    /**
     * What keeps a train out of a Block: another that holds its track, or a
     * train that is in it without holding it, as one of Dispatcher's that has
     * run past the end of its Sections.
     */
    @CheckForNull
    private BlockHolders.Holding anothers(TrainRecord r, Block b) {
        BlockHolders.Holding other = heldByAnother(r, b);
        return other != null ? other : trainIn(r, b);
    }

    /**
     * Who else holds a Block's track, or track that crosses it on the level:
     * any holding other than this train's own, which are its own holdings here
     * and those held for it, such as the Sections Dispatcher has allocated to
     * it and hasn't released yet.
     */
    @CheckForNull
    private BlockHolders.Holding heldByAnother(TrainRecord r, Block b) {
        if (isReservedFor(r, b)) {
            return null;
        }
        BlockHolders holders = InstanceManager.getDefault(BlockHolders.class);
        BlockHolders.Holding other = holders.getHolding(b, h -> isAnothers(h, r));
        if (other != null) {
            return other;
        }
        for (Block across : LayoutCrossings.getBlocksCrossing(b)) {
            other = isReservedFor(r, across) ? null : holders.getHolding(across, h -> isAnothers(h, r));
            if (other != null) {
                return new BlockHolders.Holding(other.getHolder(), other.getKind(),
                        Bundle.getMessage("HeldAcross", other.getDescription(), across.getDisplayName()));
            }
        }
        return null;
    }

    /**
     * Whether a holding keeps a train off: it isn't its own, or held for it as
     * a route set for it is. That another train is about to enter a Block
     * doesn't: each manual train holds here what it is granted, and Dispatcher
     * and Warrants allocate theirs.
     */
    private static boolean isAnothers(BlockHolders.Holding h, TrainRecord r) {
        return h.getKind() != BlockHolders.Kind.MOVING_TRAIN && !h.isFor(r);
    }

    /**
     * Another train that is in a Block, or in one whose track crosses it on
     * the level, whether or not it has a right to it; or whatever else the
     * detector of one that crosses it shows, as a route set by Entry/Exit lets
     * go of a Block once something is in it.
     *
     * @return that train, or the Block that crosses, as a holding; null if
     *         there is none
     */
    @CheckForNull
    private BlockHolders.Holding trainIn(TrainRecord r, Block b) {
        TrainRecord in = otherTrainIn(r, b);
        if (in != null) {
            return new BlockHolders.Holding(in, BlockHolders.Kind.OTHER,
                    Bundle.getMessage("HeldByTrainInIt", in.getName()));
        }
        for (Block across : LayoutCrossings.getBlocksCrossing(b)) {
            in = otherTrainIn(r, across);
            if (in != null) {
                return new BlockHolders.Holding(in, BlockHolders.Kind.OTHER,
                        Bundle.getMessage("HeldByTrainAcross", in.getName(), across.getDisplayName()));
            }
            if (across.getState() == Block.OCCUPIED && !isIn(r, across)) {
                // no train is known there, but its detector shows something is
                return new BlockHolders.Holding(across, BlockHolders.Kind.OTHER,
                        Bundle.getMessage("HeldBySomethingAcross", across.getDisplayName()));
            }
        }
        return null;
    }

    @CheckForNull
    private TrainRecord otherTrainIn(TrainRecord r, Block b) {
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        for (TrainRecord other : trm == null ? List.<TrainRecord>of() : trm.getRecords()) {
            if (other != r && !other.isDisposed() && isIn(other, b)) {
                return other;
            }
        }
        return null;
    }

    private boolean isIn(TrainRecord r, Block b) {
        return r.getBlocks().stream().anyMatch(x -> BlockHolders.isSameTrack(b, x))
                || mayBeIn.getOrDefault(r, Set.of()).contains(b);
    }

    private static boolean isReservedFor(TrainRecord r, Block b) {
        for (Block mine : r.getReservedBlocks()) {
            if (BlockHolders.isSameTrack(b, mine)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param r a train record
     * @return why it is refused the Block ahead, or null if it is not
     */
    @CheckForNull
    public String getRefusal(@Nonnull TrainRecord r) {
        return refused.get(r);
    }

    /**
     * @param r a train record
     * @return the Blocks held for it now
     */
    @Nonnull
    public Set<Block> getHeld(@Nonnull TrainRecord r) {
        return new LinkedHashSet<>(held.getOrDefault(r, Set.of()));
    }

    /**
     * @param r a train record
     * @return the turnouts held for it now, each with the position it is held
     *         in
     */
    @Nonnull
    public Map<jmri.Turnout, Integer> getHeldTurnouts(@Nonnull TrainRecord r) {
        return turnouts.getHeld(r);
    }

    @Override
    @Nonnull
    public List<BlockHolders.Holding> getHoldings(@Nonnull Block track) {
        List<BlockHolders.Holding> list = new ArrayList<>();
        for (Map.Entry<TrainRecord, Set<Block>> e : held.entrySet()) {
            for (Block b : e.getValue()) {
                if (BlockHolders.isSameTrack(track, b)) {
                    list.add(new BlockHolders.Holding(e.getKey(), BlockHolders.Kind.MANUAL_TRAIN,
                            Bundle.getMessage("HeldByManualTrain", e.getKey().getName())));
                    break;
                }
            }
        }
        return list;
    }

    @Override
    public void released(@Nonnull Block track) {
        if (!updating) {
            ThreadingUtil.runOnLayoutEventually(this::update);
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ManualTrainHolds.class);

}
