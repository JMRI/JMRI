package jmri.jmrit.display.layoutEditor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Turnout;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.trainrecord.SetUpCheck;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;

import org.openide.util.lookup.ServiceProvider;

/**
 * A check of level crossings on Layout Editor panels, for train tracking: a
 * crossing whose two routes are in one Block, where that Block runs on from
 * the crossing's arms to other track: a turnout, slip, turntable,
 * traverser, another crossing or the end of the track. A train on the crossing then can't be told
 * from one on that other track. The crossing wants a short Block of its own,
 * ending at the track beyond each of its four arms.
 * <p>
 * Not reported:
 * <ul>
 * <li>a crossing whose two routes are in different Blocks: with a dead-frog
 * diamond each route can be detected on its own;</li>
 * <li>a crossing in a Block of its own, whose arms reach the Block's
 * boundaries through plain track and anchors only. How long those arms are
 * isn't known from the panel, so a Block that runs on along plain track
 * alone isn't told apart from one that doesn't.</li>
 * </ul>
 * The Block is followed from each arm along track segments, anchors and edge
 * connectors linked to another panel, as long as the track is in it. A
 * crossing drawn on several panels, with the same name and Block, is
 * reported once.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = SetUpCheck.class)
public class LevelCrossingBlockCheck implements SetUpCheck {

    /** How far the Block is followed, as a guard against a malformed panel. */
    private static final int MOST_STEPS = 10000;

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<Finding> check() {
        Map<String, List<LayoutTrack>> panels = new LinkedHashMap<>();
        for (LayoutEditor le : InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class)) {
            panels.put(le.getLayoutName(), le.getLayoutTracks());
        }
        return check(panels);
    }

    /**
     * Check the level crossings of some panels.
     *
     * @param panels each panel's name and its track
     * @return the findings, possibly none
     */
    @Nonnull
    static List<Finding> check(@Nonnull Map<String, List<LayoutTrack>> panels) {
        // which track meets each anchor, edge connector and other track, across all the panels
        Map<LayoutTrack, List<TrackSegment>> attached = new LinkedHashMap<>();
        for (List<LayoutTrack> tracks : panels.values()) {
            for (LayoutTrack t : tracks) {
                if (t instanceof TrackSegment) {
                    TrackSegment ts = (TrackSegment) t;
                    attach(attached, ts.getConnect1(), ts);
                    attach(attached, ts.getConnect2(), ts);
                }
            }
        }
        List<Finding> found = new ArrayList<>();
        Set<List<Object>> reported = new HashSet<>(); // a crossing drawn on several panels is reported once
        for (Map.Entry<String, List<LayoutTrack>> panel : panels.entrySet()) {
            for (LayoutTrack t : panel.getValue()) {
                if (t instanceof LevelXing) {
                    check((LevelXing) t, panel.getKey(), attached, found, reported);
                }
            }
        }
        return found;
    }

    private static void check(LevelXing x, String panel, Map<LayoutTrack, List<TrackSegment>> attached,
            List<Finding> found, Set<List<Object>> reported) {
        LayoutBlock lb = x.getLayoutBlockAC();
        if (lb == null || lb != x.getLayoutBlockBD() || lb.getBlock() == null) {
            return; // routes in different Blocks, or none
        }
        LayoutTrack beyond = runsOnTo(x, lb, attached);
        if (beyond == null) {
            return;
        }
        Block block = lb.getBlock();
        if (!reported.add(List.of(block, x.getName()))) {
            return;
        }
        found.add(new Finding(Kind.CROSSING_SHARES_BLOCK, block, related(beyond),
                Bundle.getMessage("CheckCrossingSharesBlock", x.getName(), panel, block.getDisplayName(),
                        describe(beyond))));
    }

    /**
     * Follow a crossing's Block out along its arms.
     *
     * @return the first other track the Block runs on to, or null if it ends
     *         at its boundaries through plain track
     */
    @CheckForNull
    static LayoutTrack runsOnTo(@Nonnull LevelXing x, @Nonnull LayoutBlock lb,
            @Nonnull Map<LayoutTrack, List<TrackSegment>> attached) {
        Set<LayoutTrack> seen = new HashSet<>();
        seen.add(x);
        Deque<LayoutTrack> next = new ArrayDeque<>();
        for (LayoutTrack arm : new LayoutTrack[]{x.getConnectA(), x.getConnectB(), x.getConnectC(),
                x.getConnectD()}) {
            if (arm != null) {
                next.add(arm);
            }
        }
        for (int steps = 0; !next.isEmpty() && steps < MOST_STEPS; steps++) {
            LayoutTrack t = next.poll();
            if (!seen.add(t)) {
                continue;
            }
            if (t instanceof TrackSegment) {
                TrackSegment ts = (TrackSegment) t;
                if (ts.getLayoutBlock() != lb) {
                    continue; // the Block's boundary
                }
                for (LayoutTrack end : new LayoutTrack[]{ts.getConnect1(), ts.getConnect2()}) {
                    if (end == null) {
                        return ts; // the track ends
                    }
                    if (seen.contains(end)) {
                        continue;
                    }
                    if (end instanceof PositionablePoint) {
                        next.add(end);
                    } else if (blockFacing(end, ts) == lb) {
                        return end; // a turnout, slip, turntable, traverser or another crossing in the Block
                    }
                }
            } else if (t instanceof PositionablePoint) {
                PositionablePoint pp = (PositionablePoint) t;
                if (pp.getType() == PositionablePoint.PointType.END_BUMPER) {
                    return pp;
                }
                next.addAll(attached.getOrDefault(pp, List.of()));
                PositionablePoint linked = pp.getLinkedPoint();
                if (linked != null) {
                    next.addAll(attached.getOrDefault(linked, List.of())); // on to another panel
                }
            } else if (blockFacing(t, null) == lb) {
                return t; // an arm joined straight to other track in the Block
            }
        }
        return null;
    }

    /**
     * The Block of a track where a segment meets it.
     *
     * @param t  the track
     * @param ts the segment, or null for the track's own Block
     * @return the Block there, or null if none or not known
     */
    @CheckForNull
    private static LayoutBlock blockFacing(@Nonnull LayoutTrack t, @CheckForNull TrackSegment ts) {
        if (t instanceof LayoutTurnout) {
            LayoutTurnout lt = (LayoutTurnout) t;
            if (ts != null && ts == lt.getConnectB()) {
                return lt.getLayoutBlockB();
            } else if (ts != null && ts == lt.getConnectC()) {
                return lt.getLayoutBlockC();
            } else if (ts != null && ts == lt.getConnectD()) {
                return lt.getLayoutBlockD();
            }
            return lt.getLayoutBlock();
        } else if (t instanceof LevelXing) {
            LevelXing other = (LevelXing) t;
            return ts != null && (ts == other.getConnectB() || ts == other.getConnectD()) ? other.getLayoutBlockBD()
                    : other.getLayoutBlockAC();
        } else if (t instanceof LayoutTurntable) {
            return ((LayoutTurntable) t).getLayoutBlock();
        } else if (t instanceof LayoutTraverser) {
            return ((LayoutTraverser) t).getLayoutBlock();
        }
        return null;
    }

    private static void attach(Map<LayoutTrack, List<TrackSegment>> attached, @CheckForNull LayoutTrack t,
            TrackSegment ts) {
        if (t != null) {
            attached.computeIfAbsent(t, k -> new ArrayList<>()).add(ts);
        }
    }

    private static List<jmri.NamedBean> related(LayoutTrack t) {
        List<jmri.NamedBean> related = new ArrayList<>();
        if (t instanceof LayoutTurnout) {
            Turnout turnout = ((LayoutTurnout) t).getTurnout();
            if (turnout != null) {
                related.add(turnout);
            }
        }
        return related;
    }

    private static String describe(LayoutTrack t) {
        if (t instanceof LayoutTurnout) {
            Turnout turnout = ((LayoutTurnout) t).getTurnout();
            return Bundle.getMessage("CheckCrossingRunsOnToTurnout",
                    turnout != null ? turnout.getDisplayName() : t.getName());
        } else if (t instanceof LevelXing) {
            return Bundle.getMessage("CheckCrossingRunsOnToCrossing", t.getName());
        } else if (t instanceof LayoutTurntable || t instanceof LayoutTraverser) {
            return Bundle.getMessage("CheckCrossingRunsOnToTurntable", t.getName());
        }
        return Bundle.getMessage("CheckCrossingRunsOnToEnd");
    }
}
