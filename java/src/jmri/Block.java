package jmri;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.beans.PropertyVetoException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.implementation.AbstractNamedBean;
import jmri.implementation.SignalSpeedMap;
import jmri.util.PhysicalLocation;

/**
 * Represents a particular piece of track, more informally a "Block".
 * <p>
 * A Block (at least in this implementation) corresponds exactly to the track
 * covered by at most one sensor. That could be generalized in the future.
 * <p>
 * As trains move around the layout, a set of Block objects that are attached to
 * sensors can interact to keep track of which train is where, going in which
 * direction.
 * As a result of this, the set of Block objects pass around "token"
 * (value) Objects representing the trains.
 * This could be e.g. a Throttle to control the train, or something else.
 * <p>
 * A block maintains a "direction" flag that is set from the direction of the
 * incoming train.
 * When an arriving train is detected via the connected sensor
 * and the Block's status information is sufficient to determine that it is
 * arriving via a particular Path, that Path's getFromBlockDirection
 * becomes the direction of the train in this Block.
 * <p>
 * Optionally, a Block can be associated with a Reporter.
 * In this case, the Reporter will provide the Block with the "token" (value).
 * This could be e.g an RFID reader reading an ID tag attached to a locomotive.
 * Depending on the specific Reporter implementation,
 * either the current reported value or the last reported value will be relevant,
 * this can be configured.
 * <p>
 * Objects of this class are Named Beans, so can be manipulated through tables,
 * have listeners, etc.
 * <p>
 * The type letter used in the System Name is 'B' for 'Block'.
 * The default implementation is not system-specific, so a system letter
 * of 'I' is appropriate. This leads to system names like "IB201".
 * <p>
 * Issues:
 * <ul>
 * <li>The tracking doesn't handle a train pulling in behind another well:
 * <ul>
 * <li>When the 2nd train arrives, the Sensor is already active, so the value is
 * unchanged (but the value can only be a single object anyway)
 * <li>When the 1st train leaves, the Sensor stays active, so the value remains
 * that of the 1st train
 * </ul>
 * <li> The assumption is that a train will only go through a set turnout.
 * For example, a train could come into the turnout block from the main even if the
 * turnout is set to the siding. (Ignoring those layouts where this would cause
 * a short; it doesn't do so on all layouts)
 * <li> Does not handle closely-following trains where there is only one
 * electrical block per signal.
 * To do this, it probably needs some type of "assume a train doesn't back up" logic.
 * A better solution is to have multiple
 * sensors and Block objects between each signal head.
 * <li> If a train reverses in a block and goes back the way it came
 * (e.g. b1 to b2 to b1),
 * the block that's re-entered will get an updated direction,
 * but the direction of this block (b2 in the example) is not updated.
 * In other words,
 * we're not noticing that the train must have reversed to go back out.
 * <li> When a Block can't tell which of its occupied neighbours' trains
 * entered it, a neighbour becoming unoccupied is taken as its train entering
 * this Block, unless that train is known to have gone elsewhere: a Block
 * beyond the neighbour became occupied after this one, or holds that train.
 * If detection drops out as the train passes between the neighbour and the
 * Block beyond, so that the neighbour reads empty before the Block beyond
 * reads occupied, its train leaving is still taken as entering this Block.
 * </ul>
 * <p>
 * Do not assume that a Block object uniquely represents a piece of track.
 * To allow independent development, it must be possible for multiple Block objects
 * to take care of a particular section of track.
 * <p>
 * Possible state values:
 * <ul>
 * <li>UNKNOWN - The sensor shows UNKNOWN, so this block doesn't know if it's
 * occupied or not.
 * <li>INCONSISTENT - The sensor shows INCONSISTENT, so this block doesn't know
 * if it's occupied or not.
 * <li>OCCUPIED - This sensor went active. Note that OCCUPIED will be set even
 * if the logic is unable to figure out which value to take.
 * <li>UNOCCUPIED - No content, because the sensor has determined this block is
 * unoccupied.
 * <li>UNDETECTED - No sensor configured.
 * </ul>
 * <p>
 * Possible Curvature attributes (optional)
 * User can set the curvature if desired for use in automatic running of trains,
 * to indicate where slow down is required.
 * <ul>
 * <li>NONE - No curvature in Block track, or Not entered.
 * <li>GRADUAL - Gradual curve - no action by engineer is warranted - full speed
 * OK
 * <li>TIGHT - Tight curve in Block track - Train should slow down some
 * <li>SEVERE - Severe curve in Block track - Train should slow down a lot
 * </ul>
 * <p>
 * The length of the block may also optionally be entered if desired.
 * This attribute is for use in automatic running of trains.
 * Length should be the actual length of model railroad track in the block.
 * It is always stored here in millimeter units.
 * A length of 0.0 indicates no entry of length by the user.
 *
 * <p><a href="doc-files/Block.png"><img src="doc-files/Block.png" alt="State diagram for train tracking" height="33%" width="33%"></a>
 *
 * @author Bob Jacobsen Copyright (C) 2006, 2008, 2014, 2026
 * @author Dave Duchamp Copywright (C) 2009
 */

/*
 * @startuml jmri/doc-files/Block.png
 * hide empty description
 * note as N1 #E0E0FF
 *     State diagram for tracking through sequential blocks with train
 *     direction information. "Left" and "Right" refer to blocks on either
 *     side. There's one state machine associated with each block.
 *     Assumes never more than one train in a block, e.g. due to signals.
 * end note
 *
 * state Empty
 *
 * state "Train >>>" as TR
 *
 * state "<<< Train" as TL
 *
 * [*] --> Empty
 *
 * TR -up-> Empty : Goes Unoccupied
 * Empty -down-> TR : Goes Occupied & Left >>>
 * note on link #FFAAAA: Copy Train From Left
 *
 * Empty -down-> TL : Goes Occupied & Right <<<
 * note on link #FFAAAA: Copy Train From Right
 * TL -up-> Empty : Goes Unoccupied

 * TL -right-> TR : Tracked train changes direction to >>>
 * TR -left-> TL : Tracked train changes direction to <<<
 *
 * state "Intervention Required" as IR
 * note bottom of IR #FFAAAA : Something else needs to set Train ID and Direction in Block
 *
 * Empty -right-> IR : Goes Occupied & ! (Left >>> | Right <<<)
 * @enduml
 */

public class Block extends AbstractNamedBean implements PhysicalLocationReporter {

    /**
     * Create a new Block.
     * @param systemName Block System Name.
     */
    public Block(String systemName) {
        super(systemName);
    }

    /**
     * Create a new Block.
     * @param systemName system name.
     * @param userName user name.
     */
    public Block(String systemName, String userName) {
        super(systemName, userName);
    }

    public static final int OCCUPIED = Sensor.ACTIVE;
    public static final int UNOCCUPIED = Sensor.INACTIVE;

    /**
     * Undetected status, i.e a "Dark" block.
     * A Block with unknown status could be waiting on feedback from a Sensor,
     * hence undetected may be more appropriate if no Sensor.
     * <p>
     * OBlocks use this constant in combination with other OBlock status flags.
     * Block uses this constant as initial status, also when a Sensor is unset
     * from the block.
     *
     */
    public static final int UNDETECTED = 0x100;  // bit coded, just in case; really should be enum

    /**
     * No Curvature.
     */
    public static final int NONE = 0x00;

    /**
     * Gradual Curvature.
     */
    public static final int GRADUAL = 0x01;

    /**
     * Tight Curvature.
     */
    public static final int TIGHT = 0x02;

    /**
     * Severe Curvature.
     */
    public static final int SEVERE = 0x04;

    /**
     * Create a Debug String,
     * this should only be used for debugging...
     * @return Block User name, System name, current state as string value.
     */
    public String toDebugString() {
        return getDisplayName(DisplayOptions.USERNAME_SYSTEMNAME)
            + " " + describeState(getState());
    }

    /**
     * Property name change fired when a Sensor is set to / removed from a Block.
     * The fired event includes
     * old value: Sensor Bean Object if previously set, else null
     * new value: Sensor Bean Object if being set, may be null if Sensor removed.
     */
    public static final String OCC_SENSOR_CHANGE = "OccupancySensorChange"; // NOI18N

    /**
     * Property name change fired when a Sensor is set to / removed from a Block.
     * The fired event includes
     * old value: Sensor Bean Object if previously set, else null
     * new value: Sensor Bean Object if being set, may be null if Sensor removed.
     */
    public static final String BLOCK_REPORTER_CHANGE = "BlockReporterChange"; // NOI18N

    /**
     * Property name change fired when the Block reporting Current flag changes.
     * The fired event includes
     * old value: previous value, Boolean.
     * new value: new value, Boolean.
     */
    public static final String BLOCK_REPORTING_CURRENT = "BlockReportingCurrent"; // NOI18N

    /**
     * Property name change fired when the Block Permissive Status changes.
     * The fired event includes
     * old value: previous permissive status.
     * new value: new permissive status.
     */
    public static final String BLOCK_PERMISSIVE_CHANGE = "BlockPermissiveWorking"; // NOI18N

    /**
     * Property name change fired when the Block ghost Status changes.
     * The fired event includes
     * old value: previous ghost status.
     * new value: new ghost status.
     */
    public static final String GHOST_CHANGE = "BlockGhost"; // NOI18N

    /**
     * Property name change fired when the Block Speed changes.
     * The fired event includes
     * old value: previous speed String.
     * new value: new speed String.
     */
    public static final String BLOCK_SPEED_CHANGE = "BlockSpeedChange"; // NOI18N

