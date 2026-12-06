package jmri.jmrit.display.layoutEditor;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.geom.*;
import java.beans.PropertyVetoException;
import java.util.*;
import java.util.List;

import javax.annotation.*;
import javax.swing.*;

import jmri.*;
import jmri.jmrit.logixng.*;
import jmri.jmrit.logixng.tools.swing.DeleteBean;
import jmri.jmrit.logixng.tools.swing.LogixNGEditor;
import jmri.util.*;
import jmri.util.swing.JmriJOptionPane;
import jmri.util.swing.JmriMouseEvent;

/**
 * MVC View component abstract base for the LayoutTrack hierarchy.
 * <p>
 * This contains the display information, including screen geometry, for a
 * LayoutEditor panel. The geometry/connectivity information is held in
 * {@link LayoutTrack} subclasses.
 * <ul>
 * <li>Position(s) of the screen icons and its parts, typically the center;
 * scaling and translation; size and bounds
 * <li>Line colors
 * <li>Flipped status; drawing details like bezier curve points
 * <li>Various decorations: arrows, tunnels, bridges
 * <li>Hidden status
 * </ul>
 *
 * @author Bob Jacobsen Copyright (c) 2020
 *
 */
abstract public class LayoutTrackView implements InlineLogixNG {

    /**
     * Constructor method.
     *
     * @param track        the layout track to view
     * @param layoutEditor the panel in which to place the view
     */
    public LayoutTrackView(@Nonnull LayoutTrack track, @Nonnull LayoutEditor layoutEditor) {
        this.layoutTrack = track;
        this.layoutEditor = layoutEditor;
    }

    /**
     * constructor method
     *
     * @param track        the track to view
     * @param c            display location
     * @param layoutEditor for reference to tools
     */
    public LayoutTrackView(@Nonnull LayoutTrack track, @Nonnull Point2D c, @Nonnull LayoutEditor layoutEditor) {
        this.layoutTrack = track;
        this.layoutEditor = layoutEditor;
        this.center = c;
    }

    private final LayoutTrack layoutTrack;

    protected final LayoutEditor layoutEditor;

    private LogixNG _logixNG;
    private String _logixNG_SystemName;

    private boolean _inEditInlineLogixNGMode = false;
    private LogixNGEditor _inlineLogixNGEdit;

    // Accessor Methods

    @Nonnull
    public final String getId() {  // temporary Id vs name; is one for the View?
        return layoutTrack.getId();
    }

    @Nonnull
    public final String getName() {
        return layoutTrack.getName();
    }

    @Nonnull
    @CheckReturnValue
    public LayoutEditor getLayoutEditor() {
        return layoutEditor;
    }

    protected final void setIdent(@Nonnull String ident) {
        layoutTrack.setIdent(ident);
    }

    // temporary accessor?  Or is this a long term thing?
    // @Nonnull temporary until we gigure out if can be null or not
    public LayoutTrack getLayoutTrack() {
        return layoutTrack;
    }

    /**
     * Set center coordinates
     *
     * @return The center coordinates
     */
    public Point2D getCoordsCenter() { // should be final for efficiency, temporary not to allow redirction overrides.
        return center;
    }

    /**
     * Set center coordinates.
     * <p>
     * Some subtypes may reimplement this is "center" is a more complicated
     * idea, i.e. for Bezier curves
     *
     * @param p the coordinates to set
     */
    public void setCoordsCenter(@Nonnull Point2D p) {  // temporary = want to make protected after migration
        center = p;
    }

    private Point2D center = new Point2D.Double(50.0, 50.0);

    /**
     * @return true if this track segment has decorations
     */
    public boolean hasDecorations() {
        return false;
    }

    /**
     * Get current decorations
     *
     * @return the decorations
     */
    public Map<String, String> getDecorations() {
        return decorations;
    }

    /**
     * Set new decorations
     *
     * This is a complete replacement of the decorations, not an appending.
     *
     * @param decorations A map from strings ("arrow", "bridge", "bumper",..) to
     *                    specific value strings ("single", "entry;right", ),
     *                    perhaps including multiple values separated by
     *                    semicolons.
     */
    public void setDecorations(@Nonnull Map<String, String> decorations) {
        this.decorations = decorations;
    }
    protected Map<String, String> decorations = null;

