package jmri.jmrit.beantable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockManager;
import jmri.EntryPoint;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Section;
import jmri.SectionManager;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;

/**
 * Makes a one-Block Section for each Block with an occupancy Sensor that is
 * not yet in any Section, as when setting up Dispatcher on a new panel, such as
 * one drawn from AnyRail. Each Section's entry points come from its Block's
 * Paths.
 * <p>
 * The entry point directions are set so that the Sections agree with each
 * other: a train running forward through one Section runs forward through the
 * next. Which entry points of a Block are at the same end comes from the Layout
 * Editor's through paths where the Block has them, and otherwise from the
 * compass directions of its Paths. Where the track forms a loop, forward is
 * clockwise; otherwise forward is east (left to right on a panel with north at
 * the top), or south where the line runs north and south.
 * <p>
 * A Block whose ends cannot be told apart, or which has no Path to another
 * Block, is left for the user, with a comment on its Section saying so. Where
 * the line turns back on itself, as in a reversing loop, the directions cannot
 * all agree; the two Sections where they meet are commented, to be checked.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public final class SectionsFromBlocks {

    private SectionsFromBlocks() {
    }

    /** Why a Section's directions need the user. */
    public enum Problem {
        /** None: the directions are set. */
        NONE,
        /** The Block's ends cannot be told apart. */
        ENDS_UNKNOWN,
        /** The Block has no Path to another Block. */
        NO_ENTRY_POINTS,
        /** The directions are set, but the line turns back on itself here. */
        TURNS_BACK
    }

    /** What would be done, or was done, for one Block. */
    public static final class Plan {

        final Block block;
        final List<EntryPoint> entryPoints;
        Problem problem;

        Plan(Block block, List<EntryPoint> entryPoints, Problem problem) {
            this.block = block;
            this.entryPoints = entryPoints;
            this.problem = problem;
        }

        /** @return the Block */
        public Block getBlock() {
            return block;
        }

        /** @return true if the entry point directions are set */
        public boolean isDirectionsSet() {
            return problem == Problem.NONE || problem == Problem.TURNS_BACK;
        }

        /** @return why the directions need the user, or NONE */
        @Nonnull
        public Problem getProblem() {
            return problem;
        }

        /** @return the number of entry points */
        public int getEntryPointCount() {
            return entryPoints.size();
        }

        /** @return the entry points, with their directions set if they could be */
        @Nonnull
        public List<EntryPoint> getEntryPoints() {
            return new ArrayList<>(entryPoints);
        }
    }

    /**
     * Work out the Sections to make: one for each Block that has an occupancy
     * Sensor and is not in any Section.
     *
     * @return one plan for each Block, in Block order
     */
    @Nonnull
    public static List<Plan> plan() {
        Set<Block> inSections = new LinkedHashSet<>();
        for (Section s : InstanceManager.getDefault(SectionManager.class).getNamedBeanSet()) {
            inSections.addAll(s.getBlockList());
        }
        Graph g = new Graph();
        List<Plan> plans = new ArrayList<>();
        for (Block b : InstanceManager.getDefault(BlockManager.class).getNamedBeanSet()) {
            if (b.getSensor() == null || inSections.contains(b)) {
                continue;
            }
            List<EntryPoint> eps = new ArrayList<>();
            List<Path> paths = new ArrayList<>();
            for (Path p : b.getPaths()) {
                if (p.getBlock() != null && p.getBlock() != b) {
                    eps.add(new EntryPoint(b, p.getBlock(), Path.decodeDirection(p.getFromBlockDirection())));
                    paths.add(p);
                }
            }
            Plan plan = new Plan(b, eps, eps.isEmpty() ? Problem.NO_ENTRY_POINTS : Problem.NONE);
            plans.add(plan);
            g.add(plan, paths);
        }
        g.solve();
        return plans;
    }

    /**
     * The entry points of all the Blocks planned, and which must have the same
     * direction or opposite directions, solved together.
     */
    private static final class Graph {

        /** One entry point: its plan, its Path, and its parent in the union-find. */
        private final List<Plan> planOf = new ArrayList<>();
        private final List<Path> pathOf = new ArrayList<>();
        private final List<Integer> parent = new ArrayList<>();
        /** Whether each entry point's direction is opposite to its parent's. */
        private final List<Boolean> flip = new ArrayList<>();
        /** The entry points of each Block, by Block. */
        private final Map<Block, List<Integer>> byBlock = new HashMap<>();
        private final List<Plan> plans = new ArrayList<>();

        void add(Plan plan, List<Path> paths) {
            plans.add(plan);
            List<Integer> ids = new ArrayList<>();
            for (Path p : paths) {
                ids.add(planOf.size());
                planOf.add(plan);
                pathOf.add(p);
                parent.add(planOf.size() - 1);
                flip.add(false);
            }
            byBlock.put(plan.block, ids);
        }

        private int root(int i) {
            int r = i;
            boolean f = false;
            while (parent.get(r) != r) {
                f ^= flip.get(r);
                r = parent.get(r);
            }
            // compress, keeping each node's direction relative to the root
            int n = i;
            boolean nf = f;
            while (parent.get(n) != n) {
                int next = parent.get(n);
                boolean nextF = nf ^ flip.get(n);
                parent.set(n, r);
                flip.set(n, nf);
                n = next;
                nf = nextF;
            }
            return r;
        }

        /** @return true if entry point i's direction is opposite to its root's */
        private boolean flipToRoot(int i) {
            root(i);
            return parent.get(i) == i ? false : flip.get(i);
        }

        /**
         * Require two entry points to have the same or opposite directions.
         *
         * @return false if that contradicts what is already required
         */
        private boolean join(int a, int b, boolean opposite) {
            int ra = root(a);
            int rb = root(b);
            boolean fa = flipToRoot(a);
            boolean fb = flipToRoot(b);
            if (ra == rb) {
                return (fa ^ fb) == opposite;
            }
            parent.set(rb, ra);
            flip.set(rb, fa ^ fb ^ opposite);
            return true;
        }

        void solve() {
            // the ends of each Block: entry points at opposite ends have opposite directions
            for (Plan plan : plans) {
                List<Integer> ids = byBlock.get(plan.block);
                if (ids.size() > 1 && !joinEnds(plan, ids)) {
                    plan.problem = Problem.ENDS_UNKNOWN;
                }
            }
            // neighbours: entering B from A forward means entering A from B in reverse
            for (Plan plan : plans) {
                for (int i : byBlock.get(plan.block)) {
                    List<Integer> theirs = byBlock.get(pathOf.get(i).getBlock());
                    if (theirs == null) {
                        continue;
                    }
                    for (int j : theirs) {
                        if (j > i && pathOf.get(j).getBlock() == plan.block && !join(i, j, true)) {
                            turnsBack(plan);
                            turnsBack(planOf.get(j));
                        }
                    }
                }
            }
            // choose which way is forward, for each group of connected entry points
            Map<Integer, Double> turn = new HashMap<>();
            Map<Integer, Double> east = new HashMap<>();
            Map<Integer, Double> south = new HashMap<>();
            for (Plan plan : plans) {
                if (!plan.isDirectionsSet()) {
                    continue;
                }
                // taking the entry points with their root's direction as forward:
                // the compass directions trains enter in, and their average turn through the Block
                double turnSum = 0;
                int turns = 0;
                int turnRoot = -1;
                for (int i : byBlock.get(plan.block)) {
                    int r = root(i);
                    double sign = flipToRoot(i) ? -1 : 1;
                    int in = angle(pathOf.get(i).getFromBlockDirection());
                    if (in < 0) {
                        continue;
                    }
                    east.merge(r, sign * Math.sin(Math.toRadians(in)), Double::sum);
                    south.merge(r, -sign * Math.cos(Math.toRadians(in)), Double::sum);
                    if (sign < 0) {
                        continue;
                    }
                    for (int j : byBlock.get(plan.block)) {
                        int out = angle(pathOf.get(j).getToBlockDirection());
                        if (out >= 0 && root(j) == r && flipToRoot(j)) {
                            // into the Block through i, out through j at its other end
                            turnSum += turn(in, out);
                            turns++;
                            turnRoot = r;
                        }
                    }
                }
                if (turns > 0) {
                    turn.merge(turnRoot, turnSum / turns, Double::sum);
                }
            }
            for (Plan plan : plans) {
                for (int k = 0; k < plan.entryPoints.size(); k++) {
                    int i = byBlock.get(plan.block).get(k);
                    int r = root(i);
                    boolean forward = rootIsForward(turn.getOrDefault(r, 0.0), east.getOrDefault(r, 0.0),
                            south.getOrDefault(r, 0.0)) ^ flipToRoot(i);
                    if (forward) {
                        plan.entryPoints.get(k).setTypeForward();
                    } else {
                        plan.entryPoints.get(k).setTypeReverse();
                    }
                }
            }
        }

        private static void turnsBack(Plan plan) {
            if (plan.problem == Problem.NONE) {
                plan.problem = Problem.TURNS_BACK;
            }
        }

        /**
         * @return true if a train entering through the roots is to run forward:
         *         clockwise round a loop, otherwise east, or south
         */
        private static boolean rootIsForward(double turn, double east, double south) {
            if (Math.abs(turn) >= 270) {
                return turn > 0;
            }
            if (Math.abs(east) > 0.01) {
                return east > 0;
            }
            return south >= 0;
        }

        /**
         * Join the entry points at each end of a Block: from the Layout
         * Editor's through paths if the Block has them, otherwise from the
         * compass directions of its Paths.
         *
         * @return false if the ends cannot be told apart
         */
        private boolean joinEnds(Plan plan, List<Integer> ids) {
            LayoutBlock lb = layoutBlock(plan.block);
            if (lb != null && lb.getNumberOfThroughPaths() > 0) {
                boolean ok = true;
                for (int t = 0; t < lb.getNumberOfThroughPaths(); t++) {
                    for (int a : ids) {
                        for (int b : ids) {
                            if (pathOf.get(a).getBlock() == lb.getThroughPathSource(t)
                                    && pathOf.get(b).getBlock() == lb.getThroughPathDestination(t)
                                    && a != b) {
                                ok &= join(a, b, true);
                            }
                        }
                    }
                }
                return ok;
            }
            // compass: two entry points in different directions are at opposite ends, as a
            // curve may turn a long way within one Block; with more, one within 45 degrees of
            // the first is at the same end, as at a junction, one at 135 degrees or more at the
            // other end, and anything else can't be told
            int first = angle(pathOf.get(ids.get(0)).getFromBlockDirection());
            if (first < 0) {
                return false;
            }
            if (ids.size() == 2) {
                int second = angle(pathOf.get(ids.get(1)).getFromBlockDirection());
                if (second < 0) {
                    return false;
                }
                join(ids.get(0), ids.get(1), first != second);
                return true;
            }
            for (int k = 1; k < ids.size(); k++) {
                int a = angle(pathOf.get(ids.get(k)).getFromBlockDirection());
                if (a < 0) {
                    return false;
                }
                int d = Math.abs(turn(first, a));
                if (d <= 45) {
                    join(ids.get(0), ids.get(k), false);
                } else if (d >= 135) {
                    join(ids.get(0), ids.get(k), true);
                } else {
                    return false;
                }
            }
            return true;
        }
    }

    @CheckForNull
    private static LayoutBlock layoutBlock(Block b) {
        LayoutBlockManager lbm = InstanceManager.getNullableDefault(LayoutBlockManager.class);
        return lbm == null ? null : lbm.getLayoutBlock(b);
    }

    /**
     * The compass bearing of a direction, clockwise from north.
     *
     * @param dir a direction such as {@link Path#NORTH_EAST}
     * @return the bearing in degrees, or -1 if dir is not one of the eight
     *         compass directions
     */
    static int angle(int dir) {
        switch (dir & (Path.NORTH | Path.SOUTH | Path.EAST | Path.WEST)) {
            case Path.NORTH:
                return 0;
            case Path.NORTH_EAST:
                return 45;
            case Path.EAST:
                return 90;
            case Path.SOUTH_EAST:
                return 135;
            case Path.SOUTH:
                return 180;
            case Path.SOUTH_WEST:
                return 225;
            case Path.WEST:
                return 270;
            case Path.NORTH_WEST:
                return 315;
            default:
                return -1;
        }
    }

    /** @return the turn from one bearing to another, -180 to 180, clockwise positive */
    private static int turn(int from, int to) {
        int d = (to - from) % 360;
        if (d > 180) {
            d -= 360;
        } else if (d <= -180) {
            d += 360;
        }
        return d;
    }

    /**
     * Make the Sections planned. Each is named after its Block, or after its
     * Block with " Section" added if a Section of that name already exists.
     *
     * @param plans the plans, as from {@link #plan()}
     * @return the Sections made
     */
    @Nonnull
    public static List<Section> create(@Nonnull List<Plan> plans) {
        SectionManager sm = InstanceManager.getDefault(SectionManager.class);
        List<Section> made = new ArrayList<>();
        for (Plan p : plans) {
            String name = p.block.getDisplayName();
            if (sm.getByUserName(name) != null) {
                name = Bundle.getMessage("SectionsFromBlocksName", name);
            }
            if (sm.getByUserName(name) != null) {
                continue;
            }
            Section s = sm.createNewSection(name);
            s.addBlock(p.block);
            if (p.isDirectionsSet()) {
                for (EntryPoint ep : p.entryPoints) {
                    if (ep.isForwardType()) {
                        s.addToForwardList(ep);
                    } else {
                        s.addToReverseList(ep);
                    }
                }
            }
            switch (p.problem) {
                case ENDS_UNKNOWN:
                    s.setComment(Bundle.getMessage("SectionsFromBlocksComment", p.entryPoints.size()));
                    break;
                case NO_ENTRY_POINTS:
                    s.setComment(Bundle.getMessage("SectionsFromBlocksCommentNone"));
                    break;
                case TURNS_BACK:
                    s.setComment(Bundle.getMessage("SectionsFromBlocksCommentTurnsBack"));
                    break;
                default:
                    break;
            }
            made.add(s);
        }
        return made;
    }

    /**
     * Describe plans as text, one Block a line, as shown before they are made
     * and copied.
     *
     * @param plans the plans
     * @return the text
     */
    @Nonnull
    public static String text(@Nonnull List<Plan> plans) {
        StringBuilder sb = new StringBuilder();
        for (Plan p : plans) {
            String key;
            switch (p.problem) {
                case ENDS_UNKNOWN:
                    key = "SectionsFromBlocksLineManual";
                    break;
                case NO_ENTRY_POINTS:
                    key = "SectionsFromBlocksLineNone";
                    break;
                case TURNS_BACK:
                    key = "SectionsFromBlocksLineTurnsBack";
                    break;
                default:
                    key = "SectionsFromBlocksLineSet";
                    break;
            }
            sb.append(Bundle.getMessage(key, p.block.getDisplayName(), p.entryPoints.size())).append('\n');
        }
        return sb.toString();
    }
}
