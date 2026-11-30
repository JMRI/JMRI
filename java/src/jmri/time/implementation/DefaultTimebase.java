package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;

import java.util.*;

import jmri.*;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.time.*;

/**
 * Default implementation of Timebase.
 *
 * This code relates to all the code that don't relate to TimeProvider.
 *
 * <p>
 * Use it on the GUI thread, as with SimpleTimebase; see
 * <a href="https://www.jmri.org/help/en/html/doc/Technical/Threads.shtml">JMRI threading</a>.
 *
 * @author Bob Jacobsen Copyright (C) 2004, 2007
 * @author Dave Duchamp Copyright (C) 2007. additions/revisions for handling one hardware clock
 * @author Daniel Bergqvist Copyright (C) 2025
 */
public class DefaultTimebase extends AbstractTimebase {

    // the same limits as SimpleTimebase
    public static final double MINIMUM_RATE = 0.1;
    public static final double MAXIMUM_RATE = 100;

    /**
     * Check a rate against the limits SimpleTimebase uses.
     *
     * @param rate the rate to check
     * @return true if the rate is a number from MINIMUM_RATE to MAXIMUM_RATE
     */
    public static boolean isRateInRange(double rate) {
        // written this way so NaN is out of range too
        return rate >= MINIMUM_RATE && rate <= MAXIMUM_RATE;
    }

    private final SystemConnectionMemo memo;

    /**
     * InstanceManager.getDefault(jmri.Timebase.class) variables and options
     */
    private double mFactor = 1.0; // this is the rate factor for the JMRI fast clock
    private double hardwareFactor = 1.0; // this is the rate factor for the hardware clock
    //  The above is necessary to support hardware clock Time Sources that fiddle with mFactor to
    //      synchronize, instead of sending over a new time to synchronize.
    private double startupFactor = 1.0; // this is the rate requested at startup
    private boolean startSetRate = true; // if true, the hardware rate will be set to
    private boolean haveStartupFactor = false; // true if startup factor was ever set.
    // startupFactor at startup.

//    private Date startAtTime;
//    private Date setTimeValue;
    private Sensor clockSensor = null; // active when clock is running, inactive when stopped
    private Memory clockMemory = null; // contains current time on each tick
    private Memory factorMemory = null; // contains the rate factor for the fast clock

    private boolean internalMaster = true; // false indicates a hardware clock is the master
    private String masterName = ""; // name of hardware time source, if not internal master
    private ClockControl hardwareTimeSource = null; // ClockControl instance of hardware time source
    private boolean synchronizeWithHardware = false; // true indicates need to synchronize
    private boolean correctHardware = false; // true indicates hardware correction requested
    private boolean display12HourClock = false; // true if 12-hour clock display is requested
    private ClockInitialRunState initialState = ClockInitialRunState.DO_START; // what to do with the clock running state at startup
    private boolean startSetTime = false; // true indicates set fast clock to specified time at
    //start up requested
    private Date startTime = new Date(); // specified time for setting fast clock at start up
    private int startClockOption = NONE; // request start of a clock at start up
    private boolean notInitialized = true; // true before initialization received from start up
    private boolean showStopButton = false; // true indicates start up with start/stop button displayed

    private java.text.SimpleDateFormat timeStorageFormat = null;

    private final PropertyChangeListener timeProviderListener = this::timeProviderChanged;
    // one object, so dispose() removes the same listener it added
    private final PropertyChangeListener clockSensorListener = this::clockSensorChanged;
    private final MainTimeProviderHandler timeProviderHandler;
    private double lastFiredRate = 1.0; // the user rate the last rate event reported
    private int oldMinutes = -1;
    private Date oldDate = null;



    public DefaultTimebase(InternalSystemConnectionMemo memo) {
        super("SIMPLECLOCK");
        this.memo = memo;
        // initialize time-containing memory
        try {
            clockMemory = InstanceManager.memoryManagerInstance().provideMemory(memo.getSystemPrefix()+"MCURRENTTIME");
            clockMemory.setValue("--");
        } catch (IllegalArgumentException ex) {
            log.warn("Unable to create CURRENTTIME time memory variable");
        }

        init();

        timeProviderHandler = InstanceManager.getDefault(TimeProviderManager.class).getMainTimeProviderHandler();
        timeProviderHandler.addPropertyChangeListener(timeProviderListener);
        // init() set the time before this listener was added, so fill in the memory now
        updateMemory(getTime());
        lastFiredRate = userGetRate(); // a panel file may have set the rate already
    }

