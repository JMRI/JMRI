package jmri.jmrit.trainrecord;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements.Measurement;

/**
 * How late each Block's detector reports a train arriving, worked out from
 * what train tracking has measured.
 * <p>
 * Each way through a Block whose crossings have been fitted against a speed
 * profile (see {@link Measurement#getDetectorOffset()}) says how much later
 * the detector of the Block left for reports than the detector of the Block
 * crossed: a difference between two detectors' delays, never either delay
 * on its own. Only as much of it is used as its crossings are sure of (see
 * {@link Measurement#getSureDetectorOffset()}): detectors are taken to be
 * alike until they are shown not to be. Joined up along the routes
 * measured, these differences give every detector's delay relative to the
 * others it is joined to: a group. Where a group has more ways through than
 * it needs, the differences are reconciled by least squares, and what is
 * left over is the group's {@link Group#getResidual() residual}.
 * <p>
 * A group's delays become known outright only from an anchor: one
 * detector's own delay, found some other way (an entered figure, or a
 * source with its own timing such as a RailCom read). Without one, the
 * detector in the group that reports earliest is taken as 0. Since no
 * detector reports before the train arrives, each delay given that way is
 * the least it can be: a lower bound, as far as the differences measured
 * are right.
 * <p>
 * A snapshot: it doesn't change as more is measured.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public final class DetectorDelays {

    /**
     * The largest residual, in seconds, at which a group's differences are
     * taken to agree. Detectors' delays vary from one report to the next
     * (a module's scan, the bus, the interface) by tens of milliseconds;
     * twice that is allowed before the measured figures are taken to
     * disagree, such as where a Block's length or a profile is wrong.
     */
    public static final double CONSISTENT_RESIDUAL_SECONDS = 0.1;

    private final Map<Block, Group> groups = new LinkedHashMap<>();
    private final Map<Block, Double> delays = new LinkedHashMap<>();
    private final List<Group> groupList = new ArrayList<>();

    /**
     * Work out the delays.
     *
     * @param measurements the ways through Blocks measured; only fitted ones
     *                     are used
     * @param anchors      detectors whose own delay is known, in seconds
     */
    DetectorDelays(@Nonnull List<Measurement> measurements, @Nonnull Map<Block, Double> anchors) {
        List<Edge> edges = new ArrayList<>();
        Map<Block, List<Edge>> byBlock = new LinkedHashMap<>();
        for (Measurement m : measurements) {
            double offset = m.getSureDetectorOffset();
            if (!m.isFitted() || !Double.isFinite(offset) || m.getBlock() == m.getTo()) {
                continue;
            }
            Edge e = new Edge(m.getBlock(), m.getTo(), offset, m.getCompared());
            edges.add(e);
            byBlock.computeIfAbsent(e.near, k -> new ArrayList<>()).add(e);
            byBlock.computeIfAbsent(e.far, k -> new ArrayList<>()).add(e);
        }
        for (Block b : anchors.keySet()) {
            byBlock.computeIfAbsent(b, k -> new ArrayList<>());
        }
        Set<Block> seen = new LinkedHashSet<>();
        for (Block start : byBlock.keySet()) {
            if (seen.add(start)) {
                Set<Block> members = new LinkedHashSet<>();
                Deque<Block> todo = new ArrayDeque<>();
                todo.add(start);
                members.add(start);
                while (!todo.isEmpty()) {
                    for (Edge e : byBlock.get(todo.remove())) {
                        for (Block b : new Block[]{e.near, e.far}) {
                            if (members.add(b)) {
                                seen.add(b);
                                todo.add(b);
                            }
                        }
                    }
                }
                List<Edge> own = new ArrayList<>();
                for (Edge e : edges) {
                    if (members.contains(e.near)) {
                        own.add(e);
                    }
                }
                solve(new ArrayList<>(members), own, anchors);
            }
        }
    }

    /**
     * Least squares over one group: each way through weighted by how many
     * crossings it was fitted from. Anchored detectors are held at their
     * figure; with no anchor, the first detector is held at 0 and the whole
     * group is then moved so the earliest is 0.
     */
    private void solve(List<Block> members, List<Edge> edges, Map<Block, Double> anchors) {
        int n = members.size();
        Map<Block, Integer> index = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            index.put(members.get(i), i);
        }
        boolean[] fixed = new boolean[n];
        double[] value = new double[n];
        List<Block> anchored = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Double a = anchors.get(members.get(i));
            if (a != null) {
                fixed[i] = true;
                value[i] = a;
                anchored.add(members.get(i));
            }
        }
        if (anchored.isEmpty()) {
            fixed[0] = true;
        }
        // normal equations: L x = r, with L the weighted Laplacian, over the free detectors
        double[][] l = new double[n][n];
        double[] r = new double[n];
        for (Edge e : edges) {
            int i = index.get(e.near);
            int j = index.get(e.far);
            double w = e.weight;
            l[i][i] += w;
            l[j][j] += w;
            l[i][j] -= w;
            l[j][i] -= w;
            r[j] += w * e.offset; // x_far - x_near = offset
            r[i] -= w * e.offset;
        }
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (!fixed[i]) {
                free.add(i);
            }
        }
        int f = free.size();
        double[][] a = new double[f][f + 1];
        for (int p = 0; p < f; p++) {
            int i = free.get(p);
            double rhs = r[i];
            for (int j = 0; j < n; j++) {
                if (fixed[j]) {
                    rhs -= l[i][j] * value[j];
                }
            }
            for (int q = 0; q < f; q++) {
                a[p][q] = l[i][free.get(q)];
            }
            a[p][f] = rhs;
        }
        double[] x = gauss(a);
        for (int p = 0; p < f; p++) {
            value[free.get(p)] = x[p];
        }
        if (anchored.isEmpty()) {
            double least = Double.MAX_VALUE;
            for (double v : value) {
                least = Math.min(least, v);
            }
            for (int i = 0; i < n; i++) {
                value[i] -= least;
            }
        }
        double squares = 0;
        double weights = 0;
        for (Edge e : edges) {
            double miss = value[index.get(e.far)] - value[index.get(e.near)] - e.offset;
            squares += e.weight * miss * miss;
            weights += e.weight;
        }
        // the residual is only defined where there are more ways through than the group needs
        // (each anchor, or the one detector held at 0, is a constraint too)
        int spare = edges.size() + Math.max(anchored.size(), 1) - n;
        double residual = spare > 0 && weights > 0 ? Math.sqrt(squares / weights) : 0;
        Group g = new Group(members, anchored, edges.size(), residual);
        groupList.add(g);
        for (int i = 0; i < n; i++) {
            groups.put(members.get(i), g);
            delays.put(members.get(i), value[i]);
        }
    }

    /** Gaussian elimination with partial pivoting; the matrix holds the right-hand side as its last column. */
    private static double[] gauss(double[][] a) {
        int n = a.length;
        for (int c = 0; c < n; c++) {
            int pivot = c;
            for (int row = c + 1; row < n; row++) {
                if (Math.abs(a[row][c]) > Math.abs(a[pivot][c])) {
                    pivot = row;
                }
            }
            double[] t = a[c];
            a[c] = a[pivot];
            a[pivot] = t;
            for (int row = c + 1; row < n; row++) {
                double k = a[row][c] / a[c][c];
                for (int col = c; col <= n; col++) {
                    a[row][col] -= k * a[c][col];
                }
            }
        }
        double[] x = new double[n];
        for (int row = n - 1; row >= 0; row--) {
            double s = a[row][n];
            for (int col = row + 1; col < n; col++) {
                s -= a[row][col] * x[col];
            }
            x[row] = s / a[row][row];
        }
        return x;
    }

    /**
     * @param block a Block
     * @return its detector's delay in reporting a train arriving, in
     *         seconds: its own delay where its group has an anchor, otherwise
     *         a lower bound on it; null if nothing joins it to another
     *         detector or an anchor
     */
    @CheckForNull
    public Double getDelay(@Nonnull Block block) {
        return delays.get(block);
    }

    /**
     * How late a detector reports a train arriving, where the figure can be
     * used: its own delay where that has been given, or one worked out from
     * ways through that agree (see {@link Group#isConsistent()}).
     *
     * @param block a Block
     * @return the delay in seconds, 0 or more, since no detector reports a
     *         train before it arrives; null if it isn't known, or the ways
     *         through it would be worked out from disagree
     * @since 5.19.4
     */
    @CheckForNull
    public Double getUsableDelay(@Nonnull Block block) {
        Group g = groups.get(block);
        if (g == null || !(g.isConsistent() || g.getAnchors().contains(block))) {
            return null;
        }
        return Math.max(0, delays.get(block));
    }

    /**
     * @param block a Block
     * @return true if its delay is its own, from an anchor in its group;
     *         false if it is a lower bound, or not known
     */
    public boolean isKnownOutright(@Nonnull Block block) {
        Group g = groups.get(block);
        return g != null && g.isAnchored();
    }

    /**
     * How much later one detector reports a train arriving than another,
     * where both are in one group. This is known with or without an
     * anchor, so it is what may be used to put two events in order.
     *
     * @param later   the detector taken to report later
     * @param earlier the other
     * @return the difference in seconds, or null if they aren't in one group
     */
    @CheckForNull
    public Double getDifference(@Nonnull Block later, @Nonnull Block earlier) {
        Group g = groups.get(later);
        if (g == null || g != groups.get(earlier)) {
            return null;
        }
        return delays.get(later) - delays.get(earlier);
    }

    /**
     * @param block a Block
     * @return its group, or null if it is in none
     */
    @CheckForNull
    public Group getGroup(@Nonnull Block block) {
        return groups.get(block);
    }

    /**
     * @return every group, in the order its first detector was met
     */
    @Nonnull
    public List<Group> getGroups() {
        return Collections.unmodifiableList(groupList);
    }

    /**
     * Detectors joined by ways through measured between them.
     */
    public static final class Group {

        private final List<Block> blocks;
        private final List<Block> anchors;
        private final int waysThrough;
        private final double residual;

        Group(List<Block> blocks, List<Block> anchors, int waysThrough, double residual) {
            this.blocks = Collections.unmodifiableList(new ArrayList<>(blocks));
            this.anchors = Collections.unmodifiableList(new ArrayList<>(anchors));
            this.waysThrough = waysThrough;
            this.residual = residual;
        }

        /**
         * @return its Blocks
         */
        @Nonnull
        public List<Block> getBlocks() {
            return blocks;
        }

        /**
         * @return its Blocks whose delay is known some other way
         */
        @Nonnull
        public List<Block> getAnchors() {
            return anchors;
        }

        /**
         * @return true if it has an anchor, so its delays are its detectors'
         *         own
         */
        public boolean isAnchored() {
            return !anchors.isEmpty();
        }

        /**
         * @return how many ways through join it
         */
        public int getWaysThrough() {
            return waysThrough;
        }

        /**
         * How far the measured differences disagree with the delays worked
         * out from them: the weighted root mean square, in seconds. It is 0
         * where there are no more ways through than needed to join the
         * group, since then nothing can disagree.
         *
         * @return the residual in seconds
         */
        public double getResidual() {
            return residual;
        }

        /**
         * Whether its figures may be used (principle 5: learned figures
         * only once consistent): the differences agree within
         * {@link #CONSISTENT_RESIDUAL_SECONDS}, and, with two or more
         * anchors, the anchors agree with the differences between them.
         *
         * @return true if consistent
         */
        public boolean isConsistent() {
            return residual <= CONSISTENT_RESIDUAL_SECONDS;
        }
    }

    private static final class Edge {

        private final Block near;
        private final Block far;
        private final double offset;
        private final double weight;

        Edge(Block near, Block far, double offset, int crossings) {
            this.near = Objects.requireNonNull(near);
            this.far = Objects.requireNonNull(far);
            this.offset = offset;
            this.weight = crossings;
        }
    }
}