    /**
     * convenience method for accessing...
     *
     * @return the layout editor's toolbar panel
     */
    @Nonnull
    public final LayoutEditorToolBarPanel getLayoutEditorToolBarPanel() {
        return layoutEditor.getLayoutEditorToolBarPanel();
    }

    // these are convenience methods to return circles & rectangle used to draw onscreen
    //
    // compute the control point rect at inPoint; use the turnout circle size
    public final Ellipse2D trackEditControlCircleAt(@Nonnull Point2D inPoint) {
        return trackControlCircleAt(inPoint);
    }

    // compute the turnout circle at inPoint (used for drawing)
    public final Ellipse2D trackControlCircleAt(@Nonnull Point2D inPoint) {
        return new Ellipse2D.Double(inPoint.getX() - layoutEditor.circleRadius,
                inPoint.getY() - layoutEditor.circleRadius,
                layoutEditor.circleDiameter, layoutEditor.circleDiameter);
    }

    // compute the turnout circle control rect at inPoint
    public final Rectangle2D trackControlCircleRectAt(@Nonnull Point2D inPoint) {
        return new Rectangle2D.Double(inPoint.getX() - layoutEditor.circleRadius,
                inPoint.getY() - layoutEditor.circleRadius,
                layoutEditor.circleDiameter, layoutEditor.circleDiameter);
    }

    protected final Color getColorForTrackBlock(
            @CheckForNull LayoutBlock layoutBlock, boolean forceBlockTrackColor) {
        Color result = ColorUtil.CLEAR;  // transparent
        if (layoutBlock != null) {
            if (forceBlockTrackColor) {
                result = layoutBlock.getBlockTrackColor();
            } else {
                result = layoutBlock.getBlockColor();
            }
        }
        return result;
    }

    // optional parameter forceTrack = false
    protected final Color getColorForTrackBlock(@CheckForNull LayoutBlock lb) {
        return getColorForTrackBlock(lb, false);
    }

    protected final Color setColorForTrackBlock(Graphics2D g2,
            @CheckForNull LayoutBlock layoutBlock, boolean forceBlockTrackColor) {
        Color result = getColorForTrackBlock(layoutBlock, forceBlockTrackColor);
        g2.setColor(result);
        return result;
    }

    // optional parameter forceTrack = false
    protected final Color setColorForTrackBlock(Graphics2D g2, @CheckForNull LayoutBlock lb) {
        return setColorForTrackBlock(g2, lb, false);
    }

    /**
     * Whether the block line will hide a piece of this track drawn now, in a
     * layer under it (ballast, ties or rails), with the stroke set in g2.
     * <p>
     * The block line, drawn last in a Layout Block's color, hides what is
     * under it when it is solid, opaque and at least as wide as the stroke.
     * What it hides is not drawn, so each pixel of the track shows one color.
     * Painting it and then painting over it leaves some of its pixels showing
     * beside the block line: a line one pixel wide is rasterised differently
     * from a wider line on the same path, and an anti-aliased edge keeps part
     * of the color under it.
     * <p>
     * Hidden track has no block line drawn over it, so is never hidden by one.
     * The block line's width and dashes are those
     * {@link LayoutEditorComponent} draws it with.
     *
     * @param g2             the graphics context, with the stroke of the
     *                       layer being drawn
     * @param blockLineColor the color the block line over this piece is
     *                       drawn in, or null if none is drawn over it or its
     *                       color is not known
     * @param isMain         true if the piece is mainline
     * @return true if the piece should not be drawn in this layer
     */
    protected final boolean isHiddenByBlockLine(@Nonnull Graphics2D g2,
            @CheckForNull Color blockLineColor, boolean isMain) {
        if (blockLineColor == null || blockLineColor.getAlpha() < 255 || isHidden()) {
            return false;
        }
        LayoutTrackDrawingOptions ltdo = layoutEditor.getLayoutTrackDrawingOptions();
        int dashPercentageX10 = isMain ? ltdo.getMainBlockLineDashPercentageX10()
                : ltdo.getSideBlockLineDashPercentageX10();
        int blockLineWidth = isMain ? ltdo.getMainBlockLineWidth() : ltdo.getSideBlockLineWidth();
        Stroke stroke = g2.getStroke();
        if (dashPercentageX10 > 0 || !(stroke instanceof BasicStroke)) {
            return false;
        }
        // The block line has round ends and joins, so it covers a stroke no
        // wider on the same path whose ends are round or butt and whose joins
        // are round or bevelled.
        BasicStroke basicStroke = (BasicStroke) stroke;
        return basicStroke.getLineWidth() <= blockLineWidth
                && basicStroke.getEndCap() != BasicStroke.CAP_SQUARE
                && basicStroke.getLineJoin() != BasicStroke.JOIN_MITER;
    }

