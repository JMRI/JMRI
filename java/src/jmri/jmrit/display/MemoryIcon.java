package jmri.jmrit.display;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.Map;

import javax.annotation.Nonnull;
import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JPopupMenu;
import javax.swing.JSeparator;

import jmri.InstanceManager;
import jmri.Memory;
import jmri.NamedBeanHandle;
import jmri.Reportable;
import jmri.NamedBean.DisplayOptions;
import jmri.jmrit.catalog.NamedIcon;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterIconFactory;
import jmri.jmrit.throttle.ThrottleFrameManager;
import jmri.jmrit.throttle.interfaces.ThrottleControllerUI;
import jmri.util.datatransfer.RosterEntrySelection;
import jmri.util.swing.JmriJOptionPane;
import jmri.util.swing.JmriMouseEvent;

/**
 * An icon to display a status of a Memory.
 * <p>
 * The value of the memory can't be changed with this icon.
 *
 * @author Bob Jacobsen Copyright (c) 2004
 */
public class MemoryIcon extends MemoryOrGVIcon implements java.beans.PropertyChangeListener/*, DropTargetListener*/ {

    NamedIcon defaultIcon = null;
    // the map of icons
    java.util.HashMap<String, NamedIcon> map = null;
    private NamedBeanHandle<Memory> namedMemory;

    public MemoryIcon(String s, Editor editor) {
        super(s, editor);
        resetDefaultIcon();
        _namedIcon = defaultIcon;
        //By default all memory is left justified
        _popupUtil.setJustification(LEFT);
        this.setTransferHandler(new TransferHandler());
    }

    public MemoryIcon(NamedIcon s, Editor editor) {
        super(s, editor);
        setDisplayLevel(Editor.LABELS);
        defaultIcon = s;
        _popupUtil.setJustification(LEFT);
        log.debug("MemoryIcon ctor= {}", MemoryIcon.class.getName());
        this.setTransferHandler(new TransferHandler());
    }

    @Override
    public Positionable deepClone() {
        MemoryIcon pos = new MemoryIcon("", _editor);
        return finishClone(pos);
    }

    protected Positionable finishClone(MemoryIcon pos) {
        pos.setMemory(namedMemory.getName());
        pos.setOriginalLocation(getOriginalX(), getOriginalY());
        if (map != null) {
            for (Map.Entry<String, NamedIcon> entry : map.entrySet()) {
                String url = entry.getValue().getName();
                pos.addKeyAndIcon(NamedIcon.getIconByName(url), entry.getKey());
            }
        }
        return super.finishClone(pos);
    }

    public void resetDefaultIcon() {
        defaultIcon = new NamedIcon("resources/icons/misc/X-red.gif",
                "resources/icons/misc/X-red.gif");
    }

    public void setDefaultIcon(NamedIcon n) {
        defaultIcon = n;
    }

    public NamedIcon getDefaultIcon() {
        return defaultIcon;
    }

    private void setMap() {
        if (map == null) {
            map = new java.util.HashMap<>();
        }
    }

    /**
     * Attach a named Memory to this display item.
     *
     * @param pName Used as a system/user name to lookup the Memory object
     */
    public void setMemory(String pName) {
        if (InstanceManager.getNullableDefault(jmri.MemoryManager.class) != null) {
            try {
                Memory memory = InstanceManager.memoryManagerInstance().provideMemory(pName);
                setMemory(jmri.InstanceManager.getDefault(jmri.NamedBeanHandleManager.class).getNamedBeanHandle(pName, memory));
            } catch (IllegalArgumentException e) {
                log.error("Memory '{}' not available, icon won't see changes", pName);
            }
        } else {
            log.error("No MemoryManager for this protocol, icon won't see changes");
        }
        updateSize();
    }

    /**
     * Attach a named Memory to this display item.
     *
     * @param m The Memory object
     */
    public void setMemory(NamedBeanHandle<Memory> m) {
        if (namedMemory != null) {
            getMemory().removePropertyChangeListener(this);
        }
        namedMemory = m;
        if (namedMemory != null) {
            getMemory().addPropertyChangeListener(this, namedMemory.getName(), "Memory Icon");
            displayState();
            setName(namedMemory.getName());
        }
    }

    public NamedBeanHandle<Memory> getNamedMemory() {
        return namedMemory;
    }

