package jmri.jmrit.trainrecord;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.Immutable;

import jmri.InvokeOnLayoutThread;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.InstanceManager;
import jmri.LocoAddress;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecord.End;
import jmri.implementation.TrainRecordWatcher;
import jmri.implementation.TrainTrackingPreferences;

/**
 * Works out every Block where any part of a train may be: the Blocks the
 * record has seen it in, and beyond them, the Blocks its undetected parts
 * may still be in.
 * <p>
 * A train detected only in part (Head Only, or markers that don't cover its
 * whole length) has a stretch at one end, or both, that detection can't see.
 * That stretch is taken as long as the train's holding length (see
 * {@link TrainRecord#getHoldingLength()}) says, less what its markers cover,
 * and is laid out from the Block at that end:
 * <ul>
 * <li>at the end the train is leading with, along the paths that are set,
 * every way they lead, since it has gone that way;</li>
 * <li>at its trailing end, back along the Blocks it came through, as its
 * trail gives them;</li>
 * <li>where it isn't known which end leads, both ways.</li>
 * </ul>
 * Each Block beyond the end counts the length of the way through it, from
 * its Routes tab, else the Block's own length; a Block with no length counts
 * as nothing, so that more Blocks are held rather than fewer. The Block at
 * the end itself counts as nothing, as it isn't known how far into it the
 * detected part has gone. A train whose length isn't known is taken to be
 * no longer than its detected parts.
 * <p>
 * <b>The hold against drop-outs.</b> For a train running front first whose
 * length is known, however it is detected, its rear is laid back along its
 * trail from the Block its front is in, by its length less how far its front
 * has surely gone into that Block (the least its position estimate gives,
 * from its lead loco's speed profile; nothing if there is no estimate). So a
 * Block behind that reads empty, whether the train has left it or its
 * detection has dropped out, is held until the front has surely gone far
 * enough on for the rear to have left it, and a train that has stopped holds
 * it until it moves on. Empty never lets a Block go sooner.
 * <p>
 * <b>Track with no detector.</b> A train that no detector sees any longer may
 * have gone on into the Blocks with none (or ghost Blocks) at the end it was
 * leading with, along the paths that are set, as far as the next Block with
 * one; at both ends, if it isn't known which led. It is held there until it
 * is seen again. Where it has none ahead, and may have run on out of its Block
 * by its speed profile, it may be in the next Block, whose detector didn't see
 * it, or which another train is in already. A parked train whose detector loses it, or one placed where
 * no detector sees it, holds no more than its own Blocks until it is told to
 * move.
 * <p>
 * Nothing here changes the record: it is worked out from it, each time it is
 * asked.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public final class TrainExtent {

    /** Whether the train is seen in a Block, or may only still be there. */
    public enum Kind {
        /** The record has the train in the Block. */
        HERE,
        /** A part of the train detection can't see may still be there. */
        MAY_STILL_BE_HERE
    }

    /** A Block the train may occupy, how sure, and why. */
    @Immutable
    public static final class Entry {

        private final Block block;
        private final Kind kind;
        private final End end;
        private final double lengthMm;

        Entry(@Nonnull Block block, @Nonnull Kind kind, @CheckForNull End end, double lengthMm) {
            this.block = block;
            this.kind = kind;
            this.end = end;
            this.lengthMm = lengthMm;
        }

        /** @return the Block */
        @Nonnull
        public Block getBlock() {
            return block;
        }

        /** @return how sure */
        @Nonnull
        public Kind getKind() {
            return kind;
        }

        /**
         * @return for {@link Kind#MAY_STILL_BE_HERE}, the end of the train
         *         whose undetected stretch may be there; null for
         *         {@link Kind#HERE}
         */
        @CheckForNull
        public End getEnd() {
            return end;
        }

        /**
         * @return for {@link Kind#MAY_STILL_BE_HERE}, the length of that
         *         undetected stretch, mm, or 0 for a Block the whole train
         *         may have gone on into unseen; 0 for
         *         {@link Kind#HERE}
         */
        public double getLengthMm() {
            return lengthMm;
        }

        @Override
        public String toString() {
            return "Entry[" + block.getDisplayName() + " " + kind + (end == null ? "" : " " + end) + "]";
        }
    }

    private TrainExtent() {
    }

    /**
     * Work out where a train may be.
     *
     * @param record the train's record
     * @return every Block it may occupy, those it is seen in first, then those
     *         beyond its front end, then those beyond its rear end; empty if
     *         the record isn't placed
     */
    @Nonnull
    @InvokeOnLayoutThread
    public static List<Entry> of(@Nonnull TrainRecord record) {
        return of(record, System.nanoTime());
    }

    /**
     * Work out where a train may be at a given moment.
     *
     * @param record   the train's record
     * @param nowNanos the moment, on the {@link System#nanoTime()} scale
     * @return as {@link #of(TrainRecord)}
     */
    @Nonnull
    @InvokeOnLayoutThread
    public static List<Entry> of(@Nonnull TrainRecord record, long nowNanos) {
        Objects.requireNonNull(record, "record");
        List<Block> blocks = record.getBlocks();
        if (blocks.isEmpty()) {
            return List.of();
        }
        Map<Block, Entry> found = new LinkedHashMap<>();
        for (Block b : blocks) {
            found.put(b, new Entry(b, Kind.HERE, null, 0));
        }
        double[] uncovered = uncovered(record);
        End leading = record.isFrontKnown() ? record.getLeadingEnd() : null;
        Double length = record.getHoldingLength();
        // the front of the train is the first Block, its rear the last
        extend(record, End.FRONT, blocks.get(0), blocks.size() > 1 ? blocks.get(1) : null, uncovered[0],
                leading, found);
        if (leading == End.FRONT && length != null && length > 0) {
            // its rear is its length behind its front, wherever detection says it is, so a Block behind
            // that reads empty, by a drop-out, is held until the front has surely gone far enough on
            Block front = frontBeyond(record, blocks.get(0));
            if (front != blocks.get(0) && !found.containsKey(front)) {
                found.put(front, new Entry(front, Kind.MAY_STILL_BE_HERE, End.FRONT, 0));
            }
            behind(record, front, End.REAR, length - surelyGoneMm(record, front, nowNanos), found);
        } else {
            extend(record, End.REAR, blocks.get(blocks.size() - 1),
                    blocks.size() > 1 ? blocks.get(blocks.size() - 2) : null, uncovered[1], leading, found);
        }
        if (blocks.stream().noneMatch(TrainExtent::isSeenIn) && mayHaveGoneOn(record)) {
            // no detector sees it: it may have gone on into track that has none
            Block cameFrom = blocks.size() == 1 ? cameFrom(record, blocks.get(0)) : null;
            if (leading != null && TrainPositionEstimator.mayBePastItsBlock(record, nowNanos)) {
                boolean first = leading == End.FRONT;
                Block at = blocks.get(first ? 0 : blocks.size() - 1);
                nextDetected(at, blocks.size() == 1 ? cameFrom : blocks.get(first ? 1 : blocks.size() - 2), leading, found);
            }
            if (leading != End.REAR) {
                unseen(blocks.get(0), blocks.size() > 1 ? blocks.get(1) : cameFrom, End.FRONT, found);
            }
            if (leading != End.FRONT) {
                unseen(blocks.get(blocks.size() - 1), blocks.size() > 1 ? blocks.get(blocks.size() - 2) : cameFrom,
                        End.REAR, found);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(found.values()));
    }

    /**
     * @return true if the Block has a detector, and it shows the Block
     *         occupied
     */
    private static boolean isSeenIn(Block block) {
        return TrainTrackingDetectors.detector(block) != null && block.getState() == Block.OCCUPIED;
    }

    /**
     * Whether a train that no detector sees may have gone on out of its
     * Blocks. One seen until then may have, unless it had been told to stop
     * long enough before to have stopped, and hasn't been told to move since.
     * One placed where no detector sees it has if it was told to move.
     */
    private static boolean mayHaveGoneOn(TrainRecord record) {
        TrainRecord.Reason why = record.getConfidenceReason();
        List<TrainRecord.TrailEntry> trail = record.getTrail();
        if (why == null || trail.isEmpty()) {
            return false;
        }
        switch (why.getRule()) {
            case PLACED:
            case PLACED_BY_VALUE:
            case PLACED_BY_DISPATCHER:
            case PLACED_BY_OPERATOR:
            case RESTORED:
                return Boolean.TRUE.equals(toldToMoveFrom(record, trail.get(trail.size() - 1).getTimeNanos()));
            case KEPT_AFTER_DROPOUT:
            case NOT_SEEN:
                return !Boolean.FALSE.equals(toldToMoveFrom(record,
                        System.nanoTime() - Duration.between(why.getTime(), Instant.now()).toNanos()));
            default:
                return true;
        }
    }

    /**
     * @return true if the train was moving at a moment, by what its lead loco
     *         had been told, or has been told to move since; false if it had
     *         stopped and hasn't; null if not known
     */
    @CheckForNull
    private static Boolean toldToMoveFrom(TrainRecord record, long timeNanos) {
        BasicRosterEntry entry = record.getFirstRosterEntry();
        LocoAddress lead = entry == null ? null : entry.getDccLocoAddress();
        if (lead != null && record.getCommands(lead).stream()
                .anyMatch(c -> c.getTimeNanos() > timeNanos && !c.isRelease() && c.getSpeedSetting() > 0)) {
            return true;
        }
        return TrainRecordWatcher.isMoving(record, timeNanos,
                InstanceManager.getOptionalDefault(TrainTrackingPreferences.class)
                        .map(TrainTrackingPreferences::getStoppingTime)
                        .orElse(TrainTrackingPreferences.DEFAULT_STOPPING_TIME));
    }

    /**
     * @return the Block a train in one Block entered it from, or null if not
     *         known
     */
    @CheckForNull
    private static Block cameFrom(TrainRecord record, Block block) {
        Block from = null;
        for (TrainRecord.TrailEntry e : record.getTrail()) {
            if (e.getBlock() == block) {
                from = e.getFrom();
            }
        }
        return from;
    }

    /**
     * Add the Blocks with no detector a train may have gone on into, along the
     * paths that are set, as far as the next Block with one.
     */
    private static void unseen(Block from, @CheckForNull Block cameFrom, End end, Map<Block, Entry> found) {
        for (Path p : from.getPaths()) {
            Block next = p.getBlock();
            if (next != null && next != cameFrom && !found.containsKey(next) && from.isPathSet(p)
                    && joinedBack(next, from) && TrainTrackingDetectors.detector(next) == null) {
                found.put(next, new Entry(next, Kind.MAY_STILL_BE_HERE, end, 0));
                unseen(next, from, end, found);
            }
        }
    }

    /**
     * Add the next Block with a detector, along the paths that are set, that a
     * train may have gone on into without being seen.
     */
    private static void nextDetected(Block from, @CheckForNull Block cameFrom, End end, Map<Block, Entry> found) {
        for (Path p : from.getPaths()) {
            Block next = p.getBlock();
            if (next != null && next != cameFrom && !found.containsKey(next) && from.isPathSet(p)
                    && joinedBack(next, from) && TrainTrackingDetectors.detector(next) != null) {
                found.put(next, new Entry(next, Kind.MAY_STILL_BE_HERE, end, 0));
            }
        }
    }

    /**
     * The Block the train's front is in: the first Block the record has it
     * in, or, where the train last entered a Block from that one and the
     * record no longer has it there, because that Block's detection has
     * dropped out under the front, that Block. A front seen to enter a Block
     * has not left it until something shows it has.
     */
    @Nonnull
    private static Block frontBeyond(TrainRecord record, Block first) {
        List<TrainRecord.TrailEntry> trail = record.getTrail();
        if (trail.isEmpty()) {
            return first;
        }
        TrainRecord.TrailEntry last = trail.get(trail.size() - 1);
        if (last.getFrom() == first && last.getBlock() != first && !record.getBlocks().contains(last.getBlock())) {
            return last.getBlock();
        }
        return first;
    }

    /**
     * How far the train's leading end has surely gone into the Block it
     * leads in: {@link TrainPositionEstimator#leastGoneMm}, a lower bound,
     * where that Block is the one the train last entered; otherwise nothing.
     */
    private static double surelyGoneMm(TrainRecord record, Block leadingBlock, long nowNanos) {
        List<TrainRecord.TrailEntry> trail = record.getTrail();
        if (trail.isEmpty() || trail.get(trail.size() - 1).getBlock() != leadingBlock) {
            return 0;
        }
        return TrainPositionEstimator.leastGoneMm(record, nowNanos);
    }

    /**
     * How much of the train its markers don't cover at each end.
     *
     * @param record the record
     * @return {front, rear} in mm, each 0 or more
     */
    static double[] uncovered(@Nonnull TrainRecord record) {
        List<DetectionMarker> markers = record.getMarkers();
        Double length = record.getHoldingLength();
        double front = 0;
        double rear = 0;
        if (markers.isEmpty() || length == null || length <= 0) {
            return new double[]{0, 0};
        }
        boolean frontCovered = false;
        boolean rearCovered = false;
        double frontFirst = Double.MAX_VALUE; // where the first marker starts, from the front
        double rearLast = 0;                  // where the last marker ends, from the front
        boolean offsetsKnown = true;
        for (DetectionMarker m : markers) {
            switch (m.getPlacement()) {
                case WHOLE_TRAIN:
                    return new double[]{0, 0};
                case FRONT:
                    frontCovered = true;
                    frontFirst = 0;
                    rearLast = Math.max(rearLast, m.getLength() == null ? 0 : m.getLength());
                    break;
                case REAR:
                    rearCovered = true;
                    break;
                case OFFSET:
                    if (m.getOffset() == null) {
                        offsetsKnown = false;
                    } else {
                        frontFirst = Math.min(frontFirst, m.getOffset());
                        rearLast = Math.max(rearLast,
                                m.getOffset() + (m.getLength() == null ? 0 : m.getLength()));
                    }
                    break;
                default:
                    break;
            }
        }
        if (!frontCovered) {
            // where the train's front is isn't known: its whole length may lie ahead of a marker
            front = offsetsKnown && frontFirst != Double.MAX_VALUE ? frontFirst : length;
        }
        if (!rearCovered) {
            rear = offsetsKnown ? Math.max(0, length - rearLast) : length;
        }
        return new double[]{Math.min(front, length), Math.min(rear, length)};
    }

    private static void extend(TrainRecord record, End end, Block endBlock, @CheckForNull Block inside,
            double lengthMm, @CheckForNull End leading, Map<Block, Entry> found) {
        if (lengthMm <= 0) {
            return;
        }
        if (leading == null || leading == end) {
            ahead(endBlock, inside, end, lengthMm, lengthMm, found);
        }
        if (leading == null || leading != end) {
            behind(record, endBlock, end, lengthMm, found);
        }
    }

    /**
     * Lay the stretch out along the paths that are set, away from the train.
     */
    private static void ahead(Block from, @CheckForNull Block cameFrom, End end, double left, double stretch,
            Map<Block, Entry> found) {
        for (Path p : from.getPaths()) {
            Block next = p.getBlock();
            if (next == null || next == cameFrom || found.containsKey(next) || !from.isPathSet(p)) {
                continue;
            }
            if (!joinedBack(next, from)) {
                continue;
            }
            found.put(next, new Entry(next, Kind.MAY_STILL_BE_HERE, end, stretch));
            double through = shortestWayOn(next, from);
            if (left - through > 0) {
                ahead(next, from, end, left - through, stretch, found);
            }
        }
    }

    /**
     * @return true if the Block entered has a set path back to the Block
     *         left, so the two are joined as the turnouts lie
     */
    private static boolean joinedBack(Block next, Block from) {
        for (Path back : next.getPaths()) {
            if (back.getBlock() == from && next.isPathSet(back)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The shortest way on through a Block entered from a neighbour: what it
     * can safely be said the stretch covers there.
     */
    private static double shortestWayOn(Block block, Block from) {
        double shortest = Double.MAX_VALUE;
        for (Block.WayThrough w : block.getWaysThrough()) {
            if (w.getOneEnd() == from || w.getOtherEnd() == from) {
                Block other = w.getOneEnd() == from ? w.getOtherEnd() : w.getOneEnd();
                shortest = Math.min(shortest, block.getRouteLengthMm(from, other));
            }
        }
        return shortest == Double.MAX_VALUE ? block.getLengthMm() : shortest;
    }

    /**
     * Lay the stretch out back along the Blocks the train came through.
     */
    private static void behind(TrainRecord record, Block endBlock, End end, double lengthMm,
            Map<Block, Entry> found) {
        List<TrainRecord.TrailEntry> trail = record.getTrail();
        Block current = endBlock;
        double left = lengthMm;
        for (int i = trail.size() - 1; i >= 0 && left > 0; i--) {
            TrainRecord.TrailEntry e = trail.get(i);
            if (e.getBlock() != current) {
                continue;
            }
            Block before = e.getFrom();
            if (before == null) {
                // the train was placed in this Block: the Blocks it was placed in with it, rear first
                // in the trail, are behind it in that order
                before = placedBehind(trail, i);
                if (before == null) {
                    return;
                }
            }
            if (!found.containsKey(before)) {
                found.put(before, new Entry(before, Kind.MAY_STILL_BE_HERE, end, lengthMm));
            }
            left -= wayThrough(trail, i, before, current);
            current = before;
        }
    }

    /**
     * The Block a train was placed in just behind the one at a trail entry
     * that placing made: placing lists the train's Blocks in the trail rear
     * first, all at one moment, with no Block entered from.
     */
    @CheckForNull
    private static Block placedBehind(List<TrainRecord.TrailEntry> trail, int i) {
        if (i == 0) {
            return null;
        }
        TrainRecord.TrailEntry here = trail.get(i);
        TrainRecord.TrailEntry prior = trail.get(i - 1);
        if (prior.getFrom() != null || prior.getTimeNanos() != here.getTimeNanos()) {
            return null;
        }
        return prior.getBlock();
    }

    /**
     * The length of the way a train took through a Block it came through: from
     * the Block it entered it from, if the trail says, to the Block it went on
     * to.
     */
    private static double wayThrough(List<TrainRecord.TrailEntry> trail, int after, Block block, Block to) {
        for (int j = after - 1; j >= 0; j--) {
            TrainRecord.TrailEntry e = trail.get(j);
            if (e.getBlock() == block) {
                return e.getFrom() == null ? block.getLengthMm() : block.getRouteLengthMm(e.getFrom(), to);
            }
        }
        return block.getLengthMm();
    }
}