    /**
     * The color the block line of a Layout Block is drawn in, or null if no
     * block line is drawn for it.
     *
     * @param layoutBlock the Layout Block, or null
     * @return the color of its block line, or null
     */
    @CheckForNull
    protected static Color getBlockLineColor(@CheckForNull LayoutBlock layoutBlock) {
        return (layoutBlock == null) ? null : layoutBlock.getBlockColor();
    }

    /**
     * draw one line (Ballast, ties, center or 3rd rail, block lines)
     *
     * @param g2      the graphics context
     * @param isMain  true if drawing mainlines
     * @param isBlock true if drawing block lines
     */
    abstract protected void draw1(Graphics2D g2, boolean isMain, boolean isBlock);

    /**
     * draw two lines (rails)
     *
     * @param g2               the graphics context
     * @param isMain           true if drawing mainlines
     * @param railDisplacement the offset from center to draw the lines
     */
    abstract protected void draw2(Graphics2D g2, boolean isMain, float railDisplacement);

    /**
     * draw hidden track
     *
     * @param g2 the graphics context
     */
    // abstract protected void drawHidden(Graphics2D g2);
    // note: placeholder until I get this implemented in all sub-classes
    // TODO: replace with abstract declaration (above)
    protected final void drawHidden(Graphics2D g2) {
        // nothing to do here... move along...
    }

    /**
     * draw the text for this layout track
     * @param g
     * note: currently can't override (final); change this if you need to
     */
    protected final void drawLayoutTrackText(Graphics2D g) {
        // get the center coordinates
        int x = (int) center.getX(), y = (int) center.getY();

        // get the name of this track
        String name = getName();

        // get the FontMetrics
        FontMetrics metrics = g.getFontMetrics(g.getFont());

        // determine the X coordinate for the text
        x -= metrics.stringWidth(name) / 2;

        // determine the Y coordinate for the text
        y += metrics.getHeight() / 2;

        // (note we add the ascent, as in java 2d 0 is top of the screen)
        //y += (int) metrics.getAscent();

        g.drawString(name, x, y);
    }

    /**
     * Load a file for a specific arrow ending.
     *
     * @param n               The arrow type as a number
     * @param arrowsCountMenu menu containing the arrows to set visible
     *                        selection
     * @return An item for the arrow menu
     */
    public JCheckBoxMenuItem loadArrowImageToJCBItem(int n, JMenu arrowsCountMenu) {
        ImageIcon imageIcon = new ImageIcon(FileUtil.findURL("program:resources/icons/decorations/ArrowStyle" + n + ".png"));
        JCheckBoxMenuItem jcbmi = new JCheckBoxMenuItem(imageIcon);
        arrowsCountMenu.add(jcbmi);
        jcbmi.setToolTipText(Bundle.getMessage("DecorationStyleMenuToolTip"));
        // can't set selected here because the ActionListener has to be set first
        return jcbmi;
    }
    protected static final int NUM_ARROW_TYPES = 6;

    /**
     * highlight unconnected connections
     *
     * @param g2           the graphics context
     * @param specificType the specific connection to draw (or NONE for all)
     */
    abstract protected void highlightUnconnected(Graphics2D g2, HitPointType specificType);

    // optional parameter specificType = NONE
    protected final void highlightUnconnected(Graphics2D g2) {
        highlightUnconnected(g2, HitPointType.NONE);
    }

