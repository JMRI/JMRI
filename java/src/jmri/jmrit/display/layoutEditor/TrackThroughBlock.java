package jmri.jmrit.display.layoutEditor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.ToIntFunction;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.NamedBean;
import jmri.Path;
import jmri.Turnout;

/**
 * What a Block's paths can't say by the turnouts they need, worked out from the
 * track as panels draw it: which of its neighbours the track in it leads to from
 * another (see {@link Block#setTracksJoined}), and which tracks a turntable or
 * traverser is lined up with (see {@link jmri.Path.Condition}).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class TrackThroughBlock {

    private final LayoutBlock block;
    private final LayoutBlock to;
    private final Set<List<Object>> seen = new HashSet<>();

    /** Whether the train may turn back in the Block, and so go from one leg of a turnout to the other. */
    private final boolean turningBack;

    /** Whether track with no Block, where nothing says what a train does, is taken to lead there. */
    private final boolean unknownLeads;

    private TrackThroughBlock(LayoutBlock block, LayoutBlock to) {
        this(block, to, false, false);
    }

    private TrackThroughBlock(LayoutBlock block, LayoutBlock to, boolean turningBack, boolean unknownLeads) {
        this.block = block;
        this.to = to;
        this.turningBack = turningBack;
        this.unknownLeads = unknownLeads;
    }

    // Whether track in another Block, or in none, is where the train is to go.
    private boolean isThere(@CheckForNull LayoutBlock there) {
        return there == null ? unknownLeads : there == to;
    }

    /**
     * Whether some setting of the turnouts in a Block lets a train go through it
     * from one neighbour to another, without turning back on the way.
     *
     * @param panels the panels to look at
     * @param block  the Block
     * @param from   the neighbour it comes from
     * @param to     the neighbour it goes to
     * @return true if one does; if track with no Block may; or if no panel draws
     *         where the Block meets both
     */
    static boolean isWay(@Nonnull List<LayoutEditor> panels, @Nonnull LayoutBlock block, @Nonnull Block from,
            @Nonnull Block to) {
        return isWay(panels, block, from, to, false);
    }

    /**
     * Whether a train can come into a Block from one neighbour and leave it for
     * another, turning back on the way if need be, as from one leg of a turnout
     * to the other. Not so for the two roads of a level crossing.
     *
     * @param panels the panels to look at
     * @param block  the Block
     * @param from   the neighbour it comes from
     * @param to     the neighbour it goes to
     * @return true if it can; if track with no Block may lead there; or if no
     *         panel draws where the Block meets both
     */
    static boolean isJoined(@Nonnull List<LayoutEditor> panels, @Nonnull LayoutBlock block, @Nonnull Block from,
            @Nonnull Block to) {
        return isWay(panels, block, from, to, true);
    }

    private static boolean isWay(List<LayoutEditor> panels, LayoutBlock block, Block from, Block to, boolean turningBack) {
        boolean drawn = false;
        for (LayoutEditor panel : new ArrayList<>(panels)) {
            LayoutBlock one = neighbour(panel, block, from);
            LayoutBlock other = neighbour(panel, block, to);
            if (one != null && other != null) {
                drawn = true;
                if (new TrackThroughBlock(block, other, turningBack, true).leadsFrom(panel, one)) {
                    return true;
                }
            }
        }
        return !drawn;
    }

    /** @return the Layout Block of a Block that meets another on a panel, or null */
    @CheckForNull
    private static LayoutBlock neighbour(LayoutEditor panel, LayoutBlock block, Block next) {
        for (LayoutConnectivity lc : panel.getLEAuxTools().getConnectivityList(block)) {
            LayoutBlock other = lc.getBlock1() == block ? lc.getBlock2() : lc.getBlock1();
            if (other.getBlock() == next) {
                return other;
            }
        }
        for (Deck deck : decks(panel)) {
            for (TrackSegment track : deck.tracks) {
                LayoutBlock on = track == null ? null : track.getLayoutBlock();
                if (on != null && deck.block == block && on != block && on.getBlock() == next) {
                    return on;
                }
                if (on == block && deck.block != null && deck.block != block && deck.block.getBlock() == next) {
                    return deck.block;
                }
            }
        }
        return null;
    }

    private boolean leadsFrom(LayoutEditor panel, LayoutBlock from) {
        for (LayoutConnectivity lc : panel.getLEAuxTools().getConnectivityList(block)) {
            if ((lc.getBlock1() == block ? lc.getBlock2() : lc.getBlock1()) == from && leadsFrom(lc)) {
                return true;
            }
        }
        for (Deck deck : decks(panel)) {
            for (int i = 0; i < deck.tracks.size(); i++) {
                TrackSegment track = deck.tracks.get(i);
                LayoutBlock on = track == null ? null : track.getLayoutBlock();
                if (deck.block == block && on == from && onDeck(deck, i)
                        || deck.block == from && on == block && along(track, deck.piece, deck.type(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean leadsFrom(LayoutConnectivity lc) {
        boolean first = lc.getBlock1() == block;
        LayoutTurnout crossover = lc.getXover();
        if (crossover != null) {
            HitPointType end = ends(lc.getXoverBoundaryType())[first ? 0 : 1];
            return alongFrom(crossover, end) || (turningBack && over(crossover, end));
        }
        if (lc.getAnchor() != null) {
            TrackSegment track = first ? lc.getTrackSegment() : (TrackSegment) lc.getConnectedObject();
            PositionablePoint point = lc.getAnchor();
            if (!isEnd(track, point) && point.getLinkedPoint() != null) {
                point = point.getLinkedPoint(); // at an edge connector the other track ends at the other one
            }
            return along(track, point, HitPointType.POS_POINT);
        }
        return first ? along(lc.getTrackSegment(), lc.getConnectedObject(), lc.getConnectedType())
                : over(lc.getConnectedObject(), lc.getConnectedType());
    }

    /**
     * @param lc    where a train comes into a Block
     * @param block the Block
     * @param to    a neighbour
     * @return true if the track leads on from there to the neighbour
     */
    static boolean leads(@Nonnull LayoutConnectivity lc, @Nonnull LayoutBlock block, @Nonnull LayoutBlock to) {
        return new TrackThroughBlock(block, to).leadsFrom(lc);
    }

    /**
     * Whether a train that has come to a crossover must cross over in it: its
     * Block goes on both ways, but only the way across leads to the next Block.
     *
     * @param crossover the crossover
     * @param at        the connection the train comes to it by
     * @param block     the Block
     * @param to        the next Block
     * @return true if it must; false if the straight way leads there, or
     *         neither does
     */
    static boolean mustCrossOver(@Nonnull LayoutTurnout crossover, @Nonnull HitPointType at, @Nonnull LayoutBlock block,
            @Nonnull LayoutBlock to) {
        boolean across = false;
        for (HitPointType out : waysOn(crossover, at)) {
            boolean leads = blockAt(crossover, out) == block && new TrackThroughBlock(block, to).alongFrom(crossover, out);
            if (leads && isStraight(at, out)) {
                return false;
            }
            across |= leads;
        }
        return across;
    }

    private static boolean isStraight(HitPointType one, HitPointType other) {
        List<HitPointType> ends = List.of(one, other);
        return ends.containsAll(List.of(AB)) || ends.containsAll(List.of(CD));
    }

    private static boolean isEnd(TrackSegment track, LayoutTrack piece) {
        return track.getConnect1() == piece || track.getConnect2() == piece;
    }

    private static HitPointType[] ends(int boundary) {
        switch (boundary) {
            case LayoutConnectivity.XOVER_BOUNDARY_AB:
                return new HitPointType[]{HitPointType.TURNOUT_A, HitPointType.TURNOUT_B};
            case LayoutConnectivity.XOVER_BOUNDARY_CD:
                return new HitPointType[]{HitPointType.TURNOUT_C, HitPointType.TURNOUT_D};
            case LayoutConnectivity.XOVER_BOUNDARY_AC:
                return new HitPointType[]{HitPointType.TURNOUT_A, HitPointType.TURNOUT_C};
            default:
                return new HitPointType[]{HitPointType.TURNOUT_B, HitPointType.TURNOUT_D};
        }
    }

    // Go along a track segment from the piece at one end of it.
    private boolean along(@CheckForNull TrackSegment track, LayoutTrack from, HitPointType type) {
        if (track == null) {
            return false;
        }
        if (track.getLayoutBlock() != block) {
            return isThere(track.getLayoutBlock());
        }
        // both ends may be at the same piece, as on a reversing loop
        boolean fromFirst = track.getConnect1() == from
                && (track.getConnect2() != from || type == HitPointType.POS_POINT || track.getType1() == type);
        LayoutTrack next = fromFirst ? track.getConnect2() : track.getConnect1();
        HitPointType at = fromFirst ? track.getType2() : track.getType1();
        if (next == null || !seen.add(List.of(track, fromFirst))) {
            return false;
        }
        if (at != HitPointType.POS_POINT) {
            return over(next, at);
        }
        PositionablePoint point = (PositionablePoint) next;
        switch (point.getType()) {
            case ANCHOR:
                return along(point.getConnect1() == track ? point.getConnect2() : point.getConnect1(), point,
                        HitPointType.POS_POINT);
            case EDGE_CONNECTOR:
                PositionablePoint linked = point.getLinkedPoint();
                return linked != null && along(linked.getConnect1(), linked, HitPointType.POS_POINT);
            default:
                return false;
        }
    }

    // Go over a piece reached at one of its connections.
    private boolean over(LayoutTrack piece, HitPointType at) {
        if (blockAt(piece, at) != block) {
            return isThere(blockAt(piece, at));
        }
        if (HitPointType.isTurntableRayHitType(at) || HitPointType.isTraverserSlotHitType(at)) {
            Deck deck = new Deck(piece);
            return onDeck(deck, deck.index(at));
        }
        for (HitPointType out : turningBack ? joinedTo(piece, at) : waysOn(piece, at)) {
            if (blockAt(piece, out) != block ? isThere(blockAt(piece, out)) : alongFrom(piece, out)) {
                return true;
            }
        }
        return false;
    }

    private boolean alongFrom(LayoutTrack piece, HitPointType out) {
        try {
            return along((TrackSegment) piece.getConnection(out), piece, out);
        } catch (jmri.JmriException e) {
            return false; // no such connection
        }
    }

    // Leave a turntable or traverser by any track but the one the train came by: it may turn with the train on it.
    private boolean onDeck(Deck deck, int from) {
        for (int i = 0; i < deck.tracks.size(); i++) {
            if ((i != from || turningBack) && along(deck.tracks.get(i), deck.piece, deck.type(i))) {
                return true;
            }
        }
        return false;
    }

    @CheckForNull
    private static LayoutBlock blockAt(LayoutTrack piece, HitPointType at) {
        if (piece instanceof LevelXing) {
            LevelXing crossing = (LevelXing) piece;
            return at == HitPointType.LEVEL_XING_A || at == HitPointType.LEVEL_XING_C ? crossing.getLayoutBlockAC()
                    : crossing.getLayoutBlockBD();
        }
        if (piece instanceof LayoutTurntable || piece instanceof LayoutTraverser) {
            return new Deck(piece).block;
        }
        LayoutTurnout turnout = (LayoutTurnout) piece;
        if (turnout.hasEnteringDoubleTrack() && !(turnout instanceof LayoutSlip)) {
            LayoutBlock there = at == HitPointType.TURNOUT_B ? turnout.getLayoutBlockB()
                    : at == HitPointType.TURNOUT_C ? turnout.getLayoutBlockC()
                    : at == HitPointType.TURNOUT_D ? turnout.getLayoutBlockD() : null;
            if (there != null) {
                return there;
            }
        }
        return turnout.getLayoutBlock();
    }

    // Where a train can come out of a piece, by its connection, however its turnouts are set.
    private static List<HitPointType> waysOn(LayoutTrack piece, HitPointType at) {
        List<HitPointType> found = new ArrayList<>();
        for (HitPointType[] way : ways(piece)) {
            if (way[0] == at) {
                found.add(way[1]);
            } else if (way[1] == at) {
                found.add(way[0]);
            }
        }
        return found;
    }

    // Where a train can come out of a piece if it may turn back beyond it, still in the Block.
    private List<HitPointType> joinedTo(LayoutTrack piece, HitPointType at) {
        List<HitPointType> found = new ArrayList<>(waysOn(piece, at));
        for (int i = 0; i < found.size(); i++) {
            HitPointType out = found.get(i);
            if (blockAt(piece, out) == block) {
                waysOn(piece, out).stream().filter(next -> !found.contains(next)).forEach(found::add);
            }
        }
        return found;
    }

    private static final HitPointType[] AB = {HitPointType.TURNOUT_A, HitPointType.TURNOUT_B};
    private static final HitPointType[] AC = {HitPointType.TURNOUT_A, HitPointType.TURNOUT_C};
    private static final HitPointType[] CD = {HitPointType.TURNOUT_C, HitPointType.TURNOUT_D};
    private static final HitPointType[] BD = {HitPointType.TURNOUT_B, HitPointType.TURNOUT_D};
    private static final HitPointType[] SLIP_AC = {HitPointType.SLIP_A, HitPointType.SLIP_C};
    private static final HitPointType[] SLIP_AD = {HitPointType.SLIP_A, HitPointType.SLIP_D};
    private static final HitPointType[] SLIP_BD = {HitPointType.SLIP_B, HitPointType.SLIP_D};
    private static final HitPointType[] SLIP_BC = {HitPointType.SLIP_B, HitPointType.SLIP_C};
    private static final HitPointType[] CROSSING_AC = {HitPointType.LEVEL_XING_A, HitPointType.LEVEL_XING_C};
    private static final HitPointType[] CROSSING_BD = {HitPointType.LEVEL_XING_B, HitPointType.LEVEL_XING_D};

    private static List<HitPointType[]> ways(LayoutTrack piece) {
        if (piece instanceof LevelXing) {
            return List.of(CROSSING_AC, CROSSING_BD);
        }
        switch (((LayoutTurnout) piece).getTurnoutType()) {
            case RH_XOVER:
                return List.of(AB, CD, AC);
            case LH_XOVER:
                return List.of(AB, CD, BD);
            case DOUBLE_XOVER:
                return List.of(AB, CD, AC, BD);
            case SINGLE_SLIP:
                return List.of(SLIP_AC, SLIP_AD, SLIP_BD);
            case DOUBLE_SLIP:
                return List.of(SLIP_AC, SLIP_AD, SLIP_BD, SLIP_BC);
            default:
                return List.of(AB, AC);
        }
    }

    /**
     * What a path over the edge of a turntable or traverser needs: that the
     * bridge isn't known to be lined up with some other track.
     *
     * @param panel the panel
     * @param one   the Block the path is in
     * @param other the Block it leads to
     * @return the condition; or null if the two don't meet at a turntable or
     *         traverser on that panel, or its turnouts don't work it
     */
    @CheckForNull
    static Path.Condition linedUp(@Nonnull LayoutModels panel, @Nonnull LayoutBlock one, @Nonnull LayoutBlock other) {
        for (Deck deck : decks(panel)) {
            LayoutBlock beside = deck.block == one ? other : deck.block == other ? one : null;
            if (beside != null && deck.tracks.stream().anyMatch(t -> t != null && t.getLayoutBlock() == beside)) {
                return stateOf -> new Deck(deck.piece).mayBeLinedUp(beside, stateOf);
            }
        }
        return null;
    }

    private static List<Deck> decks(LayoutModels panel) {
        List<Deck> found = new ArrayList<>();
        for (LayoutTrack track : panel.getLayoutTracks()) {
            if (track instanceof LayoutTurntable || track instanceof LayoutTraverser) {
                found.add(new Deck(track));
            }
        }
        return found;
    }

    // A turntable or traverser, as it is on the panel now: its tracks may be changed.
    private static final class Deck {

        final LayoutTrack piece;
        @CheckForNull
        final LayoutBlock block;
        final boolean controlled;
        final List<TrackSegment> tracks = new ArrayList<>();
        private final List<Turnout> turnouts = new ArrayList<>();

        Deck(LayoutTrack piece) {
            this.piece = piece;
            if (piece instanceof LayoutTurntable) {
                LayoutTurntable t = (LayoutTurntable) piece;
                block = t.getLayoutBlock();
                controlled = t.isTurnoutControlled();
                for (int i = 0; i < t.getNumberRays(); i++) {
                    tracks.add(t.getRayConnectOrdered(i));
                    turnouts.add(t.getRayTurnout(i));
                }
            } else {
                LayoutTraverser t = (LayoutTraverser) piece;
                block = t.getLayoutBlock();
                controlled = t.isTurnoutControlled();
                for (int i = 0; i < t.getNumberSlots(); i++) {
                    tracks.add(t.getSlotConnectOrdered(i));
                    turnouts.add(t.getSlotTurnout(i));
                }
            }
        }

        private boolean isTurntable() {
            return piece instanceof LayoutTurntable;
        }

        HitPointType type(int i) {
            return isTurntable() ? HitPointType.turntableTrackIndexedValue(((LayoutTurntable) piece).getRayIndex(i))
                    : HitPointType.traverserTrackIndexedValue(((LayoutTraverser) piece).getSlotIndex(i));
        }

        int index(HitPointType at) {
            for (int i = 0; i < tracks.size(); i++) {
                if (type(i) == at) {
                    return i;
                }
            }
            return -1;
        }

        // Whether the bridge reaches one track when it is lined up with another: the same, or the one opposite.
        private boolean reaches(int i, int linedUpWith) {
            if (i == linedUpWith) {
                return true;
            }
            if (!isTurntable()) {
                return i / 2 == linedUpWith / 2; // two slots opposite each other make a lane
            }
            LayoutTurntable t = (LayoutTurntable) piece;
            double apart = Math.abs(t.getRayAngle(i) - t.getRayAngle(linedUpWith)) % 360.0;
            return Math.abs(apart - 180.0) <= 1.0;
        }

        // a track is lined up when its turnout is thrown, as JMRI works them; while none is, the bridge is turning or
        // nothing says where it is
        boolean mayBeLinedUp(LayoutBlock beside, ToIntFunction<NamedBean> stateOf) {
            if (!controlled) {
                return true;
            }
            boolean elsewhere = false;
            boolean canBeTold = false;
            for (int i = 0; i < turnouts.size(); i++) {
                Turnout t = turnouts.get(i);
                canBeTold |= t != null && leadsTo(beside, i);
                if (t == null || stateOf.applyAsInt(t) != Turnout.THROWN) {
                    continue;
                }
                if (leadsTo(beside, i)) {
                    return true;
                }
                elsewhere = true;
            }
            // with no turnout for any track to it, nothing says when the bridge is turned to one, as by hand
            return !elsewhere || !canBeTold;
        }

        // Whether the bridge reaches a track of a Block when it is lined up with a track.
        private boolean leadsTo(LayoutBlock beside, int linedUpWith) {
            for (int j = 0; j < tracks.size(); j++) {
                TrackSegment track = tracks.get(j);
                if (track != null && track.getLayoutBlock() == beside && reaches(j, linedUpWith)) {
                    return true;
                }
            }
            return false;
        }
    }
}
