package jmri.jmrit.display.layoutEditor;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.trainrecord.RosterMomentum;
import jmri.jmrit.trainrecord.TrainPositionEstimate;
import jmri.jmrit.trainrecord.TrainPositionEstimator;
import jmri.util.MathUtil;
import jmri.util.ThreadingUtil;

/**
 * Draws on a Layout Editor panel each train that train tracking knows, along
 * the track of the Blocks it is in: in a colour of its own, solid where JMRI
 * is sure of it and dashed, and fainter, where it is not, with an arrowhead
 * at its front and its name. When JMRI doesn't know which end is the front,
 * or which way the train faces, a "?" is shown instead of the arrowhead.
 * Hidden track is not drawn on, as Layout Editor itself doesn't draw it
 * outside edit mode; it still counts in working out which Blocks meet.
 * <p>
 * Off unless chosen; kept for each panel in the user's preferences.
 * <p>
 * Used on the layout thread (Swing thread), where train records are kept.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
class TrainFootprints {

    private static final Color[] COLOURS = {
        new Color(0, 90, 200), // blue
        new Color(130, 0, 170), // purple
        new Color(0, 140, 140), // teal
        new Color(150, 90, 0), // brown
        new Color(200, 0, 140), // magenta
        new Color(0, 60, 110), // navy
        new Color(90, 90, 90), // grey
        new Color(100, 70, 200), // violet
    };

    private final LayoutEditor editor;
    private final PropertyChangeListener listener = this::changed;
    private TrainRecordManager listeningTo = null;
    private final Set<TrainRecord> recordsListenedTo = new HashSet<>();
    private final RosterMomentum momentum = new RosterMomentum();
    private boolean redrawPending = false;
    /**
     * The choices of how often to redraw the panel while a train drawn is
     * moving within its Block, in milliseconds: 0, the default, redraws only
     * when a train changes Block, as before.
     */
    static final int[] MOVING_REDRAW_CHOICES = {0, 500, 1000, 2000};
    private javax.swing.Timer movingRedraw = null;
    private boolean moving = false;

    TrainFootprints(@Nonnull LayoutEditor editor) {
        this.editor = editor;
    }

    private String getRef() {
        return "ShowTrainFootprints__" + editor.getWindowFrameRef();
    }

    /**
     * @param value true to draw the trains train tracking knows
     */
    void setShown(boolean value) {
        InstanceManager.getOptionalDefault(UserPreferencesManager.class)
                .ifPresent(p -> p.setCheckboxPreferenceState(getRef(), value));
        editor.redrawPanel();
    }

    /**
     * @return true if the trains train tracking knows are drawn
     */
    boolean isShown() {
        return InstanceManager.getOptionalDefault(UserPreferencesManager.class)
                .map(p -> p.getCheckboxPreferenceState(getRef(), false)).orElse(false);
    }

    /**
     * Stop listening to train tracking.
     */
    void dispose() {
        listen(null);
        keepRedrawing(false);
    }

    private String getMovingRedrawRef() {
        return "RedrawMovingTrains__" + editor.getWindowFrameRef();
    }

    /**
     * @param ms how often to redraw the panel while a train drawn is moving
     *           within its Block, in milliseconds; 0 to redraw only when a
     *           train changes Block
     */
    void setMovingRedrawMs(int ms) {
        InstanceManager.getOptionalDefault(UserPreferencesManager.class)
                .ifPresent(p -> p.setProperty(TrainFootprints.class.getName(), getMovingRedrawRef(),
                        Integer.toString(Math.max(0, ms))));
        if (movingRedraw != null) {
            movingRedraw.stop();
            movingRedraw = null;
        }
        editor.redrawPanel();
    }

    /**
     * @return how often the panel is redrawn while a train drawn is moving
     *         within its Block, in milliseconds; 0, the default, if only when
     *         a train changes Block
     */
    int getMovingRedrawMs() {
        Object value = InstanceManager.getOptionalDefault(UserPreferencesManager.class)
                .map(p -> p.getProperty(TrainFootprints.class.getName(), getMovingRedrawRef())).orElse(null);
        if (value == null) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(value.toString().trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void keepRedrawing(boolean trainMoving) {
        int ms = trainMoving ? getMovingRedrawMs() : 0;
        boolean on = ms > 0;
        if (on && movingRedraw == null) {
            movingRedraw = new javax.swing.Timer(ms, e -> editor.redrawPanel());
            movingRedraw.setRepeats(false); // each redraw starts the next only while a train still moves
            movingRedraw.start();
        } else if (on && !movingRedraw.isRunning()) {
            movingRedraw.restart();
        } else if (!on && movingRedraw != null) {
            movingRedraw.stop();
        }
    }

    private void listen(@CheckForNull TrainRecordManager manager) {
        if (listeningTo != manager) {
            if (listeningTo != null) {
                listeningTo.removePropertyChangeListener(listener);
            }
            listeningTo = manager;
            if (manager != null) {
                manager.addPropertyChangeListener(listener);
            }
        }
        Set<TrainRecord> now = manager == null ? Set.of() : new HashSet<>(manager.getRecords());
        for (TrainRecord r : new ArrayList<>(recordsListenedTo)) {
            if (!now.contains(r)) {
                r.removePropertyChangeListener(listener);
                recordsListenedTo.remove(r);
            }
        }
        for (TrainRecord r : now) {
            if (recordsListenedTo.add(r)) {
                r.addPropertyChangeListener(listener);
            }
        }
    }

    private void changed(PropertyChangeEvent e) {
        if (TrainRecord.PROPERTY_COMMAND.equals(e.getPropertyName())) {
            return; // a speed command alone changes nothing drawn
        }
        if (!redrawPending) {
            redrawPending = true;
            ThreadingUtil.runOnGUIEventually(() -> {
                redrawPending = false;
                editor.redrawPanel();
            });
        }
    }

    /**
     * Draw the trains, if chosen.
     *
     * @param g2 where to draw
     */
    void paint(@Nonnull Graphics2D g2) {
        moving = false;
        try {
            paintTrains(g2);
        } finally {
            keepRedrawing(moving);
        }
    }

    private void paintTrains(Graphics2D g2) {
        if (!isShown()) {
            listen(null);
            return;
        }
        TrainRecordManager manager = InstanceManager.getNullableDefault(TrainRecordManager.class);
        listen(manager);
        if (manager == null) {
            return;
        }
        List<TrainRecord> records = manager.getRecords();
        if (records.isEmpty()) {
            return;
        }
        Track track = new Track(editor);
        Stroke oldStroke = g2.getStroke();
        Color oldColor = g2.getColor();
        Font oldFont = g2.getFont();
        int i = 0;
        for (TrainRecord r : records) {
            if (r.isPlaced() && !r.getBlocks().isEmpty()) {
                paint(g2, r, COLOURS[i % COLOURS.length], track);
            }
            i++;
        }
        g2.setStroke(oldStroke);
        g2.setColor(oldColor);
        g2.setFont(oldFont);
    }

    private void paint(Graphics2D g2, TrainRecord r, Color colour, Track track) {
        List<Block> blocks = r.getBlocks();
        Block behind = behind(r, blocks);
        Block ahead = behind == null ? ahead(r, blocks) : null;
        Set<Leg> route = track.route(blocks, behind != null ? behind : ahead);
        TrainRecord.Confidence confidence = r.getConfidence();
        boolean sure = confidence == TrainRecord.Confidence.CONFIRMED;
        float width = lineWidth();
        Front front = !r.isFrontKnown() ? null
                : ahead != null ? track.frontTowards(blocks, ahead) : track.front(blocks, behind);

        // the train, its length back from its front along the way it is set; or, where that can't be worked out,
        // the way set through its Blocks
        int alpha = sure ? 190 : confidence == TrainRecord.Confidence.LOST ? 70 : 130;
        g2.setColor(new Color(colour.getRed(), colour.getGreen(), colour.getBlue(), alpha));
        g2.setStroke(sure
                ? new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND)
                : new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f,
                        new float[]{width * 1.5f, width}, 0f));
        Body body = null;
        if (front != null) {
            Double length = r.getPlacingLength();
            Double back = frontBackMm(r, blocks);
            if (length != null || back != null) {
                body = track.body(front, route, blocks, length, back == null ? 0 : back);
            }
        }
        Point2D nameAt;
        if (body != null) {
            front = body.front;
            // the arrowhead is drawn in the train's own shade: keep the line out from under it, so the two don't
            // overlap and show darker
            Shape oldClip = g2.getClip();
            java.awt.geom.Area clip = new java.awt.geom.Area(oldClip != null ? oldClip
                    : new java.awt.Rectangle(-100000, -100000, 200000, 200000));
            clip.subtract(new java.awt.geom.Area(arrowHead(front, width)));
            g2.setClip(clip);
            g2.draw(body.path);
            g2.setClip(oldClip);
            nameAt = body.middle;
        } else {
            boolean drawn = false;
            for (Leg leg : track.legs) {
                if (!leg.hidden && route.contains(leg)) {
                    g2.draw(leg.shape);
                    drawn = true;
                }
            }
            if (!drawn) {
                return; // not on this panel
            }
            nameAt = track.middle(blocks.get(0), route);
        }

        // its front, and the way it faces, and its name
        String name = r.getName();
        if (!sure && confidence != null) {
            name = Bundle.getMessage("TrainFootprintUnsure", name,
                    Bundle.getMessage("TrainFootprint" + confidence.name()));
        }
        g2.setFont(g2.getFont().deriveFont(Font.BOLD, 12f));
        if (front != null) {
            g2.fill(arrowHead(front, width)); // in the train's own shade, so it reads as the end of the train
        }
        g2.setColor(colour);
        if (front == null) {
            name = Bundle.getMessage("TrainFootprintDirectionUnknown", name);
        }
        if (nameAt == null) {
            return;
        }
        int textWidth = g2.getFontMetrics().stringWidth(name);
        g2.drawString(name, (float) (nameAt.getX() - textWidth / 2.0), (float) (nameAt.getY() - width));
    }

    /**
     * How far short of the far end of the way set through its front Block a
     * train's front is, from train tracking's estimate of how far it has gone
     * into that Block: the middle of the estimate.
     *
     * @return the distance in millimetres, or null if there is no estimate
     */
    @CheckForNull
    private Double frontBackMm(TrainRecord r, List<Block> blocks) {
        TrainPositionEstimate e = TrainPositionEstimator.estimate(r, momentum.of(r.getFirstRosterEntry()),
                System.nanoTime());
        Block first = blocks.get(0);
        if (e == null || e.getBlock() != first || e.getEnd() != TrainRecord.End.FRONT || first.getLengthMm() <= 0) {
            return null;
        }
        if (e.getMaxSpeed() > 0 && !e.isLimitedByBlock()) {
            moving = true;
        }
        double gone = (e.getMinMm() + e.getMaxMm()) / 2;
        return Math.max(0, first.getLengthMm() - gone);
    }

    private float lineWidth() {
        LayoutTrackDrawingOptions o = editor.getLayoutTrackDrawingOptions();
        return Math.max(o.getMainBlockLineWidth(), o.getSideBlockLineWidth()) + 6f;
    }

    /**
     * @return the Block behind the front Block: the next of the train's
     *         Blocks, else the one its front entered its only Block from;
     *         else, for an only Block it was not seen to enter, as one with
     *         no detector, the Block its rear went on into from there and
     *         has left since: it came back from that one; null if not known,
     *         or it is the Block beyond its front that is known
     *         ({@link #ahead})
     */
    @CheckForNull
    static Block behind(TrainRecord r, List<Block> blocks) {
        if (blocks.size() > 1) {
            return blocks.get(1);
        }
        return neighbour(r, blocks.get(0), false);
    }

    /**
     * @return the Block beyond the front of a train in one Block that ran rear
     *         first: the Block its rear entered its Block from, or the one
     *         its front went on into and has come back out of; null if not
     *         known, or it is in more Blocks than one
     */
    @CheckForNull
    static Block ahead(TrainRecord r, List<Block> blocks) {
        return blocks.size() == 1 ? neighbour(r, blocks.get(0), true) : null;
    }

    // the neighbour the trail last tells of, if it is the one asked for: beyond the front, or behind it
    @CheckForNull
    private static Block neighbour(TrainRecord r, Block only, boolean beyondFront) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        for (int i = trail.size() - 1; i >= 0; i--) {
            TrainRecord.TrailEntry e = trail.get(i);
            if (e.getBlock() == only) {
                // the end that came in from there is the far one: the other end is towards it
                return (e.getEnd() == TrainRecord.End.REAR) == beyondFront ? e.getFrom() : null;
            }
            if (e.getFrom() == only) {
                // the end that went on in there and came back is the one towards it
                return (e.getEnd() == TrainRecord.End.FRONT) == beyondFront ? e.getBlock() : null;
            }
        }
        return null;
    }

    private static Shape arrowHead(Front front, float width) {
        double length = width * 1.5;
        double half = width * 0.8;
        double tipX = front.at.getX();
        double tipY = front.at.getY();
        double baseX = tipX - front.dx * length;
        double baseY = tipY - front.dy * length;
        Path2D.Double head = new Path2D.Double();
        head.moveTo(tipX, tipY);
        head.lineTo(baseX - front.dy * half, baseY + front.dx * half);
        head.lineTo(baseX + front.dy * half, baseY - front.dx * half);
        head.closePath();
        return head;
    }

    /**
     * A piece of track in one Block. A hidden piece is not drawn on, but
     * still joins the Blocks at its ends. A leg of a turnout that is set the
     * other way is drawn, but a train's front is not put on it.
     */
    static final class Leg {

        final Shape shape;
        final Block block;
        final Point2D end1;
        final Point2D end2;
        final boolean hidden;
        final boolean set;

        Leg(Shape shape, Block block, Point2D end1, Point2D end2, boolean hidden, boolean set) {
            this.shape = shape;
            this.block = block;
            this.end1 = end1;
            this.end2 = end2;
            this.hidden = hidden;
            this.set = set;
        }

        /** True if a train's front may be put on this leg. */
        boolean frontMayBeHere() {
            return !hidden && set;
        }
    }

    /**
     * A train drawn to its length: the line along the track it takes up,
     * where its front is, and the middle, for its name.
     */
    static final class Body {

        final Path2D path;
        final Front front;
        final Point2D middle;

        Body(Path2D path, Front front, Point2D middle) {
            this.path = path;
            this.front = front;
            this.middle = middle;
        }
    }

    /**
     * A point on the way a train is on, with the Block of the leg that
     * reaches it, and whether that leg is hidden.
     */
    static final class Step {

        final Point2D at;
        final Block block;
        final boolean hidden;

        Step(Point2D at, @CheckForNull Block block, boolean hidden) {
            this.at = at;
            this.block = block;
            this.hidden = hidden;
        }
    }

    /**
     * Where a train's front is, and the way it faces there, as a unit
     * vector.
     */
    static final class Front {

        final Point2D at;
        final double dx;
        final double dy;

        Front(Point2D at, double dx, double dy) {
            this.at = at;
            this.dx = dx;
            this.dy = dy;
        }
    }

    /**
     * The panel's track, in pieces with the Block each is in.
     */
    static final class Track {

        final List<Leg> legs = new ArrayList<>();
        // the Blocks that meet at each end of a piece
        private final Map<Long, Set<Block>> blocksAt = new HashMap<>();

        Track(LayoutEditor editor) {
            for (LayoutTrackView v : editor.getLayoutTrackViews()) {
                if (v instanceof TrackSegmentView) {
                    TrackSegmentView ts = (TrackSegmentView) v;
                    add(ts.getCentreLine(), ts.getLayoutBlock(),
                            editor.getCoords(ts.getConnect1(), ts.getType1()),
                            editor.getCoords(ts.getConnect2(), ts.getType2()), ts.isHidden(), true);
                } else if (v instanceof LayoutSlipView) {
                    slip((LayoutSlipView) v);
                } else if (v instanceof LayoutTurnoutView && ((LayoutTurnoutView) v).isTurnoutTypeXover()) {
                    crossover((LayoutTurnoutView) v);
                } else if (v instanceof LayoutTurnoutView) {
                    LayoutTurnoutView t = (LayoutTurnoutView) v;
                    Point2D c = t.getCoordsCenter();
                    // of a plain turnout set one way or the other, only the leg it is set for leads on from A
                    int state = t.getState();
                    boolean known = t.isTurnoutTypeTurnout()
                            && (state == jmri.Turnout.CLOSED || state == jmri.Turnout.THROWN);
                    boolean continuing = state == t.getContinuingSense();
                    leg(c, t.getCoordsA(), t.getLayoutBlock(), t.isHidden(), true);
                    leg(c, t.getCoordsB(), t.getLayoutBlockB(), t.isHidden(), !known || continuing);
                    leg(c, t.getCoordsC(), t.getLayoutBlockC(), t.isHidden(), !known || !continuing);
                    if (t.hasEnteringDoubleTrack() || t.isTurnoutTypeSlip()) {
                        leg(c, t.getCoordsD(), t.getLayoutBlockD(), t.isHidden(), true);
                    }
                } else if (v instanceof LevelXingView) {
                    LevelXingView x = (LevelXingView) v;
                    add(new Line2D.Double(x.getCoordsA(), x.getCoordsC()), x.getLayoutBlockAC(),
                            x.getCoordsA(), x.getCoordsC(), x.isHidden(), true);
                    add(new Line2D.Double(x.getCoordsB(), x.getCoordsD()), x.getLayoutBlockBD(),
                            x.getCoordsB(), x.getCoordsD(), x.isHidden(), true);
                }
            }
        }

        /**
         * A slip's track, as the ways a train can take through it: A to C, A
         * to D, B to D and, on a double slip, B to C, each one piece from end
         * to end, set where the slip's known state takes that way; with its
         * state not known, every way is. A and B are on the same side, as are
         * C and D, so a train can't go from one to the other: drawn as legs
         * from the centre, a train could be drawn turning back from A onto B,
         * the line beside it.
         */
        private void slip(LayoutSlipView t) {
            int state = t.getSlipState();
            boolean known = state == LayoutTurnout.STATE_AC || state == LayoutTurnout.STATE_AD
                    || state == LayoutTurnout.STATE_BC || state == LayoutTurnout.STATE_BD;
            boolean hidden = t.isHidden();
            LayoutBlock lb = t.getLayoutBlock();
            Point2D pA = t.getCoordsA();
            Point2D pB = t.getCoordsB();
            Point2D pC = t.getCoordsC();
            Point2D pD = t.getCoordsD();
            leg(pA, pC, lb, hidden, !known || state == LayoutTurnout.STATE_AC);
            leg(pA, pD, lb, hidden, !known || state == LayoutTurnout.STATE_AD);
            leg(pB, pD, lb, hidden, !known || state == LayoutTurnout.STATE_BD);
            if (t.getTurnoutType() == LayoutTurnout.TurnoutType.DOUBLE_SLIP) {
                leg(pB, pC, lb, hidden, !known || state == LayoutTurnout.STATE_BC);
            }
        }

        /**
         * A crossover's track, as Layout Editor draws it: closed, straight
         * along each running line (A to B, C to D); thrown, across from one
         * line to the other through the centre (A to C on a right-hand or
         * double crossover, B to D on a left-hand or double one). Each piece
         * is in the Block of the end it leads from, and is set where the
         * crossover's known state takes that way; with its state not known,
         * every way is.
         */
        private void crossover(LayoutTurnoutView t) {
            int state = t.getState();
            boolean known = state == jmri.Turnout.CLOSED || state == jmri.Turnout.THROWN;
            boolean closed = !known || state == t.getContinuingSense();
            boolean thrown = !known || state != t.getContinuingSense();
            boolean hidden = t.isHidden();
            Point2D pA = t.getCoordsA();
            Point2D pB = t.getCoordsB();
            Point2D pC = t.getCoordsC();
            Point2D pD = t.getCoordsD();
            Point2D pM = t.getCoordsCenter();
            Point2D pABM = MathUtil.midPoint(pA, pB);
            Point2D pCDM = MathUtil.midPoint(pC, pD);
            LayoutTurnout.TurnoutType type = t.getTurnoutType();
            if (type == LayoutTurnout.TurnoutType.DOUBLE_XOVER) {
                // each end runs a little way in before the line it is on and the way across part
                Point2D pAM = MathUtil.lerp(pA, pABM, 5.0 / 8.0);
                Point2D pBM = MathUtil.lerp(pB, pABM, 5.0 / 8.0);
                Point2D pCM = MathUtil.lerp(pC, pCDM, 5.0 / 8.0);
                Point2D pDM = MathUtil.lerp(pD, pCDM, 5.0 / 8.0);
                leg(pA, pAM, t.getLayoutBlock(), hidden, true);
                leg(pAM, pABM, t.getLayoutBlock(), hidden, closed);
                leg(pB, pBM, t.getLayoutBlockB(), hidden, true);
                leg(pBM, pABM, t.getLayoutBlockB(), hidden, closed);
                leg(pC, pCM, t.getLayoutBlockC(), hidden, true);
                leg(pCM, pCDM, t.getLayoutBlockC(), hidden, closed);
                leg(pD, pDM, t.getLayoutBlockD(), hidden, true);
                leg(pDM, pCDM, t.getLayoutBlockD(), hidden, closed);
                // the two ways across cross at the centre, as at a diamond: neither joins the other there, so each
                // is one piece, in the Block of the end it leaves from on the A-B line
                leg(pAM, pCM, t.getLayoutBlock(), hidden, thrown);
                leg(pBM, pDM, t.getLayoutBlockB(), hidden, thrown);
            } else {
                boolean right = type == LayoutTurnout.TurnoutType.RH_XOVER;
                // the ends the way across leaves from (A and C, or B and D) run in to the middle of their line
                leg(pA, pABM, t.getLayoutBlock(), hidden, right || closed);
                leg(pABM, pB, t.getLayoutBlockB(), hidden, !right || closed);
                leg(pC, pCDM, t.getLayoutBlockC(), hidden, right || closed);
                leg(pCDM, pD, t.getLayoutBlockD(), hidden, !right || closed);
                leg(pABM, pM, right ? t.getLayoutBlock() : t.getLayoutBlockB(), hidden, thrown);
                leg(pCDM, pM, right ? t.getLayoutBlockC() : t.getLayoutBlockD(), hidden, thrown);
            }
        }

        private void leg(Point2D from, Point2D to, LayoutBlock lb, boolean hidden, boolean set) {
            add(new Line2D.Double(from, to), lb, from, to, hidden, set);
        }

        private void add(Shape shape, @CheckForNull LayoutBlock lb, Point2D end1, Point2D end2, boolean hidden,
                boolean set) {
            Block block = lb == null ? null : lb.getBlock();
            if (block == null) {
                return;
            }
            legs.add(new Leg(shape, block, end1, end2, hidden, set));
            blocksAt.computeIfAbsent(key(end1), k -> new HashSet<>()).add(block);
            blocksAt.computeIfAbsent(key(end2), k -> new HashSet<>()).add(block);
        }

        // ends of pieces that meet are at the same place: to a tenth of a pixel
        private static long key(Point2D p) {
            return (Math.round(p.getX() * 10) << 32) ^ (Math.round(p.getY() * 10) & 0xffffffffL);
        }

        private Set<Block> blocksAt(Point2D p) {
            return blocksAt.getOrDefault(key(p), Set.of());
        }

        /**
         * @param block a Block
         * @return the middle of its drawn track (not hidden), or null if it
         *         has none
         */
        @CheckForNull
        Point2D middle(Block block) {
            return middle(block, new HashSet<>(legs));
        }

        /**
         * @param block a Block
         * @param among the legs to take
         * @return the middle of those of its legs that are drawn, or null if
         *         it has none
         */
        @CheckForNull
        Point2D middle(Block block, Set<Leg> among) {
            double x = 0;
            double y = 0;
            int n = 0;
            for (Leg leg : legs) {
                if (leg.block == block && !leg.hidden && among.contains(leg)) {
                    x += leg.end1.getX() + leg.end2.getX();
                    y += leg.end1.getY() + leg.end2.getY();
                    n += 2;
                }
            }
            return n == 0 ? null : new Point2D.Double(x / n, y / n);
        }

        /**
         * The track a train is on: in each of its Blocks, the way through
         * that Block that is set, by the legs its turnouts are set for. In a
         * Block between two of its Blocks, the way from one to the other;
         * in its front or rear Block, the way on from where it is joined to
         * the next of its Blocks; in a Block it alone is in, the way on from
         * where it came in. Where none of that can be found, as for a
         * train whose way in isn't known, all the Block's track that is set.
         *
         * @param blocks the train's Blocks, front first
         * @param behind the Block behind its front Block, or null if not
         *               known
         * @return the legs it is on
         */
        Set<Leg> route(List<Block> blocks, @CheckForNull Block behind) {
            Set<Leg> route = new HashSet<>();
            for (int i = 0; i < blocks.size(); i++) {
                Block b = blocks.get(i);
                Block ahead = i > 0 ? blocks.get(i - 1) : null;
                Block back = i + 1 < blocks.size() ? blocks.get(i + 1) : (i == 0 ? behind : null);
                List<Leg> own = new ArrayList<>();
                for (Leg leg : legs) {
                    if (leg.block == b && leg.set) {
                        own.add(leg);
                    }
                }
                Set<Long> fromBack = meeting(own, back);
                Set<Long> fromAhead = meeting(own, ahead);
                Set<Leg> way = null;
                if (!fromBack.isEmpty() && !fromAhead.isEmpty()) {
                    way = between(own, fromBack, fromAhead);
                } else if (!fromBack.isEmpty()) {
                    way = reachable(own, fromBack);
                } else if (!fromAhead.isEmpty()) {
                    way = reachable(own, fromAhead);
                }
                route.addAll(way == null || way.isEmpty() ? own : way);
            }
            return route;
        }

        // the ends of these legs where they meet another Block
        private Set<Long> meeting(List<Leg> own, @CheckForNull Block other) {
            Set<Long> keys = new HashSet<>();
            if (other == null) {
                return keys;
            }
            for (Leg leg : own) {
                for (Point2D p : new Point2D[]{leg.end1, leg.end2}) {
                    if (blocksAt(p).contains(other)) {
                        keys.add(key(p));
                    }
                }
            }
            return keys;
        }

        // the legs that can be reached from these ends, one leg joined to the next at an end
        private static Set<Leg> reachable(List<Leg> own, Set<Long> from) {
            Set<Leg> found = new HashSet<>();
            Set<Long> seen = new HashSet<>(from);
            ArrayDeque<Long> todo = new ArrayDeque<>(from);
            while (!todo.isEmpty()) {
                long at = todo.poll();
                for (Leg leg : own) {
                    long k1 = key(leg.end1);
                    long k2 = key(leg.end2);
                    if ((k1 == at || k2 == at) && found.add(leg)) {
                        long other = k1 == at ? k2 : k1;
                        if (seen.add(other)) {
                            todo.add(other);
                        }
                    }
                }
            }
            return found;
        }

        // the legs of the shortest way from one set of ends to the other, or none if they aren't joined
        private static Set<Leg> between(List<Leg> own, Set<Long> from, Set<Long> to) {
            Map<Long, Leg> cameBy = new HashMap<>();
            Map<Long, Long> cameFrom = new HashMap<>();
            Set<Long> seen = new HashSet<>(from);
            ArrayDeque<Long> todo = new ArrayDeque<>(from);
            Long reached = null;
            while (!todo.isEmpty()) {
                long at = todo.poll();
                if (to.contains(at) && !from.contains(at)) {
                    reached = at;
                    break;
                }
                for (Leg leg : own) {
                    long k1 = key(leg.end1);
                    long k2 = key(leg.end2);
                    if (k1 != at && k2 != at) {
                        continue;
                    }
                    long other = k1 == at ? k2 : k1;
                    if (seen.add(other)) {
                        cameBy.put(other, leg);
                        cameFrom.put(other, at);
                        todo.add(other);
                    }
                }
            }
            Set<Leg> way = new HashSet<>();
            for (Long k = reached; k != null && cameBy.containsKey(k); k = cameFrom.get(k)) {
                way.add(cameBy.get(k));
            }
            return way;
        }

        /**
         * A train drawn to its length: from its front, set back from the far
         * end of the way set through its front Block by how far short of it
         * the front is, back along the way it is on for its length, or to the
         * end of that way if its length isn't known. Each Block's drawn track
         * is scaled by that Block's length. Hidden track in a Block that has
         * other track takes none of it: it joins the ends of track drawn in
         * rows, so a train goes straight from one end to the other.
         *
         * @param front     the far end of the way set through its front Block
         * @param route     the way it is on (see {@link #route})
         * @param blocks    its Blocks, front first
         * @param lengthMm  its length, or null if not known
         * @param backMm    how far short of that end its front is
         * @return the train drawn, or null if its front Block's length isn't
         *         known, so it can't be drawn to length
         */
        @CheckForNull
        Body body(Front front, Set<Leg> route, List<Block> blocks, @CheckForNull Double lengthMm, double backMm) {
            if (lengthMm != null && lengthMm <= 0) {
                return null;
            }
            List<Step> chain = chain(front.at, route);
            if (chain.size() < 2) {
                return null;
            }
            // millimetres per pixel of each Block's drawn way
            Set<Block> shown = new HashSet<>(); // the Blocks with track that isn't hidden
            for (int i = 1; i < chain.size(); i++) {
                if (!chain.get(i).hidden && chain.get(i - 1).at.distance(chain.get(i).at) > 0) {
                    shown.add(chain.get(i).block);
                }
            }
            Map<Block, Double> px = new HashMap<>();
            for (int i = 1; i < chain.size(); i++) {
                if (!chain.get(i).hidden || !shown.contains(chain.get(i).block)) {
                    px.merge(chain.get(i).block, chain.get(i - 1).at.distance(chain.get(i).at), Double::sum);
                }
            }
            Map<Block, Double> mmPerPx = new HashMap<>();
            for (Map.Entry<Block, Double> e : px.entrySet()) {
                float mm = e.getKey().getLengthMm();
                if (mm > 0 && e.getValue() > 0) {
                    mmPerPx.put(e.getKey(), mm / e.getValue());
                }
            }
            if (!mmPerPx.containsKey(blocks.get(0))) {
                return null; // its front Block's length isn't known
            }
            double fallback = mmPerPx.get(blocks.get(0));
            double wayMm = 0;
            for (int i = 1; i < chain.size(); i++) {
                if (!chain.get(i).hidden || !shown.contains(chain.get(i).block)) {
                    wayMm += chain.get(i - 1).at.distance(chain.get(i).at)
                            * mmPerPx.getOrDefault(chain.get(i).block, fallback);
                }
            }
            double fromMm = backMm;
            double toMm = lengthMm == null ? wayMm : Math.min(wayMm, backMm + lengthMm);
            Path2D.Double path = new Path2D.Double();
            boolean penDown = false;
            double mm = 0;
            Point2D frontAt = null;
            double dx = 0;
            double dy = 0;
            Point2D middle = null;
            double middleMm = (fromMm + toMm) / 2;
            for (int i = 1; i < chain.size() && mm < toMm; i++) {
                Point2D a = chain.get(i - 1).at;
                Point2D b = chain.get(i).at;
                double segPx = a.distance(b);
                if (segPx <= 0) {
                    continue;
                }
                if (chain.get(i).hidden && shown.contains(chain.get(i).block)) {
                    penDown = false; // it only joins the track at its ends
                    continue;
                }
                double segMm = segPx * mmPerPx.getOrDefault(chain.get(i).block, fallback);
                double s0 = Math.max(fromMm, mm);
                double s1 = Math.min(toMm, mm + segMm);
                if (s1 > s0) {
                    Point2D p0 = along(a, b, (s0 - mm) / segMm);
                    Point2D p1 = along(a, b, (s1 - mm) / segMm);
                    if (frontAt == null) {
                        frontAt = p0;
                        dx = (a.getX() - b.getX()) / segPx; // the front faces back up the chain
                        dy = (a.getY() - b.getY()) / segPx;
                    }
                    if (middle == null && middleMm >= s0 && middleMm <= s1) {
                        middle = along(a, b, (middleMm - mm) / segMm);
                    }
                    if (chain.get(i).hidden) {
                        penDown = false;
                    } else {
                        if (!penDown) {
                            path.moveTo(p0.getX(), p0.getY());
                            penDown = true;
                        }
                        path.lineTo(p1.getX(), p1.getY());
                    }
                }
                mm += segMm;
            }
            if (frontAt == null) {
                return null;
            }
            return new Body(path, new Front(frontAt, dx, dy), middle != null ? middle : frontAt);
        }

        private static Point2D along(Point2D a, Point2D b, double f) {
            return new Point2D.Double(a.getX() + (b.getX() - a.getX()) * f, a.getY() + (b.getY() - a.getY()) * f);
        }

        /**
         * The way a train is on as one line of points, from its front end
         * back: each leg taken in turn from where the last one ended, those
         * of the Block it is in first.
         */
        List<Step> chain(Point2D from, Set<Leg> route) {
            List<Step> chain = new ArrayList<>();
            chain.add(new Step(from, null, false));
            Set<Leg> used = new HashSet<>();
            long at = key(from);
            Block in = null;
            Point2D here = from;
            Point2D before = null;
            while (true) {
                // where pieces meet, the train runs on along the one that turns least, as track does; of those, in
                // the Block it is in
                Leg next = null;
                double nextTurn = Double.MAX_VALUE;
                for (Leg leg : legs) {
                    if (!route.contains(leg) || used.contains(leg)
                            || (key(leg.end1) != at && key(leg.end2) != at)) {
                        continue;
                    }
                    double turn = before == null ? 0 : turn(before, here, key(leg.end1) == at ? leg.end2 : leg.end1);
                    if (next == null || turn < nextTurn - 1e-6
                            || (Math.abs(turn - nextTurn) <= 1e-6 && leg.block == in && next.block != in)) {
                        next = leg;
                        nextTurn = turn;
                    }
                }
                if (next == null) {
                    break;
                }
                used.add(next);
                List<Point2D> points = flatten(next.shape);
                if (points.isEmpty()) {
                    break;
                }
                boolean forwards = key(next.end1) == at;
                Point2D start = forwards ? next.end1 : next.end2;
                if (points.get(0).distance(start) > points.get(points.size() - 1).distance(start)) {
                    Collections.reverse(points); // walk the shape from where the last leg ended
                }
                for (Point2D p : points) {
                    chain.add(new Step(p, next.block, next.hidden));
                }
                in = next.block;
                at = forwards ? key(next.end2) : key(next.end1);
                here = points.get(points.size() - 1);
                before = points.size() > 1 ? points.get(points.size() - 2) : start;
            }
            return chain;
        }

        // how far, in radians, a way from a through b turns to go on to c
        private static double turn(Point2D a, Point2D b, Point2D c) {
            double in = Math.atan2(b.getY() - a.getY(), b.getX() - a.getX());
            double out = Math.atan2(c.getY() - b.getY(), c.getX() - b.getX());
            double d = Math.abs(out - in) % (2 * Math.PI);
            return d > Math.PI ? 2 * Math.PI - d : d;
        }

        /**
         * Find a train's front: where its front Block's drawn track meets a
         * Block it is not in, the farthest such place from the Block behind;
         * or, at the end of the track, the farthest end of the front Block's
         * drawn track. Hidden track joins Blocks but is not drawn, so the
         * front is never put on it; nor on a leg of a turnout set the other
         * way.
         *
         * @param blocks the train's Blocks, front first
         * @param behind the Block behind the front Block, or null if not
         *               known
         * @return its front, or null if not known
         */
        @CheckForNull
        Front front(List<Block> blocks, @CheckForNull Block behind) {
            if (behind == null) {
                return null;
            }
            Block first = blocks.get(0);
            Set<Leg> route = route(blocks, behind);
            Point2D from = null;
            List<Point2D> ends = new ArrayList<>();
            for (Leg leg : legs) {
                if (leg.block == first) {
                    for (Point2D p : new Point2D[]{leg.end1, leg.end2}) {
                        if (leg.frontMayBeHere() && route.contains(leg)) {
                            ends.add(p);
                        }
                        if (from == null && blocksAt(p).contains(behind)) {
                            from = p;
                        }
                    }
                }
            }
            if (from == null) {
                from = middle(behind); // not next to it, as across a Block on another panel
                if (from == null) {
                    return null;
                }
            }
            Point2D best = null;
            Point2D bestAnyEnd = null;
            for (Point2D p : ends) {
                Set<Block> there = blocksAt(p);
                boolean leadsOut = there.size() > 1 && there.stream().noneMatch(b -> b != first && blocks.contains(b));
                if (leadsOut && p.distance(from) >= 0.5 && (best == null || p.distance(from) > best.distance(from))) {
                    best = p;
                }
                if (bestAnyEnd == null || p.distance(from) > bestAnyEnd.distance(from)) {
                    bestAnyEnd = p;
                }
            }
            Point2D at = best != null ? best : bestAnyEnd;
            if (at == null || at.distance(from) < 0.5) {
                return null;
            }
            return facing(first, at);
        }

        /**
         * Find the front of a train that ran rear first into its Block:
         * where its Block's drawn track meets the Block beyond its front.
         *
         * @param blocks the train's Blocks, front first
         * @param ahead  the Block beyond its front
         * @return its front, or null if the two don't meet on drawn track
         */
        @CheckForNull
        Front frontTowards(List<Block> blocks, Block ahead) {
            Block first = blocks.get(0);
            Set<Leg> route = route(blocks, ahead);
            for (Leg leg : legs) {
                if (leg.block == first && leg.frontMayBeHere() && route.contains(leg)) {
                    for (Point2D p : new Point2D[]{leg.end1, leg.end2}) {
                        if (blocksAt(p).contains(ahead)) {
                            return facing(first, p);
                        }
                    }
                }
            }
            return null;
        }

        // the way the track runs at the end of the front Block's piece that ends there
        private Front facing(Block first, Point2D at) {
            for (Leg leg : legs) {
                if (leg.block != first || !leg.frontMayBeHere()) {
                    continue;
                }
                boolean atEnd1 = key(leg.end1) == key(at);
                boolean atEnd2 = key(leg.end2) == key(at);
                if (!atEnd1 && !atEnd2) {
                    continue;
                }
                List<Point2D> points = flatten(leg.shape);
                if (points.size() < 2) {
                    continue;
                }
                Point2D near;
                Point2D before;
                if (points.get(0).distance(at) <= points.get(points.size() - 1).distance(at)) {
                    near = points.get(0);
                    before = points.get(1);
                } else {
                    near = points.get(points.size() - 1);
                    before = points.get(points.size() - 2);
                }
                double dx = near.getX() - before.getX();
                double dy = near.getY() - before.getY();
                double length = Math.hypot(dx, dy);
                if (length > 0) {
                    return new Front(at, dx / length, dy / length);
                }
            }
            return null;
        }

        private static List<Point2D> flatten(Shape shape) {
            List<Point2D> points = new ArrayList<>();
            double[] c = new double[6];
            for (PathIterator i = shape.getPathIterator(null, 0.5); !i.isDone(); i.next()) {
                int type = i.currentSegment(c);
                if (type == PathIterator.SEG_MOVETO || type == PathIterator.SEG_LINETO) {
                    Point2D p = new Point2D.Double(c[0], c[1]);
                    if (points.isEmpty() || points.get(points.size() - 1).distance(p) > 1e-6) {
                        points.add(p);
                    }
                }
            }
            return points;
        }
    }

}
