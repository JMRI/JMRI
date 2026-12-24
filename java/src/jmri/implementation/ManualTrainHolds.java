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
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.LocoAddress;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.TrainExtent;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.util.ThreadingUtil;

/**
 * Manual trains hold track as they go: a train no one runs automatically
 * holds the Blocks it is in and the Block ahead of it, if no one else holds
 * that Block, and is stopped before track another holds.
 * <p>
 * A <em>manual train</em> is a train record that is placed, knows which end is
 * its front, and is not kept to reserved Blocks (so Dispatcher isn't running
 * it automatically): a train placed by dropping its loco marker on a Block and
 * driven with a throttle, for example.
 * <ul>
 * <li>It holds every Block it is in, and every Block a part of it that
 * detection can't see may still be in ({@link TrainExtent}): the stock behind
 * a loco that is all its detectors see, for example.</li>
 * <li>It holds the Block ahead, each Block joined to its leading end by a Path
 * that is set, other than the Block it came from, when no one else holds that
 * track. A Block it already holds stays held. A Block Dispatcher has reserved
 * for this same train (in Dispatcher's manual mode) is its own.</li>
 * <li>When the Block ahead is held by another, the train is refused it, and its
 * locos are limited to speed 0 through {@link ThrottleSpeedLimits}, with the
 * reason, so a throttle JMRI holds can't drive it on. The limit is lifted when
 * the way ahead is free and held for it.</li>
 * <li>A Block is let go of once the train is no longer in it and it is not
 * ahead, and the other systems are told, through
 * {@link BlockHolders#released(Iterable)}.</li>
 * </ul>
 * Its holdings are {@link BlockHolders.Kind#MOVING_TRAIN} holdings, so
 * Dispatcher, Warrants and Entry/Exit, with their options to keep off track
 * ahead of moving trains, keep off them.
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

    // read by other systems on any thread through getHoldings: each value is an unmodifiable copy
    private final Map<TrainRecord, Set<Block>> held = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<TrainRecord, String> refused = new HashMap<>();
    private final Map<TrainRecord, Set<LocoAddress>> limited = new HashMap<>();
    private final Set<TrainRecord> watched = new HashSet<>();
    private final PropertyChangeListener recordListener = this::recordChanged;
    private final PropertyChangeListener managerListener = e -> update();
    private javax.swing.Timer timer;
    private boolean started = false;
    private boolean updating = false;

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
        held.clear();
        refused.clear();
        for (TrainRecord r : new ArrayList<>(limited.keySet())) {
            setLimited(r, null);
        }
        if (!letGo.isEmpty()) {
            InstanceManager.getDefault(BlockHolders.class).released(letGo);
        }
    }

    private void recordChanged(PropertyChangeEvent e) {
        ThreadingUtil.runOnLayoutEventually(this::update);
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
            for (TrainRecord r : new ArrayList<>(held.keySet())) {
                if (!records.contains(r)) {
                    letGo.addAll(held.remove(r));
                    refused.remove(r);
                    setLimited(r, null);
                }
            }
            for (TrainRecord r : records) {
                letGo.addAll(update(r));
            }
        } finally {
            updating = false;
        }
        if (!letGo.isEmpty()) {
            InstanceManager.getDefault(BlockHolders.class).released(letGo);
        }
    }

    /**
     * @return the Blocks this train has let go of
     */
    private List<Block> update(TrainRecord r) {
        Set<Block> before = held.getOrDefault(r, Set.of());
        Set<Block> now = new LinkedHashSet<>();
        String frontRefusal = null;
        String rearRefusal = null;
        if (isManual(r)) {
            Sides sides = sides(r);
            now.addAll(sides.in);
            // the way it is going, or, while it stands, the way its front faces; both if it isn't known which is
            // its front
            boolean holdFront = !r.isFrontKnown() || !Boolean.FALSE.equals(goingFrontFirst(r));
            boolean holdRear = !r.isFrontKnown() || Boolean.FALSE.equals(goingFrontFirst(r));
            frontRefusal = take(r, sides.front, holdFront, before, now);
            rearRefusal = take(r, sides.rear, holdRear, before, now);
            // stock it pushes that its detectors can't see may be in another's track already
            if (frontRefusal == null && holdFront) {
                frontRefusal = inAnothers(r, sides.mayBeInAtFront);
            }
            if (rearRefusal == null && holdRear) {
                rearRefusal = inAnothers(r, sides.mayBeInAtRear);
            }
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
            log.info("{}", refusal);
        }
        setLimited(r, frontRefusal, rearRefusal);
        List<Block> letGo = new ArrayList<>();
        for (Block b : before) {
            if (!now.contains(b)) {
                letGo.add(b);
            }
        }
        return letGo;
    }

    /**
     * Take the Blocks beyond one end of a train that no one else holds, and
     * say why it is refused that way, if it is.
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
            if (before.contains(b)) {
                if (hold) {
                    now.add(b);
                }
                continue;
            }
            BlockHolders.Holding other = heldByAnother(r, b);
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
     * @return why the train is refused the way a part of it that can't be
     *         seen reaches, if another holds a Block that part may be in
     */
    @CheckForNull
    private String inAnothers(TrainRecord r, Set<Block> mayBeIn) {
        for (Block b : mayBeIn) {
            BlockHolders.Holding other = heldByAnother(r, b);
            if (other != null) {
                return Bundle.getMessage("ManualTrainRefused", b.getDisplayName(), other.getDescription());
            }
        }
        return null;
    }

    /**
     * Limit each of the train's locos to 0 going the way that is refused, and
     * leave it free going the other, so that it can be driven back away. Until
     * the train has been seen to move into a Block, which way a loco takes it
     * isn't known, so a loco is then limited either way.
     */
    private void setLimited(TrainRecord r, @CheckForNull String frontRefusal, @CheckForNull String rearRefusal) {
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        Set<LocoAddress> was = limited.getOrDefault(r, Set.of());
        Set<LocoAddress> now = new LinkedHashSet<>();
        if ((frontRefusal != null || rearRefusal != null) && !r.isDisposed()) {
            for (LocoAddress a : r.getLocoAddresses()) {
                Boolean frontWay = frontDirection(r, a);
                now.add(a);
                if (frontWay == null || (frontRefusal != null && rearRefusal != null)) {
                    limits.setLimit(r, a, 0.0f, frontRefusal, null);
                } else if (frontRefusal != null) {
                    limits.setLimit(r, a, 0.0f, frontRefusal, frontWay);
                } else {
                    limits.setLimit(r, a, 0.0f, rearRefusal, !frontWay);
                }
            }
        }
        for (LocoAddress a : was) {
            if (!now.contains(a)) {
                limits.clearLimit(r, a);
            }
        }
        if (now.isEmpty()) {
            limited.remove(r);
        } else {
            limited.put(r, now);
        }
    }

    private void setLimited(TrainRecord r, @CheckForNull String reason) {
        setLimited(r, reason, reason);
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
     * Where a train is, and the Blocks beyond each end of it.
     * <p>
     * It is in the Blocks its record has it in, and may be in those a part of
     * it that detection can't see reaches ({@link TrainExtent}). The Blocks
     * beyond an end are those joined, by a Path that is set, to the Block at
     * that end or to a Block that end's unseen part may be in, other than the
     * Blocks the train is or may be in. For a train in one Block, the Block it
     * came from is beyond its rear, and the others beyond its front; if it
     * isn't known where it came from, all are beyond its front.
     */
    static final class Sides {
        final Set<Block> in = new LinkedHashSet<>();
        final Set<Block> mayBeInAtFront = new LinkedHashSet<>();
        final Set<Block> mayBeInAtRear = new LinkedHashSet<>();
        final Set<Block> front = new LinkedHashSet<>();
        final Set<Block> rear = new LinkedHashSet<>();
    }

    @Nonnull
    static Sides sides(@Nonnull TrainRecord r) {
        Sides sides = new Sides();
        List<Block> blocks = r.getBlocks(); // front first
        if (blocks.isEmpty()) {
            return sides;
        }
        sides.in.addAll(blocks);
        for (TrainExtent.Entry e : TrainExtent.of(r)) {
            sides.in.add(e.getBlock());
            if (e.getKind() == TrainExtent.Kind.MAY_STILL_BE_HERE) {
                (e.getEnd() == TrainRecord.End.FRONT ? sides.mayBeInAtFront : sides.mayBeInAtRear).add(e.getBlock());
            }
        }
        if (blocks.size() > 1) {
            sides.front.addAll(joined(blocks.get(0), sides.in));
            sides.rear.addAll(joined(blocks.get(blocks.size() - 1), sides.in));
        } else {
            Block in = blocks.get(0);
            Block from = cameFrom(r, in);
            for (Block b : joined(in, sides.in)) {
                if (b == from) {
                    sides.rear.add(b);
                } else {
                    sides.front.add(b);
                }
            }
        }
        for (Block b : sides.mayBeInAtFront) {
            sides.front.addAll(joined(b, sides.in));
        }
        for (Block b : sides.mayBeInAtRear) {
            sides.rear.addAll(joined(b, sides.in));
        }
        return sides;
    }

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
     * The Blocks ahead of a train: beyond its front end. Kept for the tests of
     * the first version; see {@link #sides(TrainRecord)}.
     *
     * @param r the train's record
     * @return the Blocks beyond its front
     */
    @Nonnull
    static Set<Block> blocksAhead(@Nonnull TrainRecord r) {
        return sides(r).front;
    }

    @CheckForNull
    private static Block cameFrom(TrainRecord r, Block in) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        for (int i = trail.size() - 1; i >= 0; i--) {
            if (trail.get(i).getBlock() == in) {
                return trail.get(i).getFrom();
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
     * @return true if the train is being driven front first, false if rear
     *         first, null if it is standing or that isn't known
     */
    @CheckForNull
    static Boolean goingFrontFirst(@Nonnull TrainRecord r) {
        TrainRecord.SpeedCommand last = r.getLastCommand();
        if (last == null || last.isRelease() || !(last.getSpeedSetting() > 0.0f)) {
            return null;
        }
        Boolean frontWay = frontDirection(r, last.getAddress());
        return frontWay == null ? null : frontWay == last.isForward();
    }

    /**
     * Who else holds a Block's track: any holding other than this train's own,
     * which are its own holdings here and, for a train Dispatcher has in
     * manual mode, the Blocks Dispatcher has reserved for it.
     */
    @CheckForNull
    private BlockHolders.Holding heldByAnother(TrainRecord r, Block b) {
        for (Block mine : r.getReservedBlocks()) {
            if (BlockHolders.isSameTrack(b, mine)) {
                return null;
            }
        }
        return InstanceManager.getDefault(BlockHolders.class).getHolding(b, h -> h.getHolder() != r);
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
