package jmri;

/**
 * This class holds information and options for a Action to be applied when an
 * automated train enters, exits, or is inside of a Section in a Transit.
 * <p>
 * A TransitSection holds specified TrainsitSectionActions. A TransitSection may
 * have as many TransitSectionActions as appropriate. Each TransitSectionAction
 * belongs to one and only one TransitSection.
 * <p>
 * TransitSectionActions are specified in two parts: 1. The "When" part
 * specifies when after the automated train enters the Section the action is to
 * be initiated. Optionally, each "when" may be delayed by a specified time (in
 * milliseconds). 2. The "What" part specified what action is to occur.
 * <p>
 * TransitSectionActions are created and edited in the Transit Table, when
 * Transits are defined.
 * <p>
 * This class provides support for SENSORACTIVE and SENSORINACTIVE "when"'s.
 *
 * @author Dave Duchamp Copyright (C) 2009, 2010
 */
public class TransitSectionAction {

    /**
     * Constants representing the "when" (when the action is to be initiated) of
     * the Action.
     * 
     * TODO: Convert to ENUM
     */
    public static final int NUM_WHENS = 10; // Must correspond to the number of entries below
    public static final int SELECTWHEN = 0;
    public static final int ENTRY = 1;   // On entry to Section
    public static final int EXIT = 2;   // On exit from Section
    public static final int BLOCKENTRY = 3; // On entry to specified Block in the Section
    public static final int BLOCKEXIT = 4; // On exit from specified Block in the Section
    public static final int TRAINSTOP = 5;  // When train stops
    public static final int TRAINSTART = 6; // When train starts 
    public static final int SENSORACTIVE = 7; // When specified Sensor changes to Active
    public static final int SENSORINACTIVE = 8; // When specified Sensor changtes to Inactive
    public static final int PRESTARTDELAY = 9; // delays the throttle going from 0
    public static final int PRESTARTACTION = 10; // Actions timed of prestartdelay

    // other action 'whens" may be defined here

    /**
     * Constants designating the "what" (the action to be taken) of the Action.
     * 
     * TODO: Convert to ENUM
     */
    public static final int SELECTWHAT = 0;
    public static final int PAUSE = 1;    // pause for the number of fast minutes in mDataWhat (e.g. station stop)
    public static final int SETMAXSPEED = 2; // set maximum train speed to value entered
    public static final int SETCURRENTSPEED = 3; // set current speed to target speed immediately - no ramping
    public static final int RAMPTRAINSPEED = 4; // set current speed to target with ramping
    public static final int TOMANUALMODE = 5; // drop out of automated mode, and allow manual throttle control
    public static final int SETLIGHT = 6; // set light on or off
    public static final int STARTBELL = 7;  // start bell (only works with sound decoder, function 1 ON)
    public static final int STOPBELL = 8;   // stop bell (only works with sound decoder, function 1 OFF)
    public static final int SOUNDHORN = 9;  // sound horn for specified number of milliseconds 
    // (only works with sound decoder, function 2)
    public static final int SOUNDHORNPATTERN = 10; // sound horn according to specified pattern
    // (only works with sound decoder, function 2)
    public static final int LOCOFUNCTION = 11;  // execute the specified decoder function
    public static final int SETSENSORACTIVE = 12; // set specified sensor active (offers access to Logix)
    public static final int SETSENSORINACTIVE = 13; // set specified sensor inactive
    public static final int HOLDSIGNAL = 14;    // set specified signalhead or signalmast to HELD
    public static final int RELEASESIGNAL = 15; // set specified signalhead or signalmast to NOT HELD
    public static final int ESTOP = 16;   // set ESTOP
    public static final int PRESTARTRESUME = 17; // Resume after prestart
    public static final int TERMINATETRAIN = 18; // terminate train
    public static final int LOADTRAININFO = 19; // terminate train and run traininfo file
    public static final int FORCEALLOCATEPASSSAFESECTION = 20;  // attempt to force allocation to safesection beyond next safe section.
    public static final int NUM_WHATS = 20; // Must correspond to the number of entries above
    // other action 'whats" may be defined above, increment NUM_WHATS to match

    // For loadtraininfo loco address type
    public static final int LOCOADDRESSTYPEDEFAULT = 0;
    public static final int LOCOADDRESSTYPEROSTER = 1;
    public static final int LOCOADDRESSTYPENUMBER = 2;
    public static final int LOCOADDRESSTYPECURRENT = 3;