    /**
     * Property name change fired when the Block Curvature changes.
     * The fired event includes
     * old value: previous Block Curvature Constant.
     * new value: new Block Curvature Constant.
     */
    public static final String BLOCK_CURVATURE_CHANGE = "BlockCurvatureChange"; // NOI18N

    /**
     * Property name change fired when the Block Length changes.
     * The fired event includes
     * old value: previous float length (mm).
     * new value: new float length (mm).
     */
    public static final String BLOCK_LENGTH_CHANGE = "BlockLengthChange"; // NOI18N

    /**
     * String constant for property changes to value.
     */
    public static final String PROPERTY_VALUE = "value";

    /**
     * Property name for the Block's value, unchanged, becoming set rather than
     * passed along, or the other way round; see {@link #isValueFollowed()}.
     * The values are Booleans. A change of value fires {@link #PROPERTY_VALUE}
     * instead.
     *
     * @since 5.19.2
     */
    public static final String PROPERTY_VALUE_FOLLOWED = "valueFollowed";

    /**
     * String constant for property changes to direction.
     */
    public static final String PROPERTY_DIRECTION = "direction";

    /**
     * String constant for property changes to allocated.
     */
    public static final String PROPERTY_ALLOCATED = "allocated";

    /**
     * String constant for property changes to the allocated value.
     */
    public static final String PROPERTY_ALLOCATED_VALUE = "allocatedValue";

    /**
     * Set the sensor by name.
     * Fires propertyChange "OccupancySensorChange" when changed.
     * @param pName the name of the Sensor to set
     * @return true if a Sensor is set and is not null; false otherwise
     */
    public boolean setSensor(String pName) {
        Sensor oldSensor = getSensor();
        if (pName == null || pName.isEmpty()) {
                if (oldSensor!=null) {
                    setNamedSensor(null);
                    firePropertyChange(OCC_SENSOR_CHANGE, oldSensor, null);
                }
                return false;
        }
        if (InstanceManager.getNullableDefault(SensorManager.class) != null) {
            try {
                Sensor sensor = InstanceManager.sensorManagerInstance().provideSensor(pName);
                if (sensor.equals(oldSensor)) {
                    return false;
                }
                setNamedSensor(InstanceManager.getDefault(
                    NamedBeanHandleManager.class).getNamedBeanHandle(pName, sensor));
                firePropertyChange(OCC_SENSOR_CHANGE, oldSensor, sensor);
                return true;
            } catch (IllegalArgumentException ex) {
                setNamedSensor(null);
                firePropertyChange(OCC_SENSOR_CHANGE, oldSensor, null);
                log.error("Sensor '{}' not available", pName);
            }
        } else {
            log.error("No SensorManager for this protocol");
        }
        return false;
    }

    /**
     * Set Block Occupancy Sensor.
     * If Sensor set, Adds PCL, sets Block Occupancy Status to Sensor.
     * Block State PropertyChange Event will fire.
     * Does NOT route initial Sensor Status via goingUnknown() / goingActive() etc.
     * <p>
     * If Sensor null, removes PCL on previous Sensor, sets Block status to UNDETECTED.
     * @param s Handle for Sensor.
     */
    public void setNamedSensor(@CheckForNull NamedBeanHandle<Sensor> s) {
        if ( _namedSensor != null && _sensorListener != null) {
            _namedSensor.getBean().removePropertyChangeListener(_sensorListener);
            _sensorListener = null;
        }
        _namedSensor = s;

        if (_namedSensor != null) {
            _sensorListener = this::handleSensorChange;
            _namedSensor.getBean().addPropertyChangeListener(_sensorListener,
                _namedSensor.getName(), "Block Sensor " + getDisplayName());
            setState(_namedSensor.getBean().getState());
            // At present does NOT route via goingUnknown() / goingActive() etc.
        } else {
            setState(UNDETECTED); // Does NOT route via goingUnknown() / goingActive() etc.
        }
    }

    /**
     * Get the Block Occupancy Sensor.
     * @return Sensor if one attached to Block, may be null.
     */
    @CheckForNull
    public Sensor getSensor() {
        if (_namedSensor != null) {
            return _namedSensor.getBean();
        }
        return null;
    }

    @CheckForNull
    public NamedBeanHandle<Sensor> getNamedSensor() {
        return _namedSensor;
    }

    /**
     * Set the Reporter that should provide the data value for this block.
     * Fires propertyChange "BlockReporterChange" when changed.
     * @see Reporter
     * @param reporter Reporter object to link, or null to clear
     */
    public void setReporter(@CheckForNull Reporter reporter) {
        if (Objects.equals(reporter,_reporter)) {
            return;
        }
        if (_reporter != null && _reporterListener != null) {
            _reporter.removePropertyChangeListener(_reporterListener);
            _reporterListener = null;
        }
        Reporter oldReporter = _reporter;
        _reporter = reporter;
        if (_reporter != null) {
            _reporterListener = this::handleReporterChange;
            _reporter.addPropertyChangeListener( _reporterListener );
        }
        firePropertyChange(BLOCK_REPORTER_CHANGE, oldReporter, reporter);
    }

    /**
     * Retrieve the Reporter that is linked to this Block
     *
     * @see Reporter
     * @return linked Reporter object, or null if not linked
     */
    @CheckForNull
    public Reporter getReporter() {
        return _reporter;
    }

    /**
     * Define if the Block's value should be populated from the
     * {@link Reporter#getCurrentReport() current report} or from the
     * {@link Reporter#getLastReport() last report}.
     * Fires propertyChange "BlockReportingCurrent" when changed.
     * @see Reporter
     * @param reportingCurrent true if to use current report; false if to use
     *                         last report
     */
    public void setReportingCurrent(boolean reportingCurrent) {
        if (_reportingCurrent != reportingCurrent) {
            _reportingCurrent = reportingCurrent;
            firePropertyChange(BLOCK_REPORTING_CURRENT, !reportingCurrent, reportingCurrent);
        }
    }

    /**
     * Determine if the Block's value is being populated from the
     * {@link Reporter#getCurrentReport() current report} or from the
     * {@link Reporter#getLastReport() last report}.
     *
     * @see Reporter
     * @return true if populated by
     *         {@link Reporter#getCurrentReport() current report}; false if from
     *         {@link Reporter#getLastReport() last report}.
     */
    public boolean isReportingCurrent() {
        return _reportingCurrent;
    }

    /**
     * Get the Block State.
     * OBlocks may well return a combination of states,
     * Blocks will return a single State.
     * @return Block state.
     */
    @Override
    public int getState() {
        return _current;
    }

    private final ArrayList<Path> paths = new ArrayList<>();

    /**
     * Add a Path to List of Paths.
     * @param p Path to add, not null.
     */
    public void addPath(@Nonnull Path p) {
        if (p == null) {
            throw new IllegalArgumentException("Can't add null path");
        }
        paths.add(p);
    }

    /**
     * Remove a Path from the Block.
     * @param p Path to remove.
     */
    public void removePath(Path p) {
        int j = -1;
        for (int i = 0; i < paths.size(); i++) {
            if (p == paths.get(i)) {
                j = i;
            }
        }
        if (j > -1) {
            paths.remove(j);
        }
    }

    /**
     * Check if Block has a particular Path.
     * @param p Path to test against.
     * @return true if Block has the Path, else false.
     */
    public boolean hasPath(Path p) {
        return paths.stream().anyMatch( t -> t.equals(p) );
    }

    /**
     * Get a copy of the list of Paths.
     *
     * @return the paths or an empty list
     */
    @Nonnull
    public List<Path> getPaths() {
        return new ArrayList<>(paths);
    }

    /**
     * Provide a general method for updating the report.
     * Fires propertyChange "state" when called.
     *
     * @param v the new state
     */
    @SuppressWarnings("deprecation")    // The method getId() from the type Thread is deprecated since version 19
                                        // The replacement Thread.threadId() isn't available before version 19
    @Override
    public void setState(int v) {
        int old = _current;
        _current = v;
        // notify

        // It is rather unpleasant that the following needs to be done in a try-catch, but exceptions have been observed
        try {
            firePropertyChange(PROPERTY_STATE, old, _current);
        } catch (Exception e) {
            log.error("{} got exception during firePropertyChange({},{}) in thread {} {}",
                getDisplayName(), old, _current,
                Thread.currentThread().getName(), Thread.currentThread().getId(), e);
        }
    }

    /**
     * Set the value retained by this Block.
     * Also used when the Block itself gathers a value from an adjacent Block.
     * This can be overridden in a subclass if
     * e.g. you want to keep track of Blocks elsewhere,
     * but make sure you also eventually invoke the super.setValue() here.
     * Fires propertyChange "value" when changed.
     *
     * @param value The new Object resident in this block, or null if none
     */
    public void setValue(Object value) {
        boolean wasFollowed = _valueFollowed;
        _valueFollowed = _following && value != null;
        if (wasFollowed != _valueFollowed && value == _value) {
            // the same value, now set rather than passed along
            firePropertyChange(PROPERTY_VALUE_FOLLOWED, wasFollowed, _valueFollowed);
        }
        //ignore if unchanged
        if (value != _value) {
            log.debug("Block {} value changed from '{}' to '{}'", getDisplayName(), _value, value);
            _previousValue = _value;
            _value = value;
            _cameFrom = null; // another train, or none
            firePropertyChange(PROPERTY_VALUE, _previousValue, _value); // NOI18N
        }
    }

