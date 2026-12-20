package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;

import jmri.*;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.profile.ProfileManager;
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

    private final SystemConnectionMemo memo;

    /**
     * InstanceManager.getDefault(jmri.Timebase.class) variables and options
     */
    private double mFactor = 1.0; // this is the rate factor for the JMRI fast clock
    private double hardwareFactor = 1.0; // this is the rate factor for the hardware clock
    //  The above is necessary to support hardware clock Time Sources that fiddle with mFactor to
    //      synchronize, instead of sending over a new time to synchronize.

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
    private boolean notInitialized = true; // true before initialization received from start up
    private boolean clockWindowOpened = false; // true after the start up clock window opened

    private java.text.SimpleDateFormat timeStorageFormat = null;

    private final PropertyChangeListener timeProviderListener = this::timeProviderChanged;
    // one object, so dispose() removes the same listener it added
    private final PropertyChangeListener clockSensorListener = this::clockSensorChanged;
    private final CurrentTimeProviderHandler timeProviderHandler;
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

        timeProviderHandler = InstanceManager.getDefault(TimeProviderManager.class).getCurrentTimeProviderHandler();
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

    /**
     * {@inheritDoc}
     */
    @Override
    @InvokeOnGuiThread
    public void setTime(Date d) {
        setTimeOnClock(d);
        if (synchronizeWithHardware && InstanceManager.getDefault(ClockControl.class) != hardwareTimeSource) {
            // send new time to all hardware clocks, except the hardware time source if there is one
            InstanceManager.getDefault(ClockControl.class).setTime(d);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @InvokeOnGuiThread
    public void userSetTime(Date d) {
        // this call only results from user changing fast clock time in Setup Fast Clock
        setTimeOnClock(d);
        if (synchronizeWithHardware) {
            // send new time to all hardware clocks, including the hardware time source if there is one
            InstanceManager.getDefault(ClockControl.class).setTime(d);
        } else if (!internalMaster && (hardwareTimeSource != null)) {
            // if not synchronizing, send to the hardware time source if there is one
            hardwareTimeSource.setTime(d);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @InvokeOnGuiThread
    public void setRun(boolean run) {
        boolean wasRunning = getRun();
        super.setRun(run);
        boolean isRunning = getRun();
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
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class)
                .getCurrentTimeProvider();
        Rate rate = tp.getRate();
        if (rate != null && !rate.isRateInRange(factor)) {
            log.error("rate of {} is out of reasonable range {} - {}", factor, rate.getMinimumRate(), rate.getMaximumRate());
            throw new TimebaseRateException(Bundle.getMessage("IncorrectRate", factor, rate.getMinimumRate(), rate.getMaximumRate()));
        }
        if (!(rate instanceof RateSetter) || !((RateSetter)rate).canSetRate()) {
            throw new TimebaseRateException(Bundle.getMessage("ClockCantSetRate", tp.getDisplayName()));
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
        if (getPreferences().isUse12HourDisplay() != display) {
            getPreferences().setUse12HourDisplay(display);
            savePreferences();
            if (update) {
                // Note if there are multiple hardware clocks, this should be a loop over all hardware clocks
                InstanceManager.getDefault(ClockControl.class).initializeHardwareClock(
                userGetRate(), getTime(), false);
            }
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean use12HourDisplay() {
        return getPreferences().isUse12HourDisplay();
    }

    @Override
    @InvokeOnGuiThread
    public void setClockInitialRunState(ClockInitialRunState state) {
        if (getClockInitialRunState() != state) {
            InternalTimeProvider timeProvider = getInternalTimeProvider();
            timeProvider.setSetStartRun(state != ClockInitialRunState.DO_NOTHING);
            timeProvider.setStartRun(state != ClockInitialRunState.DO_STOP);
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public ClockInitialRunState getClockInitialRunState() {
        InternalTimeProvider timeProvider = getInternalTimeProvider();
        if (!timeProvider.isSetStartRun()) {
            return ClockInitialRunState.DO_NOTHING;
        }
        return timeProvider.getStartRun() ? ClockInitialRunState.DO_START : ClockInitialRunState.DO_STOP;
    }

    @Override
    @InvokeOnGuiThread
    public void setShowStopButton(boolean displayed) {
        if (getPreferences().isShowStopButton() != displayed) {
            getPreferences().setShowStopButton(displayed);
            savePreferences();
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getShowStopButton() {
        return getPreferences().isShowStopButton();
    }

    @Override
    @InvokeOnGuiThread
    public void setStartSetTime(boolean set, Date time) {
        InternalTimeProvider timeProvider = getInternalTimeProvider();
        ZonedDateTime startTime = ZonedDateTime.ofInstant(time.toInstant(), ZoneId.systemDefault());
        if (timeProvider.isSetStartTime() != set || !timeProvider.getStartTime().toInstant().equals(startTime.toInstant())) {
            timeProvider.setSetStartTime(set);
            timeProvider.setStartTime(startTime);
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getStartSetTime() {
        return getInternalTimeProvider().isSetStartTime();
    }

    @Override
    @InvokeOnGuiThread
    public void setStartRate(double factor) {
        InternalTimeProvider timeProvider = getInternalTimeProvider();
        if (Math.abs(timeProvider.getStartRate() - factor) > 0.0001) { //avoid possible float precision errors
            timeProvider.setStartRate(factor);
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public double getStartRate() {
        return getInternalTimeProvider().getStartRate();
    }

    @Override
    @InvokeOnGuiThread
    public void setSetRateAtStart(boolean set) {
        InternalTimeProvider timeProvider = getInternalTimeProvider();
        if (timeProvider.isSetStartRate() != set) {
            timeProvider.setSetStartRate(set);
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public boolean getSetRateAtStart() {
        return getInternalTimeProvider().isSetStartRate();
    }

    @Override
    public Date getStartTime() {
        return Date.from(getInternalTimeProvider().getStartTime().toInstant());
    }

    // the Setup Fast Clock start options belong to the internal time provider
    private InternalTimeProvider getInternalTimeProvider() {
        TimeProviderManager manager = InstanceManager.getDefault(TimeProviderManager.class);
        String name = memo.getSystemPrefix() + manager.typeLetter() + InternalTimeProvider.DEFAULT_NAME;
        TimeProvider timeProvider = manager.getBySystemName(name);
        if (!(timeProvider instanceof InternalTimeProvider)) {
            throw new IllegalStateException("The internal time provider " + name + " does not exist");
        }
        return (InternalTimeProvider) timeProvider;
    }

    @Override
    @InvokeOnGuiThread
    public void setStartClockOption(int option) {
        if (getPreferences().getStartClockOption() != option) {
            getPreferences().setStartClockOption(option);
            savePreferences();
            firePropertyChange("config", 0, 1); // inform listeners that the clock config has changed
        }
    }

    @Override
    public int getStartClockOption() {
        return getPreferences().getStartClockOption();
    }

    // not a field: the object can be replaced when the profile is read
    private TimePreferences getPreferences() {
        return InstanceManager.getDefault(TimePreferences.class);
    }

    private void savePreferences() {
        getPreferences().savePreferences(ProfileManager.getDefault().getActiveProfile());
    }

    /**
     * {@inheritDoc}
     * <p>
     * Each panel file load calls this method. The window is a preference, so
     * it opens only one time.
     */
    @Override
    @InvokeOnGuiThread
    public void initializeClock() {
        if (!clockWindowOpened && getStartClockOption() != NONE) {
            clockWindowOpened = true;
            openClockWindow(getStartClockOption());
        }
    }

    // package-private so tests can count the windows without a display
    @InvokeOnGuiThread
    void openClockWindow(int option) {
        switch (option) {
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
                log.debug("initializeClock() called with invalid startClockOption: {}", option);
        }
    }

    @Override
    @InvokeOnGuiThread
    public void initializeHardwareClock() {
        // a restored running state replaces the start option
        boolean startStopped = InstanceManager.getDefault(TimeProviderStateKeeper.class).isRestored()
                ? !getRun() : (getClockInitialRunState() == ClockInitialRunState.DO_STOP);
        boolean startSetTime = getStartSetTime();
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
                Rate rate = timeProviderHandler.getCurrentTimeProvider().getRate();
                if (!rate.isRateInRange(mFactor)) {
                    log.warn("Rate {} is outside {} - {}, not sent to the hardware", mFactor, rate.getMinimumRate(), rate.getMaximumRate());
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
        try {
            setRun(run);
        } catch (IllegalStateException ex) {
            // warn, not throw: a throw here stops the sensor's other listeners from hearing the change
            log.warn("Clock running sensor ignored since the clock {} cannot start or stop",
                    timeProviderHandler.getCurrentTimeProvider().getClass().getName(), ex);
            // put the sensor back once this change is done
            jmri.util.ThreadingUtil.runOnGUIDelayed(this::updateClockSensor, 0);
        }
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