    /**
     * Create a TransitSectionAction.
     *
     * @param when one of
     *             {@link #ENTRY}, {@link #EXIT}, {@link #BLOCKENTRY}, {@link #BLOCKEXIT}, {@link #TRAINSTOP}, {@link #TRAINSTART}, {@link #SENSORACTIVE}, {@link #SENSORINACTIVE}, {@link #PRESTARTRESUME}
     * @param what one of
     *             {@link #PAUSE}, {@link #SETMAXSPEED}, {@link #SETCURRENTSPEED}, {@link #RAMPTRAINSPEED}, {@link #TOMANUALMODE}, {@link #SETLIGHT}, {@link #STARTBELL}, {@link #STOPBELL}, {@link #SOUNDHORN}, {@link #SOUNDHORNPATTERN}, {@link #LOCOFUNCTION}, {@link #SETSENSORACTIVE}, {@link #SETSENSORINACTIVE}, {@link #HOLDSIGNAL}, {@link #RELEASESIGNAL}
     */
    public TransitSectionAction(int when, int what) {
        mWhen = when;
        mWhat = what;
    }

    /**
     * Create a TransitSectionAction.
     *
     * @param when      one of
     *                  {@link #ENTRY}, {@link #EXIT}, {@link #BLOCKENTRY}, {@link #BLOCKEXIT}, {@link #TRAINSTOP}, {@link #TRAINSTART}, {@link #SENSORACTIVE}, {@link #SENSORINACTIVE}
     * @param what      one of
     *                  {@link #PAUSE}, {@link #SETMAXSPEED}, {@link #SETCURRENTSPEED}, {@link #RAMPTRAINSPEED}, {@link #TOMANUALMODE}, {@link #SETLIGHT}, {@link #STARTBELL}, {@link #STOPBELL}, {@link #SOUNDHORN}, {@link #SOUNDHORNPATTERN}, {@link #LOCOFUNCTION}, {@link #SETSENSORACTIVE}, {@link #SETSENSORINACTIVE}, {@link #HOLDSIGNAL}, {@link #RELEASESIGNAL}
     * @param dataWhen  a data element for when
     * @param dataWhat1 a data element for what
     * @param dataWhat2 a data element for what
     * @param sWhen     typically a readable description of when or the name of
     *                  the triggering sensors
     * @param sWhat     typically a readable description of what
     */
    public TransitSectionAction(int when, int what, int dataWhen, int dataWhat1, int dataWhat2, String sWhen, String sWhat) {
        mWhen = when;
        mWhat = what;
        mDataWhen = dataWhen;
        mDataWhat1 = dataWhat1;
        mDataWhat2 = dataWhat2;
        mStringWhen = sWhen;
        mStringWhat = sWhat;
    }

    /**
     * Create a TransitSectionAction.
     *
     * @param when      one of
     *                  {@link #ENTRY}, {@link #EXIT}, {@link #BLOCKENTRY}, {@link #BLOCKEXIT}, {@link #TRAINSTOP}, {@link #TRAINSTART}, {@link #SENSORACTIVE}, {@link #SENSORINACTIVE}
     * @param what      one of
     *                  {@link #PAUSE}, {@link #SETMAXSPEED}, {@link #SETCURRENTSPEED}, {@link #RAMPTRAINSPEED}, {@link #TOMANUALMODE}, {@link #SETLIGHT}, {@link #STARTBELL}, {@link #STOPBELL}, {@link #SOUNDHORN}, {@link #SOUNDHORNPATTERN}, {@link #LOCOFUNCTION}, {@link #SETSENSORACTIVE}, {@link #SETSENSORINACTIVE}, {@link #HOLDSIGNAL}, {@link #RELEASESIGNAL}
     * @param dataWhen  a data element for when
     * @param dataWhat1 a data element for what
     * @param dataWhat2 a data element for what
     * @param sWhen     typically a readable description of when or the name of
     *                  the triggering sensors
     * @param sWhat     typically a readable description of what or data such as TrainInfo File Name
     * @param sWhat2    typically a second string parameter for the action such as DCCAddress or roster entry.
     */
    public TransitSectionAction(int when, int what, int dataWhen, int dataWhat1, int dataWhat2, String sWhen, String sWhat, String sWhat2) {
        mWhen = when;
        mWhat = what;
        mDataWhen = dataWhen;
        mDataWhat1 = dataWhat1;
        mDataWhat2 = dataWhat2;
        mStringWhen = sWhen;
        mStringWhat = sWhat;
        mStringWhat2 = sWhat2;
    }

    /**
     * Create a TransitSectionAction with the same when, what and data as
     * another, for a copy of its Transit. The copy has none of the other's
     * state from a running train.
     *
     * @param other the action to copy
     * @since 5.19.3
     */
    public TransitSectionAction(TransitSectionAction other) {
        this(other.mWhen, other.mWhat, other.mDataWhen, other.mDataWhat1, other.mDataWhat2,
                other.mStringWhen, other.mStringWhat, other.mStringWhat2);
        mDataWhat1Float = other.mDataWhat1Float;
        mDataWhat2Float = other.mDataWhat2Float;
    }


