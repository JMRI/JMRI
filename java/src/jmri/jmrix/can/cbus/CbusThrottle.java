package jmri.jmrix.can.cbus;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jmri.DccLocoAddress;
import jmri.LocoAddress;
import jmri.SpeedStepMode;
import jmri.ThrottleManager;
import jmri.jmrix.AbstractThrottle;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.TrafficController;

/**
 * An implementation of DccThrottle via AbstractThrottle with code specific to a
 * CBUS connection.
 * <p>
 * Speed in the Throttle interfaces and AbstractThrottle is a float, but in CBUS
 * is normally an int with values from 0 to 127.
 * <table>
 * <caption>CBUS 128 Speed Steps</caption>
 * <tr><td>setSpeedSetting</td><td>CBUS DSPD</td><td>Translated</td><td>Throttle</td></tr>
 * <tr><td>0</td><td> 0 </td><td> Speed 0 </td><td> 0 % </td></tr>
 * <tr><td>-1</td><td> 1 </td><td> E Stop </td><td> 0 % </td></tr>
 * <tr><td>0.007937</td><td> 2 </td><td> Speed 1 </td><td> 1/126 % </td></tr>
 * <tr><td>0.015873</td><td> 3 </td><td> Speed 2 </td><td> 2/126 % </td></tr>
 * <tr><td>0.984127</td><td> 125 </td><td> Speed 124 </td><td> 124/126 % </td></tr>
 * <tr><td>0.992063</td><td> 126 </td><td> Speed 125 </td><td> 125/126 % </td></tr>
 * <tr><td>1</td><td> 127 </td><td> Speed 126 </td><td> 100 % </td></tr>
 * </table>
 * 
 * <table>
 * <caption>CBUS 28 Speed Steps</caption>
 * <tr><td>CBUS DSPD</td><td>Translated</td><td>Throttle</td></tr>
 * <tr><td> 0 </td><td> Speed 0 Encoding 1 </td><td> 0 % </td></tr>
 * <tr><td> 1 </td><td> Speed 0 Encoding 2 </td><td> 0 % </td></tr>
 * <tr><td> 2 </td><td> E Stop Encoding 1 </td><td> 0 % </td></tr>
 * <tr><td> 3 </td><td> E Stop Encoding 2 </td><td> 0 % </td></tr>
 * <tr><td> 4 </td><td> Speed 1 </td><td> 1/28 % </td></tr>
 * <tr><td> 5 </td><td> Speed 2 </td><td> 2/28 % </td></tr>
 * <tr><td> 29 </td><td> Speed 26 </td><td> 26/28 % </td></tr>
 * <tr><td> 30 </td><td> Speed 27 </td><td> 27/28 % </td></tr>
 * <tr><td> 31 </td><td> Speed 28 </td><td> 100 % </td></tr>
 * </table>
 * 
 * <table>
 * <caption>CBUS 14 Speed Steps</caption>
 * <tr><td>CBUS DSPD</td><td>Translated</td><td>Throttle</td></tr>
 * <tr><td> 0 </td><td> Speed 0  </td><td> 0 % </td></tr>
 * <tr><td> 1 </td><td> E Stop </td><td> 0 % </td></tr>
 * <tr><td> 2 </td><td> Speed 1 </td><td> 1/14 % </td></tr>
 * <tr><td> 3 </td><td> Speed 2 </td><td> 2/14 % </td></tr>
 * <tr><td> 13 0x0D </td><td> Speed 12 </td><td> 12/14 % </td></tr>
 * <tr><td> 14 0x0E </td><td> Speed 13 </td><td> 13/14 % </td></tr>
 * <tr><td> 15 0x0F </td><td> Speed 14 </td><td> 100 % </td></tr>
 * </table>
 * 
 * @author Andrew Crosland Copyright (C) 2009
 */
public class CbusThrottle extends AbstractThrottle {

    private CbusCommandStation cs = null;
    private int _handle = -1;
    private DccLocoAddress dccAddress = null;
    private boolean _isStolen;
    private int _recoveryAttempts;
    private final TrafficController tc;

    // true after a lost connection, until the session is known to be still
    // this loco's: by then the command station may have given it to another
    private volatile boolean sessionInDoubt = false;

    // what was set while nothing could be sent
    private final Set<Integer> functionGroupsNotSent = ConcurrentHashMap.newKeySet();

