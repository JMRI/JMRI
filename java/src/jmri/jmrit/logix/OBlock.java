package jmri.jmrit.logix;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.awt.Color;
import java.awt.Font;
import java.beans.PropertyChangeListener;
import java.util.*;
import java.util.stream.Collectors;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.NamedBeanHandle;
import jmri.NamedBeanUsageReport;
import jmri.Path;
import jmri.Sensor;
import jmri.Turnout;
import jmri.jmrit.display.layoutEditor.LayoutCrossings;
import jmri.util.ThreadingUtil;

/**
 * OBlock extends jmri.Block to be used in Logix Conditionals and Warrants. It
 * is the smallest piece of track that can have occupancy detection. A better
 * name would be Detection Circuit. However, an OBlock can be defined without an
 * occupancy sensor and used to calculate routes.
 * <p>
 * Additional states are defined to indicate status of the track and trains to
 * control panels. A jmri.Block has a PropertyChangeListener on the occupancy
 * sensor and the OBlock will pass state changes of the occ.sensor on to its
 * Warrant.
 * <p>
 * Entrances (exits when train moves in opposite direction) to OBlocks have
 * Portals. A Portal object is a pair of OBlocks. Each OBlock has a list of its
 * Portals.
 * <p>
 * When an OBlock (Detection Circuit) has a Portal whose entrance to the OBlock
 * has a signal, then the OBlock and its chains of adjacent OBlocks up to the
 * next OBlock having an entrance Portal with a signal, can be considered a
 * "Block" in the sense of a prototypical railroad. Preferably all entrances to
 * the "Block" should have entrance Portals with a signal.
 * <p>
 * A Portal has a list of paths (OPath objects) for each OBlock it separates.
 * The paths are determined by the turnout settings of the turnouts contained in
 * the block. Paths are contained within the Block boundaries. Names of OPath
 * objects only need be unique within an OBlock.
 *
 * @author Pete Cressman (C) 2009
 * @author Egbert Broerse (C) 2020
 */
public class OBlock extends jmri.Block implements java.beans.PropertyChangeListener {

    public enum OBlockStatus {
        Unoccupied(UNOCCUPIED, "unoccupied", Bundle.getMessage("unoccupied")),
        Occupied(OCCUPIED, "occupied", Bundle.getMessage("occupied")),
        Allocated(ALLOCATED, "allocated", Bundle.getMessage("allocated")),
        Running(RUNNING, "running", Bundle.getMessage("running")),
        OutOfService(OUT_OF_SERVICE, "outOfService", Bundle.getMessage("outOfService")),
        Dark(UNDETECTED, "dark", Bundle.getMessage("dark")),
        TrackError(TRACK_ERROR, "powerError", Bundle.getMessage("powerError"));

        private final int status;
        private final String name;
        private final String descr;

        private static final Map<String, OBlockStatus> map = new HashMap<>();
        private static final Map<String, OBlockStatus> reverseMap = new HashMap<>();

        OBlockStatus(int status, String name, String descr) {
            this.status = status;
            this.name = name;
            this.descr = descr;
        }

        public int getStatus() { return status; }

        public String getName() { return name; }

        public String getDescr() { return descr; }

        public static OBlockStatus getByName(String name) { return map.get(name); }
        public static OBlockStatus getByDescr(String descr) { return reverseMap.get(descr); }

        static {
            for (OBlockStatus oblockStatus : OBlockStatus.values()) {
                map.put(oblockStatus.getName(), oblockStatus);
                reverseMap.put(oblockStatus.getDescr(), oblockStatus);
            }
        }
    }

    /*
     * OBlock states:
     * NamedBean.UNKNOWN                 = 0x01
     * Block.OCCUPIED =  Sensor.ACTIVE   = 0x02
     * Block.UNOCCUPIED = Sensor.INACTIVE= 0x04
     * NamedBean.INCONSISTENT            = 0x08
     * Add the following to the 4 sensor states.
     * States are OR'ed to show combination.  e.g. ALLOCATED | OCCUPIED = allocated block is occupied
     */
    public static final int ALLOCATED = 0x10;      // reserve the block for subsequent use by a train
    public static final int RUNNING = 0x20;        // OBlock that running train has reached
    public static final int OUT_OF_SERVICE = 0x40; // OBlock that should not be used
    public static final int TRACK_ERROR = 0x80;    // OBlock has Error
    // UNDETECTED state bit is used for DARK blocks
    // public static final int DARK = 0x01;        // meaning: OBlock has no Sensor, same as UNKNOWN

    private static final Color DEFAULT_FILL_COLOR = new Color(200, 0, 200);

    /**
     * String constant to represent path State.
     */
    public static final String PROPERTY_PATH_STATE = "pathState";

