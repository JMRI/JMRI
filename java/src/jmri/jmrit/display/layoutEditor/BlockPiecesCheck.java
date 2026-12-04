package jmri.jmrit.display.layoutEditor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.trainrecord.SetUpCheck;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;

import org.openide.util.lookup.ServiceProvider;

/**
 * A check of how Blocks are drawn on Layout Editor panels, for train
 * tracking: a Block drawn on one panel as pieces of track that aren't joined
 * to each other within the Block, as parallel tracks sharing a Block are, or
 * a Block with a gap in its track. A train in the Block can't be told to be
 * on one piece rather than another.
 * <p>
 * Track is joined within a Block through anchors, edge connectors linked to
 * another panel, turnouts, slips and turntables, wherever the track on each
 * side is in the same Block; a level crossing joins only the two tracks of
 * each of its routes, and joins all four when both routes are in one Block.
 * A piece is counted on the panel it is drawn on, so a Block drawn whole on
 * two panels, as on an overview and a detailed panel, is not reported.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = SetUpCheck.class)
public class BlockPiecesCheck implements SetUpCheck {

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
     * Check the track of some panels.
     *
     * @param panels each panel's name and its track
     * @return the findings, possibly none
     */
    @Nonnull
    static List<Finding> check(@Nonnull Map<String, List<LayoutTrack>> panels) {
        List<Finding> found = new ArrayList<>();
        checkPieces(panels, found);
        return found;
    }

    private static void checkPieces(Map<String, List<LayoutTrack>> panels, List<Finding> found) {
        Pieces pieces = new Pieces();
        Map<TrackSegment, String> panelOf = new HashMap<>();
        Map<LayoutTrack, List<TrackSegment>> attached = new LinkedHashMap<>();
        for (Map.Entry<String, List<LayoutTrack>> e : panels.entrySet()) {
            for (LayoutTrack t : e.getValue()) {
                if (t instanceof TrackSegment && ((TrackSegment) t).getLayoutBlock() != null) {
                    TrackSegment ts = (TrackSegment) t;
                    pieces.add(ts);
                    panelOf.put(ts, e.getKey());
                    attach(attached, ts.getConnect1(), ts);
                    attach(attached, ts.getConnect2(), ts);
                }
            }
        }
        for (Map.Entry<LayoutTrack, List<TrackSegment>> e : attached.entrySet()) {
            LayoutTrack t = e.getKey();
            if (t instanceof LevelXing) {
                LevelXing x = (LevelXing) t;
                LayoutBlock ac = x.getLayoutBlockAC();
                LayoutBlock bd = x.getLayoutBlockBD();
                if (ac != null && ac == bd) {
                    pieces.joinIn(ac, e.getValue());
                } else {
                    pieces.joinIn(ac, ends(e.getValue(), x.getConnectA(), x.getConnectC()));
                    pieces.joinIn(bd, ends(e.getValue(), x.getConnectB(), x.getConnectD()));
                }
            } else {
                List<TrackSegment> joined = new ArrayList<>(e.getValue());
                if (t instanceof TrackSegment && ((TrackSegment) t).getLayoutBlock() != null) {
                    joined.add((TrackSegment) t); // segments joined end to end
                }
                if (t instanceof PositionablePoint) {
                    PositionablePoint linked = ((PositionablePoint) t).getLinkedPoint();
                    if (linked != null && attached.containsKey(linked)) {
                        joined.addAll(attached.get(linked)); // an edge connector, on to another panel
                    }
                }
                pieces.joinSameBlock(joined);
            }
        }
        // the pieces of each Block on each panel
        Map<LayoutBlock, Map<String, Set<TrackSegment>>> byBlock = new LinkedHashMap<>();
        for (Map.Entry<TrackSegment, String> e : panelOf.entrySet()) {
            byBlock.computeIfAbsent(e.getKey().getLayoutBlock(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(e.getValue(), k -> new LinkedHashSet<>()).add(pieces.root(e.getKey()));
        }
        for (Map.Entry<String, List<LayoutTrack>> panel : panels.entrySet()) {
            for (Map.Entry<LayoutBlock, Map<String, Set<TrackSegment>>> e : byBlock.entrySet()) {
                Set<TrackSegment> roots = e.getValue().get(panel.getKey());
                Block block = e.getKey().getBlock();
                if (roots != null && roots.size() > 1 && block != null) {
                    found.add(new Finding(Kind.BLOCK_IN_PIECES, block, List.of(),
                            Bundle.getMessage("CheckBlockInPieces", block.getDisplayName(), panel.getKey(),
                                    roots.size())));
                }
            }
        }
    }

    private static void attach(Map<LayoutTrack, List<TrackSegment>> attached, @CheckForNull LayoutTrack t,
            TrackSegment ts) {
        if (t != null) {
            attached.computeIfAbsent(t, k -> new ArrayList<>()).add(ts);
        }
    }

    /** The segments of a list that are the given ends. */
    private static List<TrackSegment> ends(List<TrackSegment> segments, @CheckForNull LayoutTrack one,
            @CheckForNull LayoutTrack two) {
        List<TrackSegment> ends = new ArrayList<>();
        for (TrackSegment ts : segments) {
            if (ts == one || ts == two) {
                ends.add(ts);
            }
        }
        return ends;
    }

    /** Track segments joined into pieces, by union and find. */
    private static final class Pieces {

        private final Map<TrackSegment, TrackSegment> parent = new HashMap<>();

        void add(TrackSegment ts) {
            parent.put(ts, ts);
        }

        TrackSegment root(TrackSegment ts) {
            TrackSegment r = ts;
            while (parent.get(r) != r) {
                r = parent.get(r);
            }
            // shorten the way to the root for next time
            TrackSegment s = ts;
            while (s != r) {
                TrackSegment next = parent.get(s);
                parent.put(s, r);
                s = next;
            }
            return r;
        }

        /** Join those of the segments that are in the given Block. */
        void joinIn(@CheckForNull LayoutBlock lb, List<TrackSegment> segments) {
            TrackSegment first = null;
            for (TrackSegment ts : segments) {
                if (lb != null && ts.getLayoutBlock() == lb && parent.containsKey(ts)) {
                    if (first == null) {
                        first = ts;
                    } else {
                        parent.put(root(ts), root(first));
                    }
                }
            }
        }

        /** Join the segments that are in the same Block as each other. */
        void joinSameBlock(List<TrackSegment> segments) {
            for (LayoutBlock lb : blocks(segments)) {
                joinIn(lb, segments);
            }
        }

        private static Set<LayoutBlock> blocks(List<TrackSegment> segments) {
            Set<LayoutBlock> blocks = new LinkedHashSet<>();
            for (TrackSegment ts : segments) {
                blocks.add(ts.getLayoutBlock());
            }
            return blocks;
        }
    }
}
