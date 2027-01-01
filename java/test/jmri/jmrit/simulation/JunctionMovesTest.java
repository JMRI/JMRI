package jmri.jmrit.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import jmri.Block;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.implementation.AbstractTurnout;
import jmri.jmrit.display.layoutEditor.*;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Which moves are possible at each kind of junction, for each way its Blocks can
 * be set and each state its turnouts can be in, and whether Block paths say the
 * same. What is really possible comes from the simulator, which follows the
 * track as drawn without using the paths.
 * <p>
 * Every move that is possible must be allowed, as ruling out a real one loses a
 * train. Where a turnout's state isn't known, whatever it may be set for is
 * possible; so is every track at a turntable or traverser lined up with none.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class JunctionMovesTest {

    private static final int[] STATES = {Turnout.CLOSED, Turnout.THROWN, NamedBean.UNKNOWN, NamedBean.INCONSISTENT};

    private TrackModels models;
    private LayoutEditor le;
    private LayoutEditor over; // where not null, a second panel, joined to the first by edge connectors
    private String prefix = "";
    private int count;
    private final Map<String, Block> blocks = new LinkedHashMap<>();
    private final List<Turnout> turnouts = new ArrayList<>();
    private final List<String> wrong = new ArrayList<>();

    private void setUpCase() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initLayoutBlockManager();
        models = new TrackModels();
    }

    private void tearDownCase() {
        models.use(TrackSnapshot.empty()).dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

    private void start(int n) {
        setUpCase();
        prefix = "c" + n;
        blocks.clear();
        turnouts.clear();
        le = ThreadingUtil.runOnGUIwithReturn(() -> new LayoutEditor("Panel " + prefix));
    }

    private void end() {
        models.use(TrackSnapshot.empty()).dispose();
        JUnitUtil.dispose(le);
        if (over != null) {
            JUnitUtil.dispose(over);
            over = null;
        }
        tearDownCase();
    }

    private String block(String name) {
        String user = prefix + name;
        if (!blocks.containsKey(name)) {
            LayoutBlock lb = Objects.requireNonNull(
                    InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock(null, user));
            lb.initializeLayoutBlock();
            lb.getBlock().setLength(300f);
            blocks.put(name, lb.getBlock());
        }
        return user;
    }

    private Turnout turnout() {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class)
                .provideTurnout("IT" + prefix + "t" + turnouts.size());
        turnouts.add(t);
        return t;
    }

    private Point2D at() {
        count++;
        return new Point2D.Double(20.0 * count, 20.0 * count);
    }

    private PositionablePoint point(LayoutEditor on, PositionablePoint.PointType type) {
        PositionablePoint p = new PositionablePoint("P" + (++count), type, on);
        on.addLayoutTrack(p, new PositionablePointView(p, at(), on));
        return p;
    }

    private TrackSegment segment(LayoutEditor on, LayoutTrack c1, HitPointType t1, LayoutTrack c2, HitPointType t2,
            String b) {
        TrackSegment s = new TrackSegment("T" + (++count), c1, t1, c2, t2, true, on);
        s.setLayoutBlockByName(block(b));
        on.addLayoutTrack(s, new TrackSegmentView(s, on));
        for (Object[] end : new Object[][]{{c1, t1}, {c2, t2}}) {
            if (end[0] instanceof PositionablePoint) {
                PositionablePoint p = (PositionablePoint) end[0];
                if (p.getConnect1() == null) {
                    p.setConnect1(s);
                } else {
                    p.setConnect2Actual(s);
                }
            } else {
                try {
                    ((LayoutTrack) end[0]).setConnection((HitPointType) end[1], s, HitPointType.TRACK);
                } catch (JmriException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return s;
    }

    // A leg in the Block given, then an anchor or edge connector, then a further Block.
    private TrackSegment leg(LayoutTrack junction, HitPointType at, String legBlock, String outer) {
        if (over != null) {
            // the leg ends at an edge connector, linked to one on another panel that draws the Block beyond
            PositionablePoint here = point(le, PositionablePoint.PointType.EDGE_CONNECTOR);
            PositionablePoint there = point(over, PositionablePoint.PointType.EDGE_CONNECTOR);
            segment(over, there, HitPointType.POS_POINT, point(over, PositionablePoint.PointType.END_BUMPER),
                    HitPointType.POS_POINT, outer);
            TrackSegment track = segment(le, junction, at, here, HitPointType.POS_POINT, legBlock);
            here.setLinkedPoint(there);
            return track;
        }
        PositionablePoint a = point(le, PositionablePoint.PointType.ANCHOR);
        // drawn from either end, turn about
        TrackSegment s = (count & 1) == 0 ? segment(le, junction, at, a, HitPointType.POS_POINT, legBlock)
                : segment(le, a, HitPointType.POS_POINT, junction, at, legBlock);
        segment(le, a, HitPointType.POS_POINT, point(le, PositionablePoint.PointType.END_BUMPER),
                HitPointType.POS_POINT, outer);
        return s;
    }

    private interface Build {
        void build();
    }

    private void single(LayoutTurnout.TurnoutType type, int legs, int second, boolean sense) {
        LayoutTurnout t;
        String b = block("T");
        if (type == LayoutTurnout.TurnoutType.RH_TURNOUT) {
            LayoutRHTurnout r = new LayoutRHTurnout("TO" + prefix, le);
            le.addLayoutTrack(r, new LayoutRHTurnoutView(r, at(), 0, 1, 1, le));
            t = r;
        } else if (type == LayoutTurnout.TurnoutType.LH_TURNOUT) {
            LayoutLHTurnout r = new LayoutLHTurnout("TO" + prefix, le);
            le.addLayoutTrack(r, new LayoutLHTurnoutView(r, at(), 0, 1, 1, le));
            t = r;
        } else {
            LayoutWye r = new LayoutWye("TO" + prefix, le);
            le.addLayoutTrack(r, new LayoutWyeView(r, at(), 0, 1, 1, le));
            t = r;
        }
        t.setTurnout(turnout().getSystemName());
        if (sense) {
            t.setContinuingSense(Turnout.THROWN);
        }
        if (second > 0) {
            t.setSecondTurnout(turnout().getSystemName());
            t.setSecondTurnoutInverted(second > 1);
        }
        t.setLayoutBlockByName(b);
        HitPointType[] h = {HitPointType.TURNOUT_A, HitPointType.TURNOUT_B, HitPointType.TURNOUT_C};
        for (int i = 0; i < 3; i++) {
            leg(t, h[i], (legs >> i & 1) == 0 ? "T" : "Leg" + "ABC".charAt(i), "Out" + "ABC".charAt(i));
        }
    }

    private void xover(LayoutTurnout.TurnoutType type, String corners, boolean ownLegs, int second) {
        LayoutTurnout t;
        if (type == LayoutTurnout.TurnoutType.RH_XOVER) {
            LayoutRHXOver r = new LayoutRHXOver("XO" + prefix, le);
            le.addLayoutTrack(r, new LayoutRHXOverView(r, at(), 0, 1, 1, le));
            t = r;
        } else if (type == LayoutTurnout.TurnoutType.LH_XOVER) {
            LayoutLHXOver r = new LayoutLHXOver("XO" + prefix, le);
            le.addLayoutTrack(r, new LayoutLHXOverView(r, at(), 0, 1, 1, le));
            t = r;
        } else {
            LayoutDoubleXOver r = new LayoutDoubleXOver("XO" + prefix, le);
            le.addLayoutTrack(r, new LayoutDoubleXOverView(r, at(), 0, 1, 1, le));
            t = r;
        }
        t.setTurnout(turnout().getSystemName());
        if (second > 0) {
            t.setSecondTurnout(turnout().getSystemName());
            t.setSecondTurnoutInverted(second > 1);
        }
        t.setLayoutBlockByName(block("X" + corners.charAt(0)));
        t.setLayoutBlockBByName(block("X" + corners.charAt(1)));
        t.setLayoutBlockCByName(block("X" + corners.charAt(2)));
        t.setLayoutBlockDByName(block("X" + corners.charAt(3)));
        HitPointType[] h = {HitPointType.TURNOUT_A, HitPointType.TURNOUT_B, HitPointType.TURNOUT_C,
            HitPointType.TURNOUT_D};
        for (int i = 0; i < 4; i++) {
            leg(t, h[i], ownLegs ? "Leg" + "ABCD".charAt(i) : "X" + corners.charAt(i), "Out" + "ABCD".charAt(i));
        }
    }

    private void slip(boolean both, int legs) {
        LayoutSlip s;
        if (both) {
            LayoutDoubleSlip d = new LayoutDoubleSlip("SL" + prefix, le);
            le.addLayoutTrack(d, new LayoutDoubleSlipView(d, at(), 0, le));
            s = d;
        } else {
            LayoutSingleSlip d = new LayoutSingleSlip("SL" + prefix, le);
            le.addLayoutTrack(d, new LayoutSingleSlipView(d, at(), 0, le));
            s = d;
        }
        s.setTurnout(turnout().getSystemName());
        s.setTurnoutB(turnout().getSystemName());
        s.setLayoutBlockByName(block("S"));
        HitPointType[] h = {HitPointType.SLIP_A, HitPointType.SLIP_B, HitPointType.SLIP_C, HitPointType.SLIP_D};
        for (int i = 0; i < 4; i++) {
            leg(s, h[i], (legs >> i & 1) == 0 ? "S" : "Leg" + "ABCD".charAt(i), "Out" + "ABCD".charAt(i));
        }
    }

    private void crossing(boolean one, int legs) {
        LevelXing x = new LevelXing("LX" + prefix, le);
        String[] own = {"AC", one ? "AC" : "BD", "AC", one ? "AC" : "BD"};
        block(own[0]);
        block(own[1]);
        LayoutBlock ac = le.provideLayoutBlock(block(own[0]));
        LayoutBlock bd = le.provideLayoutBlock(block(own[1]));
        x.setLayoutBlockAC(ac);
        x.setLayoutBlockBD(bd);
        ac.incrementUse();
        bd.incrementUse();
        le.addLayoutTrack(x, new LevelXingView(x, at(), le));
        HitPointType[] h = {HitPointType.LEVEL_XING_A, HitPointType.LEVEL_XING_B, HitPointType.LEVEL_XING_C,
            HitPointType.LEVEL_XING_D};
        for (int i = 0; i < 4; i++) {
            leg(x, h[i], (legs >> i & 1) == 0 ? own[i] : "Leg" + "ABCD".charAt(i), "Out" + "ABCD".charAt(i));
        }
    }

    private void turntable(int legs, boolean controlled) {
        LayoutTurntable tt = new LayoutTurntable("TT" + prefix, le);
        tt.setLayoutBlockByName(block("D"));
        le.addLayoutTrack(tt, new LayoutTurntableView(tt, at(), le));
        double[] angles = {0, 180, 90};
        for (double a : angles) {
            tt.addRay(a);
        }
        tt.setTurnoutControlled(controlled);
        for (int i = 0; i < 3; i++) {
            if (controlled) {
                tt.setRayTurnout(i, turnout().getSystemName(), Turnout.THROWN);
            }
            HitPointType h = HitPointType.values()[HitPointType.TURNTABLE_RAY_0.ordinal() + i];
            deckLeg(tt, h, (legs >> i & 1) == 0 ? "D" : "Leg" + "ABC".charAt(i), "Out" + "ABC".charAt(i), i);
        }
    }

    private void deckLeg(LayoutTrack deck, HitPointType h, String legBlock, String outer, int i) {
        PositionablePoint a = point(le, PositionablePoint.PointType.ANCHOR);
        TrackSegment s = new TrackSegment("T" + (++count), a, HitPointType.POS_POINT, deck, h, true, le);
        s.setLayoutBlockByName(block(legBlock));
        le.addLayoutTrack(s, new TrackSegmentView(s, le));
        a.setConnect1(s);
        if (deck instanceof LayoutTurntable) {
            ((LayoutTurntable) deck).setRayConnect(s, i);
        } else {
            ((LayoutTraverser) deck).setSlotConnect(s, i);
        }
        segment(le, a, HitPointType.POS_POINT, point(le, PositionablePoint.PointType.END_BUMPER),
                HitPointType.POS_POINT, outer);
    }

    private void traverser(int legs, boolean controlled) {
        LayoutTraverser tv = new LayoutTraverser("TV" + prefix, le);
        tv.setLayoutBlockByName(block("D"));
        le.addLayoutTrack(tv, new LayoutTraverserView(tv, at(), le));
        tv.addSlotPair();
        tv.addSlotPair();
        tv.setTurnoutControlled(controlled);
        if (controlled) {
            tv.setSlotTurnout(0, turnout().getSystemName(), Turnout.THROWN);
            tv.setSlotTurnout(2, turnout().getSystemName(), Turnout.THROWN);
        }
        for (int i = 0; i < 4; i++) {
            HitPointType h = HitPointType.values()[HitPointType.TRAVERSER_SLOT_0.ordinal() + i];
            deckLeg(tv, h, (legs >> i & 1) == 0 ? "D" : "Leg" + "ABCD".charAt(i), "Out" + "ABCD".charAt(i), i);
        }
    }

    private void set(int[] states) {
        for (int i = 0; i < states.length; i++) {
            AbstractTurnout t = (AbstractTurnout) turnouts.get(i);
            int s = states[i];
            ThreadingUtil.runOnLayout(() -> t.newKnownState(s));
        }
    }

    private String name(Block b) {
        for (Map.Entry<String, Block> e : blocks.entrySet()) {
            if (e.getValue() == b) {
                return e.getKey();
            }
        }
        return "?";
    }

    private static boolean known(int[] c) {
        return Arrays.stream(c).allMatch(s -> s == Turnout.CLOSED || s == Turnout.THROWN);
    }

    /**
     * What can really be done as the turnouts are set, by the simulator's walk of the drawing: "X>Y" from one Block
     * to the next, "X>Y>Z" through one to another, and "~X>Y>Z" as far as the turnouts in Y go.
     */
    private Set<String> real() {
        Set<String> r = new TreeSet<>();
        for (Block x : blocks.values()) {
            for (Block y : blocks.values()) {
                if (x == y) {
                    continue;
                }
                for (LayoutEntry e : LayoutEntry.entriesInto(models, y, x)) {
                    Passage in = e.follow();
                    TrackEntry out = in.next;
                    if (out != null && in.stop != Passage.Stop.BLOCKED && out.getBlock() != x) {
                        r.add("~" + name(x) + ">" + name(y) + ">" + name(out.getBlock()));
                    }
                    TrackEntry back = e.reverse();
                    if (back == null || back.follow().stop == Passage.Stop.BLOCKED) {
                        continue;
                    }
                    Passage p = e.follow();
                    if (p.stop == Passage.Stop.BLOCKED) {
                        continue;
                    }
                    r.add(name(x) + ">" + name(y));
                    TrackEntry on = p.next;
                    if (on != null && on.getBlock() != x && on.follow().stop != Passage.Stop.BLOCKED) {
                        r.add(name(x) + ">" + name(y) + ">" + name(on.getBlock()));
                    }
                }
            }
        }
        return r;
    }

    private static boolean joined(Block x, Block y, int[] c) {
        return x.isJoinedBySetPath(y)
                || !known(c) && x.getPaths().stream().anyMatch(p -> p.getBlock() == y && x.mayPathBeSet(p));
    }

    private Set<String> jmri(int[] c) {
        Set<String> r = new TreeSet<>();
        for (Block x : blocks.values()) {
            for (Block y : blocks.values()) {
                if (x != y && joined(x, y, c)) {
                    r.add(name(x) + ">" + name(y));
                    for (Block z : blocks.values()) {
                        if (z != x && z != y && joined(y, z, c) && y.isWayThrough(x, z)) {
                            r.add(name(x) + ">" + name(y) + ">" + name(z));
                        }
                    }
                }
            }
        }
        return r;
    }

    private List<int[]> combos(int[] states) {
        List<int[]> r = new ArrayList<>();
        int n = turnouts.size();
        int total = (int) Math.pow(states.length, n);
        for (int i = 0; i < total; i++) {
            int[] c = new int[n];
            int k = i;
            for (int j = 0; j < n; j++) {
                c[j] = states[k % states.length];
                k /= states.length;
            }
            r.add(c);
        }
        return r;
    }

    private void check(String what, String example, Set<String> diff) {
        if (!diff.isEmpty()) {
            wrong.add(what + " at " + example + ": " + diff);
        }
    }

    private static Set<String> minus(Set<String> a, Set<String> b, boolean through) {
        Set<String> r = new TreeSet<>(a);
        r.removeAll(b);
        r.removeIf(s -> s.startsWith("~"));
        r.removeIf(s -> (s.indexOf('>') != s.lastIndexOf('>')) != through);
        return r;
    }

    private void run(String kind, String arrangement, Build b, int second) {
        count = 0;
        start(1);
        ThreadingUtil.runOnGUI(b::build);
        ThreadingUtil.runOnGUI(InstanceManager.getDefault(LayoutBlockManager.class)::initializeLayoutBlockPaths);
        set(new int[turnouts.size()]);
        models.use(TrackSnapshot.take(List.of(), List.of(), models.bridgeEnds())).dispose();
        Map<String, Set<String>> byState = new LinkedHashMap<>();
        for (int[] c : combos(new int[]{Turnout.CLOSED, Turnout.THROWN})) {
            set(c);
            byState.put(Arrays.toString(c), real());
        }
        Set<String> anySetting = new TreeSet<>();
        byState.values().forEach(anySetting::addAll);
        for (int[] c : combos(STATES)) {
            set(c);
            for (int i = 0; i < c.length; i++) {
                c[i] = turnouts.get(i).getKnownState(); // JMRI may have moved one of a pair with the other
            }
            Set<String> r = new TreeSet<>();
            for (int[] k : combos(new int[]{Turnout.CLOSED, Turnout.THROWN})) {
                boolean fits = true;
                if (kind.startsWith("Tur") && kind.contains("table") || kind.startsWith("Trav")) {
                    // lined up with a track whose turnout is thrown; with none, turning or not known: with any
                    long thrown = Arrays.stream(k).filter(x -> x == Turnout.THROWN).count();
                    int which = 0;
                    while (which < k.length && k[which] != Turnout.THROWN) {
                        which++;
                    }
                    fits = k.length == 0 || thrown == 1
                            && (c[which] == Turnout.THROWN || Arrays.stream(c).noneMatch(x -> x == Turnout.THROWN));
                } else if (second > 0) {
                    // JMRI sets the second with the first, which says how it lies
                    fits = (c[0] == k[0] || (c[0] != Turnout.CLOSED && c[0] != Turnout.THROWN))
                            && (k[0] == k[1]) == (second == 1);
                } else {
                    for (int i = 0; i < c.length; i++) {
                        fits &= c[i] == k[i] || (c[i] != Turnout.CLOSED && c[i] != Turnout.THROWN);
                    }
                }
                if (fits) {
                    r.addAll(byState.get(Arrays.toString(k)));
                }
            }
            Set<String> j = jmri(c);
            boolean turntable = kind.startsWith("Turntable");
            if (kind.contains("not controlled")) {
                r.addAll(j); // nothing says where the bridge is
            } else if (blocks.containsKey("D")) {
                // where the deck's Block holds the track up to it, a train can stand there and go back
                j.stream().filter(s -> s.indexOf('>') == s.lastIndexOf('>') && s.contains("Out") && s.contains("D"))
                        .filter(s -> !s.contains("Leg")).forEach(r::add);
                if (blocks.keySet().stream().filter(n -> n.startsWith("Leg")).count() < (turntable ? 3 : 4)) {
                    // the simulator doesn't run over a deck that shares its Block, so by rule: a track is lined up
                    // when its turnout is thrown, or that of the track opposite; any may be while none is
                    boolean none = Arrays.stream(c).noneMatch(x -> x == Turnout.THROWN);
                    for (int i = 0; i < (turntable ? 3 : 4); i++) {
                        String leg = "Leg" + "ABCD".charAt(i);
                        boolean lined = turntable ? c[i] == Turnout.THROWN || i < 2 && c[1 - i] == Turnout.THROWN
                                : c[i / 2] == Turnout.THROWN;
                        if (blocks.containsKey(leg) && (none || lined)) {
                            r.add("D>" + leg);
                            r.add(leg + ">D");
                        }
                    }
                }
                // a train may be turned while it is on the deck, so it can leave by any track lined up later
                j.stream().filter(s -> s.indexOf('>') != s.lastIndexOf('>')).forEach(r::add);
                r.removeIf(s -> s.indexOf('>') != s.lastIndexOf('>') && !j.contains(s));
            }
            StringBuilder s = new StringBuilder();
            for (int x : c) {
                s.append(x == Turnout.CLOSED ? 'C' : x == Turnout.THROWN ? 'T' : x == NamedBean.UNKNOWN ? '?' : '!');
            }
            String example = kind + " " + arrangement + " " + s;
            check("a real move ruled out", example, minus(r, j, false));
            check("an impossible move allowed", example, minus(j, r, false));
            check("a real way through ruled out", example, minus(r, j, true));
            // a way through is one for some setting: a train may be past turnouts moved since
            check("an impossible way through allowed", example, minus(minus(j, r, true), anySetting, true));
        }
        if (second == 0 && (!blocks.containsKey("D")
                || blocks.keySet().stream().filter(n -> n.startsWith("Leg")).count() >= turnouts.size())) {
            dispatcher(kind, arrangement, byState);
        }
        end();
    }

    // the turnouts Dispatcher sets for each way through that is real for some setting: do they make it
    private void dispatcher(String kind, String arrangement, Map<String, Set<String>> byState) {
        Set<String> all = new TreeSet<>();
        byState.values().forEach(all::addAll);
        Set<String> notMade = new TreeSet<>();
        for (String way : all) {
            if (!way.startsWith("~")) {
                continue;
            }
            String[] w = way.substring(1).split(">");
            set(combos(new int[]{Turnout.CLOSED}).get(0));
            List<LayoutTrackExpectedState<LayoutTurnout>> l = ThreadingUtil.runOnGUIwithReturn(() -> le
                    .getConnectivityUtil().getTurnoutList(blocks.get(w[1]), blocks.get(w[0]), blocks.get(w[2]), true));
            int[] made = new int[turnouts.size()];
            int[] other = new int[turnouts.size()];
            Arrays.fill(made, Turnout.CLOSED);
            Arrays.fill(other, Turnout.THROWN);
            boolean bad = false;
            for (int[] c : new int[][]{made, other}) {
                for (LayoutTrackExpectedState<LayoutTurnout> x : l) {
                    LayoutTurnout lt = x.getObject();
                    if (lt instanceof LayoutSlip) {
                        c[0] = ((LayoutSlip) lt).getTurnoutState(x.getExpectedState());
                        c[1] = ((LayoutSlip) lt).getTurnoutBState(x.getExpectedState());
                    } else {
                        c[turnouts.indexOf(lt.getTurnout())] = x.getExpectedState();
                    }
                }
            }
            // a turnout it doesn't name must not matter; at a deck, throwing one closes the others
            boolean deck = kind.startsWith("Tur") && kind.contains("table") || kind.startsWith("Trav");
            bad = !byState.get(Arrays.toString(made)).contains(way)
                    || !deck && !byState.get(Arrays.toString(other)).contains(way);
            if (bad) {
                StringBuilder told = new StringBuilder();
                l.forEach(x -> told.append(x.getObject().getName()).append('=').append(x.getExpectedState()).append(' '));
                notMade.add(way + " told " + told);
            }
        }
        check("Dispatcher's turnouts don't make the way", kind + " " + arrangement, notMade);
    }

    private static List<String> partitions() {
        List<String> r = new ArrayList<>();
        for (char b = 'A'; b <= 'B'; b++) {
            for (char c = 'A'; c <= 'C'; c++) {
                for (char d = 'A'; d <= 'D'; d++) {
                    String s = "A" + b + c + d;
                    char top = 'A';
                    boolean ok = true;
                    for (char x : s.toCharArray()) {
                        ok &= x <= top + 1;
                        top = (char) Math.max(top, x);
                    }
                    if (ok) {
                        r.add(s);
                    }
                }
            }
        }
        return r;
    }

    @Test
    public void testTurnouts() {
        for (LayoutTurnout.TurnoutType t : new LayoutTurnout.TurnoutType[]{LayoutTurnout.TurnoutType.RH_TURNOUT,
            LayoutTurnout.TurnoutType.LH_TURNOUT, LayoutTurnout.TurnoutType.WYE_TURNOUT}) {
            for (int legs = 0; legs < 8; legs++) {
                int l = legs;
                run(t.name(), "legs" + l, () -> single(t, l, 0, false), 0);
                run(t.name() + " sense thrown", "legs" + l, () -> single(t, l, 0, true), 0);
                if (legs == 0 || legs == 7) {
                    run(t.name() + " second", "legs" + l, () -> single(t, l, 1, false), 1);
                    run(t.name() + " second inverted", "legs" + l, () -> single(t, l, 2, false), 2);
                }
            }
        }
    }

    @Test
    public void testAcrossEdgeConnectors() {
        for (int legs : new int[]{0, 5, 7}) {
            run("RH_TURNOUT edge connectors", "legs" + legs, () -> {
                over = new LayoutEditor("Beyond " + prefix);
                single(LayoutTurnout.TurnoutType.RH_TURNOUT, legs, 0, false);
            }, 0);
        }
        run("DOUBLE_XOVER edge connectors", "AABB", () -> {
            over = new LayoutEditor("Beyond " + prefix);
            xover(LayoutTurnout.TurnoutType.DOUBLE_XOVER, "AABB", false, 0);
        }, 0);
    }

    private void xovers(String which) {
        for (LayoutTurnout.TurnoutType t : new LayoutTurnout.TurnoutType[]{LayoutTurnout.TurnoutType.RH_XOVER,
            LayoutTurnout.TurnoutType.LH_XOVER, LayoutTurnout.TurnoutType.DOUBLE_XOVER}) {
            if (!t.name().startsWith(which)) {
                continue;
            }
            for (String p : partitions()) {
                for (boolean own : new boolean[]{false, true}) {
                    run(t.name(), p + (own ? "+legs" : ""), () -> xover(t, p, own, 0), 0);
                    if (!own && ("AABB".equals(p) || "AAAA".equals(p))) {
                        run(t.name() + " second", p, () -> xover(t, p, own, 1), 1);
                        run(t.name() + " second inverted", p, () -> xover(t, p, own, 2), 2);
                    }
                }
            }
        }
    }

    @Test
    public void testRightCrossovers() {
        xovers("RH");
    }

    @Test
    public void testLeftCrossovers() {
        xovers("LH");
    }

    @Test
    public void testDoubleCrossovers() {
        xovers("DOUBLE");
    }

    @Test
    public void testOthers() {
        for (int legs : new int[]{0, 1, 2, 5, 6, 7, 11, 12, 15}) {
            int l = legs;
            run("SINGLE_SLIP", "legs" + l, () -> slip(false, l), 0);
            run("DOUBLE_SLIP", "legs" + l, () -> slip(true, l), 0);
            run("Level crossing two Blocks", "legs" + l, () -> crossing(false, l), 0);
            run("Level crossing one Block", "legs" + l, () -> crossing(true, l), 0);
            run("Traverser", "legs" + l, () -> traverser(l, true), 0);
            run("Traverser not controlled", "legs" + l, () -> traverser(l, false), 3);
        }
        for (int legs = 0; legs < 8; legs++) {
            int l = legs;
            run("Turntable", "legs" + l, () -> turntable(l, true), 0);
            run("Turntable not controlled", "legs" + l, () -> turntable(l, false), 3);
        }
    }

    private void draw(Build b) {
        count = 0;
        start(1);
        ThreadingUtil.runOnGUI(b::build);
        ThreadingUtil.runOnGUI(InstanceManager.getDefault(LayoutBlockManager.class)::initializeLayoutBlockPaths);
    }

    /** A train can turn back at a turnout and go from one leg to the other, but not from one road of a crossing. */
    @Test
    public void testTurningBack() {
        for (int legs : new int[]{0, 7}) {
            draw(() -> single(LayoutTurnout.TurnoutType.RH_TURNOUT, legs, 0, false));
            Block t = blocks.get("T");
            Block x = blocks.get(legs == 0 ? "OutB" : "LegB");
            Block y = blocks.get(legs == 0 ? "OutC" : "LegC");
            assertFalse(t.isWayThrough(x, y), "not straight on, legs " + legs);
            assertTrue(t.isTrackJoined(x, y), "by turning back, legs " + legs);
            end();
        }
        draw(() -> crossing(true, 0));
        assertFalse(blocks.get("AC").isTrackJoined(blocks.get("OutA"), blocks.get("OutB")), "the other road");
        assertTrue(blocks.get("AC").isTrackJoined(blocks.get("OutA"), blocks.get("OutC")), "its own road");
        end();
    }

    /** Nothing says where track with no Block leads, so it isn't taken to end the way. */
    @Test
    public void testTrackWithNoBlock() {
        draw(() -> {
            PositionablePoint last = point(le, PositionablePoint.PointType.END_BUMPER);
            for (String b : new String[]{"X", "B", "None", "B", "Z"}) {
                PositionablePoint next = point(le, "Z".equals(b) ? PositionablePoint.PointType.END_BUMPER
                        : PositionablePoint.PointType.ANCHOR);
                TrackSegment s = segment(le, last, HitPointType.POS_POINT, next, HitPointType.POS_POINT, b);
                if ("None".equals(b)) {
                    s.setLayoutBlock(null);
                }
                last = next;
            }
        });
        assertTrue(blocks.get("B").isWayThrough(blocks.get("X"), blocks.get("Z")));
        end();
    }

    /** A track with no turnout of its own: the bridge may be turned to it by hand, with another's left thrown. */
    @Test
    public void testTurntableTrackWithNoTurnout() {
        draw(() -> {
            turntable(0, true);
            le.getLayoutTracks().stream().filter(LayoutTurntable.class::isInstance)
                    .forEach(t -> ((LayoutTurntable) t).setRayTurnout(2, null, Turnout.THROWN));
        });
        set(new int[]{Turnout.THROWN, Turnout.CLOSED, Turnout.CLOSED});
        Block d = blocks.get("D");
        assertTrue(isSet(d, "OutA"), "lined up");
        assertTrue(isSet(d, "OutB"), "opposite it");
        assertTrue(isSet(d, "OutC"), "may be lined up, for all that can be told");
        end();
    }

    private boolean isSet(Block d, String to) {
        return d.getPaths().stream().anyMatch(p -> p.getBlock() == blocks.get(to) && d.isPathSet(p));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp(); // and again for each case
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
        assertEquals("", String.join("\n", wrong));
    }
}