    /**
     * String constant to represent path Count.
     */
    public static final String PROPERTY_PATH_COUNT = "pathCount";

    /**
     * String constant to represent portal Count.
     */
    public static final String PROPERTY_PORTAL_COUNT = "portalCount";

    /**
     * String constant to represent deleted.
     */
    public static final String PROPERTY_DELETED = "deleted";

    public static String getLocalStatusName(String str) {
        return OBlockStatus.getByName(str).getDescr();
    }

    public static String getSystemStatusName(String str) {
        return OBlockStatus.getByDescr(str).getName();
    }
    private List<Portal> _portals = new ArrayList<>();     // portals to this block

    private Warrant _warrant;        // when not null, oblock is allocated to this warrant
    private String _pathName;        // when not null, this is the allocated path or last path used by a warrant
    protected long _entryTime;       // time when block became occupied
    private boolean _metric = false; // desired display mode
    private NamedBeanHandle<Sensor> _errNamedSensor;
    private Color _markerForeground = Color.WHITE;
    private Color _markerBackground = DEFAULT_FILL_COLOR;
    private Font _markerFont;

    public OBlock(@Nonnull String systemName) {
        super(systemName);
        OBlock.this.setState(UNDETECTED);
    }

    public OBlock(@Nonnull String systemName, String userName) {
        super(systemName, userName);
        OBlock.this.setState(UNDETECTED);
    }