    /**
     * draw the edit controls
     *
     * @param g2 the graphics context
     */
    abstract protected void drawEditControls(Graphics2D g2);

    /**
     * Draw the turnout controls
     *
     * @param g2 the graphics context
     */
    abstract protected void drawTurnoutControls(Graphics2D g2);

    /**
     * Draw track decorations
     *
     * @param g2 the graphics context
     */
    abstract protected void drawDecorations(Graphics2D g2);

    /**
     * Get the hidden state of the track element.
     *
     * @return true if hidden; false otherwise
     */
    public final boolean isHidden() {
        return hidden;
    }

    public final void setHidden(boolean hide) {
        if (hidden != hide) {
            hidden = hide;
            if (layoutEditor != null) {
                layoutEditor.redrawPanel();
            }
        }
    }

    private boolean hidden = false;

    /*
    * non-accessor methods
     */
    /**
     * get turnout state string
     *
     * @param turnoutState of the turnout
     * @return the turnout state string
     */
    public final String getTurnoutStateString(int turnoutState) {
        String result = "";
        if (turnoutState == Turnout.CLOSED) {
            result = Bundle.getMessage("TurnoutStateClosed");
        } else if (turnoutState == Turnout.THROWN) {
            result = Bundle.getMessage("TurnoutStateThrown");
        } else {
            result = Bundle.getMessage("BeanStateUnknown");
        }
        return result;
    }

    /**
     * Check for active block boundaries.
     * <p>
     * If any connection point of a layout track object has attached objects,
     * such as signal masts, signal heads or NX sensors, the layout track object
     * cannot be deleted.
     *
     * @return true if the layout track object can be deleted.
     */
    abstract public boolean canRemove();

    /**
     * Display the attached items that prevent removing the layout track item.
     *
     * @param itemList A list of the attached heads, masts and/or sensors.
     * @param typeKey  The object type such as Turnout, Level Crossing, etc.
     */
    public final void displayRemoveWarningDialog(List<String> itemList, String typeKey) {
        itemList.sort(null);
        StringBuilder msg = new StringBuilder(Bundle.getMessage("MakeLabel", // NOI18N
                Bundle.getMessage("DeleteTrackItem", Bundle.getMessage(typeKey))));  // NOI18N
        for (String item : itemList) {
            msg.append("\n    " + item);  // NOI18N
        }
        JmriJOptionPane.showMessageDialog(layoutEditor,
                msg.toString(),
                Bundle.getMessage("WarningTitle"), // NOI18N
                JmriJOptionPane.WARNING_MESSAGE);
    }

    /**
     * scale this LayoutTrack's coordinates by the x and y factors
     *
     * @param xFactor the amount to scale X coordinates
     * @param yFactor the amount to scale Y coordinates
     */
    abstract public void scaleCoords(double xFactor, double yFactor);

    /**
     * translate this LayoutTrack's coordinates by the x and y factors
     *
     * @param xFactor the amount to translate X coordinates
     * @param yFactor the amount to translate Y coordinates
     */
    abstract public void translateCoords(double xFactor, double yFactor);

    /**
     * rotate this LayoutTrack's coordinates by angleDEG's
     *
     * @param angleDEG the amount to rotate in degrees
     */
    abstract public void rotateCoords(double angleDEG);

    protected final Point2D rotatePoint(@Nonnull Point2D p, double sineRot, double cosineRot) {
        double cX = center.getX();
        double cY = center.getY();

        double deltaX = p.getX() - cX;
        double deltaY = p.getY() - cY;

        double x = cX + cosineRot * deltaX - sineRot * deltaY;
        double y = cY + sineRot * deltaX + cosineRot * deltaY;

        return new Point2D.Double(x, y);
    }

    /**
     * find the hit (location) type for a point
     *
     * @param hitPoint           the point
     * @param useRectangles      whether to use (larger) rectangles or (smaller)
     *                           circles for hit testing
     * @param requireUnconnected whether to only return hit types for free
     *                           connections
     * @return the location type for the point (or NONE)
     * @since 7.4.3
     */
    abstract protected HitPointType findHitPointType(@Nonnull Point2D hitPoint,
                                                    boolean useRectangles,
                                                    boolean requireUnconnected);