    /**
     * Constructor
     *
     * @param memo System Connection
     * @param address The address this throttle relates to.
     * @param handle the Session ID for the Throttle
     */
    public CbusThrottle(CanSystemConnectionMemo memo, LocoAddress address, int handle) {
        super(memo, CbusConstants.MAX_FUNCTIONS);
        tc = memo.getTrafficController();
        log.debug("creating new CbusThrottle address {} handle {}",address,handle);
        if (!( address instanceof DccLocoAddress )  ){
            log.error("{} is not a DccLocoAddress",address);
            return;
        }
        cs = (CbusCommandStation) adapterMemo.get(jmri.CommandStation.class);
        _handle = handle;
        _isStolen = false;
        _recoveryAttempts = 0;

        // cache settings
        synchronized(this) {
            this.speedSetting = 0;
        }
        // Functions 0-28 default to false
        this.dccAddress = (DccLocoAddress) address;
        this.isForward = true;
        this.speedStepMode = SpeedStepMode.NMRA_DCC_128;

        // start periodically sending keep alives, to keep this attached
        log.debug("Start Throttle refresh");
        startRefresh();
    }

    /**
     * Set initial throttle values as taken from PLOC reply from hardware
     *
     * @param speed including direction flag
     * @param f0f4 Functions 0-4
     * @param f5f8 Functions 5-8
     * @param f9f12 Functions 9-12
     */
    protected void throttleInit(int speed, int f0f4, int f5f8, int f9f12) {
        log.debug("Setting throttle initial values");
        // the command station session state is now known, so the next
        // speed / direction set by JMRI must always be sent to the layout
        oldCbusSpeed = -2;
        updateSpeedSetting( speed & 0x7f );
        updateIsForward ( (speed & 0x80) == 0x80 );
        updateFunctionGroup(1,f0f4);
        updateFunctionGroup(2,f5f8);
        updateFunctionGroup(3,f9f12);
    }

    /**
     * setSpeedStepMode - set the speed step value.
     * <p>
     * Overridden to capture mode changes to be forwarded to the hardware.
     * New throttles default to 128 step mode.
     * CBUS Command stations also default to 128SS so this does not
     * need to be sent if unchanged.
     *
     * @param stepMode the current speed step mode - default should be 128
     *              speed step mode in most cases
     */
    @Override
    public void setSpeedStepMode(SpeedStepMode stepMode) {
        if (speedStepMode==stepMode){
            return;
        }
        super.setSpeedStepMode(stepMode);
        sendSpeedStepMode();
    }

    private void sendSpeedStepMode() {
        int mode;
        switch (speedStepMode) {
            case NMRA_DCC_28:
                mode = CbusConstants.CBUS_SS_28;
                break;
            case NMRA_DCC_14:
                mode = CbusConstants.CBUS_SS_14;
                break;
            default:
                mode = CbusConstants.CBUS_SS_128;
                break;
        }
        if (hasActiveSession()) {
            cs.setSpeedSteps(_handle, mode);
        } else {
            log.debug("no active session, speed step mode {} not sent to layout", speedStepMode);
        }
    }

    /**
     * Check if this Throttle currently holds a command station session which
     * can be sent to.
     * <p>
     * False when the Throttle has been disposed, or when the session has been
     * stolen and is awaiting recovery, in which case the handle is -1. Also
     * while the connection is lost, and then until the session is known to be
     * still there: {@link #resumeSession(int)} sends what was set meanwhile.
     * Local Throttle state is still updated in these cases, but nothing is
     * sent to the layout.
     * @return true if a valid session handle and command station are present.
     */
    private boolean hasActiveSession() {
        return hasSession() && !sessionInDoubt && !isConnectionLost();
    }

    private boolean hasSession() {
        return ( cs != null && _handle >= 0 && !_isStolen );
    }

    private boolean isConnectionLost() {
        return tc != null && tc.isConnectionLost();
    }

    /**
     * Ask the command station whether it still has this Throttle's session,
     * as the connection has been lost.
     * @return false if there is no session to ask about
     */
    boolean checkSession() {
        if (!hasSession()) {
            return false;
        }
        sessionInDoubt = true;
        cs.querySession(_handle);
        return true;
    }

    /**
     * Whether the session may no longer be this Throttle's, as the connection
     * has been lost.
     * @return true until the command station has answered
     */
    boolean isSessionInDoubt() {
        return sessionInDoubt;
    }

    void setSessionInDoubt(boolean inDoubt) {
        sessionInDoubt = inDoubt;
    }

