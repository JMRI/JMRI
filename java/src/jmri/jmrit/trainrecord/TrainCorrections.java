package jmri.jmrit.trainrecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.IdTag;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecord.Detection;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecord.DetectionMarker.Placement;
import jmri.TrainRecord.End;
import jmri.TrainRecord.LengthSource;
import jmri.TrainRecord.Reason;
import jmri.TrainRecord.TrainComponent;
import jmri.TrainRecordManager;

/**
 * The operator's corrections to train tracking: "train is here", "this Block
 * is empty", "uncoupled here" and "joined". They change only the train records: nothing on the
 * layout, and nothing in Dispatcher or Warrants. Callers check
 * {@link PermissionsTrainTracking#mayCorrect()} first.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
public final class TrainCorrections {

    private TrainCorrections() {
    }

    /**
     * The train is in this Block, and nowhere else: it is placed there.
     *
     * @param record the train's record
     * @param block  the Block
     */
    @InvokeOnLayoutThread
    public static void trainIsHere(@Nonnull TrainRecord record, @Nonnull Block block) {
        if (record.getBlocks().equals(List.of(block))) {
            return;
        }
        record.place(List.of(block), false, Reason.Rule.PLACED_BY_OPERATOR);
    }

    /**
     * The train is where it is recorded: as sure as if just seen, with the
     * operator as the reason.
     *
     * @param record the train's record, placed
     * @since 5.19.2
     */
    @InvokeOnLayoutThread
    public static void confirm(@Nonnull TrainRecord record) {
        if (record.isPlaced()) {
            record.place(record.getBlocks(), record.isFrontKnown(), Reason.Rule.PLACED_BY_OPERATOR);
        }
    }

    /**
     * No train is in this Block: every train recorded there is taken out of
     * it, and one that was only there is taken off the layout.
     *
     * @param block the Block
     */
    @InvokeOnLayoutThread
    public static void blockIsEmpty(@Nonnull Block block) {
        for (TrainRecord r : manager().getRecordsIn(block)) {
            List<Block> rest = new ArrayList<>(r.getBlocks());
            boolean frontKept = r.isFrontKnown() && rest.indexOf(block) != 0;
            rest.remove(block);
            if (rest.isEmpty()) {
                r.unplace();
            } else {
                r.place(rest, frontKept, Reason.Rule.PLACED_BY_OPERATOR);
            }
        }
    }

    /**
     * Told of trains divided and joined, just before the records change. For
     * {@link TrainTrackingRecording}; made known by
     * {@link InstanceManager#store(Object, Class)}.
     */
    interface Listener {

        /**
         * As {@link TrainCorrections#uncoupled}, which it can't refuse.
         *
         * @param train    the train, as it was
         * @param name     the name of the part left
         * @param left     the end left
         * @param lengthMm the length given, or null
         */
        void uncoupled(@Nonnull TrainRecord train, @Nonnull String name, @Nonnull End left,
                @CheckForNull Double lengthMm);

        /**
         * As {@link TrainCorrections#joined}, which it can't refuse.
         *
         * @param train    the train, as it was
         * @param standing the stock, as it was
         * @param at       the end coupled
         */
        void joined(@Nonnull TrainRecord train, @Nonnull TrainRecord standing, @Nonnull End at);
    }

    /**
     * @param train a train's record
     * @return a name for stock uncoupled from it, that no record has
     * @since 5.19.4
     */
    @Nonnull
    public static String nameForStock(@Nonnull TrainRecord train) {
        String name = Bundle.getMessage("UncoupledStockName", train.getName());
        String unused = name;
        for (int i = 2; manager().getByName(unused) != null; i++) {
            unused = name + " " + i;
        }
        return unused;
    }

    /**
     * Part of a train has been uncoupled and is left standing, with no loco:
     * it gets a record of its own, and the train keeps the rest. Where the
     * cut was isn't known, so the part left is taken to be in every Block the
     * train was, until detection or the operator shows it isn't; where
     * detection doesn't see it, that is every Block the train may still have
     * been in at that end (see {@link TrainExtent}).
     * <p>
     * Each part keeps the train's detection at its own end; a marker
     * somewhere in the middle stays with the train, where on it no longer
     * known.
     *
     * @param train    the train's record, placed
     * @param name     the name for the part left, which no record has
     * @param left     the end of the train that is left standing
     * @param lengthMm the length of the part left, in millimetres. Null if it
     *                 is all the train's stock, so that only its locos go on:
     *                 the part left is then taken to be as long as the train
     *                 was. If only some was left and how much isn't known,
     *                 give the train's length: both are then taken to be that
     *                 long
     * @return the record of the part left
     * @throws IllegalArgumentException if the train isn't placed, the name is
     *                                  empty or another record has it, the
     *                                  length is not more than 0, or
     *                                  detection would see no part of the
     *                                  train that goes on; nothing has then
     *                                  changed
     * @since 5.19.4
     */
    @Nonnull
    @InvokeOnLayoutThread
    public static TrainRecord uncoupled(@Nonnull TrainRecord train, @Nonnull String name, @Nonnull End left,
            @CheckForNull Double lengthMm) {
        if (!train.isPlaced()) {
            throw new IllegalArgumentException("train " + train.getName() + " isn't placed");
        }
        if (lengthMm != null && !(lengthMm > 0)) {
            throw new IllegalArgumentException("a length must be more than 0: " + lengthMm);
        }
        List<DetectionMarker> goesOn = markersOfPart(train, left == End.FRONT ? End.REAR : End.FRONT, true);
        if (goesOn.isEmpty() && train.getDetection() != Detection.NOT_DETECTED) {
            throw new IllegalArgumentException("detection sees only the part of " + train.getName() + " left");
        }
        List<DetectionMarker> stays = markersOfPart(train, left, false);
        List<Block> blocks = train.getBlocks();
        if (stays.isEmpty()) {
            for (TrainExtent.Entry e : TrainExtent.of(train)) {
                if (e.getEnd() == left && !blocks.contains(e.getBlock())) {
                    blocks.add(left == End.FRONT ? 0 : blocks.size(), e.getBlock());
                }
            }
        }
        Double whole = train.getHoldingLength();

        TrainRecord part = manager().newRecord(name);
        for (Listener l : InstanceManager.getList(Listener.class)) {
            l.uncoupled(train, part.getName(), left, lengthMm);
        }
        part.setLeftStandingBy(train.getName());
        setMarkers(part, stays);
        part.setLength(LengthSource.ENTERED, lengthMm != null ? lengthMm : whole);
        part.setTrainComponents(List.of(new TrainComponent(part.getName(), null)));

        setMarkers(train, goesOn);
        train.setTrainComponents(List.of(new TrainComponent(train.getName(), null)));
        train.setMeasuredLength(null, false);
        train.setLength(LengthSource.OPERATIONS, null);
        train.setLength(LengthSource.ENTERED, whole == null || lengthMm == null ? null
                : whole > lengthMm ? Double.valueOf(whole - lengthMm) : whole);
        part.place(blocks, train.isFrontKnown(), Reason.Rule.LEFT_STANDING);
        return part;
    }

    /**
     * A train has been coupled to stock left standing, and takes it away:
     * they are one train, the train's record, and the record of the standing
     * stock is removed. It is in every Block either was in, and as long as
     * both together.
     * <p>
     * Its front stays its front, with the stock ahead of it if it was coupled
     * at that end, except where it is a loco alone, detected at its front and
     * with no length known, as after {@link #uncoupled} with none given: the
     * loco's end is then the front of the whole train, as when it has run
     * round.
     *
     * @param train    the train's record, placed
     * @param standing the record of the stock, left standing and placed
     * @param at       the end of the train that is coupled to it
     * @throws IllegalArgumentException if either isn't placed, or the second
     *                                  isn't stock left standing; nothing has
     *                                  then changed
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    public static void joined(@Nonnull TrainRecord train, @Nonnull TrainRecord standing, @Nonnull End at) {
        if (train == standing || !train.isPlaced() || !standing.isPlaced() || standing.getLeftStandingBy() == null) {
            throw new IllegalArgumentException(standing.getName() + " isn't standing stock " + train.getName()
                    + " can be joined to");
        }
        for (Listener l : InstanceManager.getList(Listener.class)) {
            l.joined(train, standing, at);
        }
        Double length = train.getHoldingLength();
        Double more = standing.getHoldingLength();
        boolean stockAhead = at == End.FRONT;
        List<Block> blocks = train.getBlocks();
        if (stockAhead && length == null && train.getDetection() == Detection.HEAD_ONLY) {
            Collections.reverse(blocks);
            stockAhead = false;
        }
        Block coupledIn = blocks.get(stockAhead ? 0 : blocks.size() - 1);
        List<Block> beyond = standing.getBlocks();
        beyond.removeAll(blocks);
        if (beyond.size() > 1 && !isJoined(beyond.get(0), coupledIn)
                && isJoined(beyond.get(beyond.size() - 1), coupledIn)) {
            Collections.reverse(beyond); // the nearest to the train first
        }
        for (Block b : beyond) {
            blocks.add(stockAhead ? 0 : blocks.size(), b);
        }
        // which end of the standing stock a marker at one end of it is now at isn't known, so only stock seen
        // throughout counts
        boolean stockSeen = standing.getDetection() == Detection.ENTIRE_TRAIN;
        boolean frontSeen = stockAhead ? stockSeen : isEndSeen(train, Placement.FRONT);
        boolean rearSeen = stockAhead ? isEndSeen(train, Placement.REAR) : stockSeen;
        boolean allSeen = stockSeen && train.getDetection() == Detection.ENTIRE_TRAIN;
        List<TrainComponent> components = train.getTrainComponents();
        components.addAll(stockAhead ? 0 : components.size(), standing.getTrainComponents());
        Set<IdTag> tags = standing.getIdTags();

        manager().remove(standing);
        tags.forEach(train::addIdTag);
        if (allSeen) {
            train.setDetection(Detection.ENTIRE_TRAIN);
        } else if (frontSeen) {
            train.setDetection(rearSeen ? Detection.HEAD_AND_TAIL : Detection.HEAD_ONLY);
        } else {
            train.setCustomMarkers(List.of(rearSeen ? DetectionMarker.rear(null)
                    : DetectionMarker.atOffset(null, null)));
        }
        train.setTrainComponents(components);
        train.setMeasuredLength(null, false);
        train.setLength(LengthSource.ENTERED, length == null ? more : more == null ? length
                : Double.valueOf(length + more));
        train.place(blocks, blocks.size() > 1 || train.isFrontKnown(), Reason.Rule.JOINED);
    }

    /**
     * What detection sees of one part of a train that is divided in two.
     *
     * @param train  the train, as it was
     * @param end    the end of it the part is at
     * @param middle true to count markers that may be anywhere in the middle
     * @return the part's markers; empty if detection doesn't see it
     */
    private static List<DetectionMarker> markersOfPart(TrainRecord train, End end, boolean middle) {
        List<DetectionMarker> markers = new ArrayList<>();
        for (DetectionMarker m : train.getMarkers()) {
            if (m.getPlacement() == Placement.WHOLE_TRAIN
                    || m.getPlacement() == (end == End.FRONT ? Placement.FRONT : Placement.REAR)) {
                markers.add(m);
            } else if (middle && m.getPlacement() == Placement.OFFSET) {
                markers.add(DetectionMarker.atOffset(null, m.getLength()));
            }
        }
        return markers;
    }

    private static void setMarkers(TrainRecord r, List<DetectionMarker> markers) {
        for (Detection d : List.of(Detection.ENTIRE_TRAIN, Detection.HEAD_ONLY, Detection.NOT_DETECTED)) {
            if (markers.equals(DetectionMarker.forDetection(d))) {
                r.setDetection(d);
                return;
            }
        }
        r.setCustomMarkers(markers);
    }

    private static boolean isEndSeen(TrainRecord r, Placement end) {
        return r.getMarkers().stream()
                .anyMatch(m -> m.getPlacement() == end || m.getPlacement() == Placement.WHOLE_TRAIN);
    }

    private static boolean isJoined(Block one, Block other) {
        return one.getPaths().stream().anyMatch(p -> p.getBlock() == other)
                || other.getPaths().stream().anyMatch(p -> p.getBlock() == one);
    }
    /**
     * The trains last seen leaving a Block onto track that isn't a Block, and
     * not placed since: a train coming back out there is most likely one of
     * them. Most recently left first.
     *
     * @param block the Block
     * @return the records
     * @since 5.19.3
     */
    @Nonnull
    public static List<TrainRecord> leftBy(@Nonnull Block block) {
        List<TrainRecord> found = new ArrayList<>();
        for (TrainRecord r : manager().getRecords()) {
            if (!r.isDisposed() && r.getLeftDetectedTrackAt() == block) {
                found.add(r);
            }
        }
        found.sort(Comparator.comparing((TrainRecord r) -> r.getHistory().get(0).getTime()).reversed());
        return found;
    }

    /**
     * The trains to offer for a Block, most likely first: those last seen
     * leaving it onto track that isn't a Block (see {@link #leftBy}), then
     * those with an end next to it, then the others, each by name.
     *
     * @param block the Block
     * @return the records not already in the Block
     */
    @Nonnull
    public static List<TrainRecord> suggestions(@Nonnull Block block) {
        List<TrainRecord> next = new ArrayList<>();
        List<TrainRecord> others = new ArrayList<>();
        for (TrainRecord r : manager().getRecords()) {
            if (r.isDisposed() || r.getBlocks().contains(block)) {
                continue;
            }
            (isNextTo(r, block) ? next : others).add(r);
        }
        Comparator<TrainRecord> byName = Comparator.comparing(TrainRecord::getName);
        next.sort(byName);
        others.sort(byName);
        List<TrainRecord> all = new ArrayList<>(leftBy(block));
        next.removeAll(all);
        others.removeAll(all);
        all.addAll(next);
        all.addAll(others);
        return all;
    }

    /**
     * @param r     a record
     * @param block a Block
     * @return true if one of the train's ends is in a Block joined to it by
     *         a path
     */
    public static boolean isNextTo(@Nonnull TrainRecord r, @Nonnull Block block) {
        List<Block> blocks = r.getBlocks();
        if (blocks.isEmpty()) {
            return false;
        }
        for (Block end : List.of(blocks.get(0), blocks.get(blocks.size() - 1))) {
            for (Path p : block.getPaths()) {
                if (p.getBlock() == end) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The record for a loco marker: the record of its roster entry, else
     * the record named by its text, else a new record for it.
     *
     * @param entry the marker's roster entry, or null
     * @param name  the marker's text, or null
     * @return the record, or null if the marker has neither
     */
    @CheckForNull
    @InvokeOnLayoutThread
    public static TrainRecord recordForMarker(@CheckForNull BasicRosterEntry entry, @CheckForNull String name) {
        TrainRecordManager m = manager();
        if (entry != null) {
            TrainRecord r = m.getByRosterEntry(entry);
            if (r == null) {
                r = m.getByName(entry.getId());
            }
            if (r == null) {
                r = m.newRecord(entry.getId());
            }
            if (r.getFirstRosterEntry() == null) {
                r.insertFirstRosterEntry(entry);
            }
            return r;
        }
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        TrainRecord r = m.getByName(name);
        return r != null ? r : m.newRecord(name);
    }

    private static TrainRecordManager manager() {
        return InstanceManager.getDefault(TrainRecordManager.class);
    }
}