    /**
     * Whether the Block's value was passed along by the Block itself rather
     * than set by {@link #setValue(Object)}: taken from a neighbouring Block
     * as a train entered, or restored after the Block was unoccupied only
     * briefly. Where trains run close together a value passed along can be
     * another train's, since which neighbour a train came from is a guess.
     *
     * @return true if the value was passed along; false if it was set, or
     *         there is none
     * @since 5.19.2
     */
    public boolean isValueFollowed() {
        return _valueFollowed;
    }

    /**
     * Take a value passed along: from a neighbouring Block as a train
     * enters, or the value restored after a brief drop-out.
     *
     * @param value the value
     */
    private void followValue(Object value) {
        _following = true;
        try {
            setValue(value);
        } finally {
            _following = false;
        }
    }

    /**
     * Get the Block Contents Value.
     * @return object with current value, could be null.
     */
    @CheckForNull
    public Object getValue() {
        return _value;
    }

    private Object _allocatedValue = null;

    /**
     * Set the value that identifies the train this Block is allocated to, for
     * example by Dispatcher. Unlike {@link #setValue(Object)}, which records
     * the train in this Block, this records the train the Block is held for,
     * which may not have reached it yet or may have left it. Block tracking
     * does not use it.
     * <p>
     * Fires propertyChange "allocatedValue" when changed.
     *
     * @param value the train name, roster entry or other value; null when the
     *              Block is no longer allocated
     */
    public void setAllocatedValue(@CheckForNull Object value) {
        Object old = _allocatedValue;
        if (Objects.equals(old, value)) {
            return;
        }
        _allocatedValue = value;
        firePropertyChange(PROPERTY_ALLOCATED_VALUE, old, value);
    }

    /**
     * Get the value that identifies the train this Block is allocated to.
     *
     * @return the value, or null if the Block is not allocated or no value was
     *         given
     * @see #setAllocatedValue(Object)
     */
    @CheckForNull
    public Object getAllocatedValue() {
        return _allocatedValue;
    }

    /**
     * Get the value to show for this Block on a panel: the train in it if
     * known, otherwise the train it is allocated to.
     *
     * @return {@link #getValue()} if not null, else
     *         {@link #getAllocatedValue()}
     */
    @CheckForNull
    public Object getDisplayValue() {
        return _value != null ? _value : _allocatedValue;
    }

    /**
     * Set Block Direction of Travel.
     * Fires propertyChange "direction" when changed.
     * @param direction Path Constant form, see {@link Path Path.java}
     */
    public void setDirection(int direction) {
        //ignore if unchanged
        if (direction != _direction) {
            log.debug("Block {} direction changed from {} to {}", getDisplayName(),
                Path.decodeDirection(_direction), Path.decodeDirection(direction));
            int oldDirection = _direction;
            _direction = direction;
            // this is a bound parameter
            firePropertyChange(PROPERTY_DIRECTION, oldDirection, direction); // NOI18N
        }
    }

    /**
     * Get Block Direction of Travel.
     * @return direction in Path Constant form, see {@link Path Path.java}
     */
    public int getDirection() {
        return _direction;
    }

    //Deny traffic entering from this block
    private final ArrayList<NamedBeanHandle<Block>> blockDenyList = new ArrayList<>(1);

    /**
     * Add to the Block Deny List.
     *
     * The block deny list, is used by higher level code, to determine if
     * traffic/trains should be allowed to enter from an attached block, the
     * list only deals with blocks that access should be denied from.
     * <p>
     * If we want to prevent traffic from following from this Block to another,
     * then this Block must be added to the deny list of the other Block.
     * By default no Block is barred, so traffic flow is bi-directional.
     * @param pName name of the block to add, which must exist
     */
    public void addBlockDenyList(@Nonnull String pName) {
        Block blk = InstanceManager.getDefault(BlockManager.class).getBlock(pName);
        if (blk == null) {
            throw new IllegalArgumentException("addBlockDenyList requests block \"" + pName + "\" exists");
        }
        NamedBeanHandle<Block> namedBlock = InstanceManager.getDefault(
            NamedBeanHandleManager.class).getNamedBeanHandle(pName, blk);
        if (!blockDenyList.contains(namedBlock)) {
            blockDenyList.add(namedBlock);
        }
    }

    public void addBlockDenyList(@Nonnull Block blk) {
        NamedBeanHandle<Block> namedBlock = InstanceManager.getDefault(
            NamedBeanHandleManager.class).getNamedBeanHandle(blk.getDisplayName(), blk);
        if (!blockDenyList.contains(namedBlock)) {
            blockDenyList.add(namedBlock);
        }
    }

    public void removeBlockDenyList(String blk) {
        NamedBeanHandle<Block> toremove = null;
        for (NamedBeanHandle<Block> bean : blockDenyList) {
            if (bean.getName().equals(blk)) {
                toremove = bean;
            }
        }
        if (toremove != null) {
            blockDenyList.remove(toremove);
        }
    }

    public void removeBlockDenyList(Block blk) {
        NamedBeanHandle<Block> toremove = null;
        for (NamedBeanHandle<Block> bean : blockDenyList) {
            if (bean.getBean() == blk) {
                toremove = bean;
            }
        }
        if (toremove != null) {
            blockDenyList.remove(toremove);
        }
    }

    public List<String> getDeniedBlocks() {
        List<String> list = new ArrayList<>(blockDenyList.size());
        blockDenyList.forEach( bean -> list.add(bean.getName()) );
        return list;
    }

    public boolean isBlockDenied(String deny) {
        return blockDenyList.stream().anyMatch( bean -> bean.getName().equals(deny));
    }

    public boolean isBlockDenied(Block deny) {
        return blockDenyList.stream().anyMatch( bean -> bean.getBean() == deny);
    }

    /**
     * Get if Block can have permissive working.
     * Blocks default to non-permissive, i.e. false.
     * @return true if permissive, else false.
     */
    public boolean getPermissiveWorking() {
        return _permissiveWorking;
    }

    /**
     * Set Block as permissive.
     * Fires propertyChange "BlockPermissiveWorking" when changed.
     * @param w true permissive, false NOT permissive
     */
    public void setPermissiveWorking(boolean w) {
        if (_permissiveWorking != w) {
            _permissiveWorking = w;
            firePropertyChange(BLOCK_PERMISSIVE_CHANGE, !w, w); // NOI18N
        }
    }

    private boolean _permissiveWorking = false;

    /**
     * Get if Block is a ghost.
     * Blocks default to non-ghost, i.e. false.
     * @return true if ghost, else false.
     */
    public boolean getIsGhost() {
        return _ghost;
    }

    /**
     * Set if the block is a ghost
     * Fires propertyChange "BlockGhost" when changed.
     * @param w true ghost, false NOT ghost
     */
    public void setIsGhost(boolean w) {
        if (_ghost != w) {
            _ghost = w;
            firePropertyChange(GHOST_CHANGE, !w, w); // NOI18N
        }
    }

    private boolean _ghost = false;

    public float getSpeedLimit() {
        if ((_blockSpeed == null) || (_blockSpeed.isEmpty())) {
            return -1;
        }
        String speed = _blockSpeed;
        if ( "Global".equals( _blockSpeed)) {
            speed = InstanceManager.getDefault(BlockManager.class).getDefaultSpeed();
        }

        try {
            return Float.parseFloat(speed);
        } catch (NumberFormatException nx) {
            //considered normal if the speed is not a number.
        }
        try {
            return InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(speed);
        } catch (IllegalArgumentException ex) {
            return -1;
        }
    }

    private String _blockSpeed = "";

    public String getBlockSpeed() {
        if ( "Global".equals( _blockSpeed)) {
            return (Bundle.getMessage("UseGlobal", "Global") + " "
                + InstanceManager.getDefault(BlockManager.class).getDefaultSpeed());
            // Ensure the word "Global" is always in the speed name for later comparison
        }
        return _blockSpeed;
    }

    /**
     * Set the Block Speed Name.
     * <p>
     * Does not perform name validity checking.
     * Does not send Property Change Event.
     * @param s new Speed Name String.
     */
    public void setBlockSpeedName(String s) {
        if (s == null) {
            _blockSpeed = "";
        } else {
            _blockSpeed = s;
        }
    }

    /**
     * Set the Block Speed, preferred method.
     * <p>
     * Fires propertyChange "BlockSpeedChange" when changed.
     * @param s Speed String
     * @throws JmriException if Value of requested block speed is not valid.
     */
    public void setBlockSpeed(final String s) throws JmriException {
        if ((s == null) || (_blockSpeed.equals(s))) {
            return;
        }
        String newSpeed = s;
        if (s.contains("Global")) {
            newSpeed = "Global";
        } else {
            try {
                Float.valueOf(s);
            } catch (NumberFormatException nx) {
                try {
                    InstanceManager.getDefault(SignalSpeedMap.class).getSpeed(s);
                } catch (IllegalArgumentException ex) {
                    throw new JmriException("Block \"" + getDisplayName()
                        + "\" requested speed value \"" + s + "\" invalid.");
                }
            }
        }
        String oldSpeed = _blockSpeed;
        _blockSpeed = newSpeed;
        firePropertyChange(BLOCK_SPEED_CHANGE, oldSpeed, s);
    }

    /**
     * Set Block Curvature Constant.
     * Valid values :
     * Block.NONE, Block.GRADUAL, Block.TIGHT, Block.SEVERE
     * Fires propertyChange "BlockCurvatureChange"  when changed.
     * @param c Constant, e.g. Block.GRADUAL
     */
    public void setCurvature(int c) {
        if (_curvature!=c) {
            int oldCurve = _curvature;
            _curvature = c;
            firePropertyChange(BLOCK_CURVATURE_CHANGE, oldCurve, c);
        }
    }