    // optional useRectangles & requireUnconnected parameters default to false
    protected final HitPointType findHitPointType(@Nonnull Point2D p) {
        return findHitPointType(p, false, false);
    }

    // optional requireUnconnected parameter defaults to false
    protected final HitPointType findHitPointType(@Nonnull Point2D p, boolean useRectangles) {
        return findHitPointType(p, useRectangles, false);
    }

    /**
     * return the coordinates for a specified connection type (abstract: should
     * be overridden by ALL subclasses)
     *
     * @param connectionType the connection type
     * @return the coordinates for the specified connection type
     */
    abstract public Point2D getCoordsForConnectionType(HitPointType connectionType);

    /**
     * @return the bounds of this track
     */
    abstract public Rectangle2D getBounds();

    /**
     * Tell whether this track is drawn, in whole or in part, in a layout
     * block's colours, so that it has to be redrawn when that block's state or
     * colours change.
     *
     * @param layoutBlock the layout block
     * @return true if some of this track is drawn in that block's colours
     */
    abstract public boolean usesLayoutBlock(@Nonnull LayoutBlock layoutBlock);

    /**
     * Get an area that holds everything this track draws in a layout block's
     * colours, before the width of the lines is allowed for. Used to redraw
     * only that part of the panel when a block changes, so it may be larger
     * than the track but never smaller.
     *
     * @return the area, in panel coordinates (not zoomed)
     */
    @Nonnull
    public Rectangle2D getRepaintBounds() {
        return getBounds();
    }

    /**
     * show the popup menu for this layout track
     *
     * @param mouseEvent the mouse down event that triggered this popup
     * @return the popup menu for this layout track
     */
    @Nonnull
    abstract protected JPopupMenu showPopup(@Nonnull JmriMouseEvent mouseEvent);

    /**
     * Att items to the popup menu that's common to all implementing classes.
     * @param mouseEvent  the mouse down event that triggered this popup
     * @param popup       the popup menu
     */
    protected void addCommonPopupItems(@Nonnull JmriMouseEvent mouseEvent, @Nonnull JPopupMenu popup) {
        popup.addSeparator();
        setLogixNGPositionableMenu(popup);
        layoutEditor.addPopupItems(popup, mouseEvent);
    }

    @Override
    public String getNameString() {
        return getName();
    }

    @Override
    public String getEditorName() {
        return getLayoutEditor().getName();
    }

    @Override
    public int getX() {
        return (int) center.getX();
    }

    @Override
    public int getY() {
        return (int) center.getY();
    }

    @Override
    public String getTypeName() {
        return layoutTrack.getTypeName();
    }

    /**
     * Check if edit of a conditional is in progress.
     *
     * @return true if this is the case, after showing dialog to user
     */
    private boolean checkEditConditionalNG() {
        if (_inEditInlineLogixNGMode) {
            // Already editing a LogixNG, ask for completion of that edit
            JmriJOptionPane.showMessageDialog(null,
                    Bundle.getMessage("Error_InlineLogixNGInEditMode"), // NOI18N
                    Bundle.getMessage("ErrorTitle"), // NOI18N
                    JmriJOptionPane.ERROR_MESSAGE);
            _inlineLogixNGEdit.bringToFront();
            return true;
        }
        return false;
    }

