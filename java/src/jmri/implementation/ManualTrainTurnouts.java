package jmri.implementation;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BeanSetting;
import jmri.Block;
import jmri.Path;
import jmri.TrainRecord;
import jmri.Turnout;

/**
 * Holds the turnouts on a manual train's way as they lie, so that nothing in
 * JMRI changes them under the train, or ahead of it when it can no longer stop
 * short of them, and one changed from outside JMRI, as from a cab or a push
 * button, is put back ({@link Turnout#lock(Object, int, boolean)}). Its driver
 * can set the road ahead at any other time.
 * <p>
 * The turnouts on the way through a Block are those its Paths to the Blocks on
 * either side of it need set. Held for a train are:
 * <ul>
 * <li>on the move, those in each Block it is in, or a part of it may still be
 * in: it isn't known where in the Block the train is, or the turnout, so one
 * ahead of the train in its own Block is held too;</li>
 * <li>on the move, where its place in its Block is known, those in each Block
 * ahead that it is now too close to, for its speed, to stop short of;</li>
 * <li>standing, only those it is surely on: in a Block it stands right across,
 * into the Block on either side. Its driver can set any other.</li>
 * </ul>
 * Each is let go of when none of these is so any more, and at the latest when
 * the train has left the Block. Only a turnout that lies as the train's way
 * needs it is held: one set against the train can still be put right. One a
 * user unlocks in the Turnout Table isn't locked again until the train has
 * been off it.
 * <p>
 * Used by {@link ManualTrainHolds}, on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
class ManualTrainTurnouts {

    /** Holds a train's turnouts; its name is what messages and the Turnout Table show. */
    private static final class Holder {

        private final TrainRecord train;

        Holder(TrainRecord train) {
            this.train = train;
        }

        @Override
        public String toString() {
            return Bundle.getMessage("HeldByManualTrain", train.getName());
        }
    }

    /** How far a train on the move, whose place in its Block is known, is from what lies ahead. */
    static final class Reach {

        private final Block in;
        private final Block from;
        private final double goneMm;
        private final double reachMm;

        /**
         * @param in      the Block its leading end is in
         * @param from    the Block it entered that from
         * @param goneMm  the furthest its leading end can have gone into it
         * @param reachMm how far ahead of its leading end it can't stop short
         *                of
         */
        Reach(@Nonnull Block in, @Nonnull Block from, double goneMm, double reachMm) {
            this.in = in;
            this.from = from;
            this.goneMm = goneMm;
            this.reachMm = reachMm;
        }
    }

    // the position of a turnout whose lock a user has released: it isn't locked again until the train is off it
    private static final Integer RELEASED = Turnout.UNKNOWN;

    private final Map<TrainRecord, Holder> holders = new HashMap<>();
    // each train's turnouts, and the position each is held in
    private final Map<TrainRecord, Map<Turnout, Integer>> held = new HashMap<>();

    /**
     * Hold the turnouts a train needs held now, and let go of the others held
     * for it.
     *
     * @param train  the train
     * @param seen   the Blocks its record has it in
     * @param in     those, and the Blocks a part of it may still be in
     * @param moving true if it is on the move, or may be
     * @param reach  on the move, what it can't stop short of ahead; null if
     *               its place in its Block isn't known
     * @param mine   the Blocks held for it, ahead of it too
     */
    void update(@Nonnull TrainRecord train, @Nonnull Set<Block> seen, @Nonnull Set<Block> in, boolean moving,
            @CheckForNull Reach reach, @Nonnull Set<Block> mine) {
        Holder holder = holders.computeIfAbsent(train, Holder::new);
        Map<Turnout, Integer> before = held.getOrDefault(train, new HashMap<>());
        before.replaceAll((t, position) -> t.isLockedBy(holder) ? position : RELEASED);
        Map<Turnout, Integer> now = new LinkedHashMap<>();
        for (Block block : in) {
            Set<Block> beside = beside(block, before);
            if (!moving) {
                beside.retainAll(seen);
            }
            if (moving || beside.size() > 1) {
                for (Block next : beside) {
                    add(block, next, before, now);
                }
            }
        }
        if (moving && reach != null) {
            ahead(reach, in, mine, before, now);
        }
        before.keySet().stream().filter(t -> !now.containsKey(t)).forEach(t -> t.unlock(holder));
        now.replaceAll((t, position) -> before.getOrDefault(t, position));
        now.entrySet().removeIf(e -> !before.containsKey(e.getKey()) && !e.getKey().lock(holder, e.getValue(), true));
        if (now.isEmpty()) {
            held.remove(train);
            holders.remove(train);
        } else {
            held.put(train, now);
        }
    }

    /** Add the turnouts of the Blocks ahead that a train can't stop short of. */
    private static void ahead(Reach reach, Set<Block> in, Set<Block> mine, Map<Turnout, Integer> before,
            Map<Turnout, Integer> now) {
        /** A Block on the way ahead, and how far the leading end has to go to reach it. */
        final class Step {
            private final Block block;
            private final Block from;
            private final double toIt;

            Step(Block block, Block from, double toIt) {
                this.block = block;
                this.from = from;
                this.toIt = toIt;
            }
        }
        ArrayDeque<Step> walk = new ArrayDeque<>();
        Set<Block> looked = new HashSet<>(in);
        for (Block next : beside(reach.in, before)) {
            if (next != reach.from || ManualTrainHolds.isAtBothEnds(reach.in, next)) {
                walk.add(new Step(next, reach.in,
                        Math.max(0.0, ManualTrainHolds.throughMm(reach.in, reach.from, next) - reach.goneMm)));
            }
        }
        while (!walk.isEmpty()) {
            Step step = walk.poll();
            // track it doesn't hold isn't on its way: another has it, and it is stopped short of it
            if (step.toIt >= reach.reachMm || !mine.contains(step.block) || !looked.add(step.block)) {
                continue;
            }
            add(step.block, step.from, before, now);
            for (Block on : beside(step.block, before)) {
                if (on == step.from) {
                    continue;
                }
                add(step.block, on, before, now);
                double through = ManualTrainHolds.throughMm(step.block, step.from, on);
                if (through > 0.0) { // with no length, how far on the next is isn't known
                    walk.add(new Step(on, step.block, step.toIt + through));
                }
            }
        }
    }

    /**
     * Let go of every turnout held for a train.
     *
     * @param train the train
     */
    void release(@Nonnull TrainRecord train) {
        Map<Turnout, Integer> turnouts = held.remove(train);
        Holder holder = holders.remove(train);
        if (turnouts != null && holder != null) {
            turnouts.keySet().forEach(t -> t.unlock(holder));
        }
    }

    /**
     * @param train a train
     * @return the turnouts held for it, each with the position it is held in
     */
    @Nonnull
    Map<Turnout, Integer> getHeld(@Nonnull TrainRecord train) {
        Map<Turnout, Integer> turnouts = new LinkedHashMap<>(held.getOrDefault(train, Map.of()));
        turnouts.values().removeIf(RELEASED::equals);
        return turnouts;
    }

    /**
     * The Blocks beside a Block, as its turnouts lie. A turnout already held
     * for the train counts as lying as it is held: changed from outside JMRI,
     * it is on its way back.
     */
    private static Set<Block> beside(Block block, Map<Turnout, Integer> before) {
        Set<Block> found = new LinkedHashSet<>();
        for (Path p : block.getPaths()) {
            if (p.getBlock() != null && isSet(p, before)) {
                found.add(p.getBlock());
            }
        }
        return found;
    }

    /** Add the turnouts in a Block on its way to the Block beside it. */
    private static void add(Block block, Block to, Map<Turnout, Integer> before, Map<Turnout, Integer> now) {
        for (Path p : block.getPaths()) {
            if (p.getBlock() == to && isSet(p, before)) {
                for (BeanSetting s : p.getSettings()) {
                    if (s.getBean() instanceof Turnout
                            && (s.getSetting() == Turnout.CLOSED || s.getSetting() == Turnout.THROWN)) {
                        now.put((Turnout) s.getBean(), s.getSetting());
                    }
                }
            }
        }
    }

    private static boolean isSet(Path path, Map<Turnout, Integer> before) {
        if (!path.mayConditionBeMet(jmri.NamedBean::getState)) {
            return false; // over a turntable or traverser lined up with another track
        }
        for (BeanSetting s : path.getSettings()) {
            Integer position = before.get(s.getBean()); // null for one not held, or not a turnout
            if (position == null || position.equals(RELEASED) ? !s.check() : position != s.getSetting()) {
                return false;
            }
        }
        return true;
    }
}