    /**
     * Get Block Curvature Constant.
     * Defaults to Block.NONE
     * @return constant, e.g. Block.TIGHT
     */
    public int getCurvature() {
        return _curvature;
    }

    /**
     * Set length in millimeters.
     * Paths will inherit this length, if their length is not specifically set.
     * This length is the maximum length of any Path in the block.
     * Path lengths exceeding this will be set to the default length.
     * <p>
     * Fires propertyChange "BlockLengthChange"  when changed, float values in mm.
     * @param l length in millimeters
     */
    public void setLength(float l) {
        float oldLen = getLengthMm();
        if (Math.abs(oldLen - l) > 0.0001){ // length value is different
            _length = l;
            getPaths().stream().forEach(p -> {
                if (p.getLength() > l) {
                    p.setLength(0); // set to default
                }
            });
            firePropertyChange(BLOCK_LENGTH_CHANGE, oldLen, l);
        }
    }

    /**
     * Get Block Length in Millimetres.
     * Default 0.0f.
     * @return length in mm.
     */
    public float getLengthMm() {
        return _length;
    }

    /**
     * Get Block Length in Centimetres.
     * Courtesy method using result from getLengthMm.
     * @return length in centimetres.
     */
    public float getLengthCm() {
        return (_length / 10.0f);
    }

    /**
     * Get Block Length in Inches.
     * Courtesy method using result from getLengthMm.
     * @return length in inches.
     */
    public float getLengthIn() {
        return (_length / 25.4f);
    }

    /**
     * The name of the property change fired when a route length through this
     * Block is set or cleared. Each length is stored as a bean property whose
     * key starts with {@link #ROUTE_LENGTH_KEY}, so it is saved in the panel
     * file with the Block's other properties, and kept by versions of JMRI
     * that don't know it.
     *
     * @since 5.19.1
     */
    public static final String PROPERTY_ROUTE_LENGTHS = "RouteLengths"; // NOI18N

    /**
     * The start of the key of the bean property that stores the length of one
     * way through this Block; the rest names its two neighbours.
     *
     * @since 5.19.1
     */
    public static final String ROUTE_LENGTH_KEY = "RouteLength:"; // NOI18N

    /**
     * The name of the property change fired when this Block is made, or is no
     * longer, a braking section for trains leaving towards a neighbour. Each
     * is stored as a bean property whose key starts with
     * {@link #BRAKING_KEY}.
     *
     * @since 5.19.1
     */
    public static final String PROPERTY_BRAKING = "BrakingSection"; // NOI18N

    /**
     * The start of the key of the bean property that marks this Block as a
     * braking section for trains leaving towards one neighbour; the rest names
     * the neighbour.
     *
     * @since 5.19.1
     */
    public static final String BRAKING_KEY = "BrakingTowards:"; // NOI18N

    /**
     * A way through a Block, between two of its neighbouring Blocks. A way is
     * the same whichever way it is travelled, so the way from A to B equals
     * the way from B to A.
     *
     * @since 5.19.1
     */
    @javax.annotation.concurrent.Immutable
    public static final class WayThrough {

        private final Block one;
        private final Block other;

        /**
         * @param one   a neighbouring Block at one end
         * @param other a neighbouring Block at the other end
         * @throws IllegalArgumentException if they are the same Block
         */
        public WayThrough(@Nonnull Block one, @Nonnull Block other) {
            if (one == other) {
                throw new IllegalArgumentException("a way through joins two different Blocks");
            }
            // in system name order, so that equal ways are built alike
            boolean inOrder = one.getSystemName().compareTo(other.getSystemName()) <= 0;
            this.one = inOrder ? one : other;
            this.other = inOrder ? other : one;
        }

        /**
         * @return the neighbour at one end, the first of the two by system
         *         name
         */
        @Nonnull
        public Block getOneEnd() {
            return one;
        }

