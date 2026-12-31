package jmri.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BeanSetting;
import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.NamedBean;
import jmri.Path;
import jmri.Sensor;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.Reason;
import jmri.jmrit.trainrecord.TrainPositionEstimator;
import jmri.util.ThreadingUtil;

/**
 * Follows placed trains from Block to Block, for their
 * {@link DefaultTrainRecord}s. It watches only: it sets nothing on the layout.
 * <p>
 * While any record is placed, it listens to every Block's occupancy sensor:
 * <ul>
 * <li>When a Block goes occupied next to an end of exactly one placed
 * train, along a path that is set, that train has entered it at that end.
 * It is dated by when the sensor first reported it (its raw state), not by
 * when any debounce let it through.</li>
 * <li>When no train has a way set to it, but one is next to it over turnouts
 * whose state isn't known, as those with no feedback aren't until they are
 * first commanded, that train has entered it. While points may still be
 * moving, a train they move away from counts for a second only.</li>
 * <li>A train kept for some time in a Block with nothing to show it there, and
 * not heard told to move, hasn't entered the next one if a train seen beside
 * it could have: its record was left where the train no longer is.</li>
 * <li>When it is next to an end of one train only, that was told to stop long
 * enough before to have stopped (see
 * {@link #isMoving(TrainRecord, long, double)}), the train hasn't entered it:
 * the Block is occupied with no train to explain it.</li>
 * <li>When it is next to an end of several trains, and only one of them was
 * moving, its lead loco told to move while the others' were told to stop
 * long enough before (see {@link #isMoving(TrainRecord, long, double)}), that
 * one has entered it.
 * Otherwise each becomes {@link Confidence#AMBIGUOUS} until the Block's value
 * says which train it is, or one of them in a single Block leaves it while the
 * Block it could have entered still shows occupied: that one entered it. A
 * train with no speed command known, as one driven by a throttle JMRI doesn't
 * hear, is never ruled out this way. A train is taken to have stopped once its
 * decoders' deceleration, stored in its roster entries (CV4), would have
 * stopped it, or after the stopping time in Preferences if that isn't known
 * ({@link Placer#stoppedAfterSeconds()}). A
 * released throttle leaves the loco as it was if every command to it after
 * the release would be heard ({@link jmri.LocoSpeedSource#hearsEveryCab}).
 * Failing that, of trains that are each stopped, heading away from the
 * Block, or kept by what drives them to the Blocks set aside for them (as
 * Dispatcher does a train it runs automatically), the one the Block was set
 * aside for has entered it.</li>
 * <li>When it is next to no train's end, but can be reached from an end of
 * one train through a run of Blocks with no detector (each joined to the
 * next along a path that is set, by the one shortest way), that train has
 * entered it through them: the dark Blocks are added to its Blocks too. If
 * several trains could have, each is {@link Confidence#AMBIGUOUS} as
 * above. A train whose only Block has emptied is likewise taken to have gone
 * through a Block next to it that has shown occupied since before the train
 * was placed, once the Block beyond that one goes occupied.</li>
 * <li>When a Block a train is in goes unoccupied and the train is still in
 * other Blocks, it has left that Block if the Block is at one of its ends,
 * unless it is the Block its leading end was last seen to enter, half a
 * second or more before, or when it should have reached it by its speed
 * profile, and the train is told to run on into it: the
 * leading end can't have left it
 * backwards, so the train is kept there, {@link Confidence#ESTIMATED}, as
 * for a drop-out below, and seen again when the Block shows occupied.
 * If it was the train's only Block, or one between others, the train is
 * kept there, {@link Confidence#ESTIMATED}: a drop-out and a departure onto
 * undetected track can't be told apart here. If the train is then seen to
 * enter the next Block, the Block it was kept in has been left. A train kept
 * so, told to move when its Block emptied, next to a Block another train has
 * since left while it still shows occupied, ran in behind that train: it is
 * there.</li>
 * <li>A Block with no detector can't show that it is empty. A train leaves
 * the dark Blocks at its rear when it is seen to leave a detected Block in
 * front of them, since its rear must have passed them first. A train seen
 * in none of its Blocks is {@link Confidence#ESTIMATED}.</li>
 * </ul>
 * <p>
 * <b>Possible trains.</b> While it isn't known which train entered a Block,
 * the trains it may be are its possible trains (see
 * {@link #getPossibleTrains(Block)}). If a Block beyond then goes occupied
 * that no train is next to, one of the same trains has gone on into it, so
 * they are its possible trains too, and so on from Block to Block: it isn't
 * reported as occupied with no train to explain it. Once something shows
 * which train entered the first, that train has entered them all. The first
 * keeps its possible trains when it empties while a Block beyond it still has
 * them.
 * <p>
 * It also places a record when a Block's value is set to something that
 * identifies it, and makes a record for a roster entry or ID tag value that
 * has none. A value the Block passed along itself, from a neighbour as a
 * train entered (see {@link Block#isValueFollowed()}), is used for this, and
 * to say which of several trains entered a Block, only if the
 * {@link Placer} says so: where trains run close together it can be another
 * train's.
 * <p>
 * Everything is handled on the layout thread (Swing thread), in the order
 * it happened.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
public class TrainRecordWatcher {

    private final Supplier<List<DefaultTrainRecord>> records;
    private final Placer placer;
    private final Map<Block, Watched> watched = new HashMap<>();
    private final Map<DefaultTrainRecord, Confidence> beforeAmbiguity = new HashMap<>();
    private final Map<Block, List<Candidate>> ambiguous = new HashMap<>();
    /** Blocks entered from one that several trains could have entered, by whichever of them it was. */
    private final Map<Block, GoneOn> goneOn = new LinkedHashMap<>();
    /** The trains each Block may hold, as last told; read on any thread, so replaced and never changed. */
    private volatile Map<Block, List<TrainRecord>> possible = Map.of();
    /** Blocks occupied with no train to explain it, until they empty or a train is taken to be there. */
    private final Set<Block> unexplained = new HashSet<>();
    /** Trains not seen to move before, taken to have entered a Block for want of any other, as they were before. */
    private final Map<DefaultTrainRecord, Guess> guesses = new HashMap<>();
    /** For a train last seen to enter a Block whose two ends join the Block it came from, how the points lay then. */
    private final Map<DefaultTrainRecord, WayIn> cameInBy = new HashMap<>();
    private final PropertyChangeListener blockManagerListener = this::blockManagerChanged;
    private final PropertyChangeListener instanceManagerListener = this::instanceManagerChanged;
    private TurnoutTimes turnoutTimes;
    private BlockManager blockManager = null;
    private boolean sensorsWatched = false;

    /**
     * Places records from Block values; done by the manager, which can find
     * and make records.
     */
    public interface Placer {

        /**
         * A Block's value was set while it was occupied, or the Block went
         * occupied with a value. Place the record it identifies there if
         * that record is not placed, making a record for a roster entry or
         * ID tag value that has none.
         *
         * @param block the Block
         * @param value its value
         */
        void valueSet(@Nonnull Block block, @Nonnull Object value);

        /**
         * @param value a Block value
         * @return the record it identifies, or null
         */
        @CheckForNull
        TrainRecord recordFor(@CheckForNull Object value);

        /**
         * A Block's detector shows it occupied when no train could have
         * entered it, or it no longer does.
         *
         * @param block       the Block
         * @param unexplained true if its occupancy is unexplained
         */
        default void unexplained(@Nonnull Block block, boolean unexplained) {
        }

        /**
         * The trains some Blocks may hold have changed (see
         * {@link TrainRecordWatcher#getPossibleTrains(Block)}).
         *
         * @param blocks those Blocks
         * @since 5.19.4
         */
        default void possibleTrainsChanged(@Nonnull Set<Block> blocks) {
        }

        /**
         * @param block a Block
         * @return true if its detector is not to be believed
         */
        default boolean isUntrusted(@Nonnull Block block) {
            return false;
        }

        /**
         * @return true if a value a Block passed along itself (see
         *         {@link Block#isValueFollowed()}) is used to place a
         *         record or say which train entered a Block; false if only
         *         values set on a Block are
         * @since 5.19.2
         */
        default boolean useFollowedValues() {
            return false;
        }

        /**
         * @return how long after a train is told to stop it is taken to have
         *         stopped, in seconds, when its locos' deceleration isn't
         *         known
         * @since 5.19.2
         */
        default double stoppedAfterSeconds() {
            return STOPPED_AFTER_SECONDS;
        }
    }

    /**
     * @param records the records, read each time they are needed
     * @param placer  places records from Block values
     */
    public TrainRecordWatcher(@Nonnull Supplier<List<DefaultTrainRecord>> records, @Nonnull Placer placer) {
        this.records = Objects.requireNonNull(records, "records");
        this.placer = Objects.requireNonNull(placer, "placer");
    }

    /**
     * Start listening to the Blocks' values, and to their sensors while any
     * record is placed. The Blocks are those of the default BlockManager,
     * and of any BlockManager later made the default.
     */
    @InvokeOnLayoutThread
    public void start() {
        InstanceManager.addPropertyChangeListener(InstanceManager.getDefaultsPropertyName(BlockManager.class),
                instanceManagerListener);
        useBlockManager(InstanceManager.getDefault(BlockManager.class));
        turnoutTimes = new TurnoutTimes();
        placementChanged();
    }

    /**
     * Stop listening to everything.
     */
    @InvokeOnLayoutThread
    public void dispose() {
        InstanceManager.removePropertyChangeListener(InstanceManager.getDefaultsPropertyName(BlockManager.class),
                instanceManagerListener);
        useBlockManager(null);
        if (turnoutTimes != null) {
            turnoutTimes.dispose();
            turnoutTimes = null;
        }
        ambiguous.clear();
        goneOn.clear();
        possible = Map.of();
        unexplained.clear();
        beforeAmbiguity.clear();
        guesses.clear();
        cameInBy.clear();
    }

    private void instanceManagerChanged(PropertyChangeEvent e) {
        onLayoutThread(() -> useBlockManager(InstanceManager.containsDefault(BlockManager.class)
                ? InstanceManager.getDefault(BlockManager.class) : null));
    }

    /**
     * Follow the Blocks of a BlockManager, leaving those of any other.
     */
    private void useBlockManager(@CheckForNull BlockManager bm) {
        if (bm == blockManager) {
            return;
        }
        if (blockManager != null) {
            blockManager.removePropertyChangeListener(jmri.Manager.PROPERTY_BEANS, blockManagerListener);
        }
        for (Block b : new ArrayList<>(watched.keySet())) {
            unwatch(b);
        }
        blockManager = bm;
        if (bm != null) {
            bm.addPropertyChangeListener(jmri.Manager.PROPERTY_BEANS, blockManagerListener);
            for (Block b : bm.getNamedBeanSet()) {
                watch(b);
            }
        }
    }

    /**
     * A record was placed, unplaced or removed: listen to the sensors while
     * any record is placed, or has left onto track that isn't a Block and may
     * be seen late, and forget anything pending for a record no longer
     * placed.
     */
    @InvokeOnLayoutThread
    public void placementChanged() {
        boolean any = false;
        for (DefaultTrainRecord r : records.get()) {
            // a train taken to have left onto track that isn't a Block may yet be seen late next door
            if (!r.isDisposed() && (r.isPlaced() || r.getLeftDetectedTrackAt() != null)) {
                any = true;
                break;
            }
        }
        if (any != sensorsWatched) {
            sensorsWatched = any;
            for (Watched w : watched.values()) {
                w.setSensorWatched(any);
            }
        }
        ambiguous.values().forEach(list -> list.removeIf(c -> !c.record.isPlaced() || c.record.isDisposed()));
        ambiguous.values().removeIf(List::isEmpty);
        beforeAmbiguity.keySet().removeIf(r -> !r.isPlaced() || r.isDisposed());
        guesses.keySet().removeIf(r -> !r.isPlaced() || r.isDisposed());
        cameInBy.keySet().removeIf(r -> !r.isPlaced() || r.isDisposed());
        tellPossibleTrains();
    }

    /**
     * A train was placed: it is what its Blocks show occupied. Another that
     * may have entered one of them didn't. One that was taken to have for
     * want of any other is where it was before, if it is still seen there,
     * had not been seen to move since it was placed, and wasn't known to be
     * told to. This is how a train put down beside another looks: the Block
     * goes occupied before anything says which train is there.
     *
     * @param placed the train
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    public void placed(@Nonnull DefaultTrainRecord placed) {
        guesses.remove(placed);
        beforeAmbiguity.remove(placed);
        ambiguous.values().forEach(list -> list.removeIf(c -> c.record == placed));
        ambiguous.values().removeIf(List::isEmpty);
        for (Block block : placed.getBlocks()) {
            unexplained.remove(block);
            goneOn.remove(block);
            // a value may be put right by another, which can still name one of these
            List<Candidate> others = placed.isIdentifiedByValue() ? null : ambiguous.remove(block);
            if (others != null) {
                restore(block, others);
            }
            for (Map.Entry<DefaultTrainRecord, Guess> e : new ArrayList<>(guesses.entrySet())) {
                DefaultTrainRecord r = e.getKey();
                Guess before = e.getValue();
                if (before.entered == block && before.blocks.stream()
                        .anyMatch(b -> detector(b) != null && b.getState() == Block.OCCUPIED)) {
                    guesses.remove(r);
                    r.notEntered(block, before.blocks, before.frontKnown, before.leading,
                            reason(Reason.Rule.AMBIGUITY_CLEARED, block, Instant.now()));
                }
            }
        }
        tellPossibleTrains();
    }

    private void blockManagerChanged(PropertyChangeEvent e) {
        onLayoutThread(() -> {
            if (e.getOldValue() instanceof Block) {
                unwatch((Block) e.getOldValue());
            }
            if (e.getNewValue() instanceof Block) {
                watch((Block) e.getNewValue());
            }
            if (!(e.getOldValue() instanceof Block) && !(e.getNewValue() instanceof Block)) {
                // the list changed as a whole, as when a panel file has loaded with the manager's notices of each
                // Block silenced: follow the Blocks it holds now
                watchAll();
            }
        });
    }

    /**
     * Follow every Block the BlockManager holds now, and no other.
     */
    private void watchAll() {
        if (blockManager == null) {
            return;
        }
        Set<Block> now = blockManager.getNamedBeanSet();
        for (Block b : new ArrayList<>(watched.keySet())) {
            if (!now.contains(b)) {
                unwatch(b);
            }
        }
        for (Block b : now) {
            watch(b);
        }
    }

    private void watch(Block b) {
        if (!watched.containsKey(b)) {
            Watched w = new Watched(b);
            watched.put(b, w);
            w.setSensorWatched(sensorsWatched);
        }
    }

    private void unwatch(Block b) {
        Watched w = watched.remove(b);
        if (w != null) {
            w.dispose();
        }
        ambiguous.remove(b);
        goneOn.remove(b);
        tellPossibleTrains();
    }

    private static void onLayoutThread(Runnable r) {
        if (ThreadingUtil.isLayoutThread()) {
            r.run();
        } else {
            ThreadingUtil.runOnLayoutEventually(r::run);
        }
    }

    /**
     * A Block went occupied.
     */
    private void occupied(Block block, long timeNanos, Instant time) {
        if (placer.isUntrusted(block)) {
            return;
        }
        if (goneOn.containsKey(block) || (ambiguous.containsKey(block) && isOneBeyond(block))) {
            return; // seen again: it is still not known which train it is
        }
        ambiguous.remove(block);
        List<Candidate> candidates = new ArrayList<>();
        DefaultTrainRecord kept = null;
        for (DefaultTrainRecord r : records.get()) {
            if (!r.isPlaced() || r.isDisposed()) {
                continue;
            }
            List<Block> blocks = r.getBlocks();
            if (blocks.contains(block)) {
                if (r.getConfidence() == Confidence.ESTIMATED) {
                    kept = r; // seen again, unless another train may have entered (below)
                    continue;
                }
                return;
            }
            Block first = blocks.get(0);
            Block last = blocks.get(blocks.size() - 1);
            List<Block> fromFirst = joinedBySetPathAt(first, block, timeNanos) ? List.of() : null;
            List<Block> fromLast = last != first && joinedBySetPathAt(last, block, timeNanos) ? List.of() : null;
            if (fromFirst != null || fromLast != null) {
                candidates.add(new Candidate(r, block, fromFirst, fromLast, timeNanos, time,
                        first == last && hasGoneRoundTo(r, block, timeNanos)));
            }
        }
        if (kept != null) {
            // a train kept here after the Block emptied: it is seen again, unless another train next to the Block,
            // not known to be standing, may have entered it, as when the kept train went on past a detector that
            // missed it and the train behind has now come in
            candidates.removeIf(c -> Boolean.FALSE.equals(isMoving(c.record, timeNanos)));
            if (candidates.isEmpty()) {
                kept.setConfidence(Confidence.CONFIRMED, reason(Reason.Rule.SEEN_AGAIN, block, time));
                return;
            }
        }
        if (candidates.isEmpty()) {
            candidates = throughDarkBlocks(block, timeNanos, time);
            if (candidates.isEmpty() && keptBeyond(block, timeNanos, false, Block.UNOCCUPIED) == null) {
                DefaultTrainRecord back = leftJustBefore(block, time);
                if (back != null) {
                    // taken to have left onto track that isn't a Block, but seen here: it came this way, late
                    back.backFromUndetected(Objects.requireNonNull(back.getLeftDetectedTrackAt(), "left"), block);
                    return;
                }
            }
        } else {
            // a train reaching the Block through Blocks with no detector may have come in as well as one next to it,
            // as when one train stands or pulls away beside the Block while another comes towards it through a dark
            // Block: which did is for the rules below
            for (Candidate d : throughDarkBlocks(block, timeNanos, time)) {
                if (candidates.stream().noneMatch(c -> c.record == d.record)) {
                    candidates.add(d);
                }
            }
        }
        if (!candidates.isEmpty() && candidates.stream().allMatch(c -> Boolean.TRUE.equals(isBehind(c, block, timeNanos)))
                && keptBeyond(block, timeNanos, true, Block.UNOCCUPIED) != null) {
            // the Block is behind every train next to it, none told to change direction: a train that went on
            // unseen past a detector that missed it has come in, rather than one of these backing into it; it is
            // placed there below if its Block has emptied, and otherwise when it does
            candidates = List.of();
        }
        if (candidates.size() == 1 && Boolean.FALSE.equals(isMoving(candidates.get(0).record, timeNanos))) {
            // the only train next to it was told to stop long enough before to have stopped: it can't have come in,
            // so the Block is occupied by something else, as a fault, stock left there, or a train JMRI doesn't know
            candidates = List.of();
        }
        if (candidates.size() > 1) {
            candidates = withoutThosePointsLeft(candidates, block, timeNanos);
        }
        candidates = withoutThoseLongUnseen(candidates, timeNanos, time);
        Candidate moving = candidates.size() > 1 ? onlyOneMoving(candidates, timeNanos) : null;
        Candidate heading = candidates.size() > 1 && moving == null ? onlyOneHeadingThere(candidates, block, timeNanos)
                : null;
        Candidate reserved = candidates.size() > 1 && moving == null && heading == null
                ? onlyOneReservedFor(candidates, block, timeNanos) : null;
        Candidate settled = moving != null ? moving : heading != null ? heading : reserved;
        if (candidates.size() == 1 && candidates.get(0).end() != null) {
            enter(block, candidates.get(0), false);
        } else if (settled != null) {
            Candidate c = settled;
            c.record.entered(c.through(Objects.requireNonNull(c.end(), "end")), block, c.end(), c.timeNanos, c.time,
                    moving != null ? Reason.Rule.SETTLED_BY_MOVEMENT
                            : heading != null ? Reason.Rule.SETTLED_BY_DIRECTION : Reason.Rule.SETTLED_BY_RESERVATION);
            beforeAmbiguity.remove(c.record);
            leaveEmptyFarEnd(c.record);
        } else if (!candidates.isEmpty()) {
            // one train alone here is next to both of its ends, and which leads isn't known
            Reason.Rule rule = candidates.size() == 1 ? Reason.Rule.ENTERED_END_UNKNOWN : Reason.Rule.AMBIGUOUS;
            for (Candidate c : candidates) {
                if (!beforeAmbiguity.containsKey(c.record)) {
                    beforeAmbiguity.put(c.record, c.record.getConfidence());
                }
                c.record.setConfidence(Confidence.AMBIGUOUS, reason(rule, block, time));
            }
            ambiguous.put(block, candidates);
            settleByValue(block, usable(block));
        } else if (keptBeyond(block, timeNanos, false, Block.UNOCCUPIED) != null) {
            // a train kept in a Block that emptied, with an empty Block between it and this one whose detector
            // didn't see it pass, as when its rear left before its front reached this Block
            Map.Entry<DefaultTrainRecord, Block> k = Objects.requireNonNull(
                    keptBeyond(block, timeNanos, false, Block.UNOCCUPIED), "kept");
            DefaultTrainRecord r = k.getKey();
            Block left = r.getBlocks().get(0);
            r.enteredPastUnseen(k.getValue(), block, !isAtRearOfOneBlock(r, k.getValue()), timeNanos, time,
                    Reason.Rule.ENTERED_UNEXPLAINED_BEYOND);
            beforeAmbiguity.remove(r);
            r.left(left, Reason.Rule.LEFT);
        } else if (reachedPastUnseen(block, timeNanos) != null) {
            // the front of a train still seen in the Block behind has gone right through the empty one between, whose
            // detector didn't see it: it stands across the three
            Map.Entry<DefaultTrainRecord, Block> k = Objects.requireNonNull(reachedPastUnseen(block, timeNanos), "through");
            DefaultTrainRecord r = k.getKey();
            r.entered(List.of(k.getValue()), block, !isAtRearOfOneBlock(r, k.getValue()), timeNanos, time,
                    Reason.Rule.ENTERED_UNEXPLAINED_BEYOND);
            beforeAmbiguity.remove(r);
        } else if (keptBeyond(block, timeNanos, false, Block.OCCUPIED) != null) {
            // as above, but the Block between has shown occupied since before the train was placed: it stood across
            // the two, and its front has now gone on out of that one
            Map.Entry<DefaultTrainRecord, Block> k = Objects.requireNonNull(
                    keptBeyond(block, timeNanos, false, Block.OCCUPIED), "kept");
            DefaultTrainRecord r = k.getKey();
            moveInto(r, k.getValue(), timeNanos, time);
            enter(block, new Candidate(r, block, List.of(), null, timeNanos, time, false), false);
        } else if (wentOnFrom(block, timeNanos, time) != null) {
            // one of the trains that could have entered the Block before it has gone on into this one
            goneOn.put(block, Objects.requireNonNull(wentOnFrom(block, timeNanos, time), "from"));
        } else {
            Map.Entry<DefaultTrainRecord, Boolean> over = kept == null ? overTurnoutsNotKnown(block, timeNanos) : null;
            if (over != null) {
                over.getKey().entered(List.of(), block, over.getValue(), timeNanos, time, false);
                beforeAmbiguity.remove(over.getKey());
                leaveEmptyFarEnd(over.getKey());
            } else {
                placer.unexplained(block, true);
                unexplained.add(block);
            }
        }
        noteWayInto(block, timeNanos);
        settleByWayGone(timeNanos);
    }

    /**
     * Of several trains that could have entered a Block, leave out any that
     * has since been seen to enter another Block, told no other direction
     * since before: it was going the other way. If that leaves one, it was
     * that one. Two trains standing one behind the other when they are put
     * down, then driven off, are both next to the Block between them, with
     * nothing yet to say which way either goes.
     *
     * @param now when a Block last went occupied
     */
    private void settleByWayGone(long now) {
        for (Map.Entry<Block, List<Candidate>> e : new ArrayList<>(ambiguous.entrySet())) {
            Block block = e.getKey();
            List<Candidate> candidates = e.getValue();
            if (ambiguous.get(block) != candidates || candidates.size() < 2) {
                continue; // settled meanwhile
            }
            List<Candidate> gone = new ArrayList<>(candidates);
            gone.removeIf(c -> !hasGoneTheOtherWay(c, block, now));
            List<Candidate> left = new ArrayList<>(candidates);
            left.removeAll(gone);
            if (gone.isEmpty() || left.size() != 1) {
                continue;
            }
            Candidate one = left.get(0);
            if (one.end() == null || hasEnteredSince(one) || Boolean.FALSE.equals(isMoving(one.record, one.timeNanos))) {
                continue; // it has moved some other way since, or was standing: not known to be the one either
            }
            ambiguous.remove(block);
            restore(block, gone);
            one.record.entered(one.through(Objects.requireNonNull(one.end(), "end")), block, one.end(),
                    one.timeNanos, one.time, Reason.Rule.SETTLED_BY_DIRECTION);
            beforeAmbiguity.remove(one.record);
            leaveEmptyFarEnd(one.record);
            followOn(block, one.record);
            settleByWayGone(now); // which may settle where that one was in doubt too
            return;
        }
    }

    /**
     * @return true if the train has been seen to enter a Block since it could
     *         have entered this one
     */
    private static boolean hasEnteredSince(@Nonnull Candidate c) {
        List<TrainRecord.TrailEntry> trail = c.record.getTrail();
        return !trail.isEmpty() && trail.get(trail.size() - 1).getFrom() != null
                && trail.get(trail.size() - 1).getTimeNanos() > c.timeNanos;
    }

    /**
     * @param c     a train that could have entered a Block
     * @param block the Block
     * @param now   a later moment
     * @return true if it has since entered another Block, which doesn't join
     *         that one, with its lead loco told no other direction from when
     *         the Block went occupied until then
     */
    private static boolean hasGoneTheOtherWay(@Nonnull Candidate c, @Nonnull Block block, long now) {
        List<TrainRecord.TrailEntry> trail = c.record.getTrail();
        Block entered = hasEnteredSince(c) ? trail.get(trail.size() - 1).getBlock() : null;
        return entered != null && entered != block && !joinedBySetPath(entered, block)
                && sameDirectionSince(c.record, c.timeNanos, now);
    }

    /**
     * The train that has entered a Block no train is next to, if it is the
     * only one that can have: it was kept in one Block after that Block
     * emptied, not known to have stopped, and an empty Block between that one
     * and this, with a trusted detector and no train, joined to both along
     * set paths and not the Block the train came from, didn't see it pass.
     * The mirror of {@link #unexplainedBeyond}, for the train whose Block
     * emptied before it reached the next detected Block.
     * <p>
     * Or the Block between shows occupied, with no train to explain it, as it
     * has since before the train was placed: a train that stands across two
     * Blocks, placed in the one its rear is in. When its Block emptied that
     * was not enough to say it had gone into that one, which may hold stock
     * the train is leaving behind; that the Block after it is now entered is.
     *
     * @param block       the Block now occupied
     * @param timeNanos   when it went occupied
     * @param stillThere  true to count too a train whose Block still shows
     *                    occupied, its front gone on unseen while its rear
     *                    is still there
     * @param between     the state the Block between shows
     * @return the train, with the Block passed through, or null if there
     *         isn't exactly one
     */
    @CheckForNull
    private Map.Entry<DefaultTrainRecord, Block> keptBeyond(@Nonnull Block block, long timeNanos, boolean stillThere,
            int between) {
        Map.Entry<DefaultTrainRecord, Block> found = null;
        for (DefaultTrainRecord r : records.get()) {
            List<Block> blocks = r.getBlocks();
            if (!r.isPlaced() || r.isDisposed() || blocks.size() != 1
                    || (r.getConfidence() != Confidence.ESTIMATED && !stillThere)
                    || Boolean.FALSE.equals(isMoving(r, timeNanos))) {
                continue;
            }
            Block kept = blocks.get(0);
            if (kept == block || detector(kept) == null
                    || (kept.getState() != Block.UNOCCUPIED && !stillThere)) {
                continue;
            }
            Block from = cameFrom(r, kept);
            for (Path p : kept.getPaths()) {
                Block n = p.getBlock();
                if (n == null || n == kept || n == block || n == from || n.getState() != between
                        || detector(n) == null || placer.isUntrusted(n) || holdsATrain(n) || mayHoldATrain(n)
                        || !joinedBySetPath(kept, n) || !joinedBySetPath(n, block)) {
                    continue;
                }
                if (found != null && (found.getKey() != r || found.getValue() != n)) {
                    return null;
                }
                found = Map.entry(r, n);
            }
        }
        return found;
    }

    /**
     * The train whose front has reached a Block no train is next to, through
     * an empty one whose detector didn't see it pass, with its rear still
     * seen in the Block it was in: the only one {@link #keptBeyond} finds, if
     * it is told to run on that way and should have got there by now, going by
     * its speed profile. Without that, it is not known to be there until the
     * Block it was in empties.
     *
     * @param block     the Block now occupied
     * @param timeNanos when it went occupied
     * @return the train, with the Block passed through, or null if there is
     *         none
     */
    @CheckForNull
    private Map.Entry<DefaultTrainRecord, Block> reachedPastUnseen(@Nonnull Block block, long timeNanos) {
        Map.Entry<DefaultTrainRecord, Block> k = keptBeyond(block, timeNanos, true, Block.UNOCCUPIED);
        if (k == null) {
            return null;
        }
        DefaultTrainRecord r = k.getKey();
        TrainRecord.TrailEntry into = lastInto(r, r.getBlocks().get(0));
        return into != null && Boolean.TRUE.equals(isMoving(r, timeNanos))
                && sameDirectionSince(r, into.getTimeNanos(), timeNanos)
                && TrainPositionEstimator.shouldJustBeThrough(r, k.getValue(), timeNanos) ? k : null;
    }

    /**
     * How long, in seconds, the leading end must have been in a Block for
     * the Block emptying, with the train still in the Block behind and
     * running on into it, to be taken as its detector dropping out.
     */
    static final double IN_FOR_DROP_OUT_SECONDS = 0.5;

    /**
     * How long after a train is told to stop it is taken to have stopped, in
     * seconds, when its locos' deceleration isn't known, unless changed in
     * Preferences: see {@link TrainTrackingPreferences#DEFAULT_STOPPING_TIME}.
     */
    static final double STOPPED_AFTER_SECONDS = TrainTrackingPreferences.DEFAULT_STOPPING_TIME;

    /**
     * How long after its decoders' deceleration would have stopped it from
     * full speed a train is taken to have stopped, in seconds: its detector
     * may report it late.
     */
    static final double STOPPED_AFTER_MOMENTUM_MARGIN_SECONDS = 2;

    /**
     * How long after an emergency stop a train is taken to have stopped, in
     * seconds: it stops at once, but its detector may report it late.
     */
    static final double STOPPED_AFTER_EMERGENCY_SECONDS = 2;

    /**
     * Of several trains that could have entered a Block, the one that was
     * moving, if it alone was and the others are known to have stopped.
     *
     * @param candidates the trains that could have entered it
     * @param timeNanos  when it went occupied
     * @return the moving one, if it could have entered at one end only; or
     *         null if that can't be said
     */
    @CheckForNull
    private Candidate onlyOneMoving(@Nonnull List<Candidate> candidates, long timeNanos) {
        Candidate moving = null;
        for (Candidate c : candidates) {
            Boolean m = isMoving(c.record, timeNanos);
            if (m == null) {
                return null; // not known: it may have been driven by a throttle JMRI doesn't hear
            }
            if (m) {
                if (moving != null) {
                    return null;
                }
                moving = c;
            }
        }
        return moving != null && moving.end() != null ? moving : null;
    }

    /**
     * Of several trains that could have entered a Block, the one heading
     * towards it, if every other one would have had to reverse to enter it
     * and wasn't told to. Two trains following each other round a circuit
     * are both next to each Block between them, one at its front and the
     * other at its rear.
     *
     * @param candidates the trains that could have entered it
     * @param block      the Block
     * @param timeNanos  when it went occupied
     * @return the one heading towards it, if it could have entered at one
     *         end only; or null if that can't be said
     */
    @CheckForNull
    private static Candidate onlyOneHeadingThere(@Nonnull List<Candidate> candidates, @Nonnull Block block,
            long timeNanos) {
        Candidate heading = null;
        for (Candidate c : candidates) {
            Boolean behind = isBehind(c, block, timeNanos);
            if (behind == null) {
                return null; // not known: it may have reversed
            }
            if (!behind) {
                if (heading != null) {
                    return null;
                }
                heading = c;
            }
        }
        return heading != null && heading.end() != null ? heading : null;
    }

    /**
     * Of several trains that could have entered a Block, the one that had it
     * set aside, by Dispatcher or as a train driven by hand holds its way, if every other one could not have: it was kept to the
     * Blocks set aside for it, which don't include this one, or it is known
     * to have stopped, or the Block is behind it. Where the one that had it set
     * aside is known to be moving, one JMRI has never heard told to move counts
     * as standing too, as a train that waits beside it does.
     *
     * @param candidates the trains that could have entered it
     * @param block      the Block
     * @param timeNanos  when it went occupied
     * @return the one it was set aside for; or null if that can't be said
     */
    @CheckForNull
    private Candidate onlyOneReservedFor(@Nonnull List<Candidate> candidates, @Nonnull Block block,
            long timeNanos) {
        Candidate reserved = null;
        boolean anyUntold = false;
        for (Candidate c : candidates) {
            if (c.record.getReservedBlocks().contains(block) || isHeldAhead(c.record, block)) {
                if (reserved != null) {
                    return null;
                }
                reserved = c;
            } else if (!c.record.isKeptToReservedBlocks()
                    && !Boolean.FALSE.equals(isMoving(c.record, timeNanos))
                    && !Boolean.TRUE.equals(isBehind(c, block, timeNanos))) {
                if (mayHaveBeenDriven(c.record, timeNanos)) {
                    return null; // it may have entered it all the same
                }
                anyUntold = true;
            }
        }
        if (anyUntold && (reserved == null || !Boolean.TRUE.equals(isMoving(reserved.record, timeNanos)))) {
            return null;
        }
        return reserved != null && reserved.end() != null ? reserved : null;
    }

    /** @return true if a train driven by hand holds the Block, as it does the one ahead of it on the move */
    private static boolean isHeldAhead(@Nonnull TrainRecord r, @Nonnull Block block) {
        return InstanceManager.containsDefault(ManualTrainHolds.class)
                && InstanceManager.getDefault(ManualTrainHolds.class).getHeld(r).contains(block);
    }

    /**
     * Whether JMRI has heard a train's lead loco told to move, or its throttle
     * given up, after which it may be driven by one JMRI doesn't hear.
     *
     * @param r         the train
     * @param timeNanos the moment
     * @return true if so before then, or it has no lead loco to hear commands
     *         to
     */
    private static boolean mayHaveBeenDriven(@Nonnull TrainRecord r, long timeNanos) {
        jmri.BasicRosterEntry entry = r.getFirstRosterEntry();
        jmri.LocoAddress lead = entry == null ? null : entry.getDccLocoAddress();
        return lead == null || r.getCommands(lead).stream().anyMatch(
                c -> c.getTimeNanos() <= timeNanos && (c.getSpeedSetting() > 0 || c.isRelease()));
    }

    /**
     * Whether a Block a train is next to is behind it: on the side of the
     * end that trailed when it last entered a Block, its lead loco not told
     * to change direction since.
     *
     * @param c         the train, as a candidate to have entered the Block
     * @param block     the Block
     * @param timeNanos when it went occupied
     * @return true if behind the train, false if ahead of it, null if not
     *         known: the train's direction, or which end is next to the
     *         Block, isn't known, or it may have reversed
     */
    @CheckForNull
    private static Boolean isBehind(@Nonnull Candidate c, @Nonnull Block block, long timeNanos) {
        DefaultTrainRecord r = c.record;
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        List<Block> blocks = r.getBlocks();
        if (trail.isEmpty() || blocks.isEmpty()) {
            return null;
        }
        if (blocks.size() == 1) {
            // a train in one Block came from the Block behind it: the last time it entered that Block, as a Block
            // shown occupied ahead of it for a moment, and taken as entered, may have emptied again since
            TrainRecord.TrailEntry into = null;
            for (int k = trail.size() - 1; k >= 0 && into == null; k--) {
                if (trail.get(k).getBlock() == blocks.get(0)) {
                    into = trail.get(k);
                }
            }
            if (into == null || into.getFrom() == null || !sameDirectionSince(r, into.getTimeNanos(), timeNanos)) {
                return null;
            }
            return into.getFrom() == block && !c.goneRound;
        }
        TrainRecord.TrailEntry last = trail.get(trail.size() - 1);
        if (!sameDirectionSince(r, last.getTimeNanos(), timeNanos)) {
            return null;
        }
        TrainRecord.End leading = r.isFrontKnown() ? r.getLeadingEnd() : null;
        if (leading == null || c.atFirst == c.atLast) {
            return null;
        }
        // the Blocks are front first: the first leads if the front does
        return c.atFirst != (leading == TrainRecord.End.FRONT);
    }

    /**
     * Which end of a train in one Block is next to a Block beside it. Both
     * its ends are in the Block it is in, so it is told by where it came in:
     * the Block it came from is at the end that trailed then, and any other
     * at the end that led.
     *
     * @param r    a train in one Block
     * @param next a Block joined to that one
     * @return true if its rear is next to it; false if its front is, or it
     *         hasn't been seen to move since it was placed
     */
    private static boolean isAtRearOfOneBlock(@Nonnull TrainRecord r, @Nonnull Block next) {
        if (!r.isFrontKnown() || r.getLeadingEnd() == null) {
            return false;
        }
        TrainRecord.TrailEntry into = null;
        for (TrainRecord.TrailEntry e : r.getTrail()) {
            if (e.getBlock() == r.getBlocks().get(0)) {
                into = e;
            }
        }
        if (into == null) {
            return false;
        }
        return (into.getEnd() == TrainRecord.End.REAR) != (into.getFrom() == next);
    }

    /**
     * Whether a train in one Block, both ends of which join the Block it came
     * from, has gone on through it and round to that Block again, as on a
     * circuit of two Blocks, or through a reversing loop that is one Block,
     * rather than back out the way it came in. It has if the points now lie
     * for another way between the two than when it came in; or if it has been
     * told no other direction since, unless the Block it came from had only
     * just been shown empty, when its rear is seen there again.
     *
     * @param r         a train in one Block
     * @param next      the Block now occupied
     * @param timeNanos when it went occupied
     * @return true if it has gone round; false if not, or not known
     */
    private boolean hasGoneRoundTo(@Nonnull DefaultTrainRecord r, @Nonnull Block next, long timeNanos) {
        Block here = r.getBlocks().get(0);
        TrainRecord.TrailEntry into = lastInto(r, here);
        if (into == null || into.getFrom() != next || !isJoinedAtBothEnds(here, next)) {
            return false;
        }
        WayIn in = cameInBy.get(r);
        Set<Path> then = in == null || in.timeNanos != into.getTimeNanos() ? Set.of() : in.paths;
        Set<Path> now = pathsSetByPoints(here, next, timeNanos);
        if (!then.isEmpty() && !now.isEmpty() && Collections.disjoint(then, now)) {
            return true;
        }
        Watched w = watched.get(next);
        return sameDirectionSince(r, into.getTimeNanos(), timeNanos) && Boolean.TRUE.equals(isMoving(r, timeNanos))
                && (w == null || timeNanos - w.emptiedNanos >= (long) (IN_FOR_DROP_OUT_SECONDS * 1e9));
    }

    /**
     * Keep how the points lay for a train that has just entered a Block both
     * ends of which join the Block it came from, for
     * {@link #hasGoneRoundTo}.
     */
    private void noteWayInto(@Nonnull Block block, long timeNanos) {
        for (DefaultTrainRecord r : records.get()) {
            List<TrainRecord.TrailEntry> trail = r.getTrail();
            TrainRecord.TrailEntry last = trail.isEmpty() ? null : trail.get(trail.size() - 1);
            if (last != null && last.getBlock() == block && last.getTimeNanos() == timeNanos) {
                Block from = last.getFrom();
                if (from != null && isJoinedAtBothEnds(block, from)) {
                    cameInBy.put(r, new WayIn(timeNanos, pathsSetByPoints(block, from, timeNanos)));
                } else {
                    cameInBy.remove(r);
                }
            }
        }
    }

    /**
     * @return the paths between two Blocks, either way, that need points set,
     *         and were set at that time
     */
    @Nonnull
    private Set<Path> pathsSetByPoints(@Nonnull Block one, @Nonnull Block other, long timeNanos) {
        Set<Path> set = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Block b : List.of(one, other)) {
            for (Path p : b.getPaths()) {
                if (p.getBlock() == (b == one ? other : one) && !p.getSettings().isEmpty() && setAt(p, timeNanos)) {
                    set.add(p);
                }
            }
        }
        return set;
    }

    /**
     * @param block a Block
     * @param next  a neighbour
     * @return true if both ends of the Block join that neighbour: two of its
     *         paths lead there, and no path leads anywhere else, or the two
     *         leave it in different directions
     */
    static boolean isJoinedAtBothEnds(@Nonnull Block block, @Nonnull Block next) {
        int paths = 0;
        int others = 0;
        Set<Integer> directions = new HashSet<>();
        for (Path p : block.getPaths()) {
            if (p.getBlock() == next) {
                paths++;
                directions.add(p.getToBlockDirection());
            } else if (p.getBlock() != null) {
                others++;
            }
        }
        return paths > 1 && (others == 0 || (directions.size() > 1 && !directions.contains(Path.NONE)));
    }

    /**
     * @return the trail's entry for when the train last entered a Block, or
     *         null if it has none
     */
    @CheckForNull
    private static TrainRecord.TrailEntry lastInto(@Nonnull TrainRecord r, @Nonnull Block block) {
        TrainRecord.TrailEntry into = null;
        for (TrainRecord.TrailEntry e : r.getTrail()) {
            if (e.getBlock() == block) {
                into = e;
            }
        }
        return into;
    }

    /**
     * @param r     a train
     * @param since a moment
     * @param until a later moment
     * @return true if its lead loco was told one direction at the first
     *         moment and nothing different until the second; false if it may
     *         have changed direction, or no command is known
     */
    private static boolean sameDirectionSince(@Nonnull TrainRecord r, long since, long until) {
        jmri.BasicRosterEntry entry = r.getFirstRosterEntry();
        jmri.LocoAddress lead = entry == null ? null : entry.getDccLocoAddress();
        if (lead == null) {
            return false;
        }
        Boolean forward = null;
        for (TrainRecord.SpeedCommand cmd : r.getCommands(lead)) {
            if (cmd.getTimeNanos() > until) {
                break;
            }
            if (cmd.isRelease()) {
                if (cmd.isHeardAfter()) {
                    continue; // nothing heard since: still as it was
                }
                return false; // driven by something JMRI may not hear
            }
            if (cmd.getTimeNanos() <= since) {
                forward = cmd.isForward();
            } else if (forward == null || cmd.isForward() != forward) {
                return false;
            }
        }
        return forward != null;
    }

    /**
     * Whether a train was moving at a moment, from the last speed command to
     * its lead loco before it.
     *
     * @param r         the train
     * @param timeNanos the moment
     * @return as {@link #isMoving(TrainRecord, long, double)}, with the
     *         stopping time in Preferences
     */
    @CheckForNull
    private Boolean isMoving(@Nonnull TrainRecord r, long timeNanos) {
        return isMoving(r, timeNanos, placer.stoppedAfterSeconds());
    }

    /**
     * Whether a train was moving at a moment, from the last speed command to
     * its lead loco before it.
     *
     * @param r                   the train
     * @param timeNanos           the moment
     * @param stoppedAfterSeconds how long after being told to stop a train is
     *                            taken to have stopped when its locos'
     *                            deceleration isn't known
     * @return true if told to move; false if told to stop long enough before
     *         for it to have stopped; null if not known, as with no command,
     *         a released throttle that something JMRI doesn't hear could have
     *         taken, or a stop too recent. A release after which every
     *         command to the loco is heard leaves it as it was.
     */
    @CheckForNull
    public static Boolean isMoving(@Nonnull TrainRecord r, long timeNanos, double stoppedAfterSeconds) {
        jmri.BasicRosterEntry entry = r.getFirstRosterEntry();
        jmri.LocoAddress lead = entry == null ? null : entry.getDccLocoAddress();
        if (lead == null) {
            return null;
        }
        TrainRecord.SpeedCommand last = null;
        for (TrainRecord.SpeedCommand c : r.getCommands(lead)) {
            if (c.getTimeNanos() <= timeNanos && !c.isHeardAfter()) {
                last = c;
            }
        }
        if (last == null || last.isRelease()) {
            return null;
        }
        double since = (timeNanos - last.getTimeNanos()) / 1e9;
        if (last.isEmergencyStop()) {
            return since >= STOPPED_AFTER_EMERGENCY_SECONDS ? Boolean.FALSE : null;
        }
        if (last.getSpeedSetting() > 0) {
            return true;
        }
        return since >= stoppedAfterSeconds(r, stoppedAfterSeconds) ? Boolean.FALSE : null;
    }

    /**
     * How long after a train is told to stop it is taken to have stopped: its
     * slowest loco's decoder deceleration from full speed, if every loco's is
     * stored in its roster entry, and a margin; otherwise the time given.
     *
     * @param r           the train
     * @param whenUnknown the time if its locos' deceleration isn't known
     * @return seconds
     */
    static double stoppedAfterSeconds(@Nonnull TrainRecord r, double whenUnknown) {
        List<jmri.BasicRosterEntry> entries = r.getRosterEntries();
        if (entries.isEmpty()) {
            return whenUnknown;
        }
        double longest = 0;
        for (jmri.BasicRosterEntry e : entries) {
            Double seconds = DecoderMomentum.stoppingSeconds(e);
            if (seconds == null) {
                return whenUnknown;
            }
            longest = Math.max(longest, seconds);
        }
        return longest + STOPPED_AFTER_MOMENTUM_MARGIN_SECONDS;
    }

    /**
     * The one train next to a Block no train has a way set to, if it could
     * have entered it over turnouts whose state isn't known. A turnout with no
     * feedback isn't known until it is first commanded, so trains run over
     * points nobody has moved since JMRI started. A train known to have stopped
     * can't have.
     *
     * @param block     the Block that went occupied
     * @param timeNanos when
     * @return the train, and true if it entered at the first of its Blocks; or
     *         null if there isn't exactly one, or it could have at either end
     */
    @CheckForNull
    private Map.Entry<DefaultTrainRecord, Boolean> overTurnoutsNotKnown(@Nonnull Block block, long timeNanos) {
        Map.Entry<DefaultTrainRecord, Boolean> found = null;
        for (DefaultTrainRecord r : records.get()) {
            if (!r.isPlaced() || r.isDisposed() || r.getBlocks().contains(block)) {
                continue;
            }
            List<Block> blocks = r.getBlocks();
            if (joinedBySetPathAt(blocks.get(0), block, timeNanos)
                    || joinedBySetPathAt(blocks.get(blocks.size() - 1), block, timeNanos)) {
                return null; // it had a way set, and was ruled out by something else
            }
            boolean atFirst = mayBeJoinedAt(blocks.get(0), block, timeNanos);
            boolean atLast = blocks.size() > 1 && mayBeJoinedAt(blocks.get(blocks.size() - 1), block, timeNanos);
            if ((!atFirst && !atLast) || Boolean.FALSE.equals(isMoving(r, timeNanos))) {
                continue;
            }
            if (found != null || (atFirst && atLast)) {
                return null;
            }
            found = Map.entry(r, blocks.size() > 1 ? atFirst : !isAtRearOfOneBlock(r, block));
        }
        return found;
    }

    /**
     * How long after points began to move a train that had gone over them just
     * before may first be reported in the next Block, in seconds: longer than
     * detectors take.
     */
    static final double GONE_BEFORE_POINTS_SECONDS = 1;

    /**
     * Of several trains that could have entered a Block, leave out those that
     * could only have come over points that began to move away from them too
     * long before (see {@link #GONE_BEFORE_POINTS_SECONDS}), where another has
     * a way in. While points may still be moving, trains on either side of them
     * are candidates, as when they are set for the next train as soon as one
     * has passed; at a double slip that is every train beside it.
     *
     * @param candidates the trains that could have entered it
     * @param block      the Block
     * @param timeNanos  when it went occupied
     * @return those left; or all of them, if every one left is known to be
     *         standing
     */
    @Nonnull
    private List<Candidate> withoutThosePointsLeft(@Nonnull List<Candidate> candidates, @Nonnull Block block,
            long timeNanos) {
        List<Candidate> left = new ArrayList<>(candidates);
        left.removeIf(c -> c.isBesideBlock() && c.record.getBlocks().stream()
                .noneMatch(b -> joinedOncePointsMovedAt(b, block, timeNanos)));
        List<Candidate> onTracksThatLeadHere = new ArrayList<>(left);
        onTracksThatLeadHere.removeIf(c -> c.isBesideBlock() && isOnAnotherTrack(c.record, block));
        if (!onTracksThatLeadHere.isEmpty()) {
            left = onTracksThatLeadHere;
        }
        return left.stream().allMatch(c -> Boolean.FALSE.equals(isMoving(c.record, timeNanos))) ? candidates : left;
    }

    /**
     * Whether the track a train is on, by the way it came into each Block at
     * its ends, doesn't lead on to a Block beside it, as on the other road of a
     * level crossing. A train may turn back in a Block, as when it shunts from
     * one leg of a turnout to the other.
     */
    private static boolean isOnAnotherTrack(@Nonnull DefaultTrainRecord r, @Nonnull Block to) {
        List<Block> blocks = r.getBlocks();
        int last = blocks.size() - 1;
        if (last > 0) {
            return !leadsOn(blocks.get(1), blocks.get(0), to) && !leadsOn(blocks.get(last - 1), blocks.get(last), to);
        }
        Block from = null;
        for (TrainRecord.TrailEntry e : r.getTrail()) {
            if (e.getBlock() == blocks.get(0)) {
                from = e.getFrom();
            }
        }
        return from != null && !leadsOn(from, blocks.get(0), to);
    }

    private static boolean leadsOn(@Nonnull Block from, @Nonnull Block through, @Nonnull Block to) {
        return through.getPaths().stream().anyMatch(p -> p.getBlock() == to) && through.isTrackJoined(from, to);
    }

    /**
     * How long a train must have been kept in a Block with nothing to show it
     * there for one seen beside a Block to be taken to have entered it
     * instead, in seconds: longer than a detector drops out for as a train
     * passes.
     */
    static final double LONG_UNSEEN_SECONDS = 10;

    /**
     * Of the trains that could have entered a Block, leave out those long kept
     * in one Block unseen (see {@link #isLongUnseen}), where another is seen
     * beside it, or could have entered the Block the unseen one is kept in and
     * gone on. A record left where its train no longer is, as at the end of a
     * session, would otherwise be taken for every train that passes, and leave
     * that train's own record behind in its place.
     *
     * @param candidates the trains that could have entered it
     * @param timeNanos  when it went occupied
     * @param time       when, as a wall-clock time
     * @return those left
     */
    @Nonnull
    private List<Candidate> withoutThoseLongUnseen(@Nonnull List<Candidate> candidates, long timeNanos,
            @Nonnull Instant time) {
        List<Candidate> left = new ArrayList<>(candidates);
        left.removeIf(c -> isLongUnseen(c.record, timeNanos, time));
        if (left.size() == candidates.size()) {
            return candidates;
        }
        boolean seen = left.stream().anyMatch(c -> c.record.getConfidence() != Confidence.ESTIMATED
                && anyDetectedOccupied(c.record) && !Boolean.FALSE.equals(isMoving(c.record, timeNanos)));
        boolean another = left.isEmpty() && candidates.stream()
                .allMatch(c -> ambiguous.containsKey(c.record.getBlocks().get(0)));
        return seen || another ? left : candidates;
    }

    /**
     * Whether a train is kept in one Block whose detector hasn't shown it for
     * {@link #LONG_UNSEEN_SECONDS}, with nothing JMRI has heard telling it to
     * move.
     */
    private boolean isLongUnseen(@Nonnull DefaultTrainRecord r, long timeNanos, @Nonnull Instant time) {
        if (r.getConfidence() != Confidence.ESTIMATED || r.getBlocks().size() != 1
                || detector(r.getBlocks().get(0)) == null || Boolean.TRUE.equals(isMoving(r, timeNanos))) {
            return false;
        }
        for (Reason reason : r.getHistory()) { // most recent first
            if (reason.getRule() != Reason.Rule.AMBIGUOUS && reason.getRule() != Reason.Rule.AMBIGUITY_CLEARED) {
                return java.time.Duration.between(reason.getTime(), time).toMillis() >= LONG_UNSEEN_SECONDS * 1000;
            }
        }
        return false;
    }

    /**
     * As {@link #joinedBySetPathAt}, but points that began to move more than
     * {@link #GONE_BEFORE_POINTS_SECONDS} before count only as they were told
     * to lie, not as they lay before.
     */
    private boolean joinedOncePointsMovedAt(@Nonnull Block from, @Nonnull Block to, long timeNanos) {
        if (!joinedBySetPathAt(from, to, timeNanos)) {
            return false;
        }
        boolean any = false;
        for (Path p : from.getPaths()) {
            if (p.getBlock() == to) {
                any = true;
                if (!leftByPointsAt(p, timeNanos) && (to.getPaths().stream().noneMatch(q -> q.getBlock() == from)
                        || to.getPaths().stream().anyMatch(q -> q.getBlock() == from && !leftByPointsAt(q, timeNanos)))) {
                    return true;
                }
            }
        }
        return !any && to.getPaths().stream().anyMatch(q -> q.getBlock() == from && !leftByPointsAt(q, timeNanos));
    }

    /** @return true if a path needs points that had by then begun to move away from it, long enough before */
    private boolean leftByPointsAt(@Nonnull Path p, long timeNanos) {
        if (turnoutTimes == null) {
            return false;
        }
        for (BeanSetting s : p.getSettings()) {
            Integer to = turnoutTimes.movedTo(s.getBean(), timeNanos, (long) (GONE_BEFORE_POINTS_SECONDS * 1e9));
            if (to != null && to != s.getSetting()) {
                return true;
            }
        }
        return false;
    }

    // a path between them with no turnout known to have been set against it then, in either Block
    private boolean mayBeJoinedAt(@Nonnull Block from, @Nonnull Block to, long timeNanos) {
        for (Path p : from.getPaths()) {
            if (p.getBlock() == to && mayBeSetAt(p, timeNanos) && backMayBeSetAt(from, to, timeNanos)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The trains that could have reached a Block through a run of Blocks with
     * no detector, from one of their ends, along paths that are set.
     *
     * @param block     the Block that went occupied
     * @param timeNanos when
     * @param time      when, as a wall-clock time
     * @return the candidates, each with the dark Blocks it would have passed
     *         through from each end it could have left
     */
    private List<Candidate> throughDarkBlocks(Block block, long timeNanos, Instant time) {
        List<Candidate> candidates = new ArrayList<>();
        for (DefaultTrainRecord r : records.get()) {
            if (!r.isPlaced() || r.isDisposed()) {
                continue;
            }
            List<Block> blocks = r.getBlocks();
            Block first = blocks.get(0);
            Block last = blocks.get(blocks.size() - 1);
            List<Block> fromFirst = darkRoute(first, block, blocks);
            List<Block> fromLast = last != first ? darkRoute(last, block, blocks) : null;
            if (fromFirst != null || fromLast != null) {
                candidates.add(new Candidate(r, block, fromFirst, fromLast, timeNanos, time, false));
            }
        }
        return candidates;
    }

    /**
     * The one shortest run of Blocks with no detector from one Block to
     * another, each joined to the next along a path that is set.
     *
     * @param from    the Block at a train's end
     * @param to      the Block entered
     * @param exclude the train's own Blocks, which the run can't pass through
     * @return the dark Blocks in order from {@code from}, or null if there is
     *         no such run, or more than one shortest
     */
    @CheckForNull
    static List<Block> darkRoute(@Nonnull Block from, @Nonnull Block to, @Nonnull List<Block> exclude) {
        // breadth first through dark Blocks, counting the shortest ways to each
        Map<Block, Block> cameFrom = new HashMap<>();
        Map<Block, Integer> ways = new HashMap<>();
        Map<Block, Integer> depth = new HashMap<>();
        List<Block> frontier = new ArrayList<>();
        for (Block d : darkNeighbours(from, exclude)) {
            cameFrom.put(d, null);
            ways.put(d, 1);
            depth.put(d, 1);
            frontier.add(d);
        }
        List<Block> reaching = new ArrayList<>();
        int level = 1;
        while (!frontier.isEmpty() && reaching.isEmpty()) {
            for (Block d : frontier) {
                if (joinedBySetPath(d, to)) {
                    reaching.add(d);
                }
            }
            if (!reaching.isEmpty()) {
                break;
            }
            List<Block> next = new ArrayList<>();
            for (Block d : frontier) {
                for (Block n : darkNeighbours(d, exclude)) {
                    Integer seen = depth.get(n);
                    if (seen == null) {
                        depth.put(n, level + 1);
                        cameFrom.put(n, d);
                        ways.put(n, ways.get(d));
                        next.add(n);
                    } else if (seen == level + 1) {
                        ways.put(n, ways.get(n) + ways.get(d));
                    }
                }
            }
            frontier = next;
            level++;
        }
        if (reaching.size() != 1 || ways.get(reaching.get(0)) != 1) {
            return null; // none, or several ways: which dark Blocks it is in isn't known
        }
        List<Block> route = new ArrayList<>();
        for (Block d = reaching.get(0); d != null; d = cameFrom.get(d)) {
            route.add(0, d);
        }
        return route;
    }

    /**
     * @param b       a Block
     * @param exclude Blocks to leave out
     * @return the Blocks with no detector joined to it along a path that is
     *         set
     */
    private static List<Block> darkNeighbours(Block b, List<Block> exclude) {
        List<Block> found = new ArrayList<>();
        for (Path p : b.getPaths()) {
            Block n = p.getBlock();
            if (n != null && n != b && detector(n) == null && !exclude.contains(n) && !found.contains(n)
                    && joinedBySetPath(b, n)) {
                found.add(n);
            }
        }
        return found;
    }

    private void enter(Block block, Candidate c, boolean settled) {
        enter(block, c, Objects.requireNonNull(c.end(), "end"), settled);
    }

    private void enter(Block block, Candidate c, boolean atFirst, boolean settled) {
        // a Block behind a train not told to change direction: its rear is seen there again (the Block it has just
        // left showing occupied for a moment, say), and it hasn't reversed, so the same end still leads
        TrainRecord.End leading = c.record.getLeadingEnd();
        boolean behind = leading != null && Boolean.TRUE.equals(isBehind(c, block, c.timeNanos));
        Guess before = settled || leading != null || Boolean.TRUE.equals(isMoving(c.record, c.timeNanos)) ? null
                : new Guess(block, c.record);
        c.record.entered(c.through(atFirst), block, atFirst, c.timeNanos, c.time, settled);
        if (before == null) {
            guesses.remove(c.record);
        } else {
            guesses.put(c.record, before);
        }
        if (behind) {
            c.record.keepLeadingEnd(leading);
        }
        beforeAmbiguity.remove(c.record);
        leaveEmptyFarEnd(c.record);
    }

    /**
     * A Block's value, if it may say which train is there: a value set on
     * the Block, or one the Block passed along itself if those are used.
     *
     * @param block the Block
     * @return the value, or null if there is none or it isn't to be used
     */
    @CheckForNull
    private Object usable(Block block) {
        if (block.isValueFollowed() && !placer.useFollowedValues()) {
            return null;
        }
        return block.getValue();
    }

    private static Reason reason(Reason.Rule rule, Block block, Instant time) {
        return new Reason(rule, block, null, detector(block), List.of(), time);
    }

    /**
     * After a train has entered a Block at one end, a Block at the other end
     * that is already empty has been left: it emptied while it was the
     * train's only Block, before the train was seen in the next, as with a
     * short train or a gap in its pick-up at the boundary.
     *
     * @param r the record of the train that entered
     */
    private static void leaveEmptyFarEnd(DefaultTrainRecord r) {
        while (true) {
            List<Block> blocks = r.getBlocks();
            if (blocks.size() < 2) {
                return;
            }
            Block far = r.getLeadingEnd() == TrainRecord.End.REAR ? blocks.get(0) : blocks.get(blocks.size() - 1);
            if (detector(far) == null || far.getState() != Block.UNOCCUPIED) {
                return;
            }
            r.left(far, Reason.Rule.LEFT);
        }
    }

    /**
     * After a train has left the Block at one of its ends, the Blocks next
     * to it at that end that are already empty, with a trusted detector,
     * have been left too: they emptied while the Block beyond still showed
     * occupied (a flicker as the rear left it, say), so the train was kept
     * in them, but the rear has now gone past them.
     *
     * @param r     the train
     * @param first true if the Block left was its first, false its last
     */
    private void leaveEmptyAtEnd(DefaultTrainRecord r, boolean first) {
        while (true) {
            List<Block> blocks = r.getBlocks();
            if (blocks.size() < 2) {
                return;
            }
            Block end = first ? blocks.get(0) : blocks.get(blocks.size() - 1);
            if (detector(end) == null || end.getState() != Block.UNOCCUPIED || placer.isUntrusted(end)) {
                return;
            }
            r.left(end, Reason.Rule.LEFT);
        }
    }

    /**
     * The Block's value names one of the trains that could have entered it:
     * that train entered it. If it could have entered at either of its ends
     * and its leading end isn't known, the others are cleared and it waits
     * until it leaves one end, which shows it entered at the other.
     */
    private void settleByValue(Block valued, Object value) {
        Block block = valued;
        while (goneOn.containsKey(block)) {
            block = goneOn.get(block).from; // the train there is the one that entered the first of them
        }
        List<Candidate> candidates = ambiguous.get(block);
        if (candidates == null || value == null) {
            return;
        }
        TrainRecord train = placer.recordFor(value);
        Candidate chosen = null;
        for (Candidate c : candidates) {
            if (c.record == train) {
                chosen = c;
                break;
            }
        }
        if (chosen == null) {
            return;
        }
        if (chosen.end() == null) {
            if (candidates.size() > 1) {
                candidates.remove(chosen);
                restore(block, candidates);
                ambiguous.put(block, new ArrayList<>(List.of(chosen)));
                chosen.record.setConfidence(Confidence.AMBIGUOUS,
                        reason(Reason.Rule.ENTERED_END_UNKNOWN, block, chosen.time));
            }
            return;
        }
        ambiguous.remove(block);
        candidates.remove(chosen);
        restore(block, candidates);
        enter(block, chosen, true);
        followOn(block, chosen.record);
    }

    /**
     * Put back the confidence each of these records had before it became
     * ambiguous, unless it is still ambiguous at another Block.
     */
    private void restore(Block block, List<Candidate> candidates) {
        for (Candidate c : candidates) {
            if (!isAmbiguousElsewhere(block, c.record)) {
                Confidence before = beforeAmbiguity.remove(c.record);
                if (before != null) {
                    c.record.setConfidence(before, reason(Reason.Rule.AMBIGUITY_CLEARED, block, Instant.now()));
                }
            }
        }
    }

    private boolean isAmbiguousElsewhere(Block block, DefaultTrainRecord r) {
        return ambiguousElsewhere(block, r) != null;
    }

    /**
     * @param block a Block
     * @param r     a train
     * @return another Block the train could have entered, with its entry
     *         there, or null if there is none
     */
    @CheckForNull
    private Map.Entry<Block, Candidate> ambiguousElsewhere(Block block, DefaultTrainRecord r) {
        for (Map.Entry<Block, List<Candidate>> e : ambiguous.entrySet()) {
            if (e.getKey() == block) {
                continue;
            }
            for (Candidate c : e.getValue()) {
                if (c.record == r) {
                    return Map.entry(e.getKey(), c);
                }
            }
        }
        return null;
    }

    /**
     * Whether a train in more than one Block is running on into the Block its
     * leading end is in: the leading end was last seen to enter it, at least
     * {@link #IN_FOR_DROP_OUT_SECONDS} ago, the train has been told no other
     * direction since, and is told to move. A Block ahead shown occupied for
     * less than that is taken to have been shown occupied for a moment, as by
     * a flicker, rather than to have had its detector drop out under the
     * train; unless the train should have reached it by then (see
     * {@link TrainPositionEstimator#shouldHaveReachedLastBlock}).
     *
     * @param r      the train
     * @param blocks its Blocks, front first
     * @param block  one of its Blocks at an end
     * @param now    when the Block emptied
     * @return true if the Block is the one its leading end is in and it is
     *         running on into it; false if not, or not known
     */
    private boolean runningInto(@Nonnull DefaultTrainRecord r, @Nonnull List<Block> blocks, @Nonnull Block block,
            long now) {
        TrainRecord.End leading = r.isFrontKnown() ? r.getLeadingEnd() : null;
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        if (leading == null || trail.isEmpty()) {
            return false;
        }
        Block leadingBlock = leading == TrainRecord.End.FRONT ? blocks.get(0) : blocks.get(blocks.size() - 1);
        TrainRecord.TrailEntry last = trail.get(trail.size() - 1);
        return block == leadingBlock && last.getBlock() == block && last.getEnd() == leading
                && sameDirectionSince(r, last.getTimeNanos(), now) && Boolean.TRUE.equals(isMoving(r, now))
                && (now - last.getTimeNanos() >= (long) (IN_FOR_DROP_OUT_SECONDS * 1e9)
                        || TrainPositionEstimator.shouldHaveReachedLastBlock(r));
    }

    /**
     * The Blocks at one end that a train has been kept in as a drop-out, when
     * it turns out to have backed away from them. A Block ahead shown occupied
     * for a while with no train there, as by a fault, is taken to be the train
     * running into it, and its emptying to be a drop-out under the train. If
     * the train has since been told to go the other way, and the Block behind
     * that one empties while the train is still seen behind it, the train has
     * left them both.
     *
     * @param r      the train
     * @param blocks its Blocks, front first
     * @param i      the index of the Block that emptied
     * @param now    when it emptied
     * @return the Blocks beyond it to take the train out of, the one at its
     *         end first; empty if the train isn't known to have backed away
     */
    @Nonnull
    private List<Block> keptWhereItBackedAwayFrom(@Nonnull DefaultTrainRecord r, @Nonnull List<Block> blocks, int i,
            long now) {
        if (i == 0 || i == blocks.size() - 1) {
            return List.of();
        }
        for (boolean atFirst : new boolean[]{true, false}) {
            List<Block> beyond = new ArrayList<>(atFirst ? blocks.subList(0, i) : blocks.subList(i + 1, blocks.size()));
            List<Block> behind = atFirst ? blocks.subList(i + 1, blocks.size()) : blocks.subList(0, i);
            if (!atFirst) {
                Collections.reverse(beyond);
            }
            TrainRecord.TrailEntry into = null;
            for (TrainRecord.TrailEntry e : r.getTrail()) {
                if (e.getBlock() == beyond.get(0)) {
                    into = e;
                }
            }
            if (into != null && beyond.stream().allMatch(b -> detector(b) != null && b.getState() != Block.OCCUPIED)
                    && behind.stream().anyMatch(b -> detector(b) != null && b.getState() == Block.OCCUPIED
                            && !placer.isUntrusted(b))
                    && toldToTurnBack(r, into.getTimeNanos(), now)) {
                return beyond;
            }
        }
        return List.of();
    }

    /**
     * @param r     a train
     * @param since a moment
     * @param until a later moment
     * @return true if its lead loco was last told, by the second moment, to go
     *         the other way from what it had been told by the first; false if
     *         not, or if either isn't known
     */
    private static boolean toldToTurnBack(@Nonnull TrainRecord r, long since, long until) {
        jmri.BasicRosterEntry entry = r.getFirstRosterEntry();
        jmri.LocoAddress lead = entry == null ? null : entry.getDccLocoAddress();
        if (lead == null) {
            return false;
        }
        Boolean before = null;
        Boolean after = null;
        for (TrainRecord.SpeedCommand cmd : r.getCommands(lead)) {
            if (cmd.getTimeNanos() > until) {
                break;
            }
            if (!cmd.isRelease()) {
                after = cmd.isForward();
                if (cmd.getTimeNanos() <= since) {
                    before = after;
                }
            }
        }
        return before != null && !before.equals(after);
    }

    /**
     * A Block went unoccupied.
     *
     * @param block     the Block
     * @param timeNanos when its sensor reported it empty
     */
    private void unoccupied(Block block, long timeNanos) {
        placer.unexplained(block, false);
        unexplained.remove(block);
        if (placer.isUntrusted(block)) {
            return;
        }
        if (!isOneBeyond(block)) {
            GoneOn before = goneOn.remove(block);
            while (before != null && before.from.getState() != Block.OCCUPIED && !isOneBeyond(before.from)) {
                Block empty = before.from; // kept only for the sake of this one
                before = goneOn.remove(empty);
                clearAmbiguity(empty);
            }
            clearAmbiguity(block);
        }
        for (DefaultTrainRecord r : records.get()) {
            if (!r.isPlaced() || r.isDisposed()) {
                continue;
            }
            List<Block> blocks = r.getBlocks();
            int i = blocks.indexOf(block);
            if (i < 0) {
                continue;
            }
            boolean atEnd = (i == 0 || i == blocks.size() - 1);
            if (blocks.size() > 1 && atEnd && runningInto(r, blocks, block, timeNanos)) {
                // the Block its leading end is in emptied while the train runs on into it, still in the Block
                // behind: the leading end can't have left it backwards, so its detector has dropped out. It is kept
                // there, and seen again when the Block shows occupied, still from when it first entered
                if (r.getConfidence() == Confidence.CONFIRMED) {
                    r.setConfidence(Confidence.ESTIMATED, reason(Reason.Rule.KEPT_AFTER_DROPOUT, block, Instant.now()));
                }
                continue;
            }
            List<Block> neverThere = keptWhereItBackedAwayFrom(r, blocks, i, timeNanos);
            if (!neverThere.isEmpty()) {
                // kept in the Block ahead as a drop-out, but it has backed away from there and is seen behind this one
                neverThere.forEach(b -> r.left(b, Reason.Rule.LEFT));
                r.left(block, Reason.Rule.LEFT);
                if (r.getConfidence() == Confidence.ESTIMATED) {
                    r.setConfidence(Confidence.CONFIRMED, reason(Reason.Rule.LEFT, block, Instant.now()));
                }
                continue;
            }
            if (blocks.size() > 1 && atEnd) {
                enterAtOtherEnd(r, i == 0);
                r.left(block, Reason.Rule.LEFT);
                leaveEmptyAtEnd(r, i == 0);
            } else if (blocks.size() > 1 && behindSeenEmpty(r, blocks, i)) {
                // the detectors behind no longer see the train, and only their delay to inactive
                // still shows their Blocks occupied: the rear has left them, and now this one
                List<Block> behind = r.getLeadingEnd() == TrainRecord.End.REAR
                        ? new ArrayList<>(blocks.subList(0, i + 1)) : new ArrayList<>(blocks.subList(i, blocks.size()));
                if (r.getLeadingEnd() != TrainRecord.End.REAR) {
                    Collections.reverse(behind);
                }
                for (Block b : behind) {
                    r.left(b, detector(b) == null ? Reason.Rule.LEFT_DARK_BEHIND : Reason.Rule.LEFT);
                }
            } else if (blocks.size() > 1 && shorterThan(r, block) && r.getLeadingEnd() != null) {
                // the train is shorter than this Block, so it can't be on both sides of it: it has left this Block
                // and every Block behind it, though a detector there may still show it occupied (stuck, or stock
                // left behind)
                List<Block> behind = r.getLeadingEnd() == TrainRecord.End.REAR
                        ? new ArrayList<>(blocks.subList(0, i + 1)) : new ArrayList<>(blocks.subList(i, blocks.size()));
                if (r.getLeadingEnd() != TrainRecord.End.REAR) {
                    Collections.reverse(behind);
                }
                for (Block b : behind) {
                    if (b == block) {
                        r.left(b, Reason.Rule.LEFT);
                    } else if (detector(b) == null) {
                        r.left(b, Reason.Rule.LEFT_DARK_BEHIND);
                    } else {
                        r.left(b, Reason.Rule.LEFT_STUCK_BEHIND);
                        if (b.getState() == Block.OCCUPIED && !placer.isUntrusted(b)) {
                            DefaultTrainRecord kept = keptBehind(b, r);
                            if (kept != null) {
                                // a train kept in the Block behind, which emptied while this one was still here, ran in
                                // behind it, as close-following trains do where Blocks are permissive: it is still here
                                Block left = kept.getBlocks().get(0);
                                kept.entered(List.of(), b, !isAtRearOfOneBlock(kept, b), System.nanoTime(),
                                        Instant.now(), Reason.Rule.ENTERED_UNEXPLAINED);
                                beforeAmbiguity.remove(kept);
                                kept.left(left, Reason.Rule.LEFT);
                            } else {
                                placer.unexplained(b, true);
                                unexplained.add(b);
                            }
                        }
                    }
                }
            } else if (blocks.size() > 1 && onlyDarkBehind(r, blocks, i)) {
                // the rear has left this Block, so it has left the dark Blocks behind it too
                List<Block> behind = r.getLeadingEnd() == TrainRecord.End.REAR
                        ? new ArrayList<>(blocks.subList(0, i + 1)) : new ArrayList<>(blocks.subList(i, blocks.size()));
                if (r.getLeadingEnd() != TrainRecord.End.REAR) {
                    Collections.reverse(behind);
                }
                for (Block b : behind) {
                    r.left(b, b == block ? Reason.Rule.LEFT : Reason.Rule.LEFT_DARK_BEHIND);
                }
            } else if (blocks.size() == 1 && ambiguousAhead(r, block, timeNanos) != null) {
                // one of the trains that could have entered a Block next to it, and its only Block has emptied
                // while that Block still shows occupied: it was the one that entered
                Map.Entry<Block, Candidate> ahead = Objects.requireNonNull(ambiguousAhead(r, block, timeNanos), "ahead");
                settleByLeaving(ahead.getKey(), ahead.getValue());
                r.left(block, Reason.Rule.LEFT);
            } else if (blocks.size() == 1 && unexplainedAhead(r, block) != null) {
                // it left its only Block towards one already shown occupied with no train to explain it, as when
                // a fault showed it occupied before the train got there: the train is there now
                Block ahead = Objects.requireNonNull(unexplainedAhead(r, block), "ahead");
                moveInto(r, ahead, System.nanoTime(), Instant.now());
            } else if (blocks.size() == 1 && unexplainedBeyond(r, block, Block.UNOCCUPIED) != null) {
                // as above, but the Block shown occupied is one further on: the empty Block between, which has a
                // detector, didn't see the train pass
                Map.Entry<Block, Block> beyond = Objects.requireNonNull(
                        unexplainedBeyond(r, block, Block.UNOCCUPIED), "beyond");
                Block ahead = beyond.getValue();
                unexplained.remove(ahead);
                placer.unexplained(ahead, false);
                r.enteredPastUnseen(beyond.getKey(), ahead, !isAtRearOfOneBlock(r, beyond.getKey()),
                        System.nanoTime(), Instant.now(), Reason.Rule.ENTERED_UNEXPLAINED_BEYOND);
                beforeAmbiguity.remove(r);
                r.left(block, Reason.Rule.LEFT);
            } else if (blocks.size() == 1 && unexplainedBeyond(r, block, Block.OCCUPIED) != null) {
                // as above, but the Block between has shown occupied since before the train was placed: it stood
                // across the two, and its front has gone on out of that one
                Map.Entry<Block, Block> beyond = Objects.requireNonNull(
                        unexplainedBeyond(r, block, Block.OCCUPIED), "beyond");
                moveInto(r, beyond.getKey(), System.nanoTime(), Instant.now());
                Block ahead = beyond.getValue();
                unexplained.remove(ahead);
                placer.unexplained(ahead, false);
                r.entered(List.of(), ahead, !isAtRearOfOneBlock(r, ahead), System.nanoTime(), Instant.now(),
                        Reason.Rule.ENTERED_UNEXPLAINED);
            } else if (blocks.size() > 1 && mayHaveUndetectedMiddle(r) && endsSeen(blocks)) {
                // detection may see this train only in places, such as its loco and a marker at its rear, and still
                // sees both its ends: a Block between them is expected to show empty while only the undetected
                // middle of the train is over it, so it is kept, and nothing is lost
                continue;
            } else if (r.getConfidence() == Confidence.CONFIRMED
                    && (blocks.size() > 1 || darkNeighbours(block, blocks).isEmpty())) {
                // it can't have left; from its only Block it may have gone on into a dark Block, and is just not seen
                r.setConfidence(Confidence.ESTIMATED, reason(Reason.Rule.KEPT_AFTER_DROPOUT, block, Instant.now()));
            }
            if (r.getConfidence() == Confidence.CONFIRMED && !anyDetectedOccupied(r)) {
                // not seen anywhere now
                r.setConfidence(Confidence.ESTIMATED, reason(Reason.Rule.NOT_SEEN, block, Instant.now()));
            }
        }
    }

    /**
     * The Block a train in one Block has gone into, if its Block emptied while
     * the train was not known to have stopped, and it is one of the trains
     * that could have entered exactly one Block that still shows occupied; or,
     * of several, one its own was joined to as the points lay when its rear
     * left.
     *
     * @param r         a train's record
     * @param block     its only Block, now empty
     * @param timeNanos when it emptied
     * @return that Block, with the train's entry there, or null if there isn't
     *         exactly one
     */
    @CheckForNull
    private Map.Entry<Block, Candidate> ambiguousAhead(@Nonnull DefaultTrainRecord r, @Nonnull Block block,
            long timeNanos) {
        if (Boolean.FALSE.equals(isMoving(r, System.nanoTime()))) {
            return null; // told to stop long enough ago: a drop-out, not a departure
        }
        List<Map.Entry<Block, Candidate>> found = new ArrayList<>();
        for (Map.Entry<Block, List<Candidate>> e : ambiguous.entrySet()) {
            if (e.getKey() == block || (e.getKey().getState() != Block.OCCUPIED && !isOneBeyond(e.getKey()))) {
                continue;
            }
            for (Candidate c : e.getValue()) {
                if (c.record == r && c.end() != null) {
                    found.add(Map.entry(e.getKey(), c));
                }
            }
        }
        if (found.size() > 1) {
            // its rear has just gone over the points, so not into one they lay against
            found.removeIf(e -> e.getValue().isBesideBlock() && !joinedOncePointsMovedAt(block, e.getKey(), timeNanos));
        }
        return found.size() == 1 ? found.get(0) : null;
    }

    /**
     * Of the trains that could have entered a Block, this one did: the others
     * are as they were before.
     *
     * @param block the Block
     * @param c     the train that entered it
     */
    private void settleByLeaving(@Nonnull Block block, @Nonnull Candidate c) {
        List<Candidate> candidates = ambiguous.remove(block);
        if (candidates != null) {
            candidates.remove(c);
            restore(block, candidates);
        }
        c.record.entered(c.through(Objects.requireNonNull(c.end(), "end")), block, c.end(), c.timeNanos, c.time,
                Reason.Rule.SETTLED_BY_LEAVING);
        beforeAmbiguity.remove(c.record);
        followOn(block, c.record);
    }

    /**
     * The Block, among those that several trains could have entered or gone
     * on into, that one of them has gone on from into a Block no train is
     * next to.
     *
     * @param block     the Block now occupied
     * @param timeNanos when it went occupied
     * @param time      the same, as a wall-clock time
     * @return where it went on from, or null if there isn't exactly one
     */
    @CheckForNull
    private GoneOn wentOnFrom(@Nonnull Block block, long timeNanos, @Nonnull Instant time) {
        GoneOn found = null;
        Set<Block> uncertain = new LinkedHashSet<>(ambiguous.keySet());
        uncertain.addAll(goneOn.keySet());
        for (Block from : uncertain) {
            if (from == block) {
                continue;
            }
            List<Block> through = joinedBySetPathAt(from, block, timeNanos) ? List.of()
                    : darkRoute(from, block, List.of(from));
            if (through == null) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = new GoneOn(from, through, timeNanos, time);
        }
        return found;
    }

    /**
     * It is known which train entered a Block: it is the one that entered
     * each Block gone on into from there.
     *
     * @param block the Block, which the train has now entered
     * @param r     the train
     */
    private void followOn(@Nonnull Block block, @Nonnull DefaultTrainRecord r) {
        for (Map.Entry<Block, GoneOn> e : new ArrayList<>(goneOn.entrySet())) {
            GoneOn g = e.getValue();
            if (g.from != block || !goneOn.remove(e.getKey(), g)) {
                continue;
            }
            List<Block> blocks = r.getBlocks();
            Block next = e.getKey();
            boolean first = !blocks.isEmpty() && blocks.get(0) == block;
            boolean last = !blocks.isEmpty() && blocks.get(blocks.size() - 1) == block;
            if ((first || last) && !blocks.contains(next)) {
                Candidate c = new Candidate(r, next, first ? g.through : null, first ? null : g.through, g.timeNanos,
                        g.time, false);
                enter(next, c, Objects.requireNonNull(c.end(), "end"), false);
            }
            if (r.getBlocks().contains(next)) {
                followOn(next, r);
            } else {
                nobodyWentInto(next);
            }
        }
    }

    /**
     * A Block was gone on into, but not by any train there now is to have
     * done it.
     */
    private void nobodyWentInto(@Nonnull Block block) {
        if (block.getState() == Block.OCCUPIED && !holdsATrain(block) && !placer.isUntrusted(block)) {
            unexplained.add(block);
            placer.unexplained(block, true);
        }
    }

    /**
     * @param block a Block
     * @return true if a train has gone on from it into another, when it isn't
     *         known which train, and that one, or one beyond it, still shows
     *         occupied
     */
    private boolean isOneBeyond(@Nonnull Block block) {
        for (Map.Entry<Block, GoneOn> e : goneOn.entrySet()) {
            if (e.getValue().from == block && (e.getKey().getState() == Block.OCCUPIED || isOneBeyond(e.getKey()))) {
                return true;
            }
        }
        return false;
    }

    private boolean mayHoldATrain(@Nonnull Block block) {
        return ambiguous.containsKey(block) || goneOn.containsKey(block);
    }

    private void clearAmbiguity(@Nonnull Block block) {
        List<Candidate> pending = ambiguous.remove(block);
        if (pending != null) {
            restore(block, pending);
        }
    }

    /**
     * The trains a Block may hold, when it isn't known which: those that
     * could have entered it, or that could have entered the Block one of them
     * went on into it from. None of them has the Block among its Blocks. Any
     * thread may ask.
     *
     * @param block the Block
     * @return the trains; empty if there is no such doubt
     * @since 5.19.4
     */
    @Nonnull
    public List<TrainRecord> getPossibleTrains(@Nonnull Block block) {
        return possible.getOrDefault(block, List.of());
    }

    /**
     * @param record a train's record
     * @return the Blocks that may hold it (see
     *         {@link #getPossibleTrains(Block)})
     * @since 5.19.4
     */
    @Nonnull
    public Set<Block> getPossibleBlocks(@Nonnull TrainRecord record) {
        Set<Block> blocks = new HashSet<>();
        possible.forEach((b, trains) -> {
            if (trains.contains(record)) {
                blocks.add(b);
            }
        });
        return blocks;
    }

    /**
     * Something has changed: drop what depends on doubts there no longer are,
     * and tell of the Blocks whose possible trains are now different.
     */
    private void tellPossibleTrains() {
        boolean dropped = true;
        while (dropped) {
            dropped = false;
            for (Block b : new ArrayList<>(goneOn.keySet())) {
                if (!mayHoldATrain(goneOn.get(b).from)) {
                    goneOn.remove(b);
                    nobodyWentInto(b);
                    dropped = true;
                }
            }
        }
        Map<Block, List<TrainRecord>> now = new HashMap<>();
        for (Block b : ambiguous.keySet()) {
            now.put(b, trainsAt(b));
        }
        for (Block b : goneOn.keySet()) {
            now.put(b, trainsAt(b));
        }
        Map<Block, List<TrainRecord>> before = possible;
        if (now.equals(before)) {
            return;
        }
        possible = Map.copyOf(now);
        Set<Block> changed = new HashSet<>(before.keySet());
        changed.addAll(now.keySet());
        changed.removeIf(b -> Objects.equals(before.get(b), now.get(b)));
        placer.possibleTrainsChanged(changed);
    }

    private List<TrainRecord> trainsAt(@Nonnull Block block) {
        Block b = block;
        while (goneOn.containsKey(b)) {
            b = goneOn.get(b).from;
        }
        List<TrainRecord> trains = new ArrayList<>();
        ambiguous.getOrDefault(b, List.of()).forEach(c -> trains.add(c.record));
        return List.copyOf(trains);
    }

    /**
     * @param b a Block
     * @return true if it went occupied with no train to explain it, and still
     *         shows occupied with none
     */
    private boolean isUnexplained(@Nonnull Block b) {
        return unexplained.contains(b) && b.getState() == Block.OCCUPIED && !holdsATrain(b);
    }

    /**
     * The Block a train in one Block has gone into, if its Block emptied while
     * the train was not known to have stopped, and exactly one neighbour,
     * joined to it along a path that is set and not the Block the train came
     * from, is occupied with no train to explain it.
     *
     * @param r     a train's record
     * @param block its only Block, now empty
     * @return the Block, or null if there isn't exactly one
     */
    @CheckForNull
    private Block unexplainedAhead(@Nonnull DefaultTrainRecord r, @Nonnull Block block) {
        if (Boolean.FALSE.equals(isMoving(r, System.nanoTime()))) {
            return null; // told to stop long enough ago: a drop-out, not a departure
        }
        Block from = cameFrom(r, block);
        Block found = null;
        for (Path p : block.getPaths()) {
            Block n = p.getBlock();
            if (n == null || n == block || n == from || !isUnexplained(n) || !joinedBySetPath(block, n)) {
                continue;
            }
            if (found != null && found != n) {
                return null;
            }
            found = n;
        }
        return found;
    }

    /**
     * Take a train in one Block, now empty, to have gone on into the next,
     * which showed occupied already.
     */
    private void moveInto(@Nonnull DefaultTrainRecord r, @Nonnull Block next, long timeNanos, @Nonnull Instant time) {
        Block left = r.getBlocks().get(0);
        unexplained.remove(next);
        placer.unexplained(next, false);
        r.entered(List.of(), next, !isAtRearOfOneBlock(r, next), timeNanos, time, Reason.Rule.ENTERED_UNEXPLAINED);
        beforeAmbiguity.remove(r);
        r.left(left, Reason.Rule.LEFT);
    }

    /**
     * The Block a train in one Block has gone into through an empty
     * neighbour whose detector didn't see it pass. That is so if its Block
     * emptied while the train was not known to have stopped; no neighbour
     * joined to it along a set path, other than the Block the train came
     * from, is occupied; and exactly one Block beyond such a neighbour,
     * joined to it along a set path, is occupied with no train to explain
     * it. The neighbour must have a detector, be trusted, and hold no train.
     * <p>
     * Or, for a train that stood across two Blocks when it was placed in the
     * one its rear was in, through a neighbour that shows occupied, with no
     * train to explain it: see {@link #keptBeyond}.
     *
     * @param r       a train's record
     * @param block   its only Block, now empty
     * @param between the state the neighbour shows
     * @return the neighbour passed through, with the Block beyond, or null if
     *         there isn't exactly one
     */
    @CheckForNull
    private Map.Entry<Block, Block> unexplainedBeyond(@Nonnull DefaultTrainRecord r, @Nonnull Block block,
            int between) {
        if (Boolean.FALSE.equals(isMoving(r, System.nanoTime()))) {
            return null; // told to stop long enough ago: a drop-out, not a departure
        }
        Block from = cameFrom(r, block);
        Map.Entry<Block, Block> found = null;
        for (Path p : block.getPaths()) {
            Block n = p.getBlock();
            if (n == null || n == block || n == from || !joinedBySetPath(block, n)) {
                continue;
            }
            if (n.getState() == Block.OCCUPIED && between != Block.OCCUPIED) {
                return null; // the train may be there
            }
            if ((n.getState() == Block.OCCUPIED) != (between == Block.OCCUPIED) || detector(n) == null
                    || placer.isUntrusted(n) || holdsATrain(n)
                    || mayHoldATrain(n)) {
                continue;
            }
            for (Path q : n.getPaths()) {
                Block m = q.getBlock();
                if (m == null || m == n || m == block || m == from || !isUnexplained(m) || !joinedBySetPath(n, m)) {
                    continue;
                }
                if (found != null && (found.getKey() != n || found.getValue() != m)) {
                    return null;
                }
                found = Map.entry(n, m);
            }
        }
        return found;
    }

    /**
     * @param r     a train's record
     * @param block its only Block
     * @return the Block it entered that one from, or null if not known
     */
    @CheckForNull
    private static Block cameFrom(@Nonnull DefaultTrainRecord r, @Nonnull Block block) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        if (!trail.isEmpty() && trail.get(trail.size() - 1).getBlock() == block) {
            return trail.get(trail.size() - 1).getFrom();
        }
        return null;
    }

    /**
     * The train that went into a Block behind another train, unseen because
     * the Block already showed occupied: kept, {@link Confidence#ESTIMATED},
     * in its only Block, next to this one along a set path, after that Block
     * emptied while it was not known to have stopped, with this Block not the
     * one it came from. Asked once the train ahead is known to have left this
     * Block, which still shows occupied.
     *
     * @param block the Block, still occupied
     * @param ahead the train that has left it
     * @return the train, if exactly one is so; null otherwise
     */
    @CheckForNull
    private DefaultTrainRecord keptBehind(@Nonnull Block block, @Nonnull DefaultTrainRecord ahead) {
        DefaultTrainRecord found = null;
        long now = System.nanoTime();
        for (DefaultTrainRecord r : records.get()) {
            if (r == ahead || !r.isPlaced() || r.isDisposed() || r.getConfidence() != Confidence.ESTIMATED
                    || r.getBlocks().size() != 1) {
                continue;
            }
            Block in = r.getBlocks().get(0);
            Long emptied = keptSince(r, in, now);
            if (in == block || in.getState() == Block.OCCUPIED || cameFrom(r, in) == block || emptied == null
                    || !joinedBySetPath(in, block) || Boolean.FALSE.equals(isMoving(r, emptied))) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = r;
        }
        return found;
    }

    /**
     * When a train was last kept in a Block after it emptied, as long ago as
     * its history says, on the {@link System#nanoTime()} scale.
     *
     * @param r     the train
     * @param block the Block it was kept in
     * @param now   now, on that scale
     * @return the moment, or null if its last reason was not that
     */
    @CheckForNull
    private static Long keptSince(@Nonnull DefaultTrainRecord r, @Nonnull Block block, long now) {
        List<Reason> history = r.getHistory(); // most recent first
        Reason last = history.isEmpty() ? null : history.get(0);
        if (last == null || last.getRule() != Reason.Rule.KEPT_AFTER_DROPOUT || last.getBlock() != block) {
            return null;
        }
        long ago = java.time.Duration.between(last.getTime(), Instant.now()).toNanos();
        return now - Math.max(0, ago);
    }

    private boolean holdsATrain(@Nonnull Block b) {
        for (DefaultTrainRecord other : records.get()) {
            if (other.isPlaced() && !other.isDisposed() && other.getBlocks().contains(b)) {
                return true;
            }
        }
        return false;
    }

    /**
     * May part of this train's middle be undetected? It may with Head Only,
     * Head and Tail, or markers of its own, and for a train nothing has said
     * how it is detected, such as one driven only from a throttle.
     *
     * @param r a train's record
     * @return false if detection is known to see the whole of it
     */
    private static boolean mayHaveUndetectedMiddle(DefaultTrainRecord r) {
        return !r.isDetectionSet() || r.getMarkers().stream()
                .noneMatch(m -> m.getPlacement() == TrainRecord.DetectionMarker.Placement.WHOLE_TRAIN);
    }

    /**
     * Do the Blocks at both ends of a train have detectors that show them
     * occupied?
     *
     * @param blocks a train's Blocks, more than one
     * @return true if both end Blocks are detected and show occupied
     */
    private boolean endsSeen(List<Block> blocks) {
        Block first = blocks.get(0);
        Block last = blocks.get(blocks.size() - 1);
        return detector(first) != null && first.getState() == Block.OCCUPIED
                && detector(last) != null && last.getState() == Block.OCCUPIED;
    }

    /**
     * Is the train shorter than a Block? Then it can't be in the Blocks on
     * both sides of it at once.
     *
     * @param r     a train's record
     * @param block one of its Blocks
     * @return true if the train's length and the Block's are both known, and
     *         the train's longest length is less than the Block's
     */
    private static boolean shorterThan(DefaultTrainRecord r, Block block) {
        Double length = r.getHoldingLength();
        float blockLength = block.getLengthMm();
        return length != null && blockLength > 0 && length < blockLength;
    }

    /**
     * Have the detectors of the Blocks behind one stopped seeing the train,
     * though their Blocks still show occupied? A detector's delay to inactive
     * (debounce) keeps its Block occupied for a while after the train has
     * gone; where the Block behind waits longer than the one ahead, the one
     * ahead empties first. Its raw state, before the delay, shows the train
     * has gone.
     *
     * @param r      a moving train's record
     * @param blocks its Blocks
     * @param i      the index of one of them, not at an end
     * @return true if the train's leading end is known, at least one Block
     *         between this one and the trailing end has a detector, and
     *         every such detector has stopped seeing the train
     */
    private boolean behindSeenEmpty(DefaultTrainRecord r, List<Block> blocks, int i) {
        if (r.getLeadingEnd() == null) {
            return false;
        }
        List<Block> behind = r.getLeadingEnd() == TrainRecord.End.REAR ? blocks.subList(0, i)
                : blocks.subList(i + 1, blocks.size());
        boolean any = false;
        for (Block b : behind) {
            if (detector(b) == null) {
                continue;
            }
            Watched w = watched.get(b);
            if (w == null || !w.rawEmpty) {
                return false;
            }
            any = true;
        }
        return any;
    }

    /**
     * @param r      a moving train's record
     * @param blocks its Blocks
     * @param i      the index of one of them, not at an end
     * @return true if every Block between it and the end that doesn't lead
     *         has no detector
     */
    private static boolean onlyDarkBehind(DefaultTrainRecord r, List<Block> blocks, int i) {
        TrainRecord.End leading = r.getLeadingEnd();
        if (leading == null) {
            return false;
        }
        List<Block> behind = leading == TrainRecord.End.REAR ? blocks.subList(0, i) : blocks.subList(i + 1, blocks.size());
        for (Block b : behind) {
            if (detector(b) != null) {
                return false;
            }
        }
        return true;
    }

    /**
     * @param r a record
     * @return true if one of its Blocks with a detector shows it occupied
     */
    private static boolean anyDetectedOccupied(DefaultTrainRecord r) {
        for (Block b : r.getBlocks()) {
            if (detector(b) != null && b.getState() == Block.OCCUPIED) {
                return true;
            }
        }
        return false;
    }

    /**
     * A train has left the Block at one of its ends. If it alone could have
     * entered a Block next to both its ends, it entered that Block at the
     * other end, the one it moved towards.
     *
     * @param r         the train
     * @param leftFirst true if it left the first of its Blocks
     */
    private void enterAtOtherEnd(DefaultTrainRecord r, boolean leftFirst) {
        for (Map.Entry<Block, List<Candidate>> e : new ArrayList<>(ambiguous.entrySet())) {
            List<Candidate> list = e.getValue();
            if (list.size() == 1 && list.get(0).record == r && list.get(0).atFirst && list.get(0).atLast) {
                ambiguous.remove(e.getKey());
                Confidence before = beforeAmbiguity.get(r);
                enter(e.getKey(), list.get(0), !leftFirst, false);
                followOn(e.getKey(), r);
                Map.Entry<Block, Candidate> still = ambiguousElsewhere(e.getKey(), r);
                if (still != null) {
                    beforeAmbiguity.put(r, before);
                    r.setConfidence(Confidence.AMBIGUOUS,
                            reason(Reason.Rule.AMBIGUOUS, still.getKey(), still.getValue().time));
                }
                return;
            }
        }
    }

    /**
     * How long, in seconds, after a train is taken to have left onto track
     * that isn't a Block, a Block joined to where it left by a set way may go
     * occupied and be taken to be that train, seen late.
     *
     * @since 5.19.3
     */
    static final int LATE_EVIDENCE_SECONDS = 10;

    /**
     * The one train, not placed, taken to have left onto track that isn't a
     * Block within {@link #LATE_EVIDENCE_SECONDS} of the time given, from a
     * Block joined to this one by a set way: if there is only one.
     */
    @CheckForNull
    private DefaultTrainRecord leftJustBefore(@Nonnull Block block, @Nonnull Instant time) {
        DefaultTrainRecord found = null;
        for (DefaultTrainRecord r : records.get()) {
            if (r.isPlaced() || r.isDisposed()) {
                continue;
            }
            Block left = r.getLeftDetectedTrackAt();
            if (left == null || left == block || !joinedBySetPath(left, block)) {
                continue;
            }
            java.time.Duration since = java.time.Duration.between(r.getHistory().get(0).getTime(), time);
            if (since.isNegative() || since.getSeconds() >= LATE_EVIDENCE_SECONDS) {
                continue;
            }
            if (found != null) {
                return null; // more than one: not for tracking to choose
            }
            found = r;
        }
        return found;
    }

    /**
     * @param from a Block
     * @param to   another
     * @return true if a train can pass between them as the turnouts lie now
     *         (see {@link Block#isJoinedBySetPath(Block)})
     */
    static boolean joinedBySetPath(@Nonnull Block from, @Nonnull Block to) {
        return from.isJoinedBySetPath(to);
    }

    /**
     * Whether a train could have passed between two Blocks at a time: as the
     * turnouts lie now, or as they lay then, by when each last really moved
     * (see {@link TurnoutTimes}). A turnout moved since, as when Dispatcher
     * sets the points for the next train as soon as one has passed, leaves
     * the way it was set then; one moving then leaves either. This only adds
     * ways, never takes one away, so no train is left out that the turnouts
     * as they lie now would let in.
     *
     * @param from      a Block
     * @param to        another
     * @param timeNanos when, on the {@link System#nanoTime()} scale
     * @return true if a train could have passed between them then
     */
    private boolean joinedBySetPathAt(@Nonnull Block from, @Nonnull Block to, long timeNanos) {
        if (joinedBySetPath(from, to)) {
            return true;
        }
        if (turnoutTimes == null) {
            return false;
        }
        boolean any = false;
        for (Path p : from.getPaths()) {
            if (p.getBlock() == to) {
                if (setAt(p, timeNanos) && backMayBeSetAt(from, to, timeNanos)) {
                    return true;
                }
                any = true;
            }
        }
        if (any) {
            return false;
        }
        for (Path back : to.getPaths()) {
            if (back.getBlock() == from && mayBeSetAt(back, timeNanos)) {
                return true;
            }
        }
        return false;
    }

    // as Block.isPathSet: each of the path's settings held then, or its turnout was moving
    private boolean setAt(Path p, long timeNanos) {
        if (!conditionMayBeMetAt(p, timeNanos)) {
            return false;
        }
        for (BeanSetting s : p.getSettings()) {
            int at = turnoutTimes.stateAt(s.getBean(), timeNanos);
            if (at == TurnoutTimes.AS_NOW ? !s.check()
                    : at != TurnoutTimes.MOVING && at != s.getSetting()) {
                return false;
            }
        }
        return true;
    }

    // what the path needs besides its settings, as a turntable lined up with it, may have been so then
    private boolean conditionMayBeMetAt(Path p, long timeNanos) {
        return p.mayConditionBeMet(bean -> {
            int at = turnoutTimes.stateAt(bean, timeNanos);
            return at == TurnoutTimes.AS_NOW ? bean.getState() : at == TurnoutTimes.MOVING ? NamedBean.UNKNOWN : at;
        });
    }

    // as Block.isPathSet's check of the neighbour's paths back: one of them may have been set then, or there are none
    private boolean backMayBeSetAt(Block from, Block to, long timeNanos) {
        boolean anyBack = false;
        for (Path back : to.getPaths()) {
            if (back.getBlock() == from) {
                if (mayBeSetAt(back, timeNanos)) {
                    return true;
                }
                anyBack = true;
            }
        }
        return !anyBack;
    }

    // as Block.mayBeSet: no setting known to have been against the path then
    private boolean mayBeSetAt(Path p, long timeNanos) {
        if (!conditionMayBeMetAt(p, timeNanos)) {
            return false;
        }
        for (BeanSetting s : p.getSettings()) {
            int at = turnoutTimes.stateAt(s.getBean(), timeNanos);
            int state = at == TurnoutTimes.AS_NOW ? s.getBean().getState() : at;
            if (state != TurnoutTimes.MOVING && state != NamedBean.UNKNOWN && state != NamedBean.INCONSISTENT
                    && state != s.getSetting()) {
                return false;
            }
        }
        return true;
    }

    /**
     * How the points lay when a train entered a Block.
     */
    private static final class WayIn {

        final long timeNanos;
        final Set<Path> paths;

        WayIn(long timeNanos, Set<Path> paths) {
            this.timeNanos = timeNanos;
            this.paths = paths;
        }
    }

    /**
     * A train as it was before it was taken to have entered a Block.
     */
    private static final class Guess {

        final Block entered;
        final List<Block> blocks;
        final boolean frontKnown;
        final TrainRecord.End leading;

        Guess(Block entered, DefaultTrainRecord record) {
            this.entered = entered;
            this.blocks = record.getBlocks();
            this.frontKnown = record.isFrontKnown();
            this.leading = record.getLeadingEnd();
        }
    }

    /**
     * A train that could have entered a Block, at one or both of its ends.
     */
    private static final class Candidate {

        final DefaultTrainRecord record;
        final boolean atFirst;
        final boolean atLast;
        private final List<Block> fromFirst;
        private final List<Block> fromLast;
        final long timeNanos;
        final Instant time;
        final boolean goneRound;

        /**
         * @param record    the train
         * @param block     the Block entered
         * @param fromFirst the dark Blocks between the first of its Blocks
         *                  and the Block entered (empty if next to it), or
         *                  null if it can't have entered from there; for a
         *                  train in one Block, from that Block
         * @param fromLast  the same from the last of its Blocks, if it is in
         *                  more than one
         * @param timeNanos when
         * @param time      when, as a wall-clock time
         * @param goneRound true for a train in one Block that has gone on
         *                  through it, to its other end, back to the Block it
         *                  came from
         */
        Candidate(DefaultTrainRecord record, Block block, @CheckForNull List<Block> fromFirst,
                @CheckForNull List<Block> fromLast, long timeNanos, Instant time, boolean goneRound) {
            this.record = record;
            this.goneRound = goneRound;
            boolean atRear = fromFirst != null && record.getBlocks().size() == 1
                    && isAtRearOfOneBlock(record, fromFirst.isEmpty() ? block : fromFirst.get(0)) != goneRound;
            this.fromFirst = atRear ? null : fromFirst;
            this.fromLast = atRear ? fromFirst : fromLast;
            this.atFirst = this.fromFirst != null;
            this.atLast = this.fromLast != null;
            this.timeNanos = timeNanos;
            this.time = time;
        }

        /**
         * @return true if the train is next to the Block, not reaching it
         *         through Blocks with no detector
         */
        boolean isBesideBlock() {
            return (fromFirst == null || fromFirst.isEmpty()) && (fromLast == null || fromLast.isEmpty());
        }

        /**
         * @return true if entered at the first of the train's Blocks, false
         *         if at the last, null if it is next to both and the train's
         *         leading end isn't known
         */
        @CheckForNull
        Boolean end() {
            if (atFirst != atLast) {
                return atFirst;
            }
            TrainRecord.End leading = record.isFrontKnown() ? record.getLeadingEnd() : null;
            if (leading == null) {
                return null;
            }
            return leading == TrainRecord.End.FRONT;
        }

        /**
         * @param atFirst true for the first of the train's Blocks, false for
         *                the last
         * @return the dark Blocks it passed through from that end, empty if
         *         it was next to the Block entered
         */
        @Nonnull
        List<Block> through(boolean atFirst) {
            return Objects.requireNonNull(atFirst ? fromFirst : fromLast, "not entered from that end");
        }
    }

    /**
     * Where a train went on into a Block from, when it isn't known which
     * train: that Block, the Blocks with no detector between, and when.
     */
    private static final class GoneOn {

        private final Block from;
        private final List<Block> through;
        private final long timeNanos;
        private final Instant time;

        GoneOn(@Nonnull Block from, @Nonnull List<Block> through, long timeNanos, @Nonnull Instant time) {
            this.from = from;
            this.through = through;
            this.timeNanos = timeNanos;
            this.time = time;
        }
    }

    /**
     * A Block's detector: its occupancy sensor, or null for a dark Block
     * or a ghost Block. A ghost Block's sensor is set by Dispatcher, not by
     * a detector: active while a train is still in the Block before it, and
     * inactive when that Block empties, even with the train still partly in
     * the ghost Block (Block Table help, Ghost Blocks). So a ghost Block is
     * treated as a dark one.
     *
     * @param b a Block
     * @return its sensor, or null
     */
    @CheckForNull
    static Sensor detector(@Nonnull Block b) {
        return b.getIsGhost() ? null : b.getSensor();
    }

    /**
     * One Block: its value always, its sensor while any record is placed.
     */
    private final class Watched {

        private final Block block;
        private Sensor sensor = null;
        private long rawActiveNanos = 0;
        private Instant rawActiveTime = null;
        /** The detector has stopped seeing a train, but its delay to inactive still shows it occupied. */
        private boolean rawEmpty = false;
        // when the sensor first reported inactive, until the Block shows empty
        private boolean rawInactive = false;
        private long rawInactiveNanos = 0;
        /** When the Block was last shown empty; long ago if it hasn't been since it was watched. */
        private long emptiedNanos = Long.MIN_VALUE / 2;
        private final PropertyChangeListener blockListener = this::blockChanged;
        private final PropertyChangeListener sensorListener = this::sensorChanged;
        private final Sensor.RawStateListener rawListener = this::rawChanged;
        private boolean sensorWatched = false;

        Watched(Block block) {
            this.block = block;
            block.addPropertyChangeListener(blockListener);
        }

        void setSensorWatched(boolean on) {
            if (on == sensorWatched) {
                return;
            }
            sensorWatched = on;
            if (on) {
                attachSensor(detector(block));
            } else {
                attachSensor(null);
            }
        }

        private void attachSensor(Sensor s) {
            if (sensor != null) {
                sensor.removePropertyChangeListener(sensorListener);
                sensor.removeRawStateListener(rawListener);
            }
            sensor = s;
            rawActiveTime = null;
            rawEmpty = false;
            rawInactive = false;
            if (sensor != null) {
                sensor.addPropertyChangeListener(sensorListener);
                sensor.addRawStateListener(rawListener);
            }
        }

        void dispose() {
            block.removePropertyChangeListener(blockListener);
            attachSensor(null);
        }

        /**
         * Layout Editor sets a Block's sensor without the Block saying so
         * (its Edit Block window, and the panel's own menus), so a sensor
         * change shows only when the Block's state next changes, which the
         * new sensor's report then causes. Follow the new sensor from here,
         * and act on the report that was missed.
         */
        private void sensorSetSilently(long nowNanos, Instant now) {
            Sensor s = detector(block);
            if (!sensorWatched || s == sensor) {
                return;
            }
            attachSensor(s);
            if (s == null) {
                return;
            }
            if (s.getKnownState() == Sensor.ACTIVE) {
                occupied(block, nowNanos, now);
            } else if (s.getKnownState() == Sensor.INACTIVE) {
                unoccupied(block, nowNanos);
            }
            tellPossibleTrains();
        }

        private void blockChanged(PropertyChangeEvent e) {
            String name = e.getPropertyName();
            if (Block.OCC_SENSOR_CHANGE.equals(name)) {
                onLayoutThread(() -> {
                    if (sensorWatched) {
                        attachSensor(detector(block));
                    }
                });
            } else if (Block.PROPERTY_STATE.equals(name)) {
                Object value = usable(block);
                boolean nowOccupied = Integer.valueOf(Block.OCCUPIED).equals(e.getNewValue());
                long nowNanos = System.nanoTime();
                Instant now = Instant.now();
                onLayoutThread(() -> {
                    sensorSetSilently(nowNanos, now);
                    if (nowOccupied && value != null) {
                        placer.valueSet(block, value); // Block sets a value it takes before it goes occupied
                    }
                });
            } else if (Block.PROPERTY_VALUE.equals(name) || Block.PROPERTY_VALUE_FOLLOWED.equals(name)) {
                // a new value, or the same value now set on the Block rather than passed along
                Object value = usable(block);
                onLayoutThread(() -> {
                    if (value != null) {
                        settleByValue(block, value);
                        tellPossibleTrains();
                        if (block.getState() == Block.OCCUPIED) {
                            placer.valueSet(block, value);
                        }
                    }
                });
            }
        }

        private void rawChanged(Sensor s, int oldState, int newState, long timeNanos) {
            Instant now = Instant.now();
            onLayoutThread(() -> {
                if (s != sensor) {
                    return;
                }
                if (newState == Sensor.ACTIVE) {
                    rawEmpty = false;
                    rawInactive = false;
                    if (rawActiveTime == null) {
                        rawActiveNanos = timeNanos;
                        rawActiveTime = now;
                    }
                } else if (s.getKnownState() != Sensor.ACTIVE) {
                    rawActiveTime = null; // a flicker the debounce hid, or the sensor going inactive
                } else if (newState == Sensor.INACTIVE) {
                    rawEmpty = true; // its delay to inactive still shows the Block occupied
                }
                if (newState == Sensor.INACTIVE && !rawInactive) {
                    rawInactive = true;
                    rawInactiveNanos = timeNanos;
                }
            });
        }

        private void sensorChanged(PropertyChangeEvent e) {
            if (!Sensor.PROPERTY_KNOWN_STATE.equals(e.getPropertyName())) {
                return;
            }
            Object v = e.getNewValue();
            int state = (v instanceof Integer) ? (Integer) v : Sensor.UNKNOWN;
            long nowNanos = System.nanoTime();
            Instant now = Instant.now();
            onLayoutThread(() -> {
                if (e.getSource() != sensor) {
                    return;
                }
                if (state == Sensor.ACTIVE) {
                    rawEmpty = false;
                    long t = (rawActiveTime != null) ? rawActiveNanos : nowNanos;
                    Instant wall = (rawActiveTime != null) ? rawActiveTime : now;
                    occupied(block, t, wall);
                    tellPossibleTrains();
                } else if (state == Sensor.INACTIVE) {
                    rawActiveTime = null;
                    long t = rawInactive ? rawInactiveNanos : nowNanos;
                    rawInactive = false;
                    rawEmpty = false;
                    emptiedNanos = t;
                    unoccupied(block, t);
                    tellPossibleTrains();
                }
            });
        }
    }
}