    /**
     * Add a menu entry to edit Id of the Positionable item
     *
     * @param popup the menu to add the entry to
     */
    public void setLogixNGPositionableMenu(JPopupMenu popup) {
        JMenu logixNG_Menu = new JMenu("LogixNG");
        popup.add(logixNG_Menu);

        logixNG_Menu.add(new AbstractAction(Bundle.getMessage("LogixNG_Inline")) {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (checkEditConditionalNG()) return;

                if (getLogixNG() == null) {
                    LogixNG logixNG = InstanceManager.getDefault(LogixNG_Manager.class)
                            .createLogixNG(null, true);
                    logixNG.setInlineLogixNG(LayoutTrackView.this);
                    logixNG.activate();
                    logixNG.setEnabled(true);
                    logixNG.clearStartup();
                    setLogixNG(logixNG);
                }
                LogixNGEditor logixNGEditor = new LogixNGEditor(null, getLogixNG().getSystemName());
                logixNGEditor.addEditorEventListener((HashMap<String, String> data) -> {
                    _inEditInlineLogixNGMode = false;
                    data.forEach((key, value) -> {
                        if (key.equals("Finish")) {                  // NOI18N
                            _inlineLogixNGEdit = null;
                            _inEditInlineLogixNGMode = false;
                        } else if (key.equals("Delete")) {           // NOI18N
                            _inEditInlineLogixNGMode = false;
                            deleteLogixNG(getLogixNG());
                        } else if (key.equals("chgUname")) {         // NOI18N
                            getLogixNG().setUserName(value);
                        }
                    });
                    if (getLogixNG() != null && getLogixNG().getNumConditionalNGs() == 0) {
                        deleteLogixNG_Internal(getLogixNG());
                    }
                });
                logixNGEditor.bringToFront();
                _inEditInlineLogixNGMode = true;
                _inlineLogixNGEdit = logixNGEditor;
            }
        });
    }

    private void deleteLogixNG(LogixNG logixNG) {
        DeleteBean<LogixNG> deleteBean = new DeleteBean<>(
                InstanceManager.getDefault(LogixNG_Manager.class));

        boolean hasChildren = logixNG.getNumConditionalNGs() > 0;

        deleteBean.delete(logixNG, hasChildren, (t)->{deleteLogixNG_Internal(t);},
                (t,list)->{logixNG.getListenerRefsIncludingChildren(list);},
                jmri.jmrit.logixng.LogixNG_UserPreferences.class.getName());
    }

    private void deleteLogixNG_Internal(LogixNG logixNG) {
        logixNG.setEnabled(false);
        try {
            InstanceManager.getDefault(LogixNG_Manager.class).deleteBean(logixNG, "DoDelete");
            logixNG.getInlineLogixNG().setLogixNG(null);
        } catch (PropertyVetoException e) {
            //At this stage the DoDelete shouldn't fail, as we have already done a can delete, which would trigger a veto
            log.error("{} : Could not Delete.", e.getMessage());
        }
    }

    /**
     * Get the LogixNG of this Positionable.
     * @return the LogixNG or null if it has no LogixNG
     */
    @Override
    public LogixNG getLogixNG() {
        return _logixNG;
    }

    /**
     * Set the LogixNG of this Positionable.
     * @param logixNG the LogixNG or null if remove the LogixNG from the Positionable
     */
    @Override
    public void setLogixNG(LogixNG logixNG) {
        this._logixNG = logixNG;
    }

    @Override
    public void setLogixNG_SystemName(String systemName) {
        this._logixNG_SystemName = systemName;
    }

    @Override
    public void setupLogixNG() {
        _logixNG = InstanceManager.getDefault(LogixNG_Manager.class)
                .getBySystemName(_logixNG_SystemName);
        if (_logixNG == null) {
            throw new JmriUncheckedException(String.format(
                    "LogixNG %s is not found for LayoutTrackView %s in panel %s",
                    _logixNG_SystemName, getName(), layoutEditor.getName()));
        }
        _logixNG.setInlineLogixNG(this);
    }

    /**
     * show the popup menu for this layout track
     *
     * @param where to show the popup
     * @return the popup menu for this layout track
     */
    @Nonnull
    protected final JPopupMenu showPopup(Point2D where) {
        return this.showPopup(new JmriMouseEvent(
                layoutEditor.getTargetPanel(), // source
                JmriMouseEvent.MOUSE_CLICKED, // id
                System.currentTimeMillis(), // when
                0, // modifiers
                (int) where.getX(), (int) where.getY(), // where
                0, // click count
                true));                         // popup trigger

    }

    /**
     * show the popup menu for this layout track
     *
     * @return the popup menu for this layout track
     */
    @Nonnull
    protected final JPopupMenu showPopup() {
        Point2D where = MathUtil.multiply(getCoordsCenter(),
                layoutEditor.getZoom());
        return this.showPopup(where);
    }

    /**
     * get the LayoutTrack connected at the specified connection type
     *
     * @param connectionType where on us to get the connection
     * @return the LayoutTrack connected at the specified connection type
     * @throws JmriException - if the connectionType is invalid
     */
    abstract public LayoutTrack getConnection(HitPointType connectionType) throws JmriException;

    /**
     * set the LayoutTrack connected at the specified connection type
     *
     * @param connectionType where on us to set the connection
     * @param o              the LayoutTrack that is to be connected
     * @param type           where on the LayoutTrack we are connected
     * @throws JmriException - if connectionType or type are invalid
     */
    abstract public void setConnection(HitPointType connectionType, LayoutTrack o, HitPointType type) throws JmriException;

    /**
     * abstract method... subclasses should implement _IF_ they need to recheck
     * their block boundaries
     */
    abstract protected void reCheckBlockBoundary();

    /**
     * get the layout connectivity for this track
     *
     * @return the list of Layout Connectivity objects
     */
    abstract protected List<LayoutConnectivity> getLayoutConnectivity();

    /**
     * return true if this connection type is disconnected
     *
     * @param connectionType the connection type to test
     * @return true if the connection for this connection type is free
     */
    public boolean isDisconnected(HitPointType connectionType) {
        throw new IllegalArgumentException("should have called in Object instead of View (temporary)");
    }

    /**
     * return a list of the available connections for this layout track
     *
     * @return the list of available connections
     */
    // note: used by LayoutEditorChecks.setupCheckUnConnectedTracksMenu()
    //
    // This could have just returned a boolean but I thought a list might be
    // more useful (eventually... not currently being used; we just check to see
    // if it's not empty.)
    @Nonnull
    abstract public List<HitPointType> checkForFreeConnections();

    /**
     * determine if all the appropriate blocks have been assigned to this track
     *
     * @return true if all appropriate blocks have been assigned
     */
    // note: used by LayoutEditorChecks.setupCheckUnBlockedTracksMenu()
    //
    abstract public boolean checkForUnAssignedBlocks();

    /**
     * check this track and its neighbors for non-contiguous blocks
     * <p>
     * For each (non-null) blocks of this track do: #1) If it's got an entry in
     * the blockNamesToTrackNameSetMap then #2) If this track is not in one of
     * the TrackNameSets for this block #3) add a new set (with this
     * block/track) to blockNamesToTrackNameSetMap and #4) check all the
     * connections in this block (by calling the 2nd method below)
     * <p>
     * Basically, we're maintaining contiguous track sets for each block found
     * (in blockNamesToTrackNameSetMap)
     *
     * @param blockNamesToTrackNameSetMaps hashmap of key:block names to lists
     *                                     of track name sets for those blocks
     */
    // note: used by LayoutEditorChecks.setupCheckNonContiguousBlocksMenu()
    //
    abstract public void checkForNonContiguousBlocks(
            @Nonnull HashMap<String, List<Set<String>>> blockNamesToTrackNameSetMaps);

    /**
     * recursive routine to check for all contiguous tracks in this blockName
     *
     * @param blockName    the block that we're checking for
     * @param TrackNameSet the set of track names in this block
     */
    abstract public void collectContiguousTracksNamesInBlockNamed(
            @Nonnull String blockName,
            @Nonnull Set<String> TrackNameSet);

    /**
     * Assign all the layout blocks in this track
     *
     * @param layoutBlock to this layout block (used by the Tools menu's "Assign
     *                    block to selection" item)
     */
    abstract public void setAllLayoutBlocks(LayoutBlock layoutBlock);

    protected boolean removeInlineLogixNG() {
        LogixNG logixNG = getLogixNG();

        if (logixNG == null) return true;

        DeleteBean<LogixNG> deleteBean = new DeleteBean<>(
                InstanceManager.getDefault(LogixNG_Manager.class));

        boolean hasChildren = logixNG.getNumConditionalNGs() > 0;

        return deleteBean.delete(logixNG, hasChildren, (t)->{deleteLogixNG_Internal(t);},
                (t,list)->{logixNG.getListenerRefsIncludingChildren(list);},
                jmri.jmrit.logixng.LogixNG_UserPreferences.class.getName(),
                true);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(LayoutTrackView.class);
}