        /**
         * @return the neighbour at the other end
         */
        @Nonnull
        public Block getOtherEnd() {
            return other;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof WayThrough)) {
                return false;
            }
            WayThrough w = (WayThrough) o;
            return one == w.one && other == w.other;
        }

        @Override
        public int hashCode() {
            return Objects.hash(one.getSystemName(), other.getSystemName());
        }

        @Override
        public String toString() {
            return one.getDisplayName() + " - " + other.getDisplayName();
        }
    }

    /**
     * The ways through this Block, from its paths: each pair of neighbouring
     * Blocks whose paths can be set at once. Two neighbours reached only by
     * setting one turnout both ways, as the two legs of a turnout are, are
     * not a way through; nor are two whose tracks don't meet in this Block, as
     * where it holds both tracks of a level crossing (see
     * {@link #setTracksJoined}).
     *
     * @return the ways, in system name order of their ends; empty if the
     *         Block has fewer than two neighbours
     * @since 5.19.1
     */
    @Nonnull
    public List<WayThrough> getWaysThrough() {
        BiPredicate<Block, Block> joined = _joined;
        List<Path> list = getPaths();
        java.util.Set<WayThrough> ways = new java.util.TreeSet<>(
                java.util.Comparator.comparing((WayThrough w) -> w.getOneEnd().getSystemName())
                        .thenComparing(w -> w.getOtherEnd().getSystemName()));
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                Block a = list.get(i).getBlock();
                Block b = list.get(j).getBlock();
                if (a != null && b != null && a != b && a != this && b != this
                        && settable(list.get(i), list.get(j)) && (joined == null || joined.test(a, b))) {
                    ways.add(new WayThrough(a, b));
                }
            }
        }
        return new ArrayList<>(ways);
    }

    private BiPredicate<Block, Block> _joined = null;

    /**
     * Set how to tell whether the track in this Block leads from one of its
     * neighbours to another. A path leads to one neighbour, so the paths can't
     * tell it where this Block holds more than one track: at a level crossing,
     * or where a crossover joins some of its tracks and not others. A panel that
     * draws this Block sets it as it makes the paths, so it isn't stored.
     *
     * @param joined given two neighbours, false if no setting of the turnouts
     *               lets a train go through from one to the other; true if one
     *               does, or it can't be told. Null if nothing is known
     * @since 5.19.4
     */
    public void setTracksJoined(@CheckForNull BiPredicate<Block, Block> joined) {
        _joined = joined;
    }

    /**
     * Whether a train can go through this Block from one neighbour to another
     * with its turnouts set some way, not necessarily as they are now: a train
     * may already be past the turnouts that moved.
     *
     * @param from the neighbour it came from
     * @param to   the other neighbour
     * @return false if no setting of the turnouts makes a way; true if one
     *         does, if the two are the same, or if either isn't a neighbour
     * @since 5.19.4
     */
    public boolean isWayThrough(@Nonnull Block from, @Nonnull Block to) {
        return from == to || getPaths().stream().noneMatch(p -> p.getBlock() == from)
                || getPaths().stream().noneMatch(p -> p.getBlock() == to)
                || getWaysThrough().contains(new WayThrough(from, to));
    }

    private BiPredicate<Block, Block> _connected = null;

    /**
     * Set how to tell whether a train that came into this Block from one of its
     * neighbours can leave it for another, turning back on the way if need be,
     * as from one leg of a turnout to the other. Set and used as
     * {@link #setTracksJoined}.
     *
     * @param connected given two neighbours, false if it can't, as from one
     *                  road of a level crossing to the other; true if it can,
     *                  or it can't be told. Null if nothing is known
     * @since 5.19.4
     */
    public void setTracksConnected(@CheckForNull BiPredicate<Block, Block> connected) {
        _connected = connected;
    }

    /**
     * Whether a train that came into this Block from one neighbour can leave it
     * for another, by way of turning back here if need be. For a train that
     * goes on the way it was going, see {@link #isWayThrough}.
     *
     * @param from the neighbour it came from
     * @param to   the other neighbour
     * @return false if the tracks to the two don't join here; true if they do,
     *         or it can't be told
     * @since 5.19.4
     */
    public boolean isTrackJoined(@Nonnull Block from, @Nonnull Block to) {
        return from == to || _connected == null || _connected.test(from, to);
    }

    /**
     * @return true if no bean is set one way for one path and another way
     *         for the other
     */
    private static boolean settable(Path p, Path q) {
        for (BeanSetting s : p.getSettings()) {
            for (BeanSetting t : q.getSettings()) {
                if (s.getBean() == t.getBean() && s.getSetting() != t.getSetting()) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Get the length of a way through this Block.
     *
     * @param from the neighbour at one end
     * @param to   the neighbour at the other end; the same one where both
     *             ends join it, as they do in a reversing loop that is one
     *             Block
     * @return the length set for the way, mm, or this Block's length if none
     *         has been set, as none can be between a neighbour and itself
     * @since 5.19.1
     */
    public float getRouteLengthMm(@Nonnull Block from, @Nonnull Block to) {
        Float set = from == to ? null : routeLengthSet(new WayThrough(from, to));
        return set == null ? getLengthMm() : set;
    }

    /**
     * @param from the neighbour at one end
     * @param to   the neighbour at the other end
     * @return true if a length has been set for the way through this Block
     *         between them
     * @since 5.19.1
     */
    public boolean hasRouteLength(@Nonnull Block from, @Nonnull Block to) {
        return from != to && routeLengthSet(new WayThrough(from, to)) != null;
    }

    /**
     * Set the length of a way through this Block, for a way whose length
     * differs from the Block's own. Fires a property change named
     * {@link #PROPERTY_ROUTE_LENGTHS}, with the way as its old value and the
     * new length (or null) as its new value, when the length changes.
     *
     * @param from the neighbour at one end
     * @param to   the neighbour at the other end
     * @param mm   the length, mm, more than 0
     * @throws IllegalArgumentException if the length isn't more than 0
     * @see #clearRouteLength(Block, Block)
     * @since 5.19.1
     */
    public void setRouteLengthMm(@Nonnull Block from, @Nonnull Block to, float mm) {
        if (!(mm > 0) || Float.isInfinite(mm)) {
            throw new IllegalArgumentException("a route length must be more than 0: " + mm);
        }
        changeRouteLength(new WayThrough(from, to), mm);
    }

    /**
     * Clear the length of a way through this Block, so that the Block's own
     * length is used for it. Fires a property change named
     * {@link #PROPERTY_ROUTE_LENGTHS}, with the way as its old value and null
     * as its new value, if a length was set.
     *
     * @param from the neighbour at one end
     * @param to   the neighbour at the other end
     * @since 5.19.1
     */
    public void clearRouteLength(@Nonnull Block from, @Nonnull Block to) {
        changeRouteLength(new WayThrough(from, to), null);
    }

    private void changeRouteLength(WayThrough way, @CheckForNull Float now) {
        Float old = routeLengthSet(way);
        if (Objects.equals(old, now)) {
            return;
        }
        if (now == null) {
            removeProperty(routeLengthKey(way));
        } else {
            setProperty(routeLengthKey(way), now);
        }
        firePropertyChange(PROPERTY_ROUTE_LENGTHS, way, now);
    }

    private static String routeLengthKey(WayThrough way) {
        return ROUTE_LENGTH_KEY + keyName(way.getOneEnd()) + "|" + keyName(way.getOtherEnd());
    }

    /**
     * @return the length set for a way, mm, or null if none
     */
    @CheckForNull
    private Float routeLengthSet(WayThrough way) {
        Object v = getProperty(routeLengthKey(way));
        if (v == null) {
            return null;
        }
        try {
            float f = Float.parseFloat(v.toString());
            return f > 0 ? f : null;
        } catch (NumberFormatException e) {
            return null; // not a length: as if none were set
        }
    }

    /**
     * Get whether this Block is a braking section for trains leaving it
     * towards a neighbour: a stretch, such as one with Automatic Brake
     * Control or a cut-out, where the track itself brings trains to a stand
     * before the Block beyond. Nothing in JMRI acts on it by itself; features
     * that work out where a train will stop can use it.
     *
     * @param towards the neighbour trains leave towards
     * @return true if it is a braking section for trains leaving towards it
     * @since 5.19.1
     */
    public boolean isBrakingTowards(@Nonnull Block towards) {
        return getProperty(BRAKING_KEY + keyName(towards)) != null;
    }

    /**
     * Make this Block a braking section for trains leaving it towards a
     * neighbour, or not. Fires a property change named
     * {@link #PROPERTY_BRAKING}, with the neighbour as its old value and the
     * setting as its new value, when the setting changes.
     *
     * @param towards the neighbour trains leave towards
     * @param braking true if it is a braking section for them
     * @since 5.19.1
     */
    public void setBrakingTowards(@Nonnull Block towards, boolean braking) {
        if (isBrakingTowards(towards) == braking) {
            return;
        }
        if (braking) {
            setProperty(BRAKING_KEY + keyName(towards), Boolean.TRUE);
        } else {
            removeProperty(BRAKING_KEY + keyName(towards));
            removeProperty(BRAKING_CLEARED_BY_KEY + keyName(towards));
        }
        firePropertyChange(PROPERTY_BRAKING, towards, braking);
    }

    /**
     * @return the neighbouring Blocks, by this Block's paths, towards which
     *         it is a braking section
     * @since 5.19.1
     */
    @Nonnull
    public List<Block> getBrakingTowards() {
        List<Block> list = new ArrayList<>();
        for (Path p : getPaths()) {
            Block b = p.getBlock();
            if (b != null && !list.contains(b) && isBrakingTowards(b)) {
                list.add(b);
            }
        }
        return list;
    }

    /**
     * The property key prefix for the signal mast that clears a braking
     * section, followed by the neighbour's system name, as
     * {@link #BRAKING_KEY}.
     * @since 5.19.3
     */
    public static final String BRAKING_CLEARED_BY_KEY = "BrakingClearedBy:"; // NOI18N

    /**
     * The signal mast whose aspect lets trains through this Block's braking
     * section towards a neighbour: while it shows its stop aspect, the track
     * stops trains that obey braking sections, and while it shows another,
     * it lets them through.
     *
     * @param towards the neighbour trains leave towards
     * @return the mast's system name, or null if none is set
     * @since 5.19.3
     */
    @CheckForNull
    public String getBrakingClearedBy(@Nonnull Block towards) {
        Object name = getProperty(BRAKING_CLEARED_BY_KEY + keyName(towards));
        return name instanceof String && !((String) name).isEmpty() ? (String) name : null;
    }

    /**
     * Set or clear the signal mast that clears this Block's braking section
     * towards a neighbour. Fires a property change named
     * {@link #PROPERTY_BRAKING}, with the neighbour as its old value, when it
     * changes.
     *
     * @param towards  the neighbour trains leave towards
     * @param mastName the mast's system name, or null or empty for none
     * @since 5.19.3
     */
    public void setBrakingClearedBy(@Nonnull Block towards, @CheckForNull String mastName) {
        String now = mastName == null || mastName.isEmpty() ? null : mastName;
        if (Objects.equals(getBrakingClearedBy(towards), now)) {
            return;
        }
        if (now == null) {
            removeProperty(BRAKING_CLEARED_BY_KEY + keyName(towards));
        } else {
            setProperty(BRAKING_CLEARED_BY_KEY + keyName(towards), now);
        }
        firePropertyChange(PROPERTY_BRAKING, towards, isBrakingTowards(towards));
    }

    /**
     * A Block's system name as part of a property key: encoded, so that no
     * character in it can be taken for the key's separators.
     */
    private static String keyName(Block b) {
        return java.net.URLEncoder.encode(b.getSystemName(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * Note: this has to make choices about identity values (always the same)
     * and operation values (can change as the block works). Might be missing
     * some identity values.
     */
    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj == null) {
            return false;
        }

        if ( getClass() != obj.getClass() ) {
            return false;
        } else {
            Block b = (Block) obj;
            return b.getSystemName().equals(this.getSystemName());
        }
    }

    @Override
    // This can't change, so can't include mutable values
    public int hashCode() {
        return this.getSystemName().hashCode();
    }

    // internal data members
    private int _current = UNDETECTED; // state until sensor is set
    private NamedBeanHandle<Sensor> _namedSensor = null;
    private PropertyChangeListener _sensorListener = null;
    private Object _value;
    private Object _previousValue;
    private boolean _valueFollowed = false;
    private boolean _following = false;
    private int _direction;
    // the neighbour whose value was taken as the train here entered, while that is known
    private Block _cameFrom = null;
    private int _curvature = NONE;
    private float _length = 0.0f;  // always stored in millimeters
    private Reporter _reporter = null;
    private PropertyChangeListener _reporterListener = null;
    private boolean _reportingCurrent = false;

    private Path[] pListOfPossibleEntrancePaths = null;
    private int cntOfPossibleEntrancePaths = 0;

    void resetCandidateEntrancePaths() {
        pListOfPossibleEntrancePaths = null;
        cntOfPossibleEntrancePaths = 0;
    }

    /**
     * Get the paths through which a train could have entered this Block: those
     * to an occupied neighbour along a set path. If Block directions are used,
     * only neighbours whose direction leads into this Block are taken.
     *
     * @param pList    the paths of this Block
     * @param isSet    whether each path is set
     * @param isActive whether the Block at the end of each path is occupied
     * @param pDir     the direction of the Block at the end of each path
     * @param pFromDir the direction from the Block at the end of each path
     * @return the paths a train could have entered by
     */
    private List<Path> possibleEntrancePaths(Path[] pList, boolean[] isSet, boolean[] isActive,
            int[] pDir, int[] pFromDir) {
        List<Path> entrants = new ArrayList<>();
        List<Path> occupied = new ArrayList<>();
        for (int i = 0; i < pList.length; i++) {
            if (isSet[i] && isActive[i]) {
                occupied.add(pList[i]);
                // bitwise comparison supports combination directions such as "North, West"
                if ((pDir[i] & pFromDir[i]) > 0) {
                    entrants.add(pList[i]);
                }
            }
        }
        // without matching directions, for example when directions are not used, any occupied neighbour
        return entrants.isEmpty() ? occupied : entrants;
    }

    /**
     * Set the value of this Block when a train may have entered from more than
     * one neighbour.
     * <p>
     * If only one neighbour could have entered, its value is taken. Otherwise
     * every possible entrant is remembered until a later event shows which
     * train entered, see {@link #setAsEntryBlockIfPossible(Block)}. Until
     * then, if all the entrants holding a value hold the same one, this Block
     * takes it, since it is the only train known to be there. If none of them
     * holds a value, this Block's value is cleared, and if they hold different
     * values it is left as it is.
     *
     * @param entrants the paths a train could have entered by
     */
    private void takeValueFromPossibleEntrants(List<Path> entrants) {
        if (entrants.size() == 1) {
            takeValueFrom(entrants.get(0));
            return;
        }
        if (!takeAgreedValue(entrants)) {
            log.warn("count of {} ACTIVE neighbors with proper direction can't be handled for"
                + " block {} but maybe it can be determined when another block becomes free",
                entrants.size(), getDisplayName());
        }
        rememberPossibleEntrants(entrants);
    }

    /**
     * Take the value that all the possible entrants holding a value agree on.
     * If none of them holds a value, this Block's value is cleared.
     *
     * @param entrants the paths a train could have entered by
     * @return false if the entrants hold different values, so that this
     *         Block's value was left as it is
     */
    private boolean takeAgreedValue(List<Path> entrants) {
        Path identified = null;
        for (Path p : entrants) {
            Object value = p.getBlock().getValue();
            if (value == null) {
                continue;
            }
            if (identified == null) {
                identified = p;
            } else if (!value.equals(identified.getBlock().getValue())) {
                return false;
            }
        }
        if (identified == null) {
            // no train is known to be there
            setValue(null);
        } else {
            takeValueFrom(identified);
        }
        return true;
    }

    private void rememberPossibleEntrants(List<Path> entrants) {
        pListOfPossibleEntrancePaths = entrants.toArray(new Path[0]);
        cntOfPossibleEntrancePaths = pListOfPossibleEntrancePaths.length;
    }

    private void takeValueFrom(Path from) {
        followValue(from.getBlock().getValue());
        _cameFrom = from.getBlock();
        setDirection(from.getFromBlockDirection());
        log.debug("Block {} gets new value '{}' from {}, direction {}",
                getDisplayName(), getValue(), from.getBlock().getDisplayName(), Path.decodeDirection(getDirection()));
    }

    /**
     * Settle which train entered this Block, now that a neighbour has become
     * unoccupied, if this Block could not decide between its occupied
     * neighbours when it became occupied and that neighbour was one of them.
     * <p>
     * A neighbour becoming unoccupied is either its train arriving here or its
     * train leaving the other way. If its train is known to have gone
     * elsewhere (see {@code trainLeftAwayFrom(Block)}), it did not enter this
     * Block and is no longer a possible entrant; if only one possible entrant
     * is then left, that is the train that entered. Otherwise its train is
     * taken to have entered this Block, and this Block takes its value.
     * <p>
     * Nothing is taken unless this Block is still occupied.
     *
     * @param b the neighbour Block that has become unoccupied
     * @return true if the value of b was taken
     */
    boolean setAsEntryBlockIfPossible(Block b) {
        if (getState() != OCCUPIED) {
            // this Block has been emptied since, the train that entered it has gone
            resetCandidateEntrancePaths();
            return false;
        }
        for (int i = 0; i < cntOfPossibleEntrancePaths; i++) {
            Path entrant = pListOfPossibleEntrancePaths[i];
            if (entrant.getBlock() != b) {
                continue;
            }
            if (b.trainLeftAwayFrom(this)) {
                log.debug("Block {}: the train in {} left the other way, so it did not enter",
                    getDisplayName(), b.getDisplayName());
                rulePossibleEntrantOut(i);
                return false;
            }
            takeLateValueFrom(entrant);
            resetCandidateEntrancePaths();
            return true;
        }
        return false;
    }

    /**
     * Whether the train in this Block, which is becoming unoccupied, is known
     * to have gone somewhere other than the given Block. That is so when a
     * Block reached from this one along a set path is occupied and either
     * became occupied after the given Block did, or holds this Block's train.
     *
     * @param entered the Block the train may instead have entered
     * @return true if the train is known to have gone elsewhere
     */
    private boolean trainLeftAwayFrom(Block entered) {
        Object train = getValue();
        for (Path p : paths) {
            Block other = p.getBlock();
            if (other == null || other == entered || other.getState() != OCCUPIED || !isPathSet(p)) {
                continue;
            }
            if (other.occupiedOrder > entered.occupiedOrder
                    || (train != null && train.equals(other.getValue()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Rule out a possible entrant whose train is known not to have entered.
     * If only one is left, it is the train that entered; otherwise the others
     * are kept, and this Block takes the value they agree on, if any.
     *
     * @param index the index of the entrant in the list of possible entrants
     */
    private void rulePossibleEntrantOut(int index) {
        List<Path> remaining = new ArrayList<>();
        for (int i = 0; i < cntOfPossibleEntrancePaths; i++) {
            if (i != index) {
                remaining.add(pListOfPossibleEntrancePaths[i]);
            }
        }
        if (remaining.size() == 1) {
            takeLateValueFrom(remaining.get(0));
            resetCandidateEntrancePaths();
        } else {
            takeAgreedValue(remaining);
            rememberPossibleEntrants(remaining);
        }
    }

    private void takeLateValueFrom(Path entrant) {
        if (!Objects.equals(entrant.getBlock().getValue(), getValue())) {
            log.info("Block {} gets LATE new value from {}, direction= {}",
                getDisplayName(), entrant.getBlock().getDisplayName(),
                Path.decodeDirection(entrant.getFromBlockDirection()));
        }
        followValue(entrant.getBlock().getValue());
        _cameFrom = entrant.getBlock();
        setDirection(entrant.getFromBlockDirection());
    }

    /**
     * Whether a train can pass along one of this Block's paths as the
     * turnouts lie now. A path names only the turnouts in its own Block, as
     * Layout Editor makes them, so the neighbour's paths back to this Block
     * are checked as well: points in the neighbour set away from this Block
     * close the way, even though this Block's path names none. The
     * neighbour's points close it only when they are known to be set away: a
     * turnout whose state isn't known, or is changing, may be set for this
     * Block.
     *
     * @param p one of this Block's paths
     * @return true if the path is set, and the neighbour, if it has paths
     *         back to this Block, has one of them that may be set
     * @since 5.19.2
     */
    public boolean isPathSet(@Nonnull Path p) {
        if (!p.checkPathSet()) {
            return false;
        }
        Block other = p.getBlock();
        if (other == null || other == this) {
            return true;
        }
        boolean anyBack = false;
        for (Path back : other.getPaths()) {
            if (back.getBlock() == this) {
                if (mayBeSet(back)) {
                    return true;
                }
                anyBack = true;
            }
        }
        return !anyBack;
    }

    /**
     * Which of this Block's paths a train entering it may have come by, as
     * the turnouts lie now. Where no occupied neighbour has its own points
     * set for this Block (see {@link #isPathSet(Path)}), those points tell
     * nothing: they may have been changed behind the train while it was still
     * in the neighbour, as the first points of a yard ladder can be, or been
     * moved by hand. Then only the turnouts in this Block count.
     * <p>
     * Not where this Block is occupied again after a moment: that is its own
     * train, lost by its detector, and not one of a neighbour whose points
     * are set away.
     *
     * @param pList this Block's paths
     * @return for each, true if a train may have come by it
     */
    private boolean[] pathsATrainMayComeBy(Path[] pList) {
        boolean[] isSet = new boolean[pList.length];
        boolean anyOccupied = false;
        for (int i = 0; i < pList.length; i++) {
            isSet[i] = isPathSet(pList[i]);
            Block b = pList[i].getBlock();
            anyOccupied |= isSet[i] && b != null && b.getState() == OCCUPIED;
        }
        if (getState() != OCCUPIED) { // once occupied, as it was decided then
            _seenAgain = !anyOccupied && mayBeSeenAgain();
        }
        if (!anyOccupied && !_seenAgain) {
            for (int i = 0; i < pList.length; i++) {
                isSet[i] = pList[i].checkPathSet();
            }
        }
        return isSet;
    }

    /**
     * @param p a path
     * @return false if any of its turnouts (or other beans) is known to be in
     *         another state than the path needs; true otherwise, so a path
     *         whose turnouts' states aren't known may be set
     */
    private static boolean mayBeSet(Path p) {
        if (!p.mayConditionBeMet(NamedBean::getState)) {
            return false;
        }
        for (BeanSetting s : p.getSettings()) {
            int state = s.getBean().getState();
            if (state != NamedBean.UNKNOWN && state != NamedBean.INCONSISTENT && state != s.getSetting()) {
                return false;
            }
        }
        return true;
    }

    /**
     * As {@link #isPathSet(Path)}, but turnouts in this Block whose state isn't
     * known, or is changing, may be set for the path too.
     *
     * @param p one of this Block's paths
     * @return false if a turnout is known to be set against it, here or in the
     *         neighbour
     * @since 5.19.4
     */
    public boolean mayPathBeSet(@Nonnull Path p) {
        if (!mayBeSet(p)) {
            return false;
        }
        Block other = p.getBlock();
        return other == null || other == this
                || other.getPaths().stream().noneMatch(back -> back.getBlock() == this)
                || other.getPaths().stream().anyMatch(back -> back.getBlock() == this && mayBeSet(back));
    }

    /**
     * Whether a train can pass between this Block and another as the
     * turnouts lie now (see {@link #isPathSet(Path)}).
     *
     * @param other another Block
     * @return true if one of this Block's paths to it is set, or, if this
     *         Block has none, one of its paths back to this Block may be
     * @since 5.19.2
     */
    public boolean isJoinedBySetPath(@Nonnull Block other) {
        boolean any = false;
        for (Path p : getPaths()) {
            if (p.getBlock() == other) {
                if (isPathSet(p)) {
                    return true;
                }
                any = true;
            }
        }
        if (any) {
            return false;
        }
        for (Path back : other.getPaths()) {
            if (back.getBlock() == this && mayBeSet(back)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Counts Blocks becoming occupied, so that the order in which two Blocks
     * became occupied can be told without comparing times.
     */
    private static final AtomicLong OCCUPIED_COUNT = new AtomicLong();

    /** The value of {@link #OCCUPIED_COUNT} when this Block last became occupied. */
    private long occupiedOrder;

    /**
     * Handle change in sensor state.
     * <p>
     * Defers real work to goingActive, goingInactive methods.
     *
     * @param e the event
     */
    void handleSensorChange(PropertyChangeEvent e) {
        Sensor s = getSensor();
        if ( Sensor.PROPERTY_KNOWN_STATE.equals( e.getPropertyName()) && s != null ) {
            int state = s.getState();
            switch (state) {
                case Sensor.ACTIVE:
                    goingActive();
                    break;
                case Sensor.INACTIVE:
                    goingInactive();
                    break;
                case Sensor.UNKNOWN:
                    goingUnknown();
                    break;
                default:
                    goingInconsistent();
                    break;
            }
        }
    }

    /**
     * Handles Block sensor going UNKNOWN: the value is cleared.
     * <p>
     * The time is recorded as for a Block going unoccupied, so that the value
     * is restored if the sensor goes active again within a short time, for
     * example after a brief loss of the connection.
     */
    public void goingUnknown() {
        setValue(null);
        setState(UNKNOWN);
        _timeLastInactive = Instant.now();
    }

    /**
     * Handles Block sensor going INCONSISTENT: the value is cleared.
     * <p>
     * The time is recorded as for a Block going unoccupied, so that the value
     * is restored if the sensor goes active again within a short time.
     */
    public void goingInconsistent() {
        setValue(null);
        setState(INCONSISTENT);
        _timeLastInactive = Instant.now();
    }

    /**
     * Handle change in Reporter value.
     *
     * @param e PropertyChangeEvent
     */
    void handleReporterChange(PropertyChangeEvent e) {
        if ((_reportingCurrent && Reporter.PROPERTY_CURRENT_REPORT.equals(e.getPropertyName()))
            || (!_reportingCurrent && Reporter.PROPERTY_LAST_REPORT.equals(e.getPropertyName()))) {
            setValue(e.getNewValue());
        }
    }

    private Instant _timeLastInactive;
    // this Block became occupied, with no train to come from a neighbour, so soon after it had a value
    // that it is taken to be its own train, seen again
    private boolean _seenAgain = false;

    /**
     * @return true if this Block had a value, and has been unoccupied only
     *         very briefly or power has just come back on: the value is
     *         restored if no train can have come from a neighbour
     */
    private boolean mayBeSeenAgain() {
        return _previousValue != null
            && ((_timeLastInactive != null
                    && Instant.now().toEpochMilli() - _timeLastInactive.toEpochMilli() < 2000)
                || InstanceManager.getDefault(BlockManager.class).timeSinceLastLayoutPowerOn() < 5000);
    }

    /**
     * Handles Block sensor going INACTIVE: this block is empty
     */
    public void goingInactive() {
        log.debug("Block {} goes UNOCCUPIED", getDisplayName());
        for (Path path : paths) {
            Block b = path.getBlock();
            if (b != null) {
                b.setAsEntryBlockIfPossible(this);
            }
        }
        // the train that could not be identified when it entered has left
        resetCandidateEntrancePaths();
        setValue(null);
        setDirection(Path.NONE);
        setState(UNOCCUPIED);
        _timeLastInactive = Instant.now();
    }

    private static final int MAXINFOMESSAGES = 5;
    private int infoMessageCount = 0;

    /**
     * @return true if this Block had a value a moment ago, or power has just
     *         come back on: with no train to come from a neighbour it is taken
     *         to be occupied by its own again, and its value is restored
     */
    private boolean mayBeOwnTrainAgain() {
        return _previousValue != null && (InstanceManager.getDefault(BlockManager.class).timeSinceLastLayoutPowerOn() < 5000
                || (_timeLastInactive != null && Instant.now().toEpochMilli() - _timeLastInactive.toEpochMilli() < 2000));
    }

    /**
     * Of several occupied neighbours with a way set to here, leave out those
     * whose train is on a track there that doesn't lead here, as on the other
     * road of a level crossing, unless that leaves none.
     */
    private void leaveOutThoseOnOtherTracks(Path[] pList, boolean[] isSet, boolean[] isActive) {
        List<Integer> elsewhere = new ArrayList<>();
        int left = 0;
        for (int i = 0; i < pList.length; i++) {
            if (isSet[i] && isActive[i]) {
                Block b = pList[i].getBlock();
                if (b._cameFrom != null && !b.isTrackJoined(b._cameFrom, this)) {
                    elsewhere.add(i);
                } else {
                    left++;
                }
            }
        }
        if (left > 0) {
            elsewhere.forEach(i -> isSet[i] = false);
        }
    }

    /**
     * Handles Block sensor going ACTIVE: this block is now occupied, figure out
     * from who and copy their value.
     */
    public void goingActive() {
        if (getState() == OCCUPIED) {
            return;
        }
        log.debug("Block {} goes OCCUPIED", getDisplayName());
        occupiedOrder = OCCUPIED_COUNT.incrementAndGet();
        resetCandidateEntrancePaths();
        // index through the paths, counting
        int count = 0;
        Path next = null;
        // get statuses of everything once
        Path[] pList = paths.toArray(new Path[0]);
        int currPathCnt = pList.length;
        boolean[] isSet = pathsATrainMayComeBy(pList);
        boolean[] isActive = new boolean[currPathCnt];
        int[] pDir = new int[currPathCnt];
        int[] pFromDir = new int[currPathCnt];
        for (int i = 0; i < currPathCnt; i++) {
            Block b = pList[i].getBlock();
            if (b != null) {
                isActive[i] = b.getState() == OCCUPIED;
                pDir[i] = b.getDirection();
            } else {
                isActive[i] = false;
                pDir[i] = -1;
            }
            pFromDir[i] = pList[i].getFromBlockDirection();
            if (isSet[i] && isActive[i]) {
                count++;
                next = pList[i];
            }
        }
        if (count == 0 && !mayBeOwnTrainAgain()) {
            // no neighbour has a way set to here, but one may have over turnouts whose state isn't known
            for (int i = 0; i < currPathCnt; i++) {
                isSet[i] = mayPathBeSet(pList[i]);
                if (isSet[i] && isActive[i]) {
                    count++;
                    next = pList[i];
                }
            }
        } else if (count > 1) {
            leaveOutThoseOnOtherTracks(pList, isSet, isActive);
        }
        // sort on number of neighbors
        switch (count) {
            case 0:
                if (null != _previousValue) {
                    // restore the previous value under either of these circumstances:
                    // 1. the block has been 'unoccupied' only very briefly
                    // 2. power has just come back on
                    Instant tn = Instant.now();
                    BlockManager bm = InstanceManager.getDefault(BlockManager.class);
                    if (_seenAgain) {
                        followValue(_previousValue);
                        if (infoMessageCount < MAXINFOMESSAGES) {
                            log.debug("Sensor ACTIVE came out of nowhere, no neighbors active for block {}."
                                +" Restoring previous value.", getDisplayName());
                            infoMessageCount++;
                        }
                    } else if (log.isDebugEnabled()) {
                        if (null != _timeLastInactive) {
                            log.debug("not restoring previous value, block {} has been inactive for too long ({}ms)"
                                + " and layout power has not just been restored ({}ms ago)",
                                getDisplayName(), tn.toEpochMilli() - _timeLastInactive.toEpochMilli(),
                                bm.timeSinceLastLayoutPowerOn());
                        } else {
                            log.debug("not restoring previous value, block {} has been inactive since the "
                                + "start of this session and layout power has not just been restored ({}ms ago)",
                                getDisplayName(), bm.timeSinceLastLayoutPowerOn());
                        }
                    }
                } else {
                    if (infoMessageCount < MAXINFOMESSAGES) {
                        log.debug("Sensor ACTIVE came out of nowhere, no neighbors active for block {}. Value not set.",
                            getDisplayName());
                        infoMessageCount++;
                    }
                }
                break;
            case 1:
                // simple case
                if ((next != null) && (next.getBlock() != null)) {
                    // normal case, transfer value object
                    followValue(next.getBlock().getValue());
                    _cameFrom = next.getBlock();
                    setDirection(next.getFromBlockDirection());
                    log.debug("Block {} gets new value '{}' from {}, direction={}",
                            getDisplayName(),
                            next.getBlock().getValue(),
                            next.getBlock().getDisplayName(),
                            Path.decodeDirection(getDirection()));
                } else if (next == null) {
                    log.error("unexpected next==null processing block {}", getDisplayName());
                } else {
                    log.error("unexpected next.getBlock()=null processing block {}", getDisplayName());
                }
                break;
            default:
                // More than one occupied neighbour could hold the train that entered
                log.debug("Block {} has {} active linked blocks, comparing directions", getDisplayName(), count);
                takeValueFromPossibleEntrants(possibleEntrancePaths(pList, isSet, isActive, pDir, pFromDir));
                break;
        }
        setState(OCCUPIED);
    }

    /**
     * Find which path this Block became Active, without actually modifying the
     * state of this block.
     * <p>
     * (this is largely a copy of the 'Search' part of the logic from
     * goingActive())
     *
     * @return the next path
     */
    @CheckForNull
    public Path findFromPath() {
        // index through the paths, counting
        int count = 0;
        Path next = null;
        // get statuses of everything once
        Path[] pList = paths.toArray(new Path[0]);
        int currPathCnt = pList.length;
        boolean[] isSet = pathsATrainMayComeBy(pList);
        boolean[] isActive = new boolean[currPathCnt];
        int[] pDir = new int[currPathCnt];
        int[] pFromDir = new int[currPathCnt];
        for (int i = 0; i < currPathCnt; i++) {
            Block b = pList[i].getBlock();
            if (b != null) {
                isActive[i] = b.getState() == OCCUPIED;
                pDir[i] = b.getDirection();
            } else {
                isActive[i] = false;
                pDir[i] = -1;
            }
            pFromDir[i] = pList[i].getFromBlockDirection();
            if (isSet[i] && isActive[i]) {
                count++;
                next = pList[i];
            }
        }
        if (count == 0 && !mayBeOwnTrainAgain()) {
            // as in goingActive
            for (int i = 0; i < currPathCnt; i++) {
                isSet[i] = mayPathBeSet(pList[i]);
                if (isSet[i] && isActive[i]) {
                    count++;
                    next = pList[i];
                }
            }
        }
        // sort on number of neighbors
        if ((count == 0) || (count == 1)) {
            // do nothing.  OK to return null from this function.  "next" is already set.
        } else {
            // count > 1, check for one with proper direction
            // this time, count ones with proper direction
            log.debug("Block {} - count of active linked blocks = {}", getDisplayName(), count);
            next = null;
            count = 0;
            for (int i = 0; i < currPathCnt; i++) {
                if (isSet[i] && isActive[i]) {  //only consider active reachable blocks
                    log.debug("comparing {} ({}) to {} ({})",
                            pList[i].getBlock().getDisplayName(), Path.decodeDirection(pDir[i]),
                            getDisplayName(), Path.decodeDirection(pFromDir[i]));
                    // Use bitwise comparison to support combination directions such as "North, West"
                    if ((pDir[i] & pFromDir[i]) > 0) {
                        count++;
                        next = pList[i];
                    }
                }
            }
            if (next == null) {
                log.debug("next is null!");
            }
            if (next != null && count == 1) {
                // found one block with proper direction, assume that
            } else {
                // no unique path with correct direction - this happens frequently from noise in block detectors!!
                log.warn("count of {} ACTIVE neighbors with proper direction can't be handled for block {}",
                    count, getDisplayName());
            }
        }
        // in any case, go OCCUPIED
        if (log.isDebugEnabled()) { // avoid potentially expensive non-logging
            log.debug("Block {} with direction {} gets new value from {} + (informational. No state change)",
                getDisplayName(), Path.decodeDirection(getDirection()),
                (next != null ? next.getBlock().getDisplayName() : "(no next block)"));
        }
        return next;
    }

    /**
     * This allows the layout block to inform any listeners to the block
     * that the higher level layout block has been set to "useExtraColor" which is an
     * indication that it has been allocated to a section by the AutoDispatcher.
     * The value set is not retained in any form by the block,
     * it is purely to trigger a propertyChangeEvent.
     * @param boo Allocation status
     */
    public void setAllocated(Boolean boo) {
        firePropertyChange(PROPERTY_ALLOCATED, !boo, boo);
    }

    // Methods to implmement PhysicalLocationReporter Interface
    //
    // If we have a Reporter that is also a PhysicalLocationReporter,
    // we will defer to that Reporter's methods.
    // Else we will assume a LocoNet style message to be parsed.

    /**
     * Parse a given string and return the LocoAddress value that is presumed
     * stored within it based on this object's protocol. The Class Block
     * implementation defers to its associated Reporter, if it exists.
     *
     * @param rep String to be parsed
     * @return LocoAddress address parsed from string, or null if this Block
     *         isn't associated with a Reporter, or is associated with a
     *         Reporter that is not also a PhysicalLocationReporter
     */
    @Override
    public LocoAddress getLocoAddress(String rep) {
        // Defer parsing to our associated Reporter if we can.
        if (rep == null) {
            log.warn("String input is null!");
            return null;
        }
        Reporter testReporter = this.getReporter();
        if ( testReporter instanceof PhysicalLocationReporter ) {
            return ((PhysicalLocationReporter)testReporter).getLocoAddress(rep);
        } else {
            // Assume a LocoNet-style report.  This is (nascent) support for handling of Faller cars
            // for Dave Merrill's project.
            log.debug("report string: {}", rep);
            // NOTE: This pattern is based on the one defined in LocoNet-specific LnReporter
            // Match a number followed by the word "enter".  This is the LocoNet pattern.
            Pattern lnp = Pattern.compile("(\\d+) (enter|exits|seen)\\s*(northbound|southbound)?");
            Matcher m = lnp.matcher(rep);
            if (m.find()) {
                log.debug("Parsed address: {}", m.group(1));
                return new DccLocoAddress(Integer.parseInt(m.group(1)), LocoAddress.Protocol.DCC);
            } else {
                return null;
            }
        }
    }

    /**
     * Parses out a (possibly old) LnReporter-generated report string to extract
     * the direction from within it based on this object's protocol. The Class
     * Block implementation defers to its associated Reporter, if it exists.
     *
     * @param rep String to be parsed
     * @return PhysicalLocationReporter.Direction direction parsed from string,
     *         or null if this Block isn't associated with a Reporter, or is
     *         associated with a Reporter that is not also a
     *         PhysicalLocationReporter
     */
    @Override
    public PhysicalLocationReporter.Direction getDirection(String rep) {
        if (rep == null) {
            log.warn("String input is null!");
            return (null);
        }
        // Defer parsing to our associated Reporter if we can.
        Reporter testReporter = this.getReporter();
        if ( testReporter instanceof PhysicalLocationReporter ) {
            return ((PhysicalLocationReporter)testReporter).getDirection(rep);
        } else {
            log.debug("report string: {}", rep);
            // NOTE: This pattern is based on the one defined in LocoNet-specific LnReporter
            // Match a number followed by the word "enter".  This is the LocoNet pattern.
            Pattern lnp = Pattern.compile("(\\d+) (enter|exits|seen)\\s*(northbound|southbound)?");
            Matcher m = lnp.matcher(rep);
            if (m.find()) {
                log.debug("Parsed direction: {}", m.group(2));
                switch (m.group(2)) {
                    case "enter":
                        // LocoNet Enter message
                        return PhysicalLocationReporter.Direction.ENTER;
                    case "seen":
                        // Lissy message.  Treat them all as "entry" messages.
                        return PhysicalLocationReporter.Direction.ENTER;
                    default:
                        return PhysicalLocationReporter.Direction.EXIT;
                }
            } else {
                return PhysicalLocationReporter.Direction.UNKNOWN;
            }
        }
    }

    /**
     * Return this Block's physical location, if it exists.
     * Defers actual work to the helper methods in class PhysicalLocation.
     *
     * @return PhysicalLocation : this Block's location.
     */
    @Override
    public PhysicalLocation getPhysicalLocation() {
        // We have our own PhysicalLocation. That's the point.  No need to defer to the Reporter.
        return PhysicalLocation.getBeanPhysicalLocation(this);
    }

    /**
     * Return this Block's physical location, if it exists.
     * Does not use the parameter s.
     * Defers actual work to the helper methods in class PhysicalLocation
     *
     * @param s (this parameter is ignored)
     * @return PhysicalLocation : this Block's location.
     */
    @Override
    public PhysicalLocation getPhysicalLocation(String s) {
        // We have our own PhysicalLocation. That's the point.  No need to defer to the Reporter.
        // Intentionally ignore the String s
        return PhysicalLocation.getBeanPhysicalLocation(this);
    }

    @Override
    public void vetoableChange(PropertyChangeEvent evt) throws PropertyVetoException {
        if (Manager.PROPERTY_CAN_DELETE.equals(evt.getPropertyName())) {
            if (evt.getOldValue() instanceof Sensor
                && evt.getOldValue().equals(getSensor())) {
                throw new PropertyVetoException(getDisplayName(), evt);
            }
            if (evt.getOldValue() instanceof Reporter
                && evt.getOldValue().equals(getReporter())) {
                throw new PropertyVetoException(getDisplayName(), evt);
            }
        } else if (Manager.PROPERTY_DO_DELETE.equals(evt.getPropertyName())) {
            if (evt.getOldValue() instanceof Sensor
                && evt.getOldValue().equals(getSensor())) {
                setSensor(null);
            }
            if (evt.getOldValue() instanceof Reporter
                && evt.getOldValue().equals(getReporter())) {
                setReporter(null);
            }
        }
    }

    @Override
    public List<NamedBeanUsageReport> getUsageReport(NamedBean bean) {
        List<NamedBeanUsageReport> report = new ArrayList<>();
        if (bean != null) {
            if (bean.equals(getSensor())) {
                report.add(new NamedBeanUsageReport("BlockSensor"));  // NOI18N
            }
            if (bean.equals(getReporter())) {
                report.add(new NamedBeanUsageReport("BlockReporter"));  // NOI18N
            }
            // Block paths
            getPaths().forEach( path -> {
                if (bean.equals(path.getBlock())) {
                    report.add(new NamedBeanUsageReport("BlockPathNeighbor"));  // NOI18N
                }
                path.getSettings().forEach( setting -> {
                    if (bean.equals(setting.getBean())) {
                        report.add(new NamedBeanUsageReport("BlockPathTurnout"));  // NOI18N
                    }
                });
            });
        }
        return report;
    }

    @Override
    public String getBeanType() {
        return Bundle.getMessage("BeanNameBlock");
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public String describeState(int state) {
        switch (state) {
            case Block.OCCUPIED:
                return Bundle.getMessage("BlockOccupied");
            case Block.UNOCCUPIED:
                return Bundle.getMessage("BlockUnOccupied");
            case Block.UNDETECTED:
                return Bundle.getMessage("BlockUndetected");
            default:  // state unknown, state inconsistent, state unexpected
                return super.describeState(state);
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Block.class);
}