    public Memory getMemory() {
        if (namedMemory == null) {
            return null;
        }
        return namedMemory.getBean();
    }

    @Override
    public jmri.NamedBean getNamedBean() {
        return getMemory();
    }

    public java.util.HashMap<String, NamedIcon> getMap() {
        return map;
    }

    // display icons
    public void addKeyAndIcon(NamedIcon icon, String keyValue) {
        if (map == null) {
            setMap(); // initialize if needed
        }
        map.put(keyValue, icon);
        // drop size cache
        //height = -1;
        //width = -1;
        displayState(); // in case changed
    }

    // update icon as state of Memory changes
    @Override
    public void propertyChange(java.beans.PropertyChangeEvent e) {
        if (log.isDebugEnabled()) {
            log.debug("property change: {} is now {}",
                    e.getPropertyName(), e.getNewValue());
        }
        if (e.getPropertyName().equals("value")) {
            displayState();
        }
        if (e.getSource() instanceof jmri.Throttle) {
            if (e.getPropertyName().equals(jmri.Throttle.ISFORWARD)) {
                Boolean boo = (Boolean) e.getNewValue();
                if (boo) {
                    flipIcon(NamedIcon.NOFLIP);
                } else {
                    flipIcon(NamedIcon.HORIZONTALFLIP);
                }
            }
        }
    }

    @Override
    @Nonnull
    public String getTypeString() {
        return Bundle.getMessage("PositionableType_MemoryIcon");
    }

    @Override
    public String getNameString() {
        String name;
        if (namedMemory == null) {
            name = Bundle.getMessage("NotConnected");
        } else {
            name = getMemory().getDisplayName(DisplayOptions.USERNAME_SYSTEMNAME);
        }
        return name;
    }

    public void setSelectable(boolean b) {
        selectable = b;
    }

    public boolean isSelectable() {
        return selectable;
    }
    boolean selectable = false;

