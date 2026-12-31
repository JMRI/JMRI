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
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecordManager;

/**
 * Says which Blocks a moving train is about to enter, so that Dispatcher and
 * Warrants can keep off them: a {@link jmri.BlockHolders.Source} whose holders are
 * {@link TrainRecord}s.
 * <p>
 * A train holds the Block ahead of it when its record is placed and its locos
 * were last given a speed above 0. The Block ahead is beyond the end of the
 * train that leads: the end that led when it last entered a Block, or the other
 * if its loco has stopped and been told to change direction since. It is each
 * Block joined there by a Path that is set (its turnouts are as the Path
 * needs), other than the Blocks the train is in and, for a train in one Block,
 * the Block behind it. Where it isn't known which end leads, as for a train
 * placed and not yet seen to enter a Block, the Blocks beyond both ends are
 * held.
 * <p>
 * It is added to {@link BlockHolders} only when a system that uses it, such as
 * Dispatcher with its option to keep off track ahead of trains, asks for it.
 * When a train stops holding a Block, the sources of {@link BlockHolders} are
 * told the Block was let go of, so a system waiting for it looks again.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public class TrainHoldsBlockAhead implements BlockHolders.Source, InstanceManagerAutoDefault {

    private final Map<TrainRecord, Set<Block>> held = new HashMap<>();
    private final Set<TrainRecord> watched = new HashSet<>();
    private final PropertyChangeListener recordListener = this::recordChanged;
    private final PropertyChangeListener managerListener = e -> watchRecords();
    private boolean started = false;

    /**
     * Add this as a source of {@link BlockHolders}, if it is not one already,
     * and start following train records.
     */
    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        InstanceManager.getDefault(BlockHolders.class).addSource(this);
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (trm != null) {
            trm.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        }
        watchRecords();
    }

    /**
     * Stop being a source and stop following train records.
     */
    public synchronized void stop() {
        if (!started) {
            return;
        }
        started = false;
        InstanceManager.getDefault(BlockHolders.class).removeSource(this);
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (trm != null) {
            trm.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        }
        for (TrainRecord r : watched) {
            r.removePropertyChangeListener(recordListener);
        }
        watched.clear();
        held.clear();
    }

    public synchronized boolean isStarted() {
        return started;
    }

    private synchronized void watchRecords() {
        if (!started) {
            return;
        }
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (trm == null) {
            return;
        }
        watched.removeIf(r -> {
            if (r.isDisposed()) {
                r.removePropertyChangeListener(recordListener);
                held.remove(r);
                return true;
            }
            return false;
        });
        for (TrainRecord r : trm.getRecords()) {
            if (watched.add(r)) {
                r.addPropertyChangeListener(recordListener);
                Set<Block> now = blocksAhead(r);
                if (!now.isEmpty()) {
                    held.put(r, now);
                }
            }
        }
    }

    private void recordChanged(PropertyChangeEvent e) {
        TrainRecord r = (TrainRecord) e.getSource();
        List<Block> letGo = new ArrayList<>();
        synchronized (this) {
            if (!started) {
                return;
            }
            Set<Block> before = held.getOrDefault(r, Set.of());
            Set<Block> now = blocksAhead(r);
            if (now.isEmpty()) {
                held.remove(r);
            } else {
                held.put(r, now);
            }
            for (Block b : before) {
                if (!now.contains(b)) {
                    letGo.add(b);
                }
            }
        }
        if (!letGo.isEmpty()) {
            InstanceManager.getDefault(BlockHolders.class).released(letGo);
        }
    }

    /**
     * The Blocks a train is about to enter.
     *
     * @param r the train's record
     * @return the Blocks, beyond both ends of the train if it isn't known which
     *         leads; empty if it is not placed or it is not moving
     */
    @Nonnull
    public static Set<Block> blocksAhead(@Nonnull TrainRecord r) {
        if (r.isDisposed() || !r.isPlaced()) {
            return new LinkedHashSet<>();
        }
        TrainRecord.SpeedCommand last = r.getLastCommand();
        if (last == null || last.getSpeedSetting() <= 0.0f) {
            return new LinkedHashSet<>();
        }
        List<Block> blocks = r.getBlocks();
        if (blocks.isEmpty()) {
            return new LinkedHashSet<>();
        }
        return blocks.size() == 1 ? aheadOfOneBlock(r, blocks.get(0), last)
                : aheadOfSeveralBlocks(r, blocks, last);
    }

    private static Set<Block> aheadOfOneBlock(TrainRecord r, Block in, TrainRecord.SpeedCommand last) {
        Set<Block> beyond = joined(in, List.of(in));
        TrainRecord.TrailEntry into = null;
        for (TrainRecord.TrailEntry e : r.getTrail()) {
            if (e.getBlock() == in) {
                into = e;
            }
        }
        if (into == null || into.getFrom() == null) {
            return beyond; // it hasn't been seen to enter: which way it is going isn't known
        }
        Block from = java.util.Objects.requireNonNull(into.getFrom(), "from");
        Boolean reversed = reversedSince(r, last, into.getTimeNanos());
        if (reversed == null) {
            return beyond;
        }
        if (!reversed) {
            beyond.remove(into.getFrom());
            beyond.removeIf(b -> !in.isWayThrough(from, b)); // on another track there
        } else if (beyond.contains(into.getFrom())) {
            beyond.retainAll(Set.of(into.getFrom()));
        } // else the way back is no longer set: where it leads now isn't known
        return beyond;
    }

    private static Set<Block> aheadOfSeveralBlocks(TrainRecord r, List<Block> blocks, TrainRecord.SpeedCommand last) {
        TrainRecord.End leading = r.isFrontKnown() ? r.getLeadingEnd() : null;
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        Boolean reversed = leading == null || trail.isEmpty() ? null
                : reversedSince(r, last, trail.get(trail.size() - 1).getTimeNanos());
        Set<Block> ahead = new LinkedHashSet<>();
        // the Blocks are front first
        if (reversed == null || (leading == TrainRecord.End.FRONT) != reversed) {
            Set<Block> on = joined(blocks.get(0), blocks);
            on.removeIf(b -> !blocks.get(0).isWayThrough(blocks.get(1), b)); // on another track there
            ahead.addAll(on);
        }
        if (reversed == null || (leading == TrainRecord.End.FRONT) == reversed) {
            Block rear = blocks.get(blocks.size() - 1);
            Set<Block> on = joined(rear, blocks);
            on.removeIf(b -> !rear.isWayThrough(blocks.get(blocks.size() - 2), b));
            ahead.addAll(on);
        }
        return ahead;
    }

    /**
     * The Blocks joined to a Block by a Path that is set.
     *
     * @param from   the Block
     * @param except Blocks to leave out
     */
    private static Set<Block> joined(Block from, List<Block> except) {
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
     * Has a train turned back since a moment? It is told by the loco its last
     * command was for.
     *
     * @param r     the train
     * @param last  its last command
     * @param since the moment, on the {@link System#nanoTime()} scale
     * @return true if that loco was told to stop and then to go the other way;
     *         false if it is still going the way it was; null if not known: no
     *         direction was seen before that moment, something JMRI may not
     *         hear has driven it since, or it was told to change direction
     *         while moving, so it may not have turned back yet
     */
    @CheckForNull
    private static Boolean reversedSince(TrainRecord r, TrainRecord.SpeedCommand last, long since) {
        Boolean then = null;
        TrainRecord.SpeedCommand before = null;
        for (TrainRecord.SpeedCommand c : r.getCommands(last.getAddress())) {
            if (c.isRelease()) {
                if (c.isHeardAfter()) {
                    continue; // nothing heard since: still as it was
                }
                then = null;
                before = null;
                if (c.getTimeNanos() > since) {
                    return null;
                }
                continue;
            }
            if (c.getTimeNanos() <= since) {
                then = c.isForward();
            } else if (then == null
                    || (before != null && before.isForward() != c.isForward() && before.getSpeedSetting() > 0.0f)) {
                return null;
            }
            before = c;
        }
        return then == null || before == null ? null : before.isForward() != then;
    }

    @Override
    @Nonnull
    public List<BlockHolders.Holding> getHoldings(@Nonnull Block track) {
        List<BlockHolders.Holding> list = new ArrayList<>();
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (trm == null) {
            return list;
        }
        for (TrainRecord r : trm.getRecords()) {
            for (Block b : blocksAhead(r)) {
                if (BlockHolders.isSameTrack(track, b)) {
                    list.add(new BlockHolders.Holding(r, BlockHolders.Kind.MOVING_TRAIN, Bundle.getMessage("HeldAheadOfTrain", r.getName())));
                    break;
                }
            }
        }
        return list;
    }

}