    /**
     * The command station has this Throttle's session, after a lost
     * connection. A loco found moving gets JMRI's present speed and direction.
     * One found standing is left so, and JMRI shows it: it may have been
     * stopped by hand, or by the command station, for good reason.
     * @param reported speed and direction the command station has
     */
    void resumeSession(int reported) {
        synchronized (this) {
            int speed = reported & 0x7f;
            if (floatSpeed(speed) <= 0 && this.speedSetting > 0) {
                log.warn("Loco {} found standing once the connection was back, not started again", this);
                updateSpeedSetting(speed);
            }
        }
        resumeSession();
    }

    /**
     * Send the present state to the session, whatever was sent before.
     */
    void resumeSession() {
        sessionInDoubt = false;
        sendSpeedStepMode();
        sendToLayout();
        for (Integer group : functionGroupsNotSent) {
            functionGroupsNotSent.remove(group);
            sendFunctionGroup(group);
        }
    }

    /**
     * Convert a CBUS speed integer to a float speed value
     * @param lSpeed -1 to 127
     * @return float value -1 to 1
     */
    protected float floatSpeed(int lSpeed) {
        if (this.getSpeedStepMode()== SpeedStepMode.NMRA_DCC_28) {
            float toReturn = 0.f;
            switch (lSpeed) {
                case 0:
                case 1:
                    break;
                case 2:
                case 3:
                    toReturn =  -1.f;   // estop
                    break;
                default:
                    toReturn = ((lSpeed - 3) / (float) speedStepMode.numSteps );
            }
            return Math.min(toReturn, 1.0f); // return smallest value
        }

        switch (lSpeed) {
            case 0:
                return 0.f;
            case 1:
                return -1.f;   // estop
            default:
                return ((lSpeed - 1) / (float) speedStepMode.numSteps );
        }
    }

    /**
     * Send the CBUS message to set the state of functions F0, F1, F2, F3, F4.
     */
    @Override
    protected void sendFunctionGroup1() {
        sendFunctionGroup(1);
    }

    /**
     * Send the CBUS message to set the state of functions F5, F6, F7, F8.
     */
    @Override
    protected void sendFunctionGroup2() {
        sendFunctionGroup(2);
    }

    /**
     * Send the CBUS message to set the state of functions F9, F10, F11, F12.
     */
    @Override
    protected void sendFunctionGroup3() {
        sendFunctionGroup(3);
    }

    /**
     * Send the CBUS message to set the state of functions F13, F14, F15, F16,
     * F17, F18, F19, F20
     */
    @Override
    protected void sendFunctionGroup4() {
        sendFunctionGroup(4);
    }

    /**
     * Send the CBUS message to set the state of functions F21, F22, F23, F24,
     * F25, F26, F27, F28
     */
    @Override
    protected void sendFunctionGroup5() {
        sendFunctionGroup(5);
    }
    
    /**
     * Send the CBUS message to set the state of functions F29 - F36
     */
    @Override
    protected void sendFunctionGroup6() {
        sendFunctionGroup(6);
    }
    
    protected void sendFunctionGroup(int group) {
        if (!hasActiveSession()) {
            log.debug("no active session, function group {} not sent to layout", group);
            functionGroupsNotSent.add(group);
            return;
        }
        int totVal = 0;
        for ( int i=0; i<CbusConstants.MAX_FUNCTIONS; i++ ){
            if (FUNCTION_GROUPS[i]==group && getFunction(i)){
                totVal += CbusConstants.CBUS_FUNCTION_BITS[i];
            }
        }
        cs.setFunctions(group, _handle, totVal);
    }

    protected void updateFunctionGroup(int group, int fns) {
        for ( int i=0; i<CbusConstants.MAX_FUNCTIONS; i++ ){
            if (FUNCTION_GROUPS[i]==group){
                updateFunction( i, (fns & CbusConstants.CBUS_FUNCTION_BITS[i]) == CbusConstants.CBUS_FUNCTION_BITS[i] );
            }
        }
    }

    /**
     * Set the speed.
     * <p>
     * This intentionally skips the emergency stop value of 1.
     *
     * @param speed Number from 0 to 1; less than zero is emergency stop
     */
    @Override
    protected synchronized void sendSpeedSetting(float speed, boolean allowDuplicates, boolean allowDuplicatesOnStop) {
        log.debug("setSpeedSetting({})", speed);
        float oldSpeed = this.speedSetting;
        this.speedSetting = speed;
        if (speed < 0) {
            this.speedSetting = -1.f;
        }

        setDispatchActive(this.speedSetting > 0);

        if ( oldCbusSpeed != getCbusSpeedDirection() || allowDuplicates || ( speed==0 && allowDuplicatesOnStop ) ) {
            sendToLayout();
            firePropertyChange(SPEEDSETTING, oldSpeed, this.speedSetting);
            record(this.speedSetting); // float
        }
    }