    private void init(){

        // set to start counting from now
        setTimeIfPossible(new Date());
        // initialize start/stop sensor for time running
        try {
            clockSensor = InstanceManager.sensorManagerInstance().provideSensor(memo.getSystemPrefix()+"SCLOCKRUNNING");
            // match the clock, which the time provider manager starts and a panel file may stop
            clockSensor.setKnownState(getRun() ? Sensor.ACTIVE : Sensor.INACTIVE);
            clockSensor.addPropertyChangeListener(clockSensorListener);
        } catch (JmriException e) {
            log.warn("Exception setting CLOCKRUNNING sensor", e);
        }
        // initialize rate factor-containing memory
        if (InstanceManager.getNullableDefault(MemoryManager.class) != null) {
            // only try to create memory if memories are supported
            try {
                factorMemory = InstanceManager.memoryManagerInstance()
                    .provideMemory(memo.getSystemPrefix()+"MRATEFACTOR");
                factorMemory.setValue(userGetRate());
            } catch (IllegalArgumentException ex) {
                log.warn("Unable to create RATEFACTOR time memory variable");
            }
        }

    }

    @Override
    @InvokeOnGuiThread
    public void setTime(Date d) {
        // don't send the hardware a time the clock itself didn't take
        if (!setTimeOnClock(d)) {
            return;
        }
        if (synchronizeWithHardware && InstanceManager.getDefault(ClockControl.class) != hardwareTimeSource) {
            // send new time to all hardware clocks, except the hardware time source if there is one
            InstanceManager.getDefault(ClockControl.class).setTime(d);
        }
    }

    @Override
    @InvokeOnGuiThread
    public void userSetTime(Date d) {
        // this call only results from user changing fast clock time in Setup Fast Clock
        if (!setTimeOnClock(d)) {
            return;
        }
        if (synchronizeWithHardware) {
            // send new time to all hardware clocks, including the hardware time source if there is one
            InstanceManager.getDefault(ClockControl.class).setTime(d);
        } else if (!internalMaster && (hardwareTimeSource != null)) {
            // if not synchronizing, send to the hardware time source if there is one
            hardwareTimeSource.setTime(d);
        }
    }

    @Override
    @InvokeOnGuiThread
    public void setRun(boolean run) {
        boolean wasRunning = getRun();
        super.setRun(run);
        // compare with the clock, since super.setRun skips a clock that can't start or stop
        boolean isRunning = getRun();
        if (isRunning != run) {
            // the clock couldn't change, so put the run sensor back to match it
            updateClockSensor();
        }
        if (isRunning && !wasRunning) {
            if (synchronizeWithHardware) {
                InstanceManager.getDefault(ClockControl.class).startHardwareClock(getTime());
            } else if (!internalMaster && hardwareTimeSource != null) {
                hardwareTimeSource.startHardwareClock(getTime());
            }
        } else if (!isRunning && wasRunning) {
            if (synchronizeWithHardware) {
                InstanceManager.getDefault(ClockControl.class).stopHardwareClock();
            } else if (!internalMaster && hardwareTimeSource != null) {
                hardwareTimeSource.stopHardwareClock();
            }
        }
    }

    @Override
    @InvokeOnGuiThread
    public void setRate(double factor) throws TimebaseRateException {
        setRateOnTimeProvider(factor);
        // initializeHardwareClock() sends these, so keep them current as SimpleTimebase does
        mFactor = factor;
        if (internalMaster || notInitialized) {
            hardwareFactor = factor;
        }
        if (internalMaster || (synchronizeWithHardware && notInitialized)) {
            // send new rate to all hardware clocks, except the hardware time source if there is one
            if (InstanceManager.getDefault(ClockControl.class) != hardwareTimeSource) {
                InstanceManager.getDefault(ClockControl.class).setRate(factor);
            }
        }
        // following a hardware master adjusts the rate but not the user rate, so that does not fire
        fireRateIfChanged();
    }

    @Override
    @InvokeOnGuiThread
    public void userSetRate(double factor) throws TimebaseRateException {
        // this call is used when user changes fast clock rate either in Setup Fast Clock or via a ClockControl
        setRateOnTimeProvider(factor);
        mFactor = factor;
        hardwareFactor = factor;
        sendUserRateToHardware(factor);
        fireRateIfChanged();
    }

    // a user rate goes to the hardware, wherever it was set
    private void sendUserRateToHardware(double factor) {
        if (synchronizeWithHardware) {
            // send new rate to all hardware clocks, including the hardware time source if there is one
            InstanceManager.getDefault(ClockControl.class).setRate(factor);
        } else if (!internalMaster && (hardwareTimeSource != null)) {
            // if not synchronizing, send to the hardware time source if there is one
            hardwareTimeSource.setRate(factor);
        }
    }

