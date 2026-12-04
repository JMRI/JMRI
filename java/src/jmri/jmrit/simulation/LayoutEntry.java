package jmri.jmrit.simulation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.Turnout;
import jmri.jmrit.display.layoutEditor.HitPointType;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LayoutSlip;
import jmri.jmrit.display.layoutEditor.LayoutTrack;
import jmri.jmrit.display.layoutEditor.LayoutTraverser;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.LayoutTurntable;
import jmri.jmrit.display.layoutEditor.LevelXing;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.display.layoutEditor.TrackSegment;

/**
 * An entry into a Block on a Layout Editor drawing.
 * <p>
 * The simulator follows the drawn track itself: from a track segment to
 * whatever its end connects to, through anchors and edge connectors, through a
 * turnout by the leg its Turnout's known state and continuing sense select,
 * through crossovers, slips and level crossings by their own rules. It reads
 * each piece's Layout Block to know which Block the train is in. It does not
 * use the Block paths JMRI builds from the drawing, or any of Layout Editor's
 * routing tools, so a fault in those sends JMRI one way and the train another.
 * The turnout states are read here too, rather than from the Layout Editor
 * objects' own state, for the same reason. Everything is read from a
 * {@link TrackSnapshot}, copied on the layout thread (Swing thread), so the
 * walking can be done on the mover's own thread.
 * <p>
 * A turntable or traverser is a deck in its own Block. The simulator works
 * out which track a deck is lined up with from the ray or slot turnouts'
 * known states: exactly one of them in the state that lines the deck up with
 * its track. A traverser's deck keeps its sides: a train runs onto it only
 * from the slot it is lined up with, and leaves by the slot across the deck
 * from the side it is on.
 * <p>
 * A turntable's bridge has two ends. JMRI knows which ray a turntable is
 * lined up with, not which end of the bridge faces it, so the simulator
 * keeps which way round each bridge is ({@link BridgeEnds}), turning it as
 * the turntable's {@link LayoutTurntable#getBridgeTurn() setting} says. A
 * train runs onto the bridge from the ray at either end of it, and keeps
 * facing the same end while it is turned: it leaves by the ray at the end
 * it is running towards, so after a turn it may have to change direction to
 * leave by the ray it was turned to, as on a real turntable. Where the
 * bridge is lined up with nothing, a train stops at the edge of the pit, or
 * at the end of the bridge.
 * <p>
 * Moving a deck with a train wholly on it carries the train; moving it with a
 * train partly on it derails the train.
 * <p>
 * An entry is one of four kinds: about to run along a track segment from one
 * of its ends; about to run through a turnout, slip or crossing from one of its
 * connection points; inside a crossover whose two halves are in different
 * Blocks, in the half it leaves by; or onto, or already on, a turntable or
 * traverser deck, from one of its tracks.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class LayoutEntry extends TrackEntry {

    /** A connection point of a turnout, slip or crossing. */
    enum Port {
        A, B, C, D
    }

    private enum Kind {
        SEGMENT, NODE, INSIDE, DECK
    }

    private final TrackModels models;
    private final Kind kind;
    private final LayoutTrack piece;
    private final int end;
    @CheckForNull
    private final Port from;
    @CheckForNull
    private final Port to;
    /** On a deck already, rather than about to run onto it. */
    private final boolean aboard;

    private LayoutEntry(TrackModels models, Kind kind, LayoutTrack piece, int end, @CheckForNull Port from,
            @CheckForNull Port to) {
        this(models, kind, piece, end, from, to, false);
    }

    private LayoutEntry(TrackModels models, Kind kind, LayoutTrack piece, int end, @CheckForNull Port from,
            @CheckForNull Port to, boolean aboard) {
        this.models = models;
        this.kind = kind;
        this.piece = piece;
        this.end = end;
        this.from = from;
        this.to = to;
        this.aboard = aboard;
    }

    static LayoutEntry segment(TrackModels models, TrackSegment s, int end) {
        return new LayoutEntry(models, Kind.SEGMENT, s, end, null, null);
    }

    static LayoutEntry node(TrackModels models, LayoutTrack n, Port from) {
        return new LayoutEntry(models, Kind.NODE, n, 0, from, null);
    }

    static LayoutEntry inside(TrackModels models, LayoutTurnout n, Port from, Port to) {
        return new LayoutEntry(models, Kind.INSIDE, n, 0, from, to);
    }

    /**
     * About to run onto a turntable or traverser deck.
     *
     * @param models the track models
     * @param deck   the turntable or traverser
     * @param track  the connection index of the ray or slot the train comes
     *               from
     * @return the entry
     */
    static LayoutEntry deck(TrackModels models, LayoutTrack deck, int track) {
        return new LayoutEntry(models, Kind.DECK, deck, track, null, null, false);
    }

    /**
     * On a turntable or traverser deck already.
     *
     * @param models the track models
     * @param deck   the turntable or traverser
     * @param track  for a turntable, the end of the bridge the train's rear
     *               faces, 0 for end A or 1 for end B (see
     *               {@link BridgeEnds}); for a traverser, the index of the
     *               slot on the side of the lane its rear faces, which gives
     *               the side even where there is no slot
     * @return the entry
     */
    static LayoutEntry aboard(TrackModels models, LayoutTrack deck, int track) {
        return new LayoutEntry(models, Kind.DECK, deck, track, null, null, true);
    }

    /**
     * @return true if this entry is onto or on a turntable or traverser deck
     */
    boolean isDeck() {
        return kind == Kind.DECK;
    }

    /**
     * The same place on a deck, for a train already on it, which follows the
     * deck as it moves.
     *
     * @param planned the way across the deck as followed from this entry,
     *                which says which end of a turntable's bridge the
     *                train's rear faced when it ran on
     * @return the entry, aboard
     */
    @Nonnull
    LayoutEntry aboard(@Nonnull Passage planned) {
        if (kind != Kind.DECK) {
            throw new IllegalStateException("not a deck: " + describe());
        }
        if (aboard) {
            return this;
        }
        if (planned.route instanceof LayoutRoute) {
            for (Object step : ((LayoutRoute) planned.route).steps) {
                if (step instanceof DeckStep && ((DeckStep) step).deck == piece && ((DeckStep) step).rearEnd >= 0) {
                    return aboard(models, piece, ((DeckStep) step).rearEnd); // a turntable: by the bridge's end
                }
            }
        }
        return aboard(models, piece, end);
    }

    // ---------------------------------------------------------------------
    // Reading the drawing

    @CheckForNull
    static Block blockOf(TrackSnapshot snap, TrackSegment s) {
        TrackSnapshot.Segment d = snap.segment(s);
        return d == null ? null : d.block;
    }

    /**
     * The Block of one connection point of a turnout, slip or crossing.
     *
     * @param snap the snapshot of the drawing
     * @param n    the turnout, slip or crossing
     * @param p    the connection point
     * @return the Block, or null if the piece is not in the snapshot or the
     *         connection point has no Block
     */
    @CheckForNull
    static Block blockOf(TrackSnapshot snap, LayoutTrack n, Port p) {
        TrackSnapshot.Node d = snap.node(n);
        return d == null ? null : d.blocks[p.ordinal()];
    }

    /**
     * Is a piece one the simulator can run through: a turnout of any kind,
     * slip or level crossing?
     *
     * @param snap the snapshot of the drawing
     * @param t    the piece, or null
     * @return true if the piece is not null and the snapshot holds it as a
     *         turnout, slip or crossing
     */
    static boolean isNode(TrackSnapshot snap, @CheckForNull LayoutTrack t) {
        return t != null && snap.node(t) != null;
    }

    /**
     * The connection index of a turntable ray or traverser slot.
     *
     * @param deck the turntable or traverser
     * @param type the connection type a segment end attaches to it by
     * @return the index, or -1 if the type is not one of its rays or slots
     */
    static int deckIndex(LayoutTrack deck, @CheckForNull HitPointType type) {
        if (type == null) {
            return -1;
        }
        HitPointType first;
        HitPointType last;
        if (deck instanceof LayoutTurntable) {
            first = HitPointType.TURNTABLE_RAY_0;
            last = HitPointType.TURNTABLE_RAY_63;
        } else if (deck instanceof LayoutTraverser) {
            first = HitPointType.TRAVERSER_SLOT_0;
            last = HitPointType.TRAVERSER_SLOT_63;
        } else {
            return -1;
        }
        if (type.compareTo(first) < 0 || type.compareTo(last) > 0) {
            return -1;
        }
        return type.ordinal() - first.ordinal();
    }

    /**
     * The connection type of a turntable ray or traverser slot.
     *
     * @param deck  the turntable or traverser
     * @param index the ray's or slot's connection index, 0 to 63
     * @return the connection type
     */
    static HitPointType deckType(LayoutTrack deck, int index) {
        HitPointType first = (deck instanceof LayoutTurntable) ? HitPointType.TURNTABLE_RAY_0
                : HitPointType.TRAVERSER_SLOT_0;
        return HitPointType.values()[first.ordinal() + index];
    }

    /**
     * Which track a deck is lined up with, from the ray or slot turnouts'
     * states as last told: exactly one of them must be thrown, as the
     * turntable and traverser classes and Dispatcher take it (the state set
     * for each turnout in the editor is not used for this). This repeats what
     * the turntable and traverser classes work out, on purpose.
     *
     * @param snap the snapshot, which holds the turnouts' states
     * @param d    the deck
     * @return for a turntable the ray's connection index, for a traverser the
     *         lane (a slot's index halved); -1 if not known to be lined up
     */
    static int linedUp(TrackSnapshot snap, TrackSnapshot.Deck d) {
        if (!d.turnoutControlled) {
            return -1;
        }
        int found = -1;
        for (TrackSnapshot.Deck.Track t : d.tracks.values()) {
            if (t.turnout != null && snap.state(t.turnout) == Turnout.THROWN) {
                int at = d.traverser ? t.index / 2 : t.index;
                if (found >= 0 && found != at) {
                    return -1; // lined up with two: moving, or wrongly set
                }
                found = at;
            }
        }
        return found;
    }

    /**
     * @param snap  the snapshot
     * @param d     the deck
     * @param track a ray's or slot's connection index
     * @return true if the deck is lined up with that track
     */
    static boolean linesUpWith(TrackSnapshot snap, TrackSnapshot.Deck d, int track) {
        int at = linedUp(snap, d);
        return at >= 0 && at == (d.traverser ? track / 2 : track);
    }

    /**
     * The track straight across a deck from another.
     *
     * @param d     the deck
     * @param track a ray's or slot's connection index, or -1
     * @return the turntable ray 180 degrees round (within a degree), or the
     *         traverser slot paired with it, or -1 if there is none
     */
    static int across(TrackSnapshot.Deck d, int track) {
        TrackSnapshot.Deck.Track t = d.tracks.get(track);
        if (t == null) {
            return -1;
        }
        if (d.traverser) {
            return d.tracks.containsKey(track ^ 1) ? (track ^ 1) : -1;
        }
        for (TrackSnapshot.Deck.Track o : d.tracks.values()) {
            double turn = Math.abs(((o.angle - t.angle) % 360.0 + 360.0) % 360.0 - 180.0);
            if (o.index != track && turn <= 1.0) {
                return o.index;
            }
        }
        return -1;
    }

    @CheckForNull
    static Port portOf(LayoutTrack n, HitPointType type) {
        if (n instanceof LayoutSlip) {
            return pick(type, HitPointType.SLIP_A, HitPointType.SLIP_B, HitPointType.SLIP_C, HitPointType.SLIP_D);
        }
        if (n instanceof LayoutTurnout) {
            return pick(type, HitPointType.TURNOUT_A, HitPointType.TURNOUT_B, HitPointType.TURNOUT_C,
                    HitPointType.TURNOUT_D);
        }
        if (n instanceof LevelXing) {
            return pick(type, HitPointType.LEVEL_XING_A, HitPointType.LEVEL_XING_B, HitPointType.LEVEL_XING_C,
                    HitPointType.LEVEL_XING_D);
        }
        return null;
    }

    @CheckForNull
    private static Port pick(HitPointType type, HitPointType a, HitPointType b, HitPointType c, HitPointType d) {
        if (type == a) {
            return Port.A;
        } else if (type == b) {
            return Port.B;
        } else if (type == c) {
            return Port.C;
        } else if (type == d) {
            return Port.D;
        }
        return null;
    }

    static HitPointType typeOf(LayoutTrack n, Port p) {
        HitPointType[] types;
        if (n instanceof LayoutSlip) {
            types = new HitPointType[]{HitPointType.SLIP_A, HitPointType.SLIP_B, HitPointType.SLIP_C,
                HitPointType.SLIP_D};
        } else if (n instanceof LayoutTurnout) {
            types = new HitPointType[]{HitPointType.TURNOUT_A, HitPointType.TURNOUT_B, HitPointType.TURNOUT_C,
                HitPointType.TURNOUT_D};
        } else {
            types = new HitPointType[]{HitPointType.LEVEL_XING_A, HitPointType.LEVEL_XING_B,
                HitPointType.LEVEL_XING_C, HitPointType.LEVEL_XING_D};
        }
        return types[p.ordinal()];
    }

    /**
     * The track segment at one connection point of a turnout, slip or
     * crossing.
     *
     * @param snap the snapshot of the drawing
     * @param n    the turnout, slip or crossing
     * @param p    the connection point
     * @return the track segment, or null if the piece is not in the snapshot
     *         or nothing is connected there
     */
    @CheckForNull
    static TrackSegment segmentAt(TrackSnapshot snap, LayoutTrack n, Port p) {
        TrackSnapshot.Node d = snap.node(n);
        return d == null ? null : d.connects[p.ordinal()];
    }

    @CheckForNull
    static LayoutTrack connectOf(TrackSnapshot snap, TrackSegment s, int end) {
        TrackSnapshot.Segment d = snap.segment(s);
        if (d == null) {
            return null;
        }
        return end == 1 ? d.connect1 : d.connect2;
    }

    @CheckForNull
    static HitPointType typeOf(TrackSnapshot snap, TrackSegment s, int end) {
        TrackSnapshot.Segment d = snap.segment(s);
        if (d == null) {
            return null;
        }
        return end == 1 ? d.type1 : d.type2;
    }

    /**
     * Which end of a segment connects to a piece at a connection type.
     *
     * @param snap    the snapshot
     * @param s       the segment
     * @param n       the piece, or one of a pair of linked edge connectors
     * @param linked  the other of the pair, or null
     * @param type    the connection type at the piece
     * @param exclude an end not to answer, or 0
     * @return 1 or 2, or 0 if the drawing does not connect them
     */
    static int endAt(TrackSnapshot snap, TrackSegment s, LayoutTrack n, @CheckForNull LayoutTrack linked,
            HitPointType type, int exclude) {
        for (int e = 1; e <= 2; e++) {
            LayoutTrack c = connectOf(snap, s, e);
            if (e != exclude && (c == n || (linked != null && c == linked)) && typeOf(snap, s, e) == type) {
                return e;
            }
        }
        return 0;
    }

    /**
     * The state of a Layout Editor turnout's Turnout, and of its second
     * Turnout where it has one, from the Turnouts' known states as last told.
     *
     * @param snap the snapshot, which holds the Turnouts' states
     * @param t    the turnout
     * @return CLOSED, THROWN, or UNKNOWN or INCONSISTENT
     */
    static int turnoutState(TrackSnapshot snap, TrackSnapshot.Node t) {
        int s = snap.state(t.turnout);
        if (t.second != null) {
            int s2 = snap.state(t.second);
            if (t.secondInverted) {
                s2 = (s2 == Turnout.CLOSED) ? Turnout.THROWN : (s2 == Turnout.THROWN) ? Turnout.CLOSED : s2;
            }
            if (s2 != s) {
                return Turnout.INCONSISTENT;
            }
        }
        return s;
    }

    /**
     * The way through a turnout, slip or crossing from a connection point, as
     * its Turnouts are set now.
     *
     * @param snap the snapshot of the drawing and the Turnouts' states
     * @param n    the piece
     * @param p    the connection point entered at
     * @param why  its first element set to the reason if there is no way through
     * @return the connection point left by, or null if the way is not set
     */
    @CheckForNull
    Port wayThrough(TrackSnapshot snap, LayoutTrack n, Port p, Message[] why) {
        TrackSnapshot.Node t = snap.node(n);
        if (t == null) {
            why[0] = models.message("TrackNotFollowed", n.getName());
            return null;
        }
        LayoutTurnout.TurnoutType type = t.type;
        if (type == null) {
            // a level crossing
            return (p == Port.A) ? Port.C : (p == Port.C) ? Port.A : (p == Port.B) ? Port.D : Port.B;
        }
        if (t.isSlip()) {
            return wayThroughSlip(snap, n, t, p, why);
        }
        int state = turnoutState(snap, t);
        if (state != Turnout.CLOSED && state != Turnout.THROWN) {
            why[0] = models.message("TurnoutNotSet", n.getName());
            return null;
        }
        Port way = null;
        switch (type) {
            case RH_TURNOUT:
            case LH_TURNOUT:
            case WYE_TURNOUT: {
                // A is the throat; B is the leg the continuing sense selects
                boolean continuing = (state == t.continuingSense);
                if (p == Port.A) {
                    way = continuing ? Port.B : Port.C;
                } else if ((p == Port.B && continuing) || (p == Port.C && !continuing)) {
                    way = Port.A;
                }
                break;
            }
            case RH_XOVER:
            case LH_XOVER:
            case DOUBLE_XOVER:
                way = wayThroughCrossover(type, state, p);
                break;
            default:
                break;
        }
        if (way == null) {
            why[0] = models.message("PointsAgainst", n.getName());
        }
        return way;
    }

    /**
     * Crossovers: closed, A-B and C-D straight through; thrown, the crossing
     * routes, A-C for right-hand, B-D for left-hand, both for a double.
     *
     * @param type  the kind of crossover
     * @param state the crossover's state, CLOSED or THROWN
     * @param p     the connection point entered at
     * @return the connection point left by, or null if there is no way through
     *         from p as set
     */
    @CheckForNull
    static Port wayThroughCrossover(LayoutTurnout.TurnoutType type, int state, Port p) {
        if (state == Turnout.CLOSED) {
            return (p == Port.A) ? Port.B : (p == Port.B) ? Port.A : (p == Port.C) ? Port.D : Port.C;
        }
        boolean ac = (type == LayoutTurnout.TurnoutType.RH_XOVER || type == LayoutTurnout.TurnoutType.DOUBLE_XOVER);
        boolean bd = (type == LayoutTurnout.TurnoutType.LH_XOVER || type == LayoutTurnout.TurnoutType.DOUBLE_XOVER);
        if (ac && p == Port.A) {
            return Port.C;
        } else if (ac && p == Port.C) {
            return Port.A;
        } else if (bd && p == Port.B) {
            return Port.D;
        } else if (bd && p == Port.D) {
            return Port.B;
        }
        return null;
    }

    /**
     * Slips: the state of their two Turnouts selects one of the routes A-C,
     * A-D, B-D and (double slips) B-C, by the slip's own table of turnout
     * states.
     */
    @CheckForNull
    private Port wayThroughSlip(TrackSnapshot snap, LayoutTrack n, TrackSnapshot.Node s, Port p,
            Message[] why) {
        int a = snap.state(s.turnout);
        int b = snap.state(s.turnoutB);
        Integer route = null;
        for (java.util.Map.Entry<Integer, int[]> e : s.slipStates.entrySet()) {
            if (e.getValue()[0] == a && e.getValue()[1] == b) {
                route = e.getKey();
            }
        }
        if (route == null) {
            why[0] = models.message("TurnoutNotSet", n.getName());
            return null;
        }
        Port x;
        Port y;
        if (route == LayoutTurnout.STATE_AC) {
            x = Port.A;
            y = Port.C;
        } else if (route == LayoutTurnout.STATE_AD) {
            x = Port.A;
            y = Port.D;
        } else if (route == LayoutTurnout.STATE_BD) {
            x = Port.B;
            y = Port.D;
        } else {
            x = Port.B;
            y = Port.C;
        }
        if (p == x) {
            return y;
        } else if (p == y) {
            return x;
        }
        why[0] = models.message("PointsAgainst", n.getName());
        return null;
    }

    // ---------------------------------------------------------------------
    // Entries

    @Override
    @Nonnull
    Block getBlock() {
        Block b = blockOrNull();
        if (b == null) {
            throw new IllegalStateException("entry into track with no Block: " + describe());
        }
        return b;
    }

    /**
     * @return the piece of track this entry is at
     */
    @Nonnull
    LayoutTrack piece() {
        return piece;
    }

    @CheckForNull
    Block blockOrNull() {
        return blockIn(models.snapshot());
    }

    @CheckForNull
    private Block blockIn(TrackSnapshot snap) {
        switch (kind) {
            case SEGMENT:
                return blockOf(snap, (TrackSegment) piece);
            case NODE:
                return blockOf(snap, piece, Objects.requireNonNull(from));
            case DECK: {
                TrackSnapshot.Deck d = snap.deck(piece);
                return d == null ? null : d.block;
            }
            default:
                return blockOf(snap, piece, Objects.requireNonNull(to));
        }
    }

    /**
     * Where a segment's end leads, past anchors and edge connectors.
     *
     * @return the entry beyond, or null at the end of the track
     */
    @CheckForNull
    private LayoutEntry beyond(TrackSnapshot snap, TrackSegment s, int e) {
        LayoutTrack c = connectOf(snap, s, e);
        TrackSnapshot.Point pp = (c == null) ? null : snap.point(c);
        if (pp != null) {
            if (pp.type != PositionablePoint.PointType.ANCHOR
                    && pp.type != PositionablePoint.PointType.EDGE_CONNECTOR) {
                return null;
            }
            TrackSegment u;
            PositionablePoint linked = null;
            if (pp.connect1 == s) {
                u = pp.connect2; // for an edge connector, through the linked one
                if (pp.type == PositionablePoint.PointType.EDGE_CONNECTOR) {
                    linked = pp.linked;
                }
            } else {
                u = pp.connect1;
            }
            if (u == null) {
                return null;
            }
            int f = endAt(snap, u, c, linked, HitPointType.POS_POINT, u == s ? e : 0);
            if (f == 0) {
                return null;
            }
            return segment(models, u, f);
        }
        HitPointType type = typeOf(snap, s, e);
        if (c != null && type != null && isNode(snap, c)) {
            Port p = portOf(c, type);
            if (p != null) {
                return node(models, c, p);
            }
        }
        if (c != null && snap.deck(c) != null) {
            int i = deckIndex(c, type);
            if (i >= 0) {
                return deck(models, c, i);
            }
        }
        return null;
    }

    /**
     * Is this segment end at a piece the simulator can't follow?
     */
    private static boolean unsupportedAt(TrackSnapshot snap, TrackSegment s, int e) {
        LayoutTrack c = connectOf(snap, s, e);
        if (c == null) {
            return false;
        }
        TrackSnapshot.Point pp = snap.point(c);
        if (pp != null) {
            return pp.type == PositionablePoint.PointType.NONE;
        }
        HitPointType type = typeOf(snap, s, e);
        TrackSnapshot.Deck d = snap.deck(c);
        if (d != null) {
            return d.block == null || deckIndex(c, type) < 0;
        }
        return !isNode(snap, c) || type == null || portOf(c, type) == null;
    }

    @Override
    @CheckForNull
    TrackEntry reverse() {
        TrackSnapshot snap = models.snapshot();
        switch (kind) {
            case SEGMENT:
                return beyond(snap, (TrackSegment) piece, end);
            case NODE: {
                Port p = Objects.requireNonNull(from);
                TrackSegment s = segmentAt(snap, piece, p);
                if (s == null) {
                    return null;
                }
                int f = endAt(snap, s, piece, null, typeOf(piece, p), 0);
                return f == 0 ? null : segment(models, s, f);
            }
            case DECK: {
                TrackSnapshot.Deck d = snap.deck(piece);
                boolean turntable = aboard && d != null && !d.traverser;
                return offDeck(snap, turntable ? rayAt(snap, d, end) : end);
            }
            default:
                return inside(models, (LayoutTurnout) piece, Objects.requireNonNull(to), Objects.requireNonNull(from));
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * A Block can be drawn on more than one panel, and a panel showing only
     * part of the layout may draw it as far as an end bumper, or a track end
     * with nothing connected, where the track really goes on. If this
     * drawing ends in the Block, and another panel draws the same Block
     * entered from the same neighbouring Block going on, that drawing is
     * followed instead.
     */
    @Override
    @Nonnull
    Passage follow() {
        Passage p = followDrawing();
        if (p.stop != Passage.Stop.END_OF_TRACK) {
            return p;
        }
        TrackSnapshot snap = models.snapshot();
        Block block = blockIn(snap);
        TrackEntry rev = reverse();
        Block from = (rev instanceof LayoutEntry) ? ((LayoutEntry) rev).blockIn(snap) : null;
        if (block == null || from == null) {
            return p;
        }
        LayoutEditor panel = snap.panel(piece);
        for (LayoutEntry other : entriesInto(models, block, from)) {
            if (snap.panel(other.piece) != panel) {
                Passage q = other.followDrawing();
                if (q.stop != Passage.Stop.END_OF_TRACK) {
                    return new Passage(this, q.length, q.route, q.next, q.back, q.stop, q.reason);
                }
            }
        }
        return p;
    }

    /**
     * Follow this drawing only, through the Block to its far end.
     *
     * @return the passage as this drawing has it
     */
    @Nonnull
    Passage followDrawing() {
        TrackSnapshot snap = models.snapshot();
        Block block = blockIn(snap);
        List<Object> steps = new ArrayList<>();
        if (block == null) {
            return new Passage(this, TrackModels.DEFAULT_LENGTH_MM, new LayoutRoute(null, steps, new double[0]), null, null,
                    Passage.Stop.BLOCKED, models.message("TrackWithoutBlock", piece.getName()));
        }
        if (kind == Kind.DECK) {
            return followDeck(snap, block);
        }
        Set<Object> seen = new HashSet<>();
        LayoutEntry at = this;
        while (true) {
            if (!seen.add(at.key())) {
                return blocked(block, steps, models.message("TrackLoops", models.name(block)));
            }
            if (at.kind == Kind.SEGMENT) {
                TrackSegment s = (TrackSegment) at.piece;
                if (blockOf(snap, s) != block) {
                    return blocked(block, steps, models.message("TrackWithoutBlock", s.getName()));
                }
                steps.add(new SegmentStep(s, at.end));
                int far = 3 - at.end;
                LayoutEntry back = segment(models, s, far);
                if (unsupportedAt(snap, s, far)) {
                    return blocked(block, steps, models.message("TrackNotFollowed",
                            Objects.requireNonNull(connectOf(snap, s, far)).getName()));
                }
                LayoutEntry next = beyond(snap, s, far);
                if (next == null) {
                    return end(block, steps, back);
                }
                if (next.kind == Kind.DECK && next.blockIn(snap) == block) {
                    return blocked(block, steps, models.message("DeckNeedsOwnBlock", next.piece.getName()));
                }
                if (next.blockIn(snap) != block) {
                    return boundary(block, steps, next, back);
                }
                at = next;
            } else {
                Port p = Objects.requireNonNull(at.from);
                Port q;
                if (at.kind == Kind.INSIDE) {
                    q = Objects.requireNonNull(at.to);
                    Message[] why = new Message[1];
                    if (wayThrough(snap, at.piece, p, why) != q) {
                        return blocked(block, steps, models.message("PointsMovedUnderTrain", at.piece.getName()));
                    }
                } else {
                    Message[] why = new Message[1];
                    q = wayThrough(snap, at.piece, p, why);
                    if (q == null) {
                        return blocked(block, steps, why[0]);
                    }
                }
                steps.add(new NodeStep(at.piece, p, q));
                if (at.kind == Kind.NODE && blockOf(snap, at.piece, q) != block) {
                    // a crossover with a Block boundary inside it
                    return boundary(block, steps, inside(models, (LayoutTurnout) at.piece, p, q),
                            inside(models, (LayoutTurnout) at.piece, q, p));
                }
                LayoutEntry back = node(models, at.piece, q);
                TrackSegment s = segmentAt(snap, at.piece, q);
                if (s == null) {
                    return end(block, steps, back);
                }
                int f = endAt(snap, s, at.piece, null, typeOf(at.piece, q), 0);
                if (f == 0) {
                    return end(block, steps, back);
                }
                LayoutEntry next = segment(models, s, f);
                if (blockOf(snap, s) != block) {
                    return boundary(block, steps, next, back);
                }
                at = next;
            }
        }
    }

    /**
     * The entry into the Block of a deck's ray or slot, running off the deck.
     *
     * @param snap  the snapshot
     * @param track the ray's or slot's connection index, or -1
     * @return the entry, or null if there is no track there
     */
    @CheckForNull
    private LayoutEntry offDeck(TrackSnapshot snap, int track) {
        TrackSnapshot.Deck d = snap.deck(piece);
        TrackSnapshot.Deck.Track t = (d == null || track < 0) ? null : d.tracks.get(track);
        TrackSegment s = (t == null) ? null : t.connect;
        if (s == null) {
            return null;
        }
        int f = endAt(snap, s, piece, null, deckType(piece, track), 0);
        return f == 0 ? null : segment(models, s, f);
    }

    /**
     * Across a turntable or traverser deck, as it is lined up now.
     */
    private Passage followDeck(TrackSnapshot snap, Block block) {
        TrackSnapshot.Deck d = Objects.requireNonNull(snap.deck(piece), "a deck in the snapshot");
        if (!d.traverser) {
            return followBridge(snap, d, block);
        }
        int rear;
        int exit;
        if (!aboard) {
            // running onto the deck: only from the track it is lined up with
            if (!linesUpWith(snap, d, end)) {
                List<Object> none = new ArrayList<>();
                return blocked(block, none, models.message("DeckNotLinedUp", piece.getName()));
            }
            rear = end;
            exit = across(d, end);
        } else {
            int at = linedUp(snap, d);
            if (at < 0) {
                rear = end;
                exit = -1; // lined up with nothing: the train can't leave
            } else {
                int side = (end < 0) ? 0 : (end & 1);
                rear = 2 * at + side;
                exit = 2 * at + 1 - side;
                if (!d.tracks.containsKey(rear)) {
                    rear = -1;
                }
            }
        }
        LayoutEntry entry = aboard ? aboard(models, piece, rear) : this;
        LayoutEntry back;
        if (exit >= 0) {
            back = deck(models, piece, exit); // about to run on from the track at the far end
        } else if (rear >= 0 && (!aboard || linedUp(snap, d) >= 0)) {
            // no track at the far end: a train there is already on the deck, its rear facing nothing
            back = aboard(models, piece, rear ^ 1);
        } else {
            back = null; // lined up with nothing: there is no way back on
        }
        return acrossDeck(snap, block, entry, new DeckStep(piece, rear, exit, -1), exit, back);
    }

    /**
     * Across a turntable's bridge, as it is turned now: from the ray at the
     * end the train's rear faces to the ray at the other end, if there is
     * one.
     */
    private Passage followBridge(TrackSnapshot snap, TrackSnapshot.Deck d, Block block) {
        int at = linedUp(snap, d);
        int rearEnd;
        if (aboard) {
            rearEnd = end;
        } else {
            // running onto the bridge: only from a ray at one of its ends
            if (at < 0 || (end != at && end != across(d, at))) {
                List<Object> none = new ArrayList<>();
                return blocked(block, none, models.message("DeckNotLinedUp", piece.getName()));
            }
            rearEnd = endFacing(d, end);
        }
        int rear = rayAt(snap, d, rearEnd);
        int exit = rayAt(snap, d, 1 - rearEnd);
        LayoutEntry back;
        if (exit >= 0) {
            back = deck(models, piece, exit); // about to run on from the ray at the far end
        } else if (at >= 0) {
            back = aboard(models, piece, 1 - rearEnd); // no ray there: a train already on the bridge, facing it
        } else {
            back = null; // lined up with nothing: there is no way back on
        }
        return acrossDeck(snap, block, this, new DeckStep(piece, rear, exit, rearEnd), exit, back);
    }

    /**
     * The passage across a deck, once the way across is known.
     */
    private Passage acrossDeck(TrackSnapshot snap, Block block, LayoutEntry entry, DeckStep step, int exit,
            @CheckForNull LayoutEntry back) {
        List<Object> steps = new ArrayList<>();
        steps.add(step);
        LayoutRoute route = new LayoutRoute(block, steps, new double[0]);
        double length = models.length(block, 0);
        LayoutEntry next = offDeck(snap, exit);
        if (next != null && next.blockIn(snap) == block) {
            return blocked(block, steps, models.message("DeckNeedsOwnBlock", piece.getName()));
        }
        if (next == null) {
            return new Passage(entry, length, route, null, back, Passage.Stop.END_OF_TRACK,
                    models.message("EndOfTrack", models.name(block)));
        }
        return new Passage(entry, length, route, next, back, Passage.Stop.NONE, null);
    }

    /**
     * Which end of this turntable's bridge faces a ray it is lined up with.
     *
     * @param d     the turntable's deck
     * @param track the ray's connection index
     * @return 0 for end A, 1 for end B
     */
    private int endFacing(TrackSnapshot.Deck d, int track) {
        TrackSnapshot.Deck.Track t = d.tracks.get(track);
        return (t == null) ? 0 : models.bridgeEnds().endFacing(piece, t.angle);
    }

    /**
     * The ray one end of this turntable's bridge faces, if the bridge is
     * lined up.
     *
     * @param snap the snapshot
     * @param d    the turntable's deck
     * @param e    0 for end A, 1 for end B
     * @return the ray's connection index, or -1 if the bridge is lined up
     *         with nothing or there is no ray at that end
     */
    private int rayAt(TrackSnapshot snap, TrackSnapshot.Deck d, int e) {
        int at = linedUp(snap, d);
        TrackSnapshot.Deck.Track lined = d.tracks.get(at);
        if (lined == null) {
            return -1;
        }
        double angle = models.bridgeEnds().angleOf(piece, e);
        if (Double.isNaN(angle)) {
            angle = lined.angle + 180.0 * e; // not seen turning: end A at the ray it is lined up with, as drawn
        }
        for (TrackSnapshot.Deck.Track t : d.tracks.values()) {
            if (BridgeEnds.apart(t.angle, angle) <= 1.0 && (t.index == at || t.index == across(d, at))) {
                return t.index;
            }
        }
        return -1;
    }

    private Passage boundary(Block block, List<Object> steps, LayoutEntry next, LayoutEntry back) {
        return new Passage(this, models.length(block, 0), new LayoutRoute(block, steps, drawn(steps)), next, back,
                Passage.Stop.NONE, null);
    }

    private Passage end(Block block, List<Object> steps, LayoutEntry back) {
        return new Passage(this, models.length(block, 0), new LayoutRoute(block, steps, drawn(steps)), null, back,
                Passage.Stop.END_OF_TRACK, models.message("EndOfTrack", models.name(block)));
    }

    private Passage blocked(Block block, List<Object> steps, Message reason) {
        return new Passage(this, models.length(block, 0), new LayoutRoute(block, steps, drawn(steps)), null, null,
                Passage.Stop.BLOCKED, reason);
    }

    /**
     * @param steps the steps of a way through a Block
     * @return the drawn length before each step, and in all at the end; or
     *         none if the segments' drawn lengths aren't known
     */
    @Nonnull
    private double[] drawn(List<Object> steps) {
        TrackSnapshot snap = models.snapshot();
        double[] at = new double[steps.size() + 1];
        for (int i = 0; i < steps.size(); i++) {
            double d = 0.0;
            if (steps.get(i) instanceof SegmentStep) {
                TrackSnapshot.Segment seg = snap.segment(((SegmentStep) steps.get(i)).segment);
                d = seg == null ? 0.0 : seg.drawnLength;
            }
            at[i + 1] = at[i] + d;
        }
        return at[steps.size()] > 0.0 ? at : new double[0];
    }

    private Object key() {
        return java.util.Arrays.asList(kind, piece, end, from, to, aboard);
    }

    @Override
    String describe() {
        switch (kind) {
            case SEGMENT:
                return "segment " + piece.getName() + " end " + end;
            case NODE:
                return piece.getName() + " at " + from;
            case DECK:
                return piece.getName() + (aboard ? " deck, rear at " : " from ") + end;
            default:
                return piece.getName() + " " + from + " to " + to;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof LayoutEntry)) {
            return false;
        }
        LayoutEntry e = (LayoutEntry) o;
        return e.kind == kind && e.piece == piece && e.end == end && e.from == from && e.to == to
                && e.aboard == aboard;
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, piece, end, from, to, aboard);
    }

    // ---------------------------------------------------------------------
    // Routes

    /** Running along a segment from one end. */
    static final class SegmentStep {

        final TrackSegment segment;
        final int end;

        SegmentStep(TrackSegment segment, int end) {
            this.segment = segment;
            this.end = end;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof SegmentStep && ((SegmentStep) o).segment == segment && ((SegmentStep) o).end == end;
        }

        @Override
        public int hashCode() {
            return Objects.hash(segment, end);
        }
    }

    /**
     * Where along a way through a Block it first changed: how far from where
     * the Block is entered the first piece is whose way now differs, as a part
     * of the way's length taken from the segments' drawn lengths.
     *
     * @param models the track models, for the drawing
     * @param was    the way the train was taking
     * @param now    the way as the turnouts are set now
     * @param length the way's length, mm
     * @return the distance, mm, or -1 if it can't be told (not a Layout
     *         Editor way, or no drawn lengths)
     */
    static double changedAt(TrackModels models, Route was, Route now, double length) {
        if (!(was instanceof LayoutRoute) || !(now instanceof LayoutRoute)) {
            return -1.0;
        }
        List<Object> a = ((LayoutRoute) was).steps;
        List<Object> b = ((LayoutRoute) now).steps;
        int k = 0;
        while (k < a.size() && k < b.size() && a.get(k).equals(b.get(k))) {
            k++;
        }
        TrackSnapshot snap = models.snapshot();
        double before = 0.0;
        double total = 0.0;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) instanceof SegmentStep) {
                TrackSnapshot.Segment seg = snap.segment(((SegmentStep) a.get(i)).segment);
                double d = seg == null ? 0.0 : seg.drawnLength;
                total += d;
                if (i < k) {
                    before += d;
                }
            }
        }
        if (!(total > 0.0)) {
            return -1.0;
        }
        return length * before / total;
    }

    /** Running through a turnout, slip or crossing from one point to another. */
    static final class NodeStep {

        final LayoutTrack node;
        final Port from;
        final Port to;

        NodeStep(LayoutTrack node, Port from, Port to) {
            this.node = node;
            this.from = from;
            this.to = to;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof NodeStep)) {
                return false;
            }
            NodeStep n = (NodeStep) o;
            return n.node == node && n.from == from && n.to == to;
        }

        @Override
        public int hashCode() {
            return Objects.hash(node, from, to);
        }

        /**
         * Do two ways through the same piece foul each other? Only the two
         * straight routes of a crossover don't; every other pair of different
         * ways through a piece shares or crosses track.
         *
         * @param other the other way through the same piece
         * @return true if the two ways foul each other
         */
        boolean fouls(NodeStep other) {
            Set<Port> mine = Set.of(from, to);
            Set<Port> theirs = Set.of(other.from, other.to);
            if (mine.equals(theirs)) {
                return false; // the same track: positions decide
            }
            if (node instanceof LayoutTurnout && ((LayoutTurnout) node).isTurnoutTypeXover()) {
                Set<Port> ab = Set.of(Port.A, Port.B);
                Set<Port> cd = Set.of(Port.C, Port.D);
                if ((mine.equals(ab) && theirs.equals(cd)) || (mine.equals(cd) && theirs.equals(ab))) {
                    return false;
                }
            }
            return true;
        }
    }

    /** Across a turntable or traverser deck, from the track its rear faces to the one ahead. */
    static final class DeckStep {

        final LayoutTrack deck;
        final int from;
        final int to;
        /** For a turntable, the end of the bridge the rear faces (0 for end A, 1 for end B); -1 for a traverser. */
        final int rearEnd;

        DeckStep(LayoutTrack deck, int from, int to, int rearEnd) {
            this.deck = deck;
            this.from = from;
            this.to = to;
            this.rearEnd = rearEnd;
        }

        /**
         * @return the same step taken the other way
         */
        DeckStep reversed() {
            return new DeckStep(deck, to, from, (rearEnd < 0) ? -1 : 1 - rearEnd);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof DeckStep)) {
                return false;
            }
            DeckStep d = (DeckStep) o;
            return d.deck == deck && d.from == from && d.to == to && d.rearEnd == rearEnd;
        }

        @Override
        public int hashCode() {
            return Objects.hash(deck, from, to, rearEnd);
        }
    }

    /** The pieces followed through one Block, in order. */
    static final class LayoutRoute implements Route {

        @CheckForNull
        final Block block;
        final List<Object> steps;
        /** The drawn length before each step, and in all at the end; none if not known. */
        final double[] at;

        LayoutRoute(@CheckForNull Block block, List<Object> steps, @Nonnull double[] at) {
            this.block = block;
            this.steps = steps;
            this.at = at;
        }

        LayoutRoute(@CheckForNull Block block, List<Object> steps) {
            this(block, steps, new double[0]);
        }

        @Override
        public boolean sameAs(@Nonnull Route other) {
            return other instanceof LayoutRoute && ((LayoutRoute) other).block == block
                    && ((LayoutRoute) other).steps.equals(steps);
        }

        @Override
        public boolean reverseOf(@Nonnull Route other) {
            return other instanceof LayoutRoute && ((LayoutRoute) other).reversed().sameAs(this);
        }

        @Override
        public boolean fouls(@Nonnull Route other) {
            if (!(other instanceof LayoutRoute) || sameAs(other) || reverseOf(other)) {
                return false;
            }
            LayoutRoute o = (LayoutRoute) other;
            for (Object a : steps) {
                for (Object b : o.steps) {
                    if (a instanceof SegmentStep && b instanceof SegmentStep
                            && ((SegmentStep) a).segment == ((SegmentStep) b).segment && block == o.block) {
                        return true;
                    }
                    if (a instanceof NodeStep && b instanceof NodeStep && ((NodeStep) a).node == ((NodeStep) b).node
                            && ((NodeStep) a).fouls((NodeStep) b)) {
                        return true;
                    }
                    if (a instanceof DeckStep && b instanceof DeckStep && ((DeckStep) a).deck == ((DeckStep) b).deck) {
                        return true; // one deck, one track
                    }
                }
            }
            return false;
        }

        @Override
        @Nonnull
        public double[][] foulingPieces(@Nonnull Route other) {
            if (!(other instanceof LayoutRoute)) {
                return new double[0][];
            }
            LayoutRoute o = (LayoutRoute) other;
            double[] a = at;
            double[] b = o.at;
            if (a.length == 0 || b.length == 0) {
                return new double[0][];
            }
            double la = a[a.length - 1];
            double lb = b[b.length - 1];
            List<double[]> pieces = new ArrayList<>();
            for (int i = 0; i < steps.size(); i++) {
                for (int j = 0; j < o.steps.size(); j++) {
                    Object x = steps.get(i);
                    Object y = o.steps.get(j);
                    if (x instanceof SegmentStep && y instanceof SegmentStep
                            && ((SegmentStep) x).segment == ((SegmentStep) y).segment && block == o.block) {
                        boolean opposite = ((SegmentStep) x).end != ((SegmentStep) y).end;
                        pieces.add(new double[]{a[i] / la, a[i + 1] / la, b[j] / lb, b[j + 1] / lb,
                            opposite ? 1 : 0});
                    } else if (x instanceof NodeStep && y instanceof NodeStep
                            && ((NodeStep) x).node == ((NodeStep) y).node && ((NodeStep) x).fouls((NodeStep) y)) {
                        pieces.add(new double[]{a[i] / la, a[i] / la, b[j] / lb, b[j] / lb, 0});
                    }
                }
            }
            return pieces.toArray(new double[0][]);
        }

        @Override
        @Nonnull
        public Route reversed() {
            List<Object> r = new ArrayList<>();
            for (int i = steps.size() - 1; i >= 0; i--) {
                Object s = steps.get(i);
                if (s instanceof SegmentStep) {
                    r.add(new SegmentStep(((SegmentStep) s).segment, 3 - ((SegmentStep) s).end));
                } else if (s instanceof DeckStep) {
                    r.add(((DeckStep) s).reversed());
                } else {
                    NodeStep n = (NodeStep) s;
                    r.add(new NodeStep(n.node, n.to, n.from));
                }
            }
            double[] a = at;
            double[] ra = new double[a.length];
            if (a.length > 0) {
                double total = a[a.length - 1];
                for (int i = 0; i < a.length; i++) {
                    ra[i] = total - a[a.length - 1 - i];
                }
            }
            return new LayoutRoute(block, r, ra);
        }
    }

    // ---------------------------------------------------------------------
    // Finding where a Block is entered, for placing a train

    /**
     * Every place on a drawing where a Block is entered from a neighbouring
     * Block, or from the end of the track.
     *
     * @param models the layout's track models
     * @param block  the Block
     * @param from   the neighbouring Block, or null for the end of the track
     * @return the entries
     */
    static List<LayoutEntry> entriesInto(TrackModels models, Block block, @CheckForNull Block from) {
        TrackSnapshot snap = models.snapshot();
        List<LayoutEntry> result = new ArrayList<>();
        for (LayoutTrack t : snap.pieces()) {
            if (t instanceof TrackSegment) {
                TrackSegment s = (TrackSegment) t;
                if (blockOf(snap, s) != block) {
                    continue;
                }
                for (int e = 1; e <= 2; e++) {
                    LayoutEntry entry = segment(models, s, e);
                    TrackEntry rev = entry.reverse();
                    Block other = (rev == null) ? null : ((LayoutEntry) rev).blockIn(snap);
                    if (other != block && other == from && !unsupportedAt(snap, s, e)) {
                        add(result, entry);
                    }
                }
            } else if (snap.deck(t) != null) {
                TrackSnapshot.Deck d = Objects.requireNonNull(snap.deck(t));
                if (d.block != block) {
                    continue;
                }
                for (TrackSnapshot.Deck.Track x : d.tracks.values()) {
                    Block other = (x.connect == null) ? null : blockOf(snap, x.connect);
                    if (x.connect != null && other != block && other == from) {
                        add(result, deck(models, t, x.index));
                    }
                }
            } else if (isNode(snap, t)) {
                for (Port p : Port.values()) {
                    if (blockOf(snap, t, p) != block) {
                        continue;
                    }
                    TrackSegment s = segmentAt(snap, t, p);
                    Block other = (s == null) ? null : blockOf(snap, s);
                    if (other != block && other == from && s != null) {
                        add(result, node(models, t, p));
                    }
                }
                TrackSnapshot.Node x = snap.node(t);
                if (x != null && x.isCrossover()) {
                    for (int state : new int[]{Turnout.CLOSED, Turnout.THROWN}) {
                        for (Port p : Port.values()) {
                            Port q = wayThroughCrossover(x.type, state, p);
                            if (q != null && blockOf(snap, t, q) == block && blockOf(snap, t, p) != block
                                    && blockOf(snap, t, p) == from) {
                                add(result, inside(models, (LayoutTurnout) t, p, q));
                            }
                        }
                    }
                }
            }
        }
        return result;
    }

    private static void add(List<LayoutEntry> list, LayoutEntry e) {
        if (!list.contains(e)) {
            list.add(e);
        }
    }
}