    /* What super does currently is fine.
     * FindBug wants us to duplicate and override anyway
     */
    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj == null) {
            return false;
        }

        if (!getClass().equals(obj.getClass())) {
            return false;
        } else {
            OBlock b = (OBlock) obj;
            return b.getSystemName().equals(this.getSystemName());
        }
    }

    @Override
    public int hashCode() {
        return this.getSystemName().hashCode();
    }

    /**
     * {@inheritDoc}
     * <p>
     * Override to only set an existing sensor and to amend state with not
     * UNDETECTED return true if an existing Sensor is set or sensor is to be
     * removed from block.
     */
    @Override
    public boolean setSensor(String pName) {
        Sensor oldSensor = getSensor();
        Sensor newSensor = null;
        if (pName != null && pName.trim().length() > 0) {
            newSensor = InstanceManager.sensorManagerInstance().getByUserName(pName);
            if (newSensor == null) {
                newSensor = InstanceManager.sensorManagerInstance().getBySystemName(pName);
            }
            if (newSensor == null) {
                log.error("No sensor named '{}' exists.", pName);
                return false;
            }
        }
        if (oldSensor != null && oldSensor.equals(newSensor)) {
            return true;
        }

        // save the non-sensor states
        int saveState = getState() & ~(UNKNOWN | OCCUPIED | UNOCCUPIED | INCONSISTENT | UNDETECTED);
        if (newSensor == null || pName == null) {
            setNamedSensor(null);
        } else {
            setNamedSensor(InstanceManager.getDefault(jmri.NamedBeanHandleManager.class).
                getNamedBeanHandle(pName, newSensor));
        }
        setState(getState() | saveState);   // add them back into new sensor
        firePropertyChange(OCC_SENSOR_CHANGE, oldSensor, newSensor);
        return true;
    }

    // override to determine if not UNDETECTED
    @Override
    public void setNamedSensor(@CheckForNull NamedBeanHandle<Sensor> namedSensor) {
        super.setNamedSensor(namedSensor);
        Sensor s = getSensor();
        if ( s != null) {
            setState( s.getState() & ~UNDETECTED);
        }
    }

    /**
     * @param pName name of error sensor
     * @return true if successful
     */
    public boolean setErrorSensor(@CheckForNull String pName) {
        NamedBeanHandle<Sensor> newErrSensorHdl = null;
        Sensor newErrSensor = null;
        if (pName != null && pName.trim().length() > 0) {
            newErrSensor = InstanceManager.sensorManagerInstance().getByUserName(pName);
            if (newErrSensor == null) {
                newErrSensor = InstanceManager.sensorManagerInstance().getBySystemName(pName);
            }
           if (newErrSensor != null) {
                newErrSensorHdl = InstanceManager.getDefault(jmri.NamedBeanHandleManager.class).
                    getNamedBeanHandle(pName, newErrSensor);
           }
           if (newErrSensor == null) {
               log.error("No sensor named '{}' exists.", pName);
               return false;
           }
        }
        if (_errNamedSensor != null) {
            if (_errNamedSensor.equals(newErrSensorHdl)) {
                return true;
            } else {
                _errNamedSensor.getBean().removePropertyChangeListener(this);
            }
        }

        _errNamedSensor = newErrSensorHdl;
        setState(getState() & ~TRACK_ERROR);
        if (newErrSensor  != null) {
            newErrSensor.addPropertyChangeListener( this,
                _errNamedSensor.getName(), "OBlock Error Sensor " + getDisplayName());
            if (newErrSensor.getState() == Sensor.ACTIVE) {
                setState(getState() | TRACK_ERROR);
            } else {
                setState(getState() & ~TRACK_ERROR);
            }
        }
        return true;
    }

    @CheckForNull
    public Sensor getErrorSensor() {
        if (_errNamedSensor == null) {
            return null;
        }
        return _errNamedSensor.getBean();
    }

    @CheckForNull
    public NamedBeanHandle<Sensor> getNamedErrorSensor() {
        return _errNamedSensor;
    }

    @Override
    public void propertyChange(java.beans.PropertyChangeEvent evt) {
        if (log.isDebugEnabled()) {
            log.debug("property change: of \"{}\" property {} is now {} from {}",
                    getDisplayName(), evt.getPropertyName(), evt.getNewValue(), evt.getSource().getClass().getName());
        }
        if ((getErrorSensor() != null) && (evt.getSource().equals(getErrorSensor()))
            && Sensor.PROPERTY_KNOWN_STATE.equals(evt.getPropertyName())) {
            int errState = ((Integer) evt.getNewValue());
            int oldState = getState();
            if (errState == Sensor.ACTIVE) {
                setState(oldState | TRACK_ERROR);
            } else {
                setState(oldState & ~TRACK_ERROR);
            }
            firePropertyChange(PROPERTY_PATH_STATE, oldState, getState());
        }
    }

    /**
     * Another block sharing a turnout with this block queries whether turnout
     * is in use.
     *
     * @param path that uses a common shared turnout
     * @return If warrant exists and path==pathname, return warrant display
     *         name, else null.
     */
    @CheckForNull
    protected String isPathSet(@Nonnull String path) {
        String msg = null;
        if (_warrant != null && path.equals(_pathName)) {
            msg = _warrant.getDisplayName();
        }
        log.trace("Path \"{}\" in oblock \"{}\" {}", path, getDisplayName(),
            (msg == null ? "not set" : " set in warrant " + msg));
        return msg;
    }

    @CheckForNull
    public Warrant getWarrant() {
        return _warrant;
    }

    public boolean isAllocatedTo( @CheckForNull Warrant warrant) {
        if (warrant == null) {
            return false;
        }
        return warrant.equals(_warrant);
    }

    public String getAllocatedPathName() {
        return _pathName;
    }

    public void setMetricUnits(boolean type) {
        _metric = type;
    }

    public boolean isMetric() {
        return _metric;
    }

    public void setMarkerForeground(Color c) {
        _markerForeground = c;
    }

    public Color getMarkerForeground() {
        return _markerForeground;
    }

    public void setMarkerBackground(Color c) {
        _markerBackground = c;
    }

    public Color getMarkerBackground() {
        return _markerBackground;
    }

    public void setMarkerFont(Font f) {
        _markerFont = f;
    }

    public Font getMarkerFont() {
        return _markerFont;
    }

    /**
     * Update the OBlock status.
     * Block.setState fires the "state" property change with this OBlock as
     * its source, as used by the Web Server and CPE indicator track icons.
     *
     * @param v the new state, from OBlock.ALLOCATED etc, named 'status' in JSON Servlet and Web Server
     */
    @Override
    public void setState(int v) {
        super.setState(v);
        log.debug("\"{}\" setState({})", getDisplayName(), getState());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void setValue(Object o) {
        super.setValue(o);
        if (o == null) {
            _markerForeground = Color.WHITE;
            _markerBackground = DEFAULT_FILL_COLOR;
            _markerFont = null;
        }
    }

    /*_
     *  From the universal name for block status, check if it is the current status
     */
    public boolean statusIs(String statusName) {
        OBlockStatus oblockStatus = OBlockStatus.getByName(statusName);
        if (oblockStatus != null) {
            return ((getState() & oblockStatus.getStatus()) != 0);
        }
        log.error("\"{}\" type not found.  Update Conditional State Variable testing OBlock \"{}\" status",
                getDisplayName(), statusName);
        return false;
    }

    public boolean isDark() {
        return (getState() & OBlock.UNDETECTED) != 0;
    }

    public boolean isOccupied() {
        return (getState() & OBlock.OCCUPIED) != 0;
    }

    @CheckForNull
    public String occupiedBy() {
        Warrant w = _warrant;
        if (isOccupied()) {
            if (w != null) {
                return w.getTrainName();
            } else {
                return Bundle.getMessage("unknownTrain");
            }
        } else {
            return null;
        }
    }

    /**
     * Test that block is not occupied and not allocated
     *
     * @return true if not occupied and not allocated
     */
    public boolean isFree() {
        int state = getState();
        return ((state & ALLOCATED) == 0 && (state & OCCUPIED) == 0);
    }

    /**
     * Allocate (reserves) the block for the Warrant Note the block may be
     * OCCUPIED by a non-warranted train, but the allocation is permitted.
     *
     * @param warrant the Warrant
     * @return message with if block is already allocated to another warrant or
     *         block is OUT_OF_SERVICE
     */
    @CheckForNull
    public String allocate(Warrant warrant) {
        if (warrant == null) {
            log.error("allocate(warrant) called with null warrant in block \"{}\"!", getDisplayName());
            return "ERROR! allocate called with null warrant in block \"" + getDisplayName() + "\"!";
        }
        if (_warrant != null) {
            if (!warrant.equals(_warrant)) {
                return Bundle.getMessage("AllocatedToWarrant",
                        _warrant.getDisplayName(), getDisplayName(), _warrant.getTrainName());
            } else {
                return null;
            }
        }
        jmri.BlockHolders.Holding other = otherHolding(this, warrant);
        if (other == null) {
            other = heldAcross(this, warrant);
        }
        if (other != null) {
            return Bundle.getMessage("TrackHeldElsewhere", getDisplayName(), other.getDescription());
        }
        /*
        int state = getState();
        if ((state & OUT_OF_SERVICE) != 0) {
            return Bundle.getMessage("BlockOutOfService", getDisplayName());
        }*/

        _warrant = warrant;
        if (log.isDebugEnabled()) {
            log.debug("Allocate OBlock \"{}\" to warrant \"{}\".",
                    getDisplayName(), warrant.getDisplayName());
        }
        super.setState(getState() | ALLOCATED);
        return null;
    }

    /**
     * What holds the track of a block that a warrant wants, of the kinds the
     * Warrant preferences say to keep off: Dispatcher's Sections with "Keep off
     * track held by Dispatcher", Entry/Exit routes with "Keep off Entry/Exit
     * routes", and moving trains with "Keep off track ahead of moving trains".
     * What manual trains hold, and Blocks a train may still be in, always
     * count: there are none unless train tracking's options for them are on.
     * Track that crosses the block on the level counts as the block does.
     * What is held for the warrant's own train doesn't count.
     *
     * @param block   the block
     * @param warrant the warrant that wants it
     * @return the holding, or null if there is none to keep off
     */
    @CheckForNull
    static jmri.BlockHolders.Holding otherHolding(@Nonnull OBlock block, @Nonnull Warrant warrant) {
        WarrantPreferences prefs = WarrantPreferences.getDefault();
        return LayoutCrossings.getHoldingOnOrAcross(block, h -> {
            switch (h.getKind()) {
                case DISPATCHER:
                    return prefs.getKeepOffDispatcherTrack();
                case ENTRY_EXIT:
                    return prefs.getKeepOffEntryExitRoutes() && !isForWarrantsTrain(h, warrant);
                case MOVING_TRAIN:
                    return prefs.getKeepOffTrackAheadOfTrains() && !isForWarrantsTrain(h, warrant);
                case MANUAL_TRAIN:    // there is none unless manual trains hold track
                case TRAIN_MAY_BE_IN: // there is none unless Hold Blocks a Train May Still Be In is on
                    return !isForWarrantsTrain(h, warrant);
                default:
                    return false;
            }
        });
    }

    /**
     * Whether track is held by the train a warrant runs, or for it, as an
     * Entry/Exit route set for it is.
     */
    private static boolean isForWarrantsTrain(jmri.BlockHolders.Holding h, Warrant warrant) {
        if (h.getHolder() instanceof jmri.TrainRecord) {
            return isWarrantsTrain((jmri.TrainRecord) h.getHolder(), warrant);
        }
        jmri.TrainRecordManager trm = InstanceManager.getNullableDefault(jmri.TrainRecordManager.class);
        return trm != null && trm.getRecords().stream().anyMatch(r -> isWarrantsTrain(r, warrant) && h.isFor(r));
    }

    /**
     * What another warrant holds that crosses the track of a block on the
     * level: the block of the other track of a level crossing, for example. Where
     * the warrant's train stands on the crossing as it starts, only a train on
     * the other track with it counts: the other warrant can't use the crossing
     * until this train has gone.
     *
     * @param block   the block
     * @param warrant the warrant that wants it
     * @return the holding, or null if there is none
     */
    @CheckForNull
    static jmri.BlockHolders.Holding heldAcross(@Nonnull OBlock block, @Nonnull Warrant warrant) {
        for (OBlock across : InstanceManager.getDefault(OBlockManager.class).getBlocksCrossing(block)) {
            Warrant other = across.getWarrant();
            if (other != null && !other.equals(warrant) && (across.isOccupied() || !warrant.startsIn(block))) {
                return new jmri.BlockHolders.Holding(other, jmri.BlockHolders.Kind.WARRANT,
                        Bundle.getMessage("HeldByWarrantAcross", other.getDisplayName(), other.getTrainName(),
                                across.getDisplayName()));
            }
        }
        return null;
    }

    static boolean isWarrantsTrain(jmri.TrainRecord r, Warrant warrant) {
        if (r.getName().equals(warrant.getTrainName())) {
            return true;
        }
        jmri.BasicRosterEntry first = r.getFirstRosterEntry();
        String rosterId = warrant.getSpeedUtil().getRosterId();
        return first != null && rosterId != null && rosterId.equals(first.getId());
    }

    // Highlights track icons to show that block is allocated.
    protected void showAllocated(Warrant warrant, String pathName) {
        if (_warrant != null && !_warrant.equals(warrant)) {
            return;
        }
        if (_pathName == null) {
            _pathName = pathName;
        }
        firePropertyChange(PROPERTY_PATH_STATE, 0, getState());
//        super.setState(getState());
    }

    /**
     * Note path name may be set if block is not allocated to a warrant. For use
     * by CircuitBuilder Only. (test paths for editCircuitPaths)
     *
     * @param pathName name of a path
     * @return error message, otherwise null
     */
    @CheckForNull
    public String allocatePath(String pathName) {
        log.debug("Allocate OBlock path \"{}\" in block \"{}\", state= {}",
                pathName, getSystemName(), getState());
        if (pathName == null) {
            log.error("allocate called with null pathName in block \"{}\"!", getDisplayName());
            return null;
        } else if (_warrant != null) {
            // allocated to another warrant
            return Bundle.getMessage("AllocatedToWarrant",
                    _warrant.getDisplayName(), getDisplayName(), _warrant.getTrainName());
        }
        _pathName = pathName;
        //  DO NOT ALLOCATE block
        return null;
    }

    public String getAllocatingWarrantName() {
        if (_warrant == null) {
            return ("no warrant");
        } else {
            return _warrant.getDisplayName();
        }
    }

    /**
     * Remove allocation state // maybe restore this? Remove listener regardless of ownership
     *
     * @param warrant warrant that has reserved this block. null is allowed for
     *                Conditionals and CircuitBuilder to reset the block.
     *                Otherwise, null should not be used.
     * @return true if warrant deallocated.
     */
    public boolean deAllocate(Warrant warrant) {
        if (warrant == null) {
            return true;
        }
        if (_warrant != null) {
            if (!_warrant.equals(warrant)) {
                log.warn("{} cannot deallocate. {}", warrant.getDisplayName(), Bundle.getMessage("AllocatedToWarrant",
                        _warrant.getDisplayName(), getDisplayName(), _warrant.getTrainName()));
                return false;
            }
            Warrant curWarrant = _warrant;
            _warrant = null;    // At times, removePropertyChangeListener may be run on a delayed thread.
            try {
                if (log.isDebugEnabled()) {
                    log.debug("deAllocate block \"{}\" from warrant \"{}\"",
                            getDisplayName(), warrant.getDisplayName());
                }
                removePropertyChangeListener(curWarrant);
            } catch (Exception ex) {
                // disposed warrant may throw null pointer - continue deallocation
                log.trace("Warrant {} unregistered.", curWarrant.getDisplayName(), ex);
            }
        }
        _warrant = null;
        if (_pathName != null) {
            OPath path = getPathByName(_pathName);
            if (path != null) {
                int lockState = Turnout.CABLOCKOUT & Turnout.PUSHBUTTONLOCKOUT;
                path.setTurnouts(0, false, lockState, false);
                Portal portal = path.getFromPortal();
                if (portal != null) {
                    portal.setState(Portal.UNKNOWN);
                }
                portal = path.getToPortal();
                if (portal != null) {
                    portal.setState(Portal.UNKNOWN);
                }
            }
        }
        super.setState(getState() & ~(ALLOCATED | RUNNING));  // unset allocated and running bits
        if (InstanceManager.containsDefault(jmri.BlockHolders.class)) {
            InstanceManager.getDefault(jmri.BlockHolders.class).released(List.of(this));
        }
        InstanceManager.getDefault(OBlockManager.class).tellWarrantsAcross(this);
        return true;
    }

    public void setOutOfService(boolean set) {
        if (set) {
            setState(getState() | OUT_OF_SERVICE);  // set OoS bit
        } else {
            setState(getState() & ~OUT_OF_SERVICE);  // unset OoS bit
        }
    }

    public void setError(boolean set) {
        if (set) {
            setState(getState() | TRACK_ERROR);  // set err bit
        } else {
            setState(getState() & ~TRACK_ERROR);  // unset err bit
        }
    }

    /**
     * Enforce unique portal names. Portals are now managed beans since 2014.
     * This enforces unique names.
     *
     * @param portal the Portal to add
     */
    public void addPortal(Portal portal) {
        String name = getDisplayName();
        if (!name.equals(portal.getFromBlockName()) && !name.equals(portal.getToBlockName())) {
            log.warn("{} not in block {}", portal.getDescription(), getDisplayName());
            return;
        }
        String pName = portal.getName();
        if (pName != null) {  // pName may be null if called from Portal ctor
            for (Portal value : _portals) {
                if (pName.equals(value.getName())) {
                    return;
                }
            }
        }
        int oldSize = _portals.size();
        _portals.add(portal);
        log.trace("add portal \"{}\" to Block \"{}\"", portal.getName(), getDisplayName());
        firePropertyChange(PROPERTY_PORTAL_COUNT, oldSize, _portals.size());
    }

    /**
     * Remove portal from OBlock and stub all paths using this portal to be dead
     * end spurs.
     *
     * @param portal the Portal to remove
     */
    @SuppressFBWarnings(value = "BC_UNCONFIRMED_CAST_OF_RETURN_VALUE", justification = "OPath extends Path")
    protected void removePortal(@CheckForNull Portal portal) {
        if (portal != null) {
            Iterator<Path> iter = getPaths().iterator();
            while (iter.hasNext()) {
                OPath path = (OPath) iter.next();
                if (portal.equals(path.getFromPortal())) {
                    path.setFromPortal(null);
                    log.trace("removed Portal {} from Path \"{}\" in oblock {}",
                            portal.getName(), path.getName(), getDisplayName());
                }
                if (portal.equals(path.getToPortal())) {
                    path.setToPortal(null);
                    log.trace("removed Portal {} from Path \"{}\" in oblock {}",
                            portal.getName(), path.getName(), getDisplayName());
                }
            }
            iter = getPaths().iterator();
            while (iter.hasNext()) {
                OPath path = (OPath) iter.next();
                if (path.getFromPortal() == null && path.getToPortal() == null) {
                    removeOPath(path);
                    log.trace("removed Path \"{}\" from oblock {}", path.getName(), getDisplayName());
                }
            }
            int oldSize = _portals.size();
            _portals = _portals.stream().filter(p -> !Objects.equals(p,portal)).collect(Collectors.toList());
            firePropertyChange(PROPERTY_PORTAL_COUNT, oldSize, _portals.size());
        }
    }

    public Portal getPortalByName(String name) {
        for (Portal po : _portals) {
            if (po.getName().equals(name)) {
                return po;
            }
        }
        return null;
    }

    @Nonnull
    public List<Portal> getPortals() {
        return new ArrayList<>(_portals);
    }

    public void setPortals(ArrayList<Portal> portals) {
        _portals = portals;
    }

    @SuppressFBWarnings(value = "BC_UNCONFIRMED_CAST_OF_RETURN_VALUE", justification = "OPath extends Path")
    public OPath getPathByName(String name) {
        for (Path opa : getPaths()) {
            OPath path = (OPath) opa;
            if (path.getName().equals(name)) {
                return path;
            }
        }
        return null;
    }

    @Override
    public void setLength(float len) {
        // Only shorten paths longer than 'len'
        getPaths().stream().forEach(p -> {
            if (p.getLength() > len) {
                p.setLength(len); // set to default
            }
        });
        super.setLength(len);
    }

    /**
     * Enforce unique path names within OBlock, but allow a duplicate name of an
     * OPath from another OBlock to be checked if it is in one of the OBlock's
     * Portals.
     *
     * @param path the OPath to add
     * @return true if path was added to OBlock
     */
    @SuppressFBWarnings(value = "BC_UNCONFIRMED_CAST_OF_RETURN_VALUE", justification = "OPath extends Path")
    public boolean addPath(OPath path) {
        String pName = path.getName();
        log.trace("addPath \"{}\" to OBlock {}", pName, getSystemName());
        List<Path> list = getPaths();
        for (Path p : list) {
            if (((OPath) p).equals(path)) {
                log.trace("Path \"{}\" duplicated in OBlock {}", pName, getSystemName());
                return false;
            }
            if (pName.equals(((OPath) p).getName())) {
                log.trace("Path named \"{}\" already exists in OBlock {}", pName, getSystemName());
                return false;
            }
        }
        OBlock pathBlock = (OBlock) path.getBlock();
        if (pathBlock != null && !this.equals(pathBlock)) {
            log.warn("Path \"{}\" already in block {}, cannot be added to block {}",
                    pName, pathBlock.getDisplayName(), getDisplayName());
            return false;
        }
        path.setBlock(this);
        Portal portal = path.getFromPortal();
        if (portal != null) {
            if (!portal.addPath(path)) {
                log.trace("Path \"{}\" rejected by portal  {}", pName, portal.getName());
                return false;
            }
        }
        portal = path.getToPortal();
        if (portal != null) {
            if (!portal.addPath(path)) {
                log.debug("Path \"{}\" rejected by portal  {}", pName, portal.getName());
                return false;
            }
        }
        super.addPath(path);
        firePropertyChange(PROPERTY_PATH_COUNT, null, getPaths().size());
        return true;
    }

    public boolean removeOPath(OPath path) {
        jmri.Block block = path.getBlock();
        if (block != null && !getSystemName().equals(block.getSystemName())) {
            return false;
        }
        if (!InstanceManager.getDefault(jmri.jmrit.logix.WarrantManager.class).okToRemoveBlockPath(this, path)) {
            return false;
        }
        path.clearSettings();
        super.removePath(path);
        // remove path from its portals
        Portal portal = path.getToPortal();
        if (portal != null) {
            portal.removePath(path);
        }
        portal = path.getFromPortal();
        if (portal != null) {
            portal.removePath(path);
        }
        path.dispose();
        firePropertyChange(PROPERTY_PATH_COUNT, path, getPaths().size());
        return true;
    }

    /**
     * Set Turnouts for the path.
     * <p>
     * Called by warrants to set turnouts for a train it is able to run.
     * The warrant parameter verifies that the block is
     * indeed allocated to the warrant. If the block is unwarranted then the
     * block is allocated to the calling warrant. A logix conditional may also
     * call this method with a null warrant parameter for manual logix control.
     * If the block is under a different warrant the call will be rejected.
     *
     * @param pathName name of the path
     * @param warrant  warrant the block is allocated to
     * @return error message if the call fails. null if the call succeeds
     */
    protected String setPath(String pathName, Warrant warrant) {
        OPath path = getPathByName(pathName);
        if (path == null) {
            return Bundle.getMessage("PathNotFound", pathName, getDisplayName());
        }
        if (warrant == null || !warrant.equals(_warrant)) {
            String name;
            if (_warrant != null) {
                name = _warrant.getDisplayName();
            } else {
                name = Bundle.getMessage("Warrant");
            }
            return Bundle.getMessage("PathNotSet", pathName, getDisplayName(), name);
        }
        _pathName = pathName;
        int lockState = Turnout.CABLOCKOUT & Turnout.PUSHBUTTONLOCKOUT;
        path.setTurnouts(0, true, lockState, true);
        firePropertyChange(PROPERTY_PATH_STATE, 0, getState());
        if (log.isTraceEnabled()) {
            log.debug("setPath: Path \"{}\" in path \"{}\" {} set for warrant {}",
                    pathName, getDisplayName(), _pathName, warrant.getDisplayName());
        }
        return null;
    }

    protected OPath getPath() {
        if (_pathName == null) {
            return null;
        }
        return getPathByName(_pathName);
    }

    /*
     * Call for Circuit Builder to make icon color changes for its GUI
     */
    public void pseudoPropertyChange(String propName, Object old, Object n) {
        log.trace("pseudoPropertyChange: Block \"{}\" property \"{}\" new value= {}",
                getSystemName(), propName, n);
        firePropertyChange(propName, old, n);
    }

    /**
     * (Override) Handles Block sensor going INACTIVE: this block is empty.
     * Called by handleSensorChange
     */
    @Override
    public void goingInactive() {
        //log.debug("OBlock \"{}\" going UNOCCUPIED from state= {}", getDisplayName(), getState());
        // preserve the non-sensor states
        // non-UNOCCUPIED sensor states are removed (also cannot be RUNNING there if being UNOCCUPIED)
        setState((getState() & ~(UNKNOWN | OCCUPIED | INCONSISTENT | RUNNING)) | UNOCCUPIED);
        setValue(null);
        if (_warrant != null) {
            ThreadingUtil.runOnLayout(() -> _warrant.goingInactive(this));
        }
    }

    /**
     * (Override) Handles Block sensor going ACTIVE: this block is now occupied,
     * figure out from who and copy their value. Called by handleSensorChange
     */
    @Override
    public void goingActive() {
        // preserve the non-sensor states when being OCCUPIED and remove non-OCCUPIED sensor states
        setState((getState() & ~(UNKNOWN | UNOCCUPIED | INCONSISTENT)) | OCCUPIED);
        _entryTime = System.currentTimeMillis();
        if (_warrant != null) {
            ThreadingUtil.runOnLayout(() -> _warrant.goingActive(this));
        }
    }

    @Override
    public void goingUnknown() {
        setState((getState() & ~(UNOCCUPIED | OCCUPIED | INCONSISTENT)) | UNKNOWN);
    }

    @Override
    public void goingInconsistent() {
        setState((getState() & ~(UNKNOWN | UNOCCUPIED | OCCUPIED)) | INCONSISTENT);
    }

    @Override
    @SuppressFBWarnings(value = "BC_UNCONFIRMED_CAST_OF_RETURN_VALUE", justification = "OPath extends Path")
    public void dispose() {
        if (!InstanceManager.getDefault(WarrantManager.class).okToRemoveBlock(this)) {
            return;
        }
        firePropertyChange(PROPERTY_DELETED, null, null);
        // remove paths first
        for (Path pa : getPaths()) {
            removeOPath((OPath)pa);
        }
        for (Portal portal : getPortals()) {
            if (log.isTraceEnabled()) {
                log.debug("this = {}, toBlock = {}, fromblock= {}", getDisplayName(),
                        portal.getToBlock().getDisplayName(), portal.getFromBlock().getDisplayName());
            }
            if (this.equals(portal.getToBlock())) {
                portal.setToBlock(null, false);
            }
            if (this.equals(portal.getFromBlock())) {
                portal.setFromBlock(null, false);
            }
        }
        _portals.clear();
        for (PropertyChangeListener listener : getPropertyChangeListeners()) {
            removePropertyChangeListener(listener);
        }
        jmri.InstanceManager.getDefault(OBlockManager.class).deregister(this);
        super.dispose();
    }

    public String getDescription() {
        return java.text.MessageFormat.format(
                Bundle.getMessage("BlockDescription"), getDisplayName());
    }

    @Override
    public List<NamedBeanUsageReport> getUsageReport(NamedBean bean) {
        List<NamedBeanUsageReport> report = new ArrayList<>();
        List<NamedBean> duplicateCheck = new ArrayList<>();
        if (bean != null) {
            if (log.isDebugEnabled()) {
                Sensor s = getSensor();
                log.debug("oblock: {}, sensor = {}", getDisplayName(), (s==null?"Dark OBlock":s.getDisplayName()));  // NOI18N
            }
            if (bean.equals(getSensor())) {
                report.add(new NamedBeanUsageReport("OBlockSensor"));  // NOI18N
            }
            if (bean.equals(getErrorSensor())) {
                report.add(new NamedBeanUsageReport("OBlockSensorError"));  // NOI18N
            }
            if (bean.equals(getWarrant())) {
                report.add(new NamedBeanUsageReport("OBlockWarant"));  // NOI18N
            }

            getPortals().forEach((portal) -> {
                if (log.isDebugEnabled()) {
                    log.debug("    portal: {}, fb = {}, tb = {}, fs = {}, ts = {}",  // NOI18N
                            portal.getName(), portal.getFromBlockName(), portal.getToBlockName(),
                            portal.getFromSignalName(), portal.getToSignalName());
                }
                if (bean.equals(portal.getFromBlock()) || bean.equals(portal.getToBlock())) {
                    report.add(new NamedBeanUsageReport("OBlockPortalNeighborOBlock", portal.getName()));  // NOI18N
                }
                if (bean.equals(portal.getFromSignal()) || bean.equals(portal.getToSignal())) {
                    report.add(new NamedBeanUsageReport("OBlockPortalSignal", portal.getName()));  // NOI18N
                }

                portal.getFromPaths().forEach((path) -> {
                    log.debug("        from path = {}", path.getName());  // NOI18N
                    path.getSettings().forEach((setting) -> {
                        log.debug("            turnout = {}", setting.getBean().getDisplayName());  // NOI18N
                        if (bean.equals(setting.getBean())) {
                            if (!duplicateCheck.contains(bean)) {
                                report.add(new NamedBeanUsageReport("OBlockPortalPathTurnout", portal.getName()));  // NOI18N
                                duplicateCheck.add(bean);
                            }
                        }
                    });
                });
                portal.getToPaths().forEach((path) -> {
                    log.debug("        to path   = {}", path.getName());  // NOI18N
                    path.getSettings().forEach((setting) -> {
                        log.debug("            turnout = {}", setting.getBean().getDisplayName());  // NOI18N
                        if (bean.equals(setting.getBean())) {
                            if (!duplicateCheck.contains(bean)) {
                                report.add(new NamedBeanUsageReport("OBlockPortalPathTurnout", portal.getName()));  // NOI18N
                                duplicateCheck.add(bean);
                            }
                        }
                    });
                });
            });
        }
        return report;
    }

    @Override
    @Nonnull
    public String getBeanType() {
        return Bundle.getMessage("BeanNameOBlock");
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OBlock.class);

}
