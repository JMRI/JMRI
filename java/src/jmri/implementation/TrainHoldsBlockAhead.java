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
 * A train holds the Block ahead of it when its record is placed, knows which
 * end is the front, and its locos were last given a speed above 0. The Block
 * ahead is each Block joined to the front Block by a Path that is set (its
 * turnouts are as the Path needs), other than the Block the front came from
 * and the Blocks the train is in. Where it isn't known which Block the front
 * came from, every Block joined by a set Path is held.
 * <p>
 * It is added to {@link BlockHolders} only when a system that uses it, such as
 * Dispatcher with its option to keep off track ahead of trains, asks for it.
 * When a train stops holding a Block, the sources of {@link BlockHolders} are
 * told the Block was let go of, so a system waiting for it looks again.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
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
     * @return the Blocks; empty if it is not placed, its front is not known,
     *         or it is not moving
     */
    @Nonnull
    public static Set<Block> blocksAhead(@Nonnull TrainRecord r) {
        Set<Block> ahead = new LinkedHashSet<>();
        if (r.isDisposed() || !r.isPlaced() || !r.isFrontKnown()) {
            return ahead;
        }
        TrainRecord.SpeedCommand last = r.getLastCommand();
        if (last == null || last.getSpeedSetting() <= 0.0f) {
            return ahead;
        }
        List<Block> blocks = r.getBlocks();
        if (blocks.isEmpty()) {
            return ahead;
        }
        Block front = blocks.get(0);
        Block behind = blocks.size() > 1 ? blocks.get(1) : cameFrom(r, front);
        for (Path p : front.getPaths()) {
            Block b = p.getBlock();
            if (b == null || b == behind || blocks.contains(b) || !p.checkPathSet()) {
                continue;
            }
            ahead.add(b);
        }
        return ahead;
    }

    @CheckForNull
    private static Block cameFrom(TrainRecord r, Block front) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        for (int i = trail.size() - 1; i >= 0; i--) {
            if (trail.get(i).getBlock() == front) {
                return trail.get(i).getFrom();
            }
        }
        return null;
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