    // instance variables
    private int mWhen = 0;
    private int mWhat = 0;
    private int mDataWhen = -1; // negative number signified no data 
    private int mDataWhat1 = -1;    // negative number signified no data 
    private float mDataWhat1Float = -1.0f;
    private int mDataWhat2 = -1;    // negative number signified no data
    private float mDataWhat2Float = -1.0f;
    private String mStringWhen = "";
    private String mStringWhat = "";
    private String mStringWhat2 = "";
    private Object threadObject;

    /*
     * Access methods
     */
    public void setThreadObject(Object threadObj) {
        threadObject = threadObj;
    }
    public Object getThreadObject() {
        return threadObject;
    }
    public int getWhenCode() {
        return mWhen;
    }

    public void setWhenCode(int n) {
        mWhen = n;
    }

    public int getWhatCode() {
        return mWhat;
    }

    public void setWhatCode(int n) {
        mWhat = n;
    }

    public int getDataWhen() {
        return mDataWhen;
    }

    public void setDataWhen(int n) {
        mDataWhen = n;
    }

    public float getDataWhat1Float() {
        return mDataWhat1Float;
    }

    public void setDataWhat1Float(float n) {
        mDataWhat1Float = n;
    }

    public float getDataWhat2Float() {
        return mDataWhat2Float;
    }

    public void setDataWhat2Float(float n) {
        mDataWhat2Float = n;
    }

    public int getDataWhat1() {
        return mDataWhat1;
    }

    public void setDataWhat1(int n) {
        mDataWhat1 = n;
    }

    public int getDataWhat2() {
        return mDataWhat2;
    }

    public void setDataWhat2(int n) {
        mDataWhat2 = n;
    }

    public String getStringWhen() {
        return mStringWhen;
    }

    public void setStringWhen(String s) {
        mStringWhen = s;
    }

    public String getStringWhat() {
        return mStringWhat;
    }

    public void setStringWhat(String s) {
        mStringWhat = s;
    }

    public String getStringWhat2() {
        return mStringWhat2;
    }

    public void setStringWhat2(String s) {
        mStringWhat2 = s;
    }

    /*
     * Operational instance variables - flags and data for executing the action
     * (see jmri.jmrit.dispatcher.AutoActiveTrain.java)
     */
    private Thread _waitingThread = null;
    private boolean _waitingForSectionExit = false;
    private TransitSection _targetTransitSection = null;
    private boolean _waitingForBlock = false;
    private boolean _waitingForSensor = false;
    private Sensor _triggerSensor = null;
    private java.beans.PropertyChangeListener _sensorListener = null;

    /**
     * Initialize all operational instance variables (not saved between runs).
     */
    public void initialize() {
        _waitingThread = null;
        _waitingForSectionExit = false;
        _targetTransitSection = null;
        _waitingForBlock = false;
        _waitingForSensor = false;
        _triggerSensor = null;
        _sensorListener = null;
    }

    /*
     * Operational access methods
     */
    public Thread getWaitingThread() {
        return _waitingThread;
    }

    public void setWaitingThread(Thread t) {
        _waitingThread = t;
    }

    public boolean getWaitingForSectionExit() {
        return _waitingForSectionExit;
    }

    public void setWaitingForSectionExit(boolean w) {
        _waitingForSectionExit = w;
    }

    public TransitSection getTargetTransitSection() {
        return _targetTransitSection;
    }

    public void setTargetTransitSection(TransitSection ts) {
        _targetTransitSection = ts;
    }

    public boolean getWaitingForBlock() {
        return _waitingForBlock;
    }

    public void setWaitingForBlock(boolean w) {
        _waitingForBlock = w;
    }

    public boolean getWaitingForSensor() {
        return _waitingForSensor;
    }

    public void setWaitingForSensor(boolean w) {
        _waitingForSensor = w;
    }

    public Sensor getTriggerSensor() {
        return _triggerSensor;
    }

    public void setTriggerSensor(Sensor s) {
        _triggerSensor = s;
    }

    public java.beans.PropertyChangeListener getSensorListener() {
        return _sensorListener;
    }

    public void setSensorListener(java.beans.PropertyChangeListener l) {
        _sensorListener = l;
    }

    public void disposeSensorListener() {
        // if this object has registered a listener, dispose of it
        if (_sensorListener != null) {
            _triggerSensor.removePropertyChangeListener(_sensorListener);
            _sensorListener = null;
            _waitingForSensor = false;
        }
    }

    public void dispose() {
        disposeSensorListener();
    }

}
