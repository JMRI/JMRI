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
 * may still be in, and those its leading end may have gone on into with
 * nothing to show it (see {@link UnseenAhead}).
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
 * from its lead loco's speed profile; nothing if there is no estimate, if
 * detection doesn't see its rear, or if detection has lost it since, as when
 * track power goes off and JMRI isn't told: then nothing would show that it
 * had stalled). So a
 * Block behind that reads empty, whether the train has left it or its
 * detection has dropped out, is held until the front has surely gone far
 * enough on for the rear to have left it, and a train that has stopped holds
 * it until it moves on. Empty never lets a Block go sooner, with one
 * exception: a train detected all along (Entire Train), seen only in Blocks
 * that are together at least as long as it is, whose lead loco has no speed
 * profile, or which has stopped where by its estimate it may be clear, lets go
 * of a Block behind whose detector reads empty and has never been seen to drop
 * out. Without that such a train kept the Block behind it for good. A Block
 * whose detector has dropped out before is held as ever, until the front has
 * crossed the Blocks ahead of it for the train's length.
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

    /**
     * Detection back for this long after a drop-out is back for all of a
     * train, in milliseconds: more than detectors and their sensors' delays
     * differ by.
     */
    static final long SEEN_AGAIN_MS = 3000;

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
        UnseenAhead.of(record, nowNanos)
                .forEach((b, end) -> found.putIfAbsent(b, new Entry(b, Kind.MAY_STILL_BE_HERE, end, 0)));
        if (leading == End.FRONT && length != null && length > 0) {
            // its rear is its length behind its front, wherever detection says it is, so a Block behind
            // that reads empty, by a drop-out, is held until the front has surely gone far enough on
            Block front = frontBeyond(record, blocks.get(0));
            if (front != blocks.get(0) && !found.containsKey(front)) {
                found.put(front, new Entry(front, Kind.MAY_STILL_BE_HERE, End.FRONT, 0));
            }
            Map<Block, Entry> withBehind = new LinkedHashMap<>(found);
            behind(record, front, End.REAR, length - surelyGoneMm(record, front, nowNanos), withBehind);
            if (front != blocks.get(0) || !isSeenToHaveLeft(record, blocks, length, withBehind, found, nowNanos)) {
                found.putAll(withBehind);
            }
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
            if (next != null && next != cameFrom && !found.containsKey(next) && from.mayPathBeSet(p)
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
            if (next != null && next != cameFrom && !found.containsKey(next) && from.mayPathBeSet(p)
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
     * The estimate can't tell that a train told to move has stalled. The
     * Blocks a stalled train's rear is in show occupied if its rear is
     * detected, so it is used only for a train whose rear is, and which
     * detection has not lost since.
     */
    private static double surelyGoneMm(TrainRecord record, Block leadingBlock, long nowNanos) {
        List<TrainRecord.TrailEntry> trail = record.getTrail();
        if (trail.isEmpty() || trail.get(trail.size() - 1).getBlock() != leadingBlock
                || uncovered(record)[1] > 0 || isLostSince(record, leadingBlock)) {
            return 0;
        }
        return TrainPositionEstimator.leastGoneMm(record, nowNanos);
    }

    /**
     * @return true if the Block the train leads in shows empty, or a Block it
     *         was in has shown empty under it since it last entered one
     */
    private static boolean isLostSince(TrainRecord record, Block leadingBlock) {
        if (leadingBlock.getState() == Block.UNOCCUPIED) {
            return true;
        }
        List<TrainRecord.TrailEntry> trail = record.getTrail();
        java.time.Instant entered = trail.get(trail.size() - 1).getTime();
        return record.getHistory().stream().anyMatch(why -> !why.getTime().isBefore(entered) // a clock can show both at once
                && (why.getRule() == TrainRecord.Reason.Rule.KEPT_AFTER_DROPOUT
                        || why.getRule() == TrainRecord.Reason.Rule.NOT_SEEN));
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
            // one with no length may only have been gone on into unseen: the stretch goes on from it
            Entry known = found.get(next);
            if (next == null || next == cameFrom || !from.isPathSet(p)
                    || (known != null && (known.getKind() == Kind.HERE || known.getLengthMm() > 0))) {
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
    static boolean joinedBack(Block next, Block from) {
        for (Path back : next.getPaths()) {
            if (back.getBlock() == from && next.mayPathBeSet(back)) {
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
        List<Block> back = new Way(record.getTrail()).onFrom(endBlock, end);
        double left = lengthMm;
        for (int i = 1; i < back.size() && left > 0; i++) {
            Block block = back.get(i);
            found.putIfAbsent(block, new Entry(block, Kind.MAY_STILL_BE_HERE, end, lengthMm));
            Block to = back.get(i - 1);
            Block from = i + 1 < back.size() ? back.get(i + 1) : null;
            left -= from == null ? block.getLengthMm() : block.getRouteLengthMm(from, to);
        }
    }

    /**
     * The Blocks a train has gone along, in the order they lie along its way,
     * worked out from its trail. Going to and fro over a Block doesn't put it
     * there again; going round to it again does. Where an end of the train
     * has taken another way out of a Block than before, the way it took last
     * is kept.
     */
    private static final class Way {

        /** The Blocks, from the end of the train that didn't lead last towards the one that did. */
        private final List<Block> blocks = new ArrayList<>();
        /** The end that led last. */
        private End led = End.FRONT;
        /** Where, in the Blocks, the last one it entered is. */
        private int at = 0;

        Way(@Nonnull List<TrainRecord.TrailEntry> trail) {
            boolean moved = false;
            for (TrainRecord.TrailEntry e : trail) {
                Block from = e.getFrom();
                if (from == null) {
                    blocks.add(e.getBlock()); // placing lists the Blocks the train was put in, rear first
                    at = blocks.size() - 1;
                    continue;
                }
                if (blocks.isEmpty()) {
                    blocks.add(from);
                }
                End by = e.getEnd() == End.REAR ? End.REAR : End.FRONT;
                if (by != led) {
                    turnRound();
                    led = by;
                    at = nearest(from, 1); // on from the other end of the train
                } else if (!moved && nearest(from, -1) == 0) {
                    turnRound(); // which end was its front wasn't known, and it was the other one
                    at = blocks.size() - 1;
                } else if (!isJoined(blocks.get(at), from) || (at > 0 && blocks.get(at - 1) == from)) {
                    at = nearest(from, -1); // the last Block it entered, or one it has gone back to since
                }
                moved = true;
                goInto(from); // it is in it already, unless that Block didn't see it pass
                goInto(e.getBlock());
            }
        }

        private void turnRound() {
            Collections.reverse(blocks);
            at = blocks.size() - 1 - at;
        }

        /**
         * @return where the nearest such Block is, or else the nearest joined
         *         to it, going one way along the Blocks from where the end
         *         that led is; that place itself if there is none
         */
        private int nearest(Block block, int step) {
            for (int i = at; i >= 0 && i < blocks.size(); i += step) {
                if (blocks.get(i) == block) {
                    return i;
                }
            }
            for (int i = at; i >= 0 && i < blocks.size(); i += step) {
                if (isJoined(blocks.get(i), block)) {
                    return i;
                }
            }
            return at;
        }

        private static boolean isJoined(Block one, Block other) {
            return one.getPaths().stream().anyMatch(p -> p.getBlock() == other);
        }

        private void goInto(Block next) {
            if (blocks.get(at) == next) {
                return;
            }
            at++;
            if (at == blocks.size() || blocks.get(at) != next) {
                blocks.subList(at, blocks.size()).clear();
                blocks.add(next);
            }
        }

        /**
         * @param block a Block the train is in
         * @param end   the end of the train to go on towards
         * @return that Block and those the way goes on through from it, in
         *         order; empty if the train hasn't gone through that Block
         */
        @Nonnull
        List<Block> onFrom(@Nonnull Block block, @Nonnull End end) {
            int i = blocks.isEmpty() ? -1 : blocks.subList(0, at + 1).lastIndexOf(block);
            if (i < 0) {
                i = blocks.indexOf(block);
            }
            if (i < 0) {
                return List.of();
            }
            if (end == led) {
                return blocks.subList(i, blocks.size());
            }
            List<Block> list = new ArrayList<>(blocks.subList(0, i + 1));
            Collections.reverse(list);
            return list;
        }
    }

    /**
     * Has a train detected all along left the Blocks behind it that it would
     * be kept in? It has if all of this is so:
     * <ul>
     * <li>it is detected all along (Entire Train);</li>
     * <li>its lead loco has no speed profile, so nothing says how far its front
     * has gone; or, with one, it has stopped, so that its front will go no
     * further, and the most it can have gone, by its estimate, is at least its
     * length. While it runs, the hold goes by the least it can have gone;</li>
     * <li>the Blocks it is seen in are together at least as long as it is, so
     * all of it can be where it is seen; in Blocks shorter than itself a part
     * of it must be elsewhere, whatever the detectors say, and a Block of no
     * known length counts as nothing;</li>
     * <li>detection has not lost it since it last entered a Block, as it does
     * when track power goes off and JMRI isn't told; or it has, but has been
     * seen again in all of these Blocks for a few seconds, by when a part of
     * it still behind would have been seen again too;</li>
     * <li>each Block behind has a detector, which reads empty, or shows another
     * train seen there, and has never been seen to drop out under a train
     * ({@link TrainTrackingMeasurements}).</li>
     * </ul>
     *
     * @param withBehind the Blocks it may be in, those kept behind included
     * @param found      the Blocks it may be in without them
     * @param nowNanos   the moment
     */
    private static boolean isSeenToHaveLeft(TrainRecord record, List<Block> blocks, double lengthMm,
            Map<Block, Entry> withBehind, Map<Block, Entry> found, long nowNanos) {
        if (record.getDetection() != TrainRecord.Detection.ENTIRE_TRAIN
                || (hasSpeedProfile(record) && !mayStandClear(record, blocks.get(0), lengthMm, nowNanos))
                || record.getTrail().isEmpty()
                || (isLostSince(record, blocks.get(0)) && !isSeenAgain(record, blocks))) {
            return false;
        }
        double seenIn = 0;
        for (Block b : blocks) {
            seenIn += Math.max(0.0f, b.getLengthMm());
        }
        if (seenIn < lengthMm) {
            return false;
        }
        TrainTrackingMeasurements measured = jmri.InstanceManager.getNullableDefault(TrainTrackingMeasurements.class);
        for (Block b : withBehind.keySet()) {
            if (!found.containsKey(b) && (!isEmptyOfIt(record, b) || b.getSensor() == null
                    || (measured != null && measured.getDropOuts(b) > 0))) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return true if a train detection lost has been seen again, in every
     *         Block it is in, for {@link #SEEN_AGAIN_MS}
     */
    private static boolean isSeenAgain(TrainRecord record, List<Block> blocks) {
        TrainRecord.Reason why = record.getConfidenceReason();
        return why != null && why.getRule() == TrainRecord.Reason.Rule.SEEN_AGAIN
                && blocks.stream().allMatch(b -> b.getState() == Block.OCCUPIED)
                && java.time.Duration.between(why.getTime(), java.time.Instant.now()).toMillis() >= SEEN_AGAIN_MS;
    }

    /**
     * @return true if the train was told to stop long enough ago to have
     *         stopped
     */
    static boolean hasStopped(TrainRecord record, long nowNanos) {
        double stoppingTime = jmri.InstanceManager.getOptionalDefault(TrainTrackingPreferences.class)
                .map(TrainTrackingPreferences::getStoppingTime)
                .orElse(TrainTrackingPreferences.DEFAULT_STOPPING_TIME);
        return Boolean.FALSE.equals(TrainRecordWatcher.isMoving(record, nowNanos, stoppingTime));
    }

    /**
     * @return true if the train has stopped, and the most its front can have
     *         gone into the Block it leads in is at least its length
     */
    private static boolean mayStandClear(TrainRecord record, Block leadingBlock, double lengthMm, long nowNanos) {
        if (!hasStopped(record, nowNanos)) {
            return false;
        }
        jmri.jmrit.roster.RosterEntry lead =
                (jmri.jmrit.roster.RosterEntry) Objects.requireNonNull(record.getFirstRosterEntry());
        TrainPositionEstimate estimate = TrainPositionEstimator.estimate(record,
                TrainPositionEstimator.Momentum.fromRoster(lead), nowNanos);
        return estimate != null && estimate.getBlock() == leadingBlock && estimate.getMaxMm() >= lengthMm;
    }

    /**
     * @return true if the Block reads empty, or what it shows is another train
     *         seen there
     */
    private static boolean isEmptyOfIt(TrainRecord record, Block b) {
        if (b.getState() == Block.UNOCCUPIED) {
            return true;
        }
        if (b.getState() != Block.OCCUPIED) {
            return false;
        }
        jmri.TrainRecordManager manager = jmri.InstanceManager.getNullableDefault(jmri.TrainRecordManager.class);
        if (manager != null) {
            for (TrainRecord other : manager.getRecords()) {
                if (other != record && other.isPlaced() && other.getBlocks().contains(b)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasSpeedProfile(TrainRecord record) {
        jmri.BasicRosterEntry lead = record.getFirstRosterEntry();
        return lead instanceof jmri.jmrit.roster.RosterEntry
                && ((jmri.jmrit.roster.RosterEntry) lead).getSpeedProfile() != null;
    }
}