    private synchronized int getCbusSpeedFromFloat(){
        switch (speedStepMode) {
            case NMRA_DCC_28:
                int ints = intSpeed( this.speedSetting, 29 ); 
                // speed 1 starts at cbus 4, not 2. 
                if (ints>1){
                    ints += 2;
                }
                return ints;
            case NMRA_DCC_14:
                return intSpeed( this.speedSetting, 15 );
            case NMRA_DCC_128:
            default:
                // cbus speeds 0x00 to 0x80 , excluding 0x01 for estop gives 127 possible values including 0.
                return intSpeed( this.speedSetting );
        }
    }
    
    private synchronized int getCbusSpeedDirection(){
        int speed = getCbusSpeedFromFloat();
        if (this.isForward) {
            speed |= 0x80;
        }
        return speed;
    }

    private int oldCbusSpeed = -2;

    // following a speed or direction change, sends to layout
    private void sendToLayout() {
        int newCbusSpeed;
        float sentSpeed;
        boolean sentForward;
        synchronized (this) {
            // the speed and direction this message carries, taken together
            newCbusSpeed = getCbusSpeedDirection();
            sentSpeed = this.speedSetting;
            sentForward = this.isForward;
        }
        if (!hasActiveSession()) {
            // disposed, or stolen and awaiting session recovery,
            // local state is updated but nothing is sent
            log.debug("no active session, speed/dir {} not sent to layout", newCbusSpeed);
            return;
        }
        oldCbusSpeed = newCbusSpeed;

        log.debug("Sending speed/dir for speed: {}",oldCbusSpeed);
        // reset keep-alive timeout, timer may have been removed by a concurrent dispose
        javax.swing.Timer timer = mRefreshTimer;
        if ( timer != null ) {
            timer.restart();
        }
        if (hasSpeedSentListeners()) {
            cs.setSpeedDir(_handle, oldCbusSpeed,
                (m, timeNanos) -> fireSpeedSent(sentSpeed, sentForward, timeNanos));
        } else {
            cs.setSpeedDir(_handle, oldCbusSpeed);
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Every CBUS connection records when it writes a message, so a CBUS
     * Throttle reports each speed and direction (DSPD) message when it has
     * been written. Keep-alive (DKEEP) messages are not reported.
     */
    @Override
    public boolean reportsSpeedSent() {
        return true;
    }

    /**
     * Update the throttles speed setting without sending to hardware. Used to
     * support CBUS sharing by taking speed received <b>from</b> the hardware in
     * an OPC_DSPD message.
     * <p>
     * No compensation required for a direction flag
     * @param speed integer speed value
     */
    protected synchronized void updateSpeedSetting(int speed) {
        
        log.debug("Updated speed/dir for speed:{}",speed);
        
        float oldSpeed = this.speedSetting;
        this.speedSetting = floatSpeed(speed);
        if (speed < 0) {
            this.speedSetting = -1.f;
        }

        setDispatchActive(this.speedSetting > 0);

        if (Math.abs(oldSpeed - this.speedSetting) > 0.0001) { // an increment FROM CBUS will always be > 0.00793
            firePropertyChange(SPEEDSETTING, oldSpeed, this.speedSetting);
            record(this.speedSetting); // float
        }
    }

    /**
     * Set the direction and reset speed.
     * Forwards to the layout
     * {@inheritDoc}
     */
    @Override
    public void setIsForward(boolean forward) {
        boolean old = this.isForward;
        this.isForward = forward;
        if (old != this.isForward) {
            sendToLayout();
            firePropertyChange(ISFORWARD, old, isForward);
        }
    }
    
    /**
     * Update the throttles direction without sending to hardware.Used to
     * support CBUS sharing by taking direction received <b>from</b> the
     * hardware in an OPC_DSPD message.
     * @param forward True if Forward, else False
     */
    protected void updateIsForward(boolean forward){
        super.setIsForward(forward);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String toString() {
        return getLocoAddress().toString();
    }

    /**
     * Return the handle for this throttle
     *
     * @return integer session handle
     */
    protected int getHandle() {
        return _handle;
    }
    
    /**
     * Set the handle for this throttle
     * <p>
     * This is normally done on Throttle Construction but certain
     * operations, eg. recovering from an external steal
     * may need to change this.
     * @param newHandle session handle
     */
    protected void setHandle(int newHandle){
        _handle = newHandle;
    }

    /**
     * Set Throttle Stolen Flag
     * <p>
     * This is false on Throttle Construction but certain
     * operations may need to change this, eg. an external steal.
     * <p>
     * Sends IsAvailable Property Change Notification
     * @param isStolen true if Throttle has been stolen, else false
     */
    protected void setStolen(boolean isStolen){
        if (isStolen != _isStolen){
            boolean wasStolen = _isStolen;
            _isStolen = isStolen; // update state before notifying listeners
            firePropertyChange("IsAvailable", !wasStolen, !isStolen); // PCL is opposite of local boolean
        }
        if (isStolen){ // stop keep-alive messages
            if ( mRefreshTimer != null ) {
                mRefreshTimer.stop();
            }
            mRefreshTimer = null;
        }
        else {
            startRefresh(); // resume keep-alive messages
        }
    }
    
    /**
     * Get Throttle Stolen Flag
     * <p>
     * This is false on Throttle Construction but certain
     * operations may need to change this, eg. an external steal.
     * @return true if Throttle has been stolen, else false
     */
    protected boolean isStolen(){
        return _isStolen;
    }

    /**
     * Get the number of external steal recovery attempts
     * @return Number of attempts since last reset
     */
    protected int getNumRecoverAttempts(){
        return _recoveryAttempts;
    }

    /**
     * Increase a count of external steal recovery attempts
     */
    protected void increaseNumRecoverAttempts(){
        _recoveryAttempts++;
    }
    
    /**
     * Reset count of recovery attempts
     */
    protected void resetNumRecoverAttempts(){
        _recoveryAttempts = 0;
    }

    /**
     * Release session from a command station
     * ie. throttle with clean full dispose called from releaseThrottle
     */
    protected void releaseFromCommandStation(){
        if ( hasSession() ) {
            if ( !hasActiveSession() && !(getSpeedSetting() > 0) ) {
                // the stop may not have been sent, and no one will send it later
                cs.setSpeedDir(_handle, getCbusSpeedDirection());
            }
            cs.releaseSession(_handle);
        } else {
            log.debug("no active session to release for {}", this);
        }
    }

    /**
     * Dispose when finished with this object. After this, further usage of this
     * Throttle object will result in a JmriException.
     */
    @Override
    public void throttleDispose() {
        log.debug("dispose");
        
        finishRecord();
        
        notifyThrottleDisconnect();
        
        // stop timeout
        if ( mRefreshTimer != null ) {
            mRefreshTimer.stop();
        }
        mRefreshTimer = null;
        cs = null;
        _handle = -1;
        
    }

    private javax.swing.Timer mRefreshTimer;

    // CBUS command stations expect DSPD per sesison every 4s
    protected final void startRefresh() {
        mRefreshTimer = new javax.swing.Timer(4000, (java.awt.event.ActionEvent e) -> keepAlive());
        mRefreshTimer.setRepeats(true);     // refresh until stopped by dispose
        mRefreshTimer.start();
    }

    /**
     * Internal routine to resend the speed on a timeout
     */
    private synchronized void keepAlive() {
        // cs is null and handle -1 if terminated, handle -1 if stolen
        if (!hasActiveSession()) {
            return;
        }
        cs.sendKeepAlive(_handle);

        // reset timeout, refresh until stopped by dispose
        // timer may have been removed by a concurrent dispose or steal
        javax.swing.Timer timer = mRefreshTimer;
        if ( timer != null ) {
            timer.restart();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public LocoAddress getLocoAddress() {
        return dccAddress;
    }
    
    /**
     * Adds extra check for num of this JMRI throttle users before notifying
     * and makes sure these always get sent as a pair
     * the abstracts only send to ThrottleListeners if value has been changed
     * @param newval set true if dispatch can be enabled, else false
     */
    protected void setDispatchActive( boolean newval){
        
        // feature disabled if command station not listed in CBUS node table,
        // could be CANCMD v3 or in test
        if ( cs == null ) {
            return;
        }
        if ( cs.getMasterCommandStation() == null ) {
            return;
        }
        
        if ( newval ) {
            int numThrottles = adapterMemo.get(ThrottleManager.class).getThrottleUsageCount(dccAddress);
            log.debug("numThrottles {}",numThrottles);
            if ( numThrottles < 2 ){
                notifyThrottleReleaseEnabled(false);
                notifyThrottleDispatchEnabled(true);
                return;
            }
        }
        notifyThrottleReleaseEnabled(true);
        notifyThrottleDispatchEnabled(false);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CbusThrottle.class);

}