    @Override
    public boolean showPopUp(JPopupMenu popup) {
        if (isEditable() && selectable) {
            popup.add(new JSeparator());

            for (String key : map.keySet()) {
                //String value = ((NamedIcon)map.get(key)).getName();
                popup.add(new AbstractAction(key) {

                    @Override
                    public void actionPerformed(ActionEvent e) {
                        String key = e.getActionCommand();
                        setValue(key);
                    }
                });
            }
            return true;
        }  // end of selectable
        if (re != null) {
            popup.add(new AbstractAction(Bundle.getMessage("OpenThrottle")) {

                @Override
                public void actionPerformed(ActionEvent e) {
                    ThrottleControllerUI tf = InstanceManager.getDefault(ThrottleFrameManager.class).createThrottleFrame();
                    tf.toFront();
                    tf.setRosterEntry(re);
                }
            });
            //don't like the idea of refering specifically to the layout block manager for this, but it has to be done if we are to allow the panel editor to also assign trains to block, when used with a layouteditor
            if ((InstanceManager.getDefault(jmri.SectionManager.class).getNamedBeanSet().size()) > 0 && jmri.InstanceManager.getDefault(jmri.jmrit.display.layoutEditor.LayoutBlockManager.class).getBlockWithMemoryAssigned(getMemory()) != null) {
                final jmri.jmrit.dispatcher.DispatcherFrame df = jmri.InstanceManager.getNullableDefault(jmri.jmrit.dispatcher.DispatcherFrame.class);
                if (df != null) {
                    final jmri.jmrit.dispatcher.ActiveTrain at = df.getActiveTrainForRoster(re);
                    if (at != null) {
                        popup.add(new AbstractAction(Bundle.getMessage("MenuTerminateTrain")) {

                            @Override
                            public void actionPerformed(ActionEvent e) {
                                df.terminateActiveTrain(at,true,false);
                            }
                        });
                        popup.add(new AbstractAction(Bundle.getMessage("MenuAllocateExtra")) {

                            @Override
                            public void actionPerformed(ActionEvent e) {
                                //Just brings up the standard allocate extra frame, this could be expanded in the future
                                //As a point and click operation.
                                df.allocateExtraSection(e, at);
                            }
                        });
                        if (at.getStatus() == jmri.jmrit.dispatcher.ActiveTrain.DONE) {
                            popup.add(new AbstractAction(Bundle.getMessage("MenuRestartTrain")) {

                                @Override
                                public void actionPerformed(ActionEvent e) {
                                    at.allocateAFresh();
                                }
                            });
                        }
                    } else {
                        popup.add(new AbstractAction(Bundle.getMessage("MenuNewTrain")) {

                            @Override
                            public void actionPerformed(ActionEvent e) {
                                jmri.jmrit.display.layoutEditor.LayoutBlock lBlock = jmri.InstanceManager.getDefault(jmri.jmrit.display.layoutEditor.LayoutBlockManager.class).getBlockWithMemoryAssigned(getMemory());
                                if (!df.getNewTrainActive() && lBlock!=null) {
                                    df.getActiveTrainFrame().initiateTrain(e, re, lBlock.getBlock());
                                    df.setNewTrainActive(true);
                                } else {
                                    df.getActiveTrainFrame().showActivateFrame(re);
                                }
                            }

                        });
                    }
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Text edits cannot be done to Memory text - override
     */
    @Override
    public boolean setTextEditMenu(JPopupMenu popup) {
        popup.add(new AbstractAction(Bundle.getMessage("EditMemoryValue")) {

            @Override
            public void actionPerformed(ActionEvent e) {
                editMemoryValue();
            }
        });
        return true;
    }

    protected void flipIcon(int flip) {
        if (_namedIcon != null) {
            _namedIcon.flip(flip, this);
        }
        updateSize();
        repaint();
    }
    Color _saveColor;

    /**
     * Drive the current state of the display from the state of the Memory.
     */
    @Override
    public void displayState() {
        log.debug("displayState()");

        if (namedMemory == null) {  // use default if not connected yet
            setIcon(defaultIcon);
            updateSize();
            return;
        }
        if (re != null) {
            jmri.InstanceManager.throttleManagerInstance().removeListener(re.getDccLocoAddress(), this);
            re = null;
        }
        Object key = getMemory().getValue();
        displayState(key);
    }

    /**
     * Special method to transfer a setAttributes call from the LE version of
     * MemoryIcon. This eliminates the need to change references to public.
     *
     * @since 4.11.6
     * @param util The LE popup util object.
     * @param that The current positional object (this).
     */
    public void setAttributes(PositionablePopupUtil util, Positionable that) {
        _editor.setAttributes(util, that);
    }

    protected void displayState(Object key) {
        log.debug("displayState({})", key);
        if (key != null) {
            if (map == null) {
                Object val = key;
                // no map, attempt to show object directly
                if (val instanceof jmri.jmrit.roster.RosterEntry) {
                    jmri.jmrit.roster.RosterEntry roster = (jmri.jmrit.roster.RosterEntry) val;
                    val = updateIconFromRosterVal(roster);
                    flipRosterIcon = false;
                    if (val == null) {
                        return;
                    }
                }
                if (val instanceof String) {
                    String str = (String) val;
                    _icon = false;
                    setIcon(null);
                    setText(str);
                    _text = true;
                    if (log.isDebugEnabled()) {
                        log.debug("String str= \"{}\" str.trim().length()= {}", str, str.trim().length());
                        log.debug("  maxWidth()= {}, maxHeight()= {}", maxWidth(), maxHeight());
                        log.debug("  getBackground(): {}", getBackground());
                        log.debug("  _editor.getTargetPanel().getBackground(): {}", _editor.getTargetPanel().getBackground());
                        log.debug("  setAttributes to getPopupUtility({}) with", getPopupUtility());
                        log.debug("     hasBackground() {}", getPopupUtility().hasBackground());
                        log.debug("     getBackground() {}", getPopupUtility().getBackground());
                        log.debug("    on editor {}", _editor);
                    }
                    _editor.setAttributes(getPopupUtility(), this);
                } else if (val instanceof javax.swing.ImageIcon) {
                    _icon = true;
                    _text = false;
                    setIcon((javax.swing.ImageIcon) val);
                    setText(null);
                } else if (val instanceof Number) {
                    _icon = false;
                    setIcon(null);
                    setText(val.toString());
                    _text = true;
                    _editor.setAttributes(getPopupUtility(), this);
                } else if (val instanceof jmri.IdTag){
                    // most IdTags are Reportable objects, so
                    // this needs to be before Reportable
                    _icon = false;
                    _text = true;
                    setIcon(null);
                    setText(((jmri.IdTag)val).getDisplayName());
                } else if (val instanceof Reportable) {
                    _icon = false;
                    _text = true;
                    setText(((Reportable)val).toReportString());
                    setIcon(null);
                } else {
                    // don't recognize the type, do our best with toString
                    log.debug("display current value of {} as String, val= {} of Class {}",
                            getNameString(), val, val.getClass().getName());
                    _icon = false;
                    _text = true;
                    setIcon(null);
                    setText(val.toString());
                }
            } else {
                // map exists, use it
                NamedIcon newicon = map.get(key.toString());
                if (newicon != null) {

                    setText(null);
                    super.setIcon(newicon);
                } else {
                    // no match, use default
                    _icon = true;
                    _text = false;
                    setIcon(defaultIcon);
                    setText(null);
                }
            }
        } else {
            log.debug("object null");
            _icon = true;
            setIcon(defaultIcon);
            setText(null);
            _text = false;
            _editor.setAttributes(getPopupUtility(), this);
        }
        updateSize();
    }

    protected Object updateIconFromRosterVal(RosterEntry roster) {
        re = roster;
        javax.swing.ImageIcon icon = jmri.InstanceManager.getDefault(RosterIconFactory.class).getIcon(roster);
        if (icon == null || icon.getIconWidth() == -1 || icon.getIconHeight() == -1) {
            //the IconPath is still at default so no icon set
            return roster.titleString();
        } else {
            NamedIcon rosterIcon = new NamedIcon(roster.getIconPath(), roster.getIconPath());
            _text = false;
            _icon = true;
            // flip the new icon itself before it is shown: updateIcon() shows it
            // later, on the GUI thread, so flipIcon() here would flip the old one
            if (flipRosterIcon) {
                rosterIcon.flip(NamedIcon.HORIZONTALFLIP, this);
            }
            // use the roster parameter, not the re field: displayState() can clear
            // re from another thread between the assignment above and here
            jmri.InstanceManager.throttleManagerInstance().attachListener(roster.getDccLocoAddress(), this);
            Object isForward = jmri.InstanceManager.throttleManagerInstance().getThrottleInfo(roster.getDccLocoAddress(), jmri.Throttle.ISFORWARD);
            if (isForward != null) {
                if (!(Boolean) isForward) {
                    rosterIcon.flip(NamedIcon.HORIZONTALFLIP, this);
                }
            }
            updateIcon(rosterIcon);
            return null;
        }
    }

    protected jmri.jmrit.roster.RosterEntry re = null;

    /*As the size of a memory label can change we want to adjust the position of the x,y
     if the width is fixed*/
    @SuppressWarnings("hiding")  // Overriding value from SwingConstants
    static final int LEFT = 0x00;
    @SuppressWarnings("hiding")  // Overriding value from SwingConstants
    static final int RIGHT = 0x02;
    static final int CENTRE = 0x04;

    @Override
    public void updateSize() {
        if (_popupUtil.getFixedWidth() == 0) {
            //setSize(maxWidth(), maxHeight());
            switch (_popupUtil.getJustification()) {
                case LEFT:
                    super.setLocation(getOriginalX(), getOriginalY());
                    break;
                case RIGHT:
                    super.setLocation(getOriginalX() - maxWidth(), getOriginalY());
                    break;
                case CENTRE:
                    super.setLocation(getOriginalX() - (maxWidth() / 2), getOriginalY());
                    break;
                default:
                    log.warn("Unhandled justification code: {}", _popupUtil.getJustification());
                    break;
            }
            setSize(maxWidth(), maxHeight());
            setPreferredSize(new Dimension(maxWidth(), maxHeight()));
        } else {
            super.updateSize();
            if (_icon && _namedIcon != null) {
                _namedIcon.reduceTo(maxWidthTrue(), maxHeightTrue(), 0.2);
            }
        }
    }

    /*Stores the original location of the memory, this is then used to calculate
     the position of the text dependant upon the justification*/
    private int originalX = 0;
    private int originalY = 0;

    public void setOriginalLocation(int x, int y) {
        originalX = x;
        originalY = y;
        updateSize();
    }

    @Override
    public int getOriginalX() {
        return originalX;
    }

    @Override
    public int getOriginalY() {
        return originalY;
    }

    @Override
    public void setLocation(int x, int y) {
        if (_popupUtil.getFixedWidth() == 0) {
            setOriginalLocation(x, y);
        } else {
            super.setLocation(x, y);
        }
    }

    /**
     * Intercept the CPE popup menu item request and use setEditIconMenu.
     * setEditItemMenu returns false since a memory label is not an icon.
     * @param popup The current popup menu being created.
     * @return the result of setEditIconMenu.
     */
    @Override
    public boolean setEditItemMenu(JPopupMenu popup) {
        return setEditIconMenu(popup);
    }

    @Override
    public boolean setEditIconMenu(JPopupMenu popup) {
        String txt = java.text.MessageFormat.format(Bundle.getMessage("EditItem"), Bundle.getMessage("BeanNameMemory"));
        popup.add(new AbstractAction(txt) {
            @Override
            public void actionPerformed(ActionEvent e) {
                edit();
            }
        });
        return true;
    }

    @Override
    protected void edit() {
        makeIconEditorFrame(this, "Memory", true, null);
        _iconEditor.setPickList(jmri.jmrit.picker.PickListModel.memoryPickModelInstance());
        ActionListener addIconAction = (ActionEvent a) -> editMemory();
        _iconEditor.complete(addIconAction, false, true, true);
        _iconEditor.setSelection(getMemory());
    }

    void editMemory() {
        setMemory(_iconEditor.getTableSelection().getDisplayName());
        updateSize();
        _iconEditorFrame.dispose();
        _iconEditorFrame = null;
        _iconEditor = null;
        invalidate();
    }

    @Override
    public void dispose() {
        if (getMemory() != null) {
            getMemory().removePropertyChangeListener(this);
        }
        namedMemory = null;
        if (re != null) {
            jmri.InstanceManager.throttleManagerInstance().removeListener(re.getDccLocoAddress(), this);
            re = null;
        }
        super.dispose();
    }

    @Override
    public void doMouseClicked(JmriMouseEvent e) {
        if (e.getClickCount() == 2) { // double click?
            if (!getEditor().isEditable() && isValueEditDisabled()) {
                log.debug("Double click memory value edit is disabled");
                return;
            }
            editMemoryValue();
        }
    }

    protected void editMemoryValue() {

        String reval = (String)JmriJOptionPane.showInputDialog(this,
                                     Bundle.getMessage("EditCurrentMemoryValue", namedMemory.getName()),
                                     getMemory().getValue());

        setValue(reval);
        updateSize();
    }

    //This is used by the LayoutEditor
    protected boolean updateBlockValue = false;

    public void updateBlockValueOnChange(boolean boo) {
        updateBlockValue = boo;
    }

    public boolean updateBlockValueOnChange() {
        return updateBlockValue;
    }

    protected boolean flipRosterIcon = false;

    protected void addRosterToIcon(RosterEntry roster) {
        Object[] options = {"Facing West",
            "Facing East",
            "Do Not Add"};
        int n = JmriJOptionPane.showOptionDialog(this, // TODO I18N
                "Would you like to assign loco "
                + roster.titleString() + " to this location",
                "Assign Loco",
                JmriJOptionPane.DEFAULT_OPTION,
                JmriJOptionPane.QUESTION_MESSAGE,
                null,
                options,
                options[2]);
        if ( n == 2 || n==JmriJOptionPane.CLOSED_OPTION ) { // option array 2 Do Not Add, or Dialog closed
            return;
        }
        flipRosterIcon = (n == 0); // true if option array position 0, Facing West
        if (getValue() == roster) {
            //No change in the loco but a change in direction facing might have occurred
            updateIconFromRosterVal(roster);
        } else {
            setValue(roster);
        }
    }

    protected Object getValue() {
        if (getMemory() == null) {
            return null;
        }
        return getMemory().getValue();
    }

    protected void setValue(Object val) {
        getMemory().setValue(val);
    }

    class TransferHandler extends javax.swing.TransferHandler {
        @Override
        public boolean canImport(JComponent c, DataFlavor[] transferFlavors) {
            for (DataFlavor flavor : transferFlavors) {
                if (RosterEntrySelection.rosterEntryFlavor.equals(flavor)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean importData(JComponent c, Transferable t) {
            try {
                ArrayList<RosterEntry> REs = RosterEntrySelection.getRosterEntries(t);
                for (RosterEntry roster : REs) {
                    addRosterToIcon(roster);
                }
            } catch (java.awt.datatransfer.UnsupportedFlavorException | java.io.IOException e) {
                log.error("Could not add a RosterEntry to Icon.", e);
            }
            return true;
        }

    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MemoryIcon.class);

}