    @Override
    public double userGetRate() {
        // with a hardware master the time provider may run at an adjusted rate, so report the user rate
        return internalMaster ? getRate() : hardwareFactor;
    }

    // like SimpleTimebase, the rate event and memory follow the user rate, not the adjusted one
    private void fireRateIfChanged() {
        double rate = userGetRate();
        if (Double.compare(rate, lastFiredRate) == 0) {
            return;
        }
        double oldRate = lastFiredRate;
        lastFiredRate = rate;
        if (factorMemory != null) {
            factorMemory.setValue(rate);
        }
        firePropertyChange(PROPERTY_CHANGE_RATE, oldRate, rate);
    }

    // check, then set: say no with the TimebaseRateException callers already handle
    // the internal setter fires nothing, so the rate setters here fire the one event
    private void setRateOnTimeProvider(double factor) throws TimebaseRateException {
        if (!isRateInRange(factor)) {
            log.error("rate of {} is out of reasonable range {} - {}", factor, MINIMUM_RATE, MAXIMUM_RATE);
            throw new TimebaseRateException(Bundle.getMessage("IncorrectRate", factor, MINIMUM_RATE, MAXIMUM_RATE));
        }
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class)
                .getCurrentTimeProvider();
        Rate rate = tp != null ? tp.getRate() : null;
        if (!(rate instanceof RateSetter) || !((RateSetter)rate).canSetRate()) {
            throw new TimebaseRateException(Bundle.getMessage("ClockCantSetRate", tp != null ? tp.getDisplayName() : null));
        }
        ((RateSetter)rate).setRateInternal(factor);
    }

    @Override
    public void setState(int s) throws JmriException {
    }

    @Override
    public int getState() {
        return 0;
    }

    @Override
    public String getBeanType() {
        return Bundle.getMessage("BeanNameTime");
    }

    @Override
    @InvokeOnGuiThread
    public void setInternalMaster(boolean master, boolean update) {
        if (master != internalMaster) {
            internalMaster = master;
            if (internalMaster) {
                mFactor = hardwareFactor; // get rid of any adjusted rate present
                if (Double.compare(getRate(), hardwareFactor) != 0) {
                    // the time provider holds the adjusted rate too, so reset it there
                    try {
                        setRateOnTimeProvider(hardwareFactor);
                    } catch (TimebaseRateException e) {
                        // a time provider that can't set its rate has no adjusted rate to clear
                        log.warn("Unable to reset the time provider rate: {}", e.getMessage());
                    }
                }
            }
            if (update) {
                // Note if there are multiple hardware clocks, this should be a loop over all hardware clocks
                InstanceManager.getDefault(ClockControl.class).initializeHardwareClock(userGetRate(),
                        getTime(), false);
            }

            if (internalMaster) {
                masterName = "";
                hardwareTimeSource = null;
            } else {
                // Note if there are multiple hardware clocks, this should be changed to correctly
                // identify which hardware clock has been chosen-currently assumes only one
                hardwareTimeSource = InstanceManager.getDefault(ClockControl.class);
                masterName = hardwareTimeSource.getHardwareClockName();
            }
            // the user rate comes from a different place now
            fireRateIfChanged();
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getInternalMaster() {
        return internalMaster;
    }

    @Override
    @InvokeOnGuiThread
    public void setMasterName(String name) {
        if (!internalMaster) {
            masterName = name;
            // if multiple clocks, this must be replaced by a loop over all hardware clocks to identify
            // the one that is the hardware time source
            hardwareTimeSource = InstanceManager.getDefault(ClockControl.class);
        } else {
            masterName = "";
            hardwareTimeSource = null;
        }
    }

    @Override
    public String getMasterName() {
        return masterName;
    }

    @Override
    @InvokeOnGuiThread
    public void setSynchronize(boolean synchronize, boolean update) {
        if (synchronizeWithHardware != synchronize) {
            synchronizeWithHardware = synchronize;
            if (update) {
                // Note if there are multiple hardware clocks, this should be a loop over all hardware clocks
                InstanceManager.getDefault(ClockControl.class).initializeHardwareClock(
                   userGetRate(), getTime(), false);
            }
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getSynchronize() {
        return synchronizeWithHardware;
    }

    @Override
    @InvokeOnGuiThread
    public void setCorrectHardware(boolean correct, boolean update) {
        if (correctHardware != correct) {
            correctHardware = correct;
            if (update) {
                // Note if there are multiple hardware clocks, this should be a loop over all hardware clocks
                InstanceManager.getDefault(ClockControl.class).initializeHardwareClock(
                userGetRate(), getTime(), false);
            }
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getCorrectHardware() {
        return correctHardware;
    }

    @Override
    @InvokeOnGuiThread
    public void set12HourDisplay(boolean display, boolean update) {
        if (display != display12HourClock) {
            display12HourClock = display;
            if (update) {
                // Note if there are multiple hardware clocks, this should be a loop over all hardware clocks
                InstanceManager.getDefault(ClockControl.class).initializeHardwareClock(
                userGetRate(), getTime(), false);
            }
        }
    }

    @Override
    public boolean use12HourDisplay() {
        return display12HourClock;
    }

    @Override
    @InvokeOnGuiThread
    public void setClockInitialRunState(ClockInitialRunState state) {
        if (initialState != state) {
            initialState = state;
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public ClockInitialRunState getClockInitialRunState() {
        return initialState;
    }

    @Override
    @InvokeOnGuiThread
    public void setShowStopButton(boolean displayed) {
        if (showStopButton != displayed) {
            showStopButton = displayed;
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getShowStopButton() {
        return showStopButton;
    }

    @Override
    @InvokeOnGuiThread
    public void setStartSetTime(boolean set, Date time) {
        if (startSetTime!=set || !startTime.equals(time)) {
            startSetTime = set;
            startTime = new Date(time.getTime());
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getStartSetTime() {
        return startSetTime;
    }

    @Override
    @InvokeOnGuiThread
    public void setStartRate(double factor) {
        if (Math.abs(startupFactor - factor) > 0.0001) { //avoid possible float precision errors
            startupFactor = factor;
            haveStartupFactor = true;
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public double getStartRate() {
        if (haveStartupFactor) {
            return startupFactor;
        } else {
            return userGetRate();
        }
    }

    @Override
    @InvokeOnGuiThread
    public void setSetRateAtStart(boolean set) {
        if (startSetRate != set) {
            startSetRate = set;
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getSetRateAtStart() {
        return startSetRate;
    }

    @Override
    public Date getStartTime() {
        return new Date(startTime.getTime());
    }

    @Override
    @InvokeOnGuiThread
    public void setStartClockOption(int option) {
        if (startClockOption != option) {
            startClockOption = option;
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public int getStartClockOption() {
        return startClockOption;
    }

    @Override
    @InvokeOnGuiThread
    public void initializeClock() {
        switch (startClockOption) {
            case NIXIE_CLOCK:
                jmri.jmrit.nixieclock.NixieClockFrame f = new jmri.jmrit.nixieclock.NixieClockFrame();
                f.setVisible(true);
                break;
            case ANALOG_CLOCK:
                jmri.jmrit.analogclock.AnalogClockFrame g = new jmri.jmrit.analogclock.AnalogClockFrame();
                g.setVisible(true);
                break;
            case LCD_CLOCK:
                jmri.jmrit.lcdclock.LcdClockFrame h = new jmri.jmrit.lcdclock.LcdClockFrame();
                h.setVisible(true);
                break;
            case PRAGOTRON_CLOCK:
                jmri.jmrit.pragotronclock.PragotronClockFrame p = new jmri.jmrit.pragotronclock.PragotronClockFrame();
                p.setVisible(true);
                break;
            default:
                log.debug("initializeClock() called with invalid startClockOption: {}", startClockOption);
        }
    }

    @Override
    @InvokeOnGuiThread
    public void initializeHardwareClock() {
        boolean startStopped = (initialState == ClockInitialRunState.DO_STOP);
        if (synchronizeWithHardware || correctHardware) {
            if (startStopped) {
                InstanceManager.getList(ClockControl.class).forEach( cc ->
                    cc.initializeHardwareClock( 0, getTime(), (!internalMaster && !startSetTime)) );
            } else {
                InstanceManager.getList(ClockControl.class).forEach( cc ->
                    cc.initializeHardwareClock( mFactor, getTime(), (!internalMaster && !startSetTime)) );
            }
        } else if (!internalMaster) {
            if (startStopped) {
                hardwareTimeSource.initializeHardwareClock(0, getTime(), (!startSetTime));
            } else {
                hardwareTimeSource.initializeHardwareClock(hardwareFactor, getTime(), (!startSetTime));
            }
        }
        notInitialized = false;
    }

    @Override
    public boolean getIsInitialized() {
        return (!notInitialized);
    }

    @Override
    public void addMinuteChangeListener(PropertyChangeListener l) {
        addPropertyChangeListener(PROPERTY_CHANGE_MINUTES, l);
    }

    @Override
    public void removeMinuteChangeListener(PropertyChangeListener l) {
        removePropertyChangeListener(PROPERTY_CHANGE_MINUTES, l);
    }

    @Override
    public PropertyChangeListener[] getMinuteChangeListeners() {
        return getPropertyChangeListeners(PROPERTY_CHANGE_MINUTES);
    }

    // pass the current time provider's events on under the old Timebase names
    private void timeProviderChanged(PropertyChangeEvent evt) {
        String name = evt.getPropertyName();
        if (name == null) {
            return;
        }
        switch (name) {
            case TimeProvider.PROPERTY_CHANGE_MINUTES:
                minuteChanged();
                break;
            case TimeProvider.PROPERTY_CHANGE_RATE:
                // set on the time provider directly, so it is the user rate; our own setters fire themselves
                mFactor = getRate();
                hardwareFactor = mFactor;
                if (!isRateInRange(mFactor)) {
                    log.warn("Rate {} is outside {} - {}, not sent to the hardware", mFactor, MINIMUM_RATE, MAXIMUM_RATE);
                } else if (!notInitialized) {
                    // before startup, initializeHardwareClock() sends it
                    sendUserRateToHardware(mFactor);
                }
                fireRateIfChanged();
                break;
            case TimeProvider.PROPERTY_CHANGE_RUN:
                updateClockSensor();
                firePropertyChange(PROPERTY_CHANGE_RUN, evt.getOldValue(), evt.getNewValue());
                break;
            default:
                // the old Timebase has no seconds or datetime events
                break;
        }
    }

    // fire the minutes and time events the way SimpleTimebase does
    private void minuteChanged() {
        Date date = getTime();
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        int minutes = calendar.get(Calendar.MINUTE);
        updateMemory(date);
        firePropertyChange(PROPERTY_CHANGE_MINUTES, Double.valueOf(oldMinutes), Double.valueOf(minutes));
        firePropertyChange(PROPERTY_CHANGE_TIME, oldDate != null ? new Date(oldDate.getTime()) : null,
                new Date(date.getTime())); // to ensure not modified outside
        oldDate = date;
        oldMinutes = minutes;
    }

    private void updateMemory(Date date) {
        if (clockMemory == null) {
            return;
        }
        if (timeStorageFormat == null) {
            String pattern = java.util.ResourceBundle.getBundle("jmri.jmrit.simpleclock.SimpleClockBundle")
                .getString("TimeStorageFormat");
            try {
                timeStorageFormat = new java.text.SimpleDateFormat(pattern);
            } catch (IllegalArgumentException e) {
                log.info("Unable to parse date / time format: {}",pattern);
                log.info("For supported formats see https://docs.oracle.com/en/java/javase/11/docs/api/java.base/java/text/SimpleDateFormat.html");
                log.info("Dropping back to default time format (h:mm a) 4:56 PM, due to exception", e);
                timeStorageFormat = new java.text.SimpleDateFormat("h:mm a");
            }
        }
        clockMemory.setValue(timeStorageFormat.format(date));
    }

    // keep the clock running sensor in step with the clock
    private void updateClockSensor() {
        if (clockSensor == null) {
            return;
        }
        int state = getRun() ? Sensor.ACTIVE : Sensor.INACTIVE;
        if (clockSensor.getKnownState() != state) {
            try {
                clockSensor.setKnownState(state);
            } catch (JmriException e) {
                log.warn("Exception setting ISClockRunning sensor", e);
            }
        }
    }

    /**
     * Handle a change in the clock running sensor
     */
    private void clockSensorChanged(java.beans.PropertyChangeEvent e) {
        boolean run = clockSensor.getKnownState() == Sensor.ACTIVE;
        // simply return if the clock already matches the sensor
        if (run == getRun()) {
            return;
        }
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class)
                .getCurrentTimeProvider();
        if (!(tp instanceof StartStopTimeProvider) || !((StartStopTimeProvider)tp).canStartAndStop()) {
            // put the sensor back once this change is done, then tell whoever changed it
            jmri.util.ThreadingUtil.runOnGUIDelayed(this::updateClockSensor, 0);
            throw new IllegalStateException(Bundle.getMessage("ClockCantStartStop", tp != null ? tp.getDisplayName() : null));
        }
        setRun(run);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void dispose() {
        if ( clockSensor != null ) {
            clockSensor.removePropertyChangeListener(clockSensorListener);
        }
        timeProviderHandler.removePropertyChangeListener(timeProviderListener);
        super.dispose(); // remove standard property change listeners
    }


    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DefaultTimebase.class);

}
