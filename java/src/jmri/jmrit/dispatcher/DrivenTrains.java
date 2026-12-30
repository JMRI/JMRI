package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecordManager;

/**
 * The trains that aren't Dispatcher's but are being driven, by hand or by
 * something else, and the ways out of where each one is. Prevent Deadlock
 * leaves each of them a way out: it doesn't know where such a train will go,
 * but one with Dispatcher's trains standing at both ends of it, one of them
 * waiting for the track it is on, can go nowhere, and nor can they.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class DrivenTrains {

    /**
     * A train last told to move, or last seen to, this long ago is parked, not
     * being driven, in milliseconds: others needn't leave it a way out.
     */
    static final long PARKED_MS = 600000;

    /** The most ways out looked for: a train with this many isn't shut in. */
    private static final int MOST_WAYS = 100;

    /** One of them, as it is now. */
    static final class Driven {

        private final String name;
        private final Set<Block> blocks;
        private final List<Set<Block>> waysOut;
        private final List<Set<Block>> nextBlocks;

        Driven(@Nonnull String name, @Nonnull Collection<Block> blocks, @Nonnull Collection<Set<Block>> waysOut,
                @Nonnull Collection<Set<Block>> nextBlocks) {
            this.name = name;
            this.blocks = new HashSet<>(blocks);
            this.waysOut = new ArrayList<>(waysOut);
            this.nextBlocks = new ArrayList<>(nextBlocks);
        }

        @Nonnull
        String getName() {
            return name;
        }

        /** @return the Blocks it is in */
        @Nonnull
        Set<Block> getBlocks() {
            return blocks;
        }

        /**
         * @return the ways it could go, however the turnouts are set, each one
         *         the Blocks it needs to get clear of where it is now
         */
        @Nonnull
        List<Set<Block>> getWaysOut() {
            return waysOut;
        }

        /** @return each Block it could go into next, however the turnouts are set */
        @Nonnull
        List<Set<Block>> getNextBlocks() {
            return nextBlocks;
        }
    }

    // class of static methods
    private DrivenTrains() {
    }

    /**
     * @param dispatchers the records of Dispatcher's own trains
     * @param nowNanos    the moment, on the {@link System#nanoTime()} scale
     * @return the other trains being driven whose place is known
     */
    @Nonnull
    @InvokeOnLayoutThread
    static List<Driven> now(@Nonnull Collection<TrainRecord> dispatchers, long nowNanos) {
        List<Driven> found = new ArrayList<>();
        TrainRecordManager manager = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (manager == null) {
            return found;
        }
        for (TrainRecord r : manager.getRecords()) {
            if (r.isPlaced() && !dispatchers.contains(r) && isDriven(r, nowNanos)) {
                List<Block> blocks = r.getBlocks();
                found.add(new Driven(r.getName(), blocks, waysOut(blocks, r.getHoldingLength()), waysOut(blocks, 0.0)));
            }
        }
        return found;
    }

    private static boolean isDriven(TrainRecord r, long nowNanos) {
        TrainRecord.SpeedCommand last = r.getLastCommand();
        if (last != null && !last.isRelease()
                && (last.getSpeedSetting() > 0 || isRecent(last.getTimeNanos(), nowNanos))) {
            return true;
        }
        // moved: into another Block than the one it was put in
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        return trail.size() > 1
                && trail.stream().anyMatch(e -> e.getFrom() != null && isRecent(e.getTimeNanos(), nowNanos));
    }

    private static boolean isRecent(long thenNanos, long nowNanos) {
        return nowNanos - thenNanos < PARKED_MS * 1000000;
    }

    /**
     * The ways a train could leave where it is. A Block next to it isn't one
     * by itself: a short one with another train beyond it doesn't let this
     * one get out of the way.
     *
     * @param blocks   the Blocks a train is in, from end to end
     * @param lengthMm the train's length, or null if it isn't known: it is
     *                 then taken to be as long as those Blocks
     * @return the Blocks of each way out, at either end, as far as the whole
     *         train needs to be clear of the Blocks it is in
     */
    @Nonnull
    static List<Set<Block>> waysOut(@Nonnull List<Block> blocks, @CheckForNull Double lengthMm) {
        double needed = lengthMm != null ? lengthMm : blocks.stream().mapToDouble(Block::getLengthMm).sum();
        List<Set<Block>> found = new ArrayList<>();
        for (int i = 0; i < blocks.size(); i++) {
            Block before = i == 0 ? null : blocks.get(i - 1);
            Block after = i == blocks.size() - 1 ? null : blocks.get(i + 1);
            if (before == null || after == null) {      // not in the middle of the train
                goOn(before != null ? before : after, blocks.get(i), needed, blocks, new LinkedHashSet<>(), found);
            }
        }
        return found;
    }

    /*
     * Go on from a Block to each one it leads to, until there is room for the train.
     */
    private static void goOn(@CheckForNull Block from, Block at, double needed, List<Block> train,
            Set<Block> way, List<Set<Block>> found) {
        for (Path p : at.getPaths()) {
            Block to = p.getBlock();
            if (found.size() >= MOST_WAYS || to == null || train.contains(to) || way.contains(to)
                    || (from != null && !leadsOn(at, from, to))) {
                continue;
            }
            way.add(to);
            float length = to.getLengthMm();
            if (length <= 0 || length >= needed) {      // a Block with no length given is taken to have room
                found.add(new HashSet<>(way));
            } else {
                goOn(at, to, needed - length, train, way, found);
            }
            way.remove(to);
        }
    }

    private static boolean leadsOn(Block block, @Nonnull Block from, Block to) {
        return block.getWaysThrough().contains(new Block.WayThrough(from, to));
    }
}
