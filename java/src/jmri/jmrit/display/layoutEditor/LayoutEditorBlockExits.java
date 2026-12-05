package jmri.jmrit.display.layoutEditor;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Turnout;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.trainrecord.BlockExits;

import org.openide.util.lookup.ServiceProvider;

/**
 * Finds, on every Layout Editor panel, where a Block's track goes on into
 * drawn track that isn't in any Block: there a train can leave detected
 * track.
 * <p>
 * Every connection on a panel passes through a track segment, so each end of
 * each track segment is looked at: the segment's Block against the Block of
 * what it joins at that end (the other segment at an anchor, the turnout's
 * Block for that leg, a level crossing's Block for that track, a slip's,
 * turntable's or traverser's Block). Where one has a Block and the other is
 * track with none, the Block has an exit there. End bumpers, edge connectors
 * (the track goes on in another panel) and segment ends joined to nothing
 * are not exits.
 * <p>
 * Where the way to the exit leaves a turnout in the same Block by its
 * continuing or diverging route, that turnout must be set that way for a
 * train to reach it. Only the turnout nearest the exit is looked at; the way
 * to an exit on a crossover or a slip has no condition.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = BlockExits.Finder.class)
public class LayoutEditorBlockExits implements BlockExits.Finder {

    /** How far the way back from an exit is followed, as a guard against a malformed panel. */
    private static final int MOST_STEPS = 1000;

    /** What a segment end joins: a Block, track with none, or nothing that counts. */
    private static final class Joined {

        final boolean track;
        final LayoutBlock block;

        Joined(boolean track, @CheckForNull LayoutBlock block) {
            this.track = track;
            this.block = block;
        }
    }

    private static final Joined NOT_TRACK = new Joined(false, null);

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<BlockExits.Exit> find(@Nonnull Block block) {
        List<BlockExits.Exit> exits = new ArrayList<>();
        if (!InstanceManager.containsDefault(EditorManager.class)) {
            return exits;
        }
        for (LayoutEditor le : InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class)) {
            exits.addAll(find(block, le.getTrackSegments(), le.getLayoutName()));
        }
        return exits;
    }

    /**
     * Find the exits of a Block among some track segments.
     *
     * @param block    the Block
     * @param segments the track segments
     * @param panel    the panel's name, for where the exit is
     * @return the exits
     */
    @Nonnull
    static List<BlockExits.Exit> find(@Nonnull Block block, @Nonnull List<TrackSegment> segments,
            @Nonnull String panel) {
        List<BlockExits.Exit> exits = new ArrayList<>();
        for (TrackSegment s : segments) {
            Block own = blockOf(s.getLayoutBlock());
            for (int end = 1; end <= 2; end++) {
                LayoutTrack conn = end == 1 ? s.getConnect1() : s.getConnect2();
                HitPointType type = end == 1 ? s.getType1() : s.getType2();
                if (conn == null) {
                    continue;
                }
                Joined j = joined(conn, type, s);
                if (!j.track) {
                    continue;
                }
                Block other = blockOf(j.block);
                String where = panel + ": " + s.getName();
                if (own == block && other == null) {
                    // this segment, in the Block, runs on into track with no Block
                    BlockExits.Exit e = wayBack(block, s, end, where);
                    exits.add(e);
                } else if (own == null && other == block && !(conn instanceof PositionablePoint)) {
                    // a turnout, crossing, turntable or traverser in the Block joins a segment with no Block (an
                    // anchor between two segments is found from the segment in the Block, above)
                    exits.add(atConnection(block, conn, type, where));
                }
            }
        }
        return exits;
    }

    @CheckForNull
    private static Block blockOf(@CheckForNull LayoutBlock lb) {
        return lb == null ? null : lb.getBlock();
    }

    /**
     * What a segment end joins.
     */
    @Nonnull
    private static Joined joined(@Nonnull LayoutTrack conn, HitPointType type, @Nonnull TrackSegment s) {
        if (conn instanceof PositionablePoint) {
            PositionablePoint p = (PositionablePoint) conn;
            if (p.getType() != PositionablePoint.PointType.ANCHOR) {
                return NOT_TRACK; // an end bumper, or an edge connector: the track goes on in another panel
            }
            TrackSegment next = p.getConnect1() == s ? p.getConnect2() : p.getConnect1();
            return next == null ? NOT_TRACK : new Joined(true, next.getLayoutBlock());
        }
        if (conn instanceof LayoutSlip) {
            return new Joined(true, ((LayoutSlip) conn).getLayoutBlock());
        }
        if (conn instanceof LayoutTurnout) {
            LayoutTurnout lt = (LayoutTurnout) conn;
            switch (type) {
                case TURNOUT_A:
                    return new Joined(true, lt.getLayoutBlock());
                case TURNOUT_B:
                    return new Joined(true, lt.getLayoutBlockB());
                case TURNOUT_C:
                    return new Joined(true, lt.getLayoutBlockC());
                case TURNOUT_D:
                    return new Joined(true, lt.getLayoutBlockD());
                default:
                    return NOT_TRACK;
            }
        }
        if (conn instanceof LevelXing) {
            LevelXing x = (LevelXing) conn;
            if (type == HitPointType.LEVEL_XING_A || type == HitPointType.LEVEL_XING_C) {
                return new Joined(true, x.getLayoutBlockAC());
            }
            if (type == HitPointType.LEVEL_XING_B || type == HitPointType.LEVEL_XING_D) {
                return new Joined(true, x.getLayoutBlockBD());
            }
            return NOT_TRACK;
        }
        if (conn instanceof LayoutTurntable) {
            return new Joined(true, ((LayoutTurntable) conn).getLayoutBlock());
        }
        if (conn instanceof LayoutTraverser) {
            return new Joined(true, ((LayoutTraverser) conn).getLayoutBlock());
        }
        return NOT_TRACK;
    }

    /**
     * An exit at a turnout's, crossing's, turntable's or traverser's own
     * connection: a plain turnout's continuing or diverging route must be
     * set towards it.
     */
    @Nonnull
    private static BlockExits.Exit atConnection(@Nonnull Block block, @Nonnull LayoutTrack conn,
            HitPointType type, @Nonnull String where) {
        if (conn instanceof LayoutTurnout && !(conn instanceof LayoutSlip)) {
            BlockExits.Exit e = byTurnoutLeg(block, (LayoutTurnout) conn, type, where);
            if (e != null) {
                return e;
            }
        }
        return new BlockExits.Exit(block, null, 0, where);
    }

    /**
     * An exit reached through a plain turnout's continuing (B) or diverging
     * (C) route, with the state that sets it; null for its throat (A), a
     * crossover, or a turnout with no Turnout.
     */
    @CheckForNull
    private static BlockExits.Exit byTurnoutLeg(@Nonnull Block block, @Nonnull LayoutTurnout lt,
            HitPointType type, @Nonnull String where) {
        Turnout t = lt.getTurnout();
        if (t == null || !LayoutTurnout.isTurnoutTypeTurnout(lt.getTurnoutType())) {
            return null;
        }
        int continuing = lt.getContinuingSense();
        int diverging = continuing == Turnout.CLOSED ? Turnout.THROWN : Turnout.CLOSED;
        if (type == HitPointType.TURNOUT_B) {
            return new BlockExits.Exit(block, t, continuing, where);
        }
        if (type == HitPointType.TURNOUT_C) {
            return new BlockExits.Exit(block, t, diverging, where);
        }
        return null;
    }

    /**
     * An exit at the end of a segment in the Block: follow the track back
     * into the Block, through anchors, to the first turnout, whose route
     * towards the exit must then be set.
     */
    @Nonnull
    private static BlockExits.Exit wayBack(@Nonnull Block block, @Nonnull TrackSegment exitSegment, int exitEnd,
            @Nonnull String where) {
        TrackSegment s = exitSegment;
        int fromEnd = exitEnd;
        for (int step = 0; step < MOST_STEPS; step++) {
            LayoutTrack conn = fromEnd == 1 ? s.getConnect2() : s.getConnect1();
            HitPointType type = fromEnd == 1 ? s.getType2() : s.getType1();
            if (conn instanceof PositionablePoint
                    && ((PositionablePoint) conn).getType() == PositionablePoint.PointType.ANCHOR) {
                PositionablePoint p = (PositionablePoint) conn;
                TrackSegment next = p.getConnect1() == s ? p.getConnect2() : p.getConnect1();
                if (next == null || blockOf(next.getLayoutBlock()) != block) {
                    break;
                }
                fromEnd = next.getConnect1() == p ? 1 : 2;
                s = next;
                continue;
            }
            if (conn instanceof LayoutTurnout && !(conn instanceof LayoutSlip)
                    && blockOf(joined(conn, type, s).block) == block) {
                BlockExits.Exit e = byTurnoutLeg(block, (LayoutTurnout) conn, type, where);
                if (e != null) {
                    return e;
                }
            }
            break;
        }
        return new BlockExits.Exit(block, null, 0, where);
    }
}
