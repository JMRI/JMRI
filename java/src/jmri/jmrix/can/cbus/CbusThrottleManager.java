package jmri.jmrix.can.cbus;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.awt.GraphicsEnvironment;

import jmri.*;
import jmri.jmrit.throttle.preferences.ThrottlesPreferences;
import jmri.jmrix.AbstractThrottleManager;
import jmri.jmrix.can.*;
import jmri.util.TimerUtil;
import jmri.util.ThreadingUtil;
import jmri.util.swing.JmriJOptionPane;

import static jmri.ThrottleListener.DecisionType;

/**
 * CBUS implementation of a ThrottleManager.
 *
 * @author Bob Jacobsen Copyright (C) 2001
 * @author Andrew Crosland Copyright (C) 2009
 * @author Steve Young Copyright (C) 2019
 * @author Andrew Crosland Copyright (C) 2021
 */
public class CbusThrottleManager extends AbstractThrottleManager implements CanListener, Disposable {

    protected int THROTTLE_TIMEOUT = 5000;
    private static final int SESSION_ANSWER_MS = 1000; // the command station answers within a few ms
    private boolean canErrorDialogVisible;
    private boolean invalidErrorDialogVisible;
    private boolean _singleThrottleInUse = false; // For single throttle support

    private final ConcurrentHashMap<Integer, CbusThrottle> softThrottles = new ConcurrentHashMap<>(CbusConstants.CBUS_MAX_SLOTS);

    /**
     * A session request sent to the command station and not yet answered.
     * Requests for different loco addresses can be outstanding at the same
     * time, each with its own timeout.
     */
    private static final class PendingRequest {
        private final DccLocoAddress address;
        private final boolean secondLevel; // a share or steal request (GLOC), not the first RLOC
        private final boolean recovery; // regaining a session for a stolen Throttle
        private TimerTask timer;

        private PendingRequest(DccLocoAddress address, boolean secondLevel, boolean recovery) {
            this.address = address;
            this.secondLevel = secondLevel;
            this.recovery = recovery;
        }
    }

    /**
     * Outstanding session requests, by loco address. Requests are made from the
     * calling thread and answered on the layout thread (Swing thread), so the
     * map is concurrent; each entry's timer is started before the entry is put
     * in the map, and a request is finished only by removing that same entry.
     */
    private final ConcurrentHashMap<DccLocoAddress, PendingRequest> pendingRequests = new ConcurrentHashMap<>();

    public CbusThrottleManager(CanSystemConnectionMemo memo) {
        super(memo);
        this.memo = memo;
        tc = memo.getTrafficController();
        addTc(tc);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void dispose() {
        removeTc(tc);
        for (PendingRequest p : pendingRequests.values()) {
            finishRequest(p);
        }
    }

    private int connectionsRestored = 0;
    private int keyWithoutSession = -1; // the next key for a Throttle whose session has gone

    /**
     * {@inheritDoc}
     * <p>
     * The command station went on without JMRI, so each Throttle's session is
     * asked about before anything is sent to it. Those JMRI has stopped are
     * first.
     */
    @Override
    public void connectionRestored() {
        List<CbusThrottle> asked = new ArrayList<>(softThrottles.values());
        asked.sort(Comparator.comparing(t -> t.getSpeedSetting() > 0));
        asked.removeIf(t -> !t.checkSession());
        int restored = ++connectionsRestored;
        ThreadingUtil.runOnLayoutDelayed(() -> {
            if (restored != connectionsRestored || tc.isConnectionLost()) {
                return; // lost again meanwhile
            }
            for (CbusThrottle t : asked) {
                if (t.isSessionInDoubt() && !t.isStolen()) {
                    log.warn("No answer about the session of loco {}, taken as still there", t);
                    t.resumeSession();
                }
            }
        }, SESSION_ANSWER_MS);
    }

    /**
     * The command station has told which loco a session is for.
     */
    private void sessionReported(int session, DccLocoAddress address, int speedDir) {
        for (CbusThrottle t : new ArrayList<>(softThrottles.values())) {
            if (t.isSessionInDoubt() && t.getHandle() == session) {
                if (address.equals(t.getLocoAddress())) {
                    t.resumeSession(speedDir);
                } else {
                    regainSession(t);
                }
            }
        }
    }

    /**
     * Ask for a new session, for a Throttle whose session ended while the
     * connection was lost. No other cab need have the loco, so this is a
     * normal request, not one to steal or share.
     */
    private void regainSession(CbusThrottle throttle) {
        log.info("Session {} of loco {} ended while the connection was lost, requesting another",
            throttle.getHandle(), throttle);
        // its old session number may be given to another of these Throttles first
        removeSoftThrottle(throttle);
        softThrottles.put(keyWithoutSession--, throttle);
        throttle.setStolen(true);
        throttle.setHandle(-1);
        _singleThrottleInUse = false;
        requestThrottleSetup(throttle.getLocoAddress(), DecisionType.STEAL_OR_SHARE, true);
    }

    private final TrafficController tc;
    private final CanSystemConnectionMemo memo;

    /**
     * CBUS allows Throttle sharing, both internally within JMRI and externally by command stations
     * <p>
     * {@inheritDoc}
     */
    @Override
    protected boolean singleUse() {
        return false;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void requestThrottleSetup(LocoAddress address, boolean control) {
        requestThrottleSetup(address, DecisionType.STEAL_OR_SHARE, false);
    }

    /**
     * Send a session request to the command station and wait for its answer.
     * <p>
     * Called both for normal throttle creation and for recovery of a stolen
     * Throttle; isRecovery decides what a timeout does. A request for a loco
     * address replaces any earlier request for the same address that is still
     * waiting, and leaves requests for other addresses waiting.
     */
    private void requestThrottleSetup(LocoAddress address, DecisionType decision, boolean isRecovery) {
        if ( !( address instanceof DccLocoAddress)) {
            log.error("{} is not a DccLocoAddress",address);
            return;
        }

        if (memo.hasMultipleThrottles() || !_singleThrottleInUse) {
            DccLocoAddress dccAddr = (DccLocoAddress) address;
            int intAddr = dccAddr.getNumber();

            // The CBUS protocol requires that we request a session from the command
            // station. Throttle object will be notified by Command Station
            log.debug("Requesting {} session for loco {}",decision,dccAddr);
            if (dccAddr.isLongAddress()) {
                intAddr |= 0xC000;
            }
            CanMessage msg;
            boolean secondLevel;

            switch (decision) {
                case STEAL_OR_SHARE:
                    // 1st line request
                    // Request a session for this throttle normally
                    secondLevel = false;
                    msg = new CanMessage(3, tc.getCanid());
                    msg.setOpCode(CbusConstants.CBUS_RLOC);
                    msg.setElement(1, intAddr / 256);
                    msg.setElement(2, intAddr & 0xff);
                    break;
                case STEAL:
                    // 2nd line request
                    // Request a Steal session
                    secondLevel = true;
                    msg = new CanMessage(4, tc.getCanid());
                    msg.setOpCode(CbusConstants.CBUS_GLOC);
                    msg.setElement(1, intAddr / 256);
                    msg.setElement(2, intAddr & 0xff);
                    msg.setElement(3, 0x01); // bit 0 flag set
                    break;
                case SHARE:
                    // 2nd line request
                    // Request a Share session
                    secondLevel = true;
                    msg = new CanMessage(4, tc.getCanid());
                    msg.setOpCode(CbusConstants.CBUS_GLOC);
                    msg.setElement(1, intAddr / 256);
                    msg.setElement(2, intAddr & 0xff);
                    msg.setElement(3, 0x02); // bit 1 flag set
                    break;
                default:
                    log.error("decision type {} unknown to CbusThrottleManager",decision);
                    return;
            }

            // wait for the answer, then send the request to layout
            startRequest(new PendingRequest(dccAddr, secondLevel, isRecovery));
            tc.sendCanMessage(msg, this);
        } else {
            failedThrottleRequest(address, "Only one Throttle can be in use at anyone time with this connection.");
            log.warn("Single CBUS Throttle already in use");
        }
    }

    /**
     * stopAll()
     *
     * <p>
     * Called when track stopped message received. Sets all JMRI managed
     * throttles to speed zero
     */
    private void stopAll() {
        // Get set of handles for JMRI managed throttles and
        // iterate over them setting the speed of each throttle to 0
        // log.info("stopAll() setting all speeds to emergency stop");
        for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
            CbusThrottle throttle = entry.getValue();
            throttle.setSpeedSetting(-1.0f);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void message(CanMessage m) {
        if ( m.extendedOrRtr() ) {
            return;
        }
        int opc = m.getElement(0);
        int handle;
        switch (opc) {
            case CbusConstants.CBUS_ESTOP:
            case CbusConstants.CBUS_RESTP:
                stopAll();
                break;
            case CbusConstants.CBUS_KLOC: // Kill loco
                log.debug("Kill loco message");
                // Find a throttle corresponding to the handle
                handle = m.getElement(1);
                for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                    CbusThrottle throttle = entry.getValue();
                    if (throttle.getHandle() == handle) {
                        // stop Throttle from sending keep-alives
                        throttle.throttleDispose();
                        // remove from abstract list
                        forceDisposeThrottle(throttle.getLocoAddress());
                        // Remove the Throttle from the managed list.
                        // throttleDispose() has just set the Throttle handle to -1,
                        // so the map key must be used, not throttle.getHandle()
                        softThrottles.remove(entry.getKey());
                    }
                }
                _singleThrottleInUse = false;
                break;
            case CbusConstants.CBUS_DSPD:
                // only if emergency stop
                if ((m.getElement(2) & 0x7f) == 1) {
                    // Find a throttle corresponding to the handle
                    handle = m.getElement(1);
                    for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                        CbusThrottle throttle = entry.getValue();
                        if (throttle.getHandle() == handle) {
                            // Set the throttle session to match the DSPD packet
                            throttle.updateSpeedSetting(m.getElement(2) & 0x7f);
                            throttle.updateIsForward((m.getElement(2) & 0x80) == 0x80);
                        }
                    }
                }
                break;
            default:
                break;
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void reply(CanReply m) {
        if ( m.extendedOrRtr() ) {
            return;
        }
        int opc = m.getElement(0);
        int handle = m.getElement(1);

        switch (opc) {
            case CbusConstants.CBUS_PLOC:
                int rcvdIntAddr = (m.getElement(2) & 0x3f) * 256 + m.getElement(3);
                boolean rcvdIsLong = (m.getElement(2) & 0xc0) != 0;
                DccLocoAddress rcvdDccAddr = new DccLocoAddress(rcvdIntAddr, rcvdIsLong);
                log.debug("Throttle manager received PLOC with session {} for address {}",m.getElement(1),rcvdIntAddr);
                sessionReported(handle, rcvdDccAddr, m.getElement(4));
                if (takeRequest(rcvdDccAddr) != null) {
                    log.debug("PLOC was expected");
                    // We're expecting an engine report and it matches our address
                    handle = m.getElement(1);
                    if (!memo.hasMultipleThrottles()) {
                        _singleThrottleInUse = true;
                    }

                    // check if the PLOC has come from a throttle session cancel notification,
                    // only a stolen throttle for the SAME loco address can be re-bound to this session
                    for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                        CbusThrottle throttle = entry.getValue();
                        if (throttle.isStolen() && rcvdDccAddr.equals(throttle.getLocoAddress())) {
                            log.debug("setting handle from {} to {}",throttle.getHandle(),handle);
                            // re-key the throttle under its new session handle
                            softThrottles.remove(entry.getKey());
                            throttle.setHandle(handle);
                            softThrottles.put(handle, throttle);
                            // uses timeout to help prevent steal loops
                           // jmri.util.ThreadingUtil.runOnLayoutDelayed( () -> {
                                throttle.setStolen(false); // sends the reactivation PCL
                           // },500 );
                            if (throttle.isSessionInDoubt()) {
                                throttle.resumeSession(m.getElement(4));
                                return;
                            }
                            throttle.throttleInit(m.getElement(4), m.getElement(5), m.getElement(6), m.getElement(7));
                            return;
                        }
                    }

                    // Initialise new throttle from PLOC data to allow taking over moving trains
                    CbusThrottle throttle = new CbusThrottle((CanSystemConnectionMemo) adapterMemo, rcvdDccAddr, handle);
                    notifyThrottleKnown(throttle, rcvdDccAddr);
                    throttle.throttleInit(m.getElement(4), m.getElement(5), m.getElement(6), m.getElement(7));
                    softThrottles.put(handle, throttle);
                }
                break;
            case CbusConstants.CBUS_ERR:
                handleErr(m);
                break;
            case CbusConstants.CBUS_DSPD:
                // Find a throttle corresponding to the handle
                for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                    CbusThrottle throttle = entry.getValue();
                    if (throttle.getHandle() == handle) {
                        // Set the throttle session to match the DSPD packet received
                        throttle.updateSpeedSetting(m.getElement(2) & 0x7f);
                        throttle.updateIsForward((m.getElement(2) & 0x80) == 0x80);
                        // if something external to JMRI is sharing a session
                        // dispatch is invalid
                        throttle.setDispatchActive(false);
                    }
                }
                break;

            case CbusConstants.CBUS_DFUN:
                // Find a throttle corresponding to the handle
                for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                    CbusThrottle throttle = entry.getValue();
                    if (throttle.getHandle() == handle) {
                        // if something external to JMRI is sharing a session
                        // dispatch is invalid
                        throttle.setDispatchActive(false);
                        throttle.updateFunctionGroup(m.getElement(2),m.getElement(3));
                    }
                }
                break;

            case CbusConstants.CBUS_DFNON:
            case CbusConstants.CBUS_DFNOF:
                // Find a throttle corresponding to the handle
                for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                    CbusThrottle throttle = entry.getValue();
                    if (throttle.getHandle() == handle) {
                        // dispatch is invalid if something external to JMRI is sharing a session
                        throttle.setDispatchActive(false);
                        throttle.updateFunction(m.getElement(2), (opc == CbusConstants.CBUS_DFNON));
                    }
                }
                break;

            case CbusConstants.CBUS_ESTOP:
            case CbusConstants.CBUS_RESTP:
                stopAll();
                break;
            case CbusConstants.CBUS_DKEEP:
                for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                    CbusThrottle throttle = entry.getValue();
                    if (throttle.getHandle() == handle) {
                        // if something external to JMRI is sharing a session
                        // dispatch is invalid
                        throttle.setDispatchActive(false);
                    }
                }
                break;
            default:
                break;
        }
    }

    @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value="SLF4J_SIGN_ONLY_FORMAT",
                                                        justification="I18N of log message")
    private void handleErr(CanReply m) {
        int handle = m.getElement(1);
        int rcvdIntAddr = (m.getElement(1) & 0x3f) * 256 + m.getElement(2);
        boolean rcvdIsLong = (m.getElement(1) & 0xc0) != 0;
        // DccLocoAddress rcvdDccAddr = new DccLocoAddress(rcvdIntAddr, rcvdIsLong);
        int errCode = m.getElement(3);

        DccLocoAddress rcvdDccAddr = new DccLocoAddress(rcvdIntAddr, rcvdIsLong);

        switch (errCode) {
            case CbusConstants.ERR_LOCO_STACK_FULL:
            case CbusConstants.ERR_LOCO_ADDRESS_TAKEN:

                String errStr;
                if ( errCode == CbusConstants.ERR_LOCO_STACK_FULL ){
                    errStr = Bundle.getMessage("ERR_LOCO_STACK_FULL") + " " + rcvdIntAddr;
                } else {
                    errStr = Bundle.getMessage("ERR_LOCO_ADDRESS_TAKEN", rcvdIntAddr);
                }

                PendingRequest request = takeRequest(rcvdDccAddr);
                if (request != null) { // We were expecting an engine report and it matches our address
                    log.debug("Failed throttle request due to ERR");

                    if ( request.recovery && !request.secondLevel ) {
                        // another cab has the loco now: as for any other session lost to one
                        for (CbusThrottle throttle : new ArrayList<>(softThrottles.values())) {
                            if (throttle.isStolen() && rcvdDccAddr.equals(throttle.getLocoAddress())) {
                                attemptRecoverThrottle(throttle);
                            }
                        }
                        return;
                    }

                    // if this is the result of a share or steal request,
                    // we need to stop here and inform the ThrottleListener
                    if ( request.secondLevel ){
                        failedThrottleRequest(rcvdDccAddr, errStr);
                        return;
                    }

                    // so this is the message from the 1st normal request
                    // now we check the command station,
                    // and notify the ThrottleListener ()

                    boolean steal = false;
                    boolean share = false;

                    CbusCommandStation cs = (CbusCommandStation) memo.get(CommandStation.class);

                    if ( cs != null ) {
                        log.debug("cs says can steal {}, can share {}", cs.isStealAvailable(), cs.isShareAvailable() );
                        steal = cs.isStealAvailable();
                        share = cs.isShareAvailable();
                    }

                    if ( !steal && !share ){
                        failedThrottleRequest(rcvdDccAddr, errStr);
                    }
                    else if ( steal && share ){
                        notifyDecisionRequest(rcvdDccAddr, DecisionType.STEAL_OR_SHARE);
                    }
                    else if ( steal ){
                        notifyDecisionRequest(rcvdDccAddr, DecisionType.STEAL);
                    }
                    else { // must be share
                        notifyDecisionRequest(rcvdDccAddr, DecisionType.SHARE);
                    }
                } else {
                    log.debug("ERR address not matched");
                }
                break;

            case CbusConstants.ERR_SESSION_NOT_PRESENT:
                // most likely called via a command station being reset or
                // coming back online
                log.warn("{}",Bundle.getMessage("ERR_SESSION_NOT_PRESENT",handle));

                if (takeRequest(rcvdDccAddr) != null) {
                    // We were expecting an engine report and it matches our address
                    failedThrottleRequest(rcvdDccAddr, Bundle.getMessage("CBUS_ERROR")
                        + Bundle.getMessage("ERR_SESSION_NOT_PRESENT",handle));
                    log.warn("Session not present when expecting a session number");
                }

                // check if it's a JMRI throttle session,
                // Inform the throttle associated with this session handle, if any
                for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                    CbusThrottle throttle = entry.getValue();
                    if (throttle.getHandle() == handle && throttle.isSessionInDoubt()) {
                        regainSession(throttle);
                        break;
                    }
                    if (throttle.getHandle() == handle) {
                        log.warn("Cancelling JMRI Throttle Session {} for loco {}",
                            handle,
                            throttle.getLocoAddress().toString()
                        );
                        attemptRecoverThrottle(throttle);
                        break;
                    }
                }
                break;
            case CbusConstants.ERR_CONSIST_EMPTY:
                log.warn("{} {}",Bundle.getMessage("ERR_CONSIST_EMPTY"), handle);
                break;
            case CbusConstants.ERR_LOCO_NOT_FOUND:
                log.warn("{} {}", Bundle.getMessage("ERR_LOCO_NOT_FOUND"), handle);
                break;
            case CbusConstants.ERR_CAN_BUS_ERROR:
                log.error("{}",Bundle.getMessage("ERR_CAN_BUS_ERROR"));
                if (!GraphicsEnvironment.isHeadless() && !canErrorDialogVisible ) {
                    canErrorDialogVisible = true;
                    ThreadingUtil.runOnGUI(() ->
                        JmriJOptionPane.showMessageDialogNonModal(null, // parent
                            Bundle.getMessage("ERR_CAN_BUS_ERROR"), // message
                            Bundle.getMessage("CBUS_ERROR"), // title
                            JmriJOptionPane.ERROR_MESSAGE, // message type
                            () -> canErrorDialogVisible = false )); // callback
                }
                return;
            case CbusConstants.ERR_INVALID_REQUEST:
                log.error("{}", Bundle.getMessage("ERR_INVALID_REQUEST"));
                if (!GraphicsEnvironment.isHeadless() && !invalidErrorDialogVisible){
                    invalidErrorDialogVisible = true;
                    ThreadingUtil.runOnGUI(() ->
                        JmriJOptionPane.showMessageDialogNonModal(null, // parent
                            Bundle.getMessage("ERR_INVALID_REQUEST"), // message
                            Bundle.getMessage("CBUS_ERROR"), // title
                            JmriJOptionPane.ERROR_MESSAGE, // message type
                            () -> invalidErrorDialogVisible = false )); // callback
                }
                return;
            case CbusConstants.ERR_SESSION_CANCELLED:
                // There will be a session cancelled error for the other throttle(s)
                // when you are stealing, but as you don't yet have a session id, it
                // won't match so you will ignore it, then a PLOC will come with that
                // session id and your requested loco number which is giving it to you.

                log.debug("{}", Bundle.getMessage("ERR_SESSION_CANCELLED",handle));

                // Inform the throttle associated with this session handle, if any
                for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                    CbusThrottle throttle = entry.getValue();
                    if (throttle.getHandle() == handle) {
                        if (throttle.isStolen()){ // already actioned
                            log.debug("external steal already actioned, returning");
                            return;
                        }
                        log.warn("External Steal / Cancel for loco {} Session {} ",throttle.getLocoAddress(), handle );
                        attemptRecoverThrottle(throttle);
                        break;
                    }
                }
                break;
            default:
                log.error("{} error code: {}", Bundle.getMessage("ERR_UNKNOWN"), errCode);
                break;
        }
    }

    /**
     * Attempts Throttle Recovery when a session has been lost
     */
    private void attemptRecoverThrottle(CbusThrottle throttle){

        log.debug("start of recovery, current throttle stolen {} session {} num recovr attempts {} hashmap size {}",
            throttle.isStolen(), throttle.getHandle(), throttle.getNumRecoverAttempts(),
            softThrottles.size() );

        throttle.setSessionInDoubt(false);
        throttle.increaseNumRecoverAttempts();

        if (throttle.getNumRecoverAttempts() > 10) { // catch runaways
            throttle.throttleDispose(); // stop throttle keep-alive messages, send PCL ThrottleConnected false
            showSessionCancelDialogue(throttle.getLocoAddress());
            removeSoftThrottle(throttle); // remove from local list
            forceDisposeThrottle( throttle.getLocoAddress() ); // remove from JMRI share list
            return; // throttle disposed, do not request a further steal / share
        }

        throttle.setStolen(true);
        throttle.setHandle(-1);

        boolean steal = false;
        boolean share = false;

        CbusCommandStation cs = (CbusCommandStation) memo.get(CommandStation.class);
        if ( cs != null ) {
            log.debug("cs says can steal {}, can share {}", cs.isStealAvailable(), cs.isShareAvailable() );
            steal = cs.isStealAvailable();
            share = cs.isShareAvailable();
        }

        if (share && InstanceManager.getDefault(ThrottlesPreferences.class).isSilentShare()){
            // share is available on command station AND silent share preference checked
            log.info("Requesting Silent Share loco {} to regain a session",throttle.getLocoAddress());
            ThreadingUtil.runOnLayoutDelayed( () ->
                requestThrottleSetup(throttle.getLocoAddress(), DecisionType.SHARE, true), 1000);
        }
        else if (steal && InstanceManager.getDefault(ThrottlesPreferences.class).isSilentSteal()) {
            // steal is available on command station AND silent steal preference checked
            log.info("Requesting Silent Steal loco {} to regain a session",throttle.getLocoAddress());
            ThreadingUtil.runOnLayoutDelayed( () ->
                requestThrottleSetup(throttle.getLocoAddress(), DecisionType.STEAL, true), 1000);
        } else {
            throttle.throttleDispose(); // stop throttle keep-alive messages, send PCL ThrottleConnected false
            showSessionCancelDialogue(throttle.getLocoAddress());
            removeSoftThrottle(throttle); // remove from local list
            forceDisposeThrottle( throttle.getLocoAddress() ); // remove from JMRI share list
        }
    }

    /**
     * Remove a Throttle from the list of managed Throttles.
     * <p>
     * Removes by Throttle instance rather than by session handle, as the
     * handle is set to -1 when a Throttle is stolen or disposed.
     * @param throttle the Throttle to remove
     */
    private void removeSoftThrottle(CbusThrottle throttle) {
        boolean removed = softThrottles.entrySet().removeIf( entry -> entry.getValue() == throttle );
        log.debug("throttle {} removed from managed list: {}", throttle, removed);
    }

    /**
     * Get the number of Throttles in the managed session list.
     * Package access for testing.
     * @return number of managed Throttles, including any awaiting session recovery.
     */
    int getManagedThrottleCount() {
        return softThrottles.size();
    }

    /**
     * CBUS has a dynamic Dispatch function, defaulting to false
     * {@inheritDoc}
     */
    @Override
    public boolean hasDispatchFunction() {
        return false;
    }

    /**
     * Any address is potentially a long address.
     * {@inheritDoc}
     */
    @Override
    public boolean canBeLongAddress(int address) {
        return address > 0;
    }

    /**
     * Address 127 and below is a short address.
     * {@inheritDoc}
     */
    @Override
    public boolean canBeShortAddress(int address) {
        return address < 128;
    }

    /**
     * Short and long address spaces overlap and are not unique.
     * @return always false.
     * {@inheritDoc}
     */
    @Override
    public boolean addressTypeUnique() {
        return false;
    }

    /**
     * Local method for deciding short/long address.
     * @param num the address number
     * @return true if address equal to or greater than 128.
     */
    static boolean isLongAddress(int num) {
        return (num >= 128);
    }

    /**
     * Hardware has a stealing implementation.
     * {@inheritDoc}
     */
    @Override
    public boolean enablePrefSilentStealOption() {
        return true;
    }

    /**
     * Hardware has a sharing implementation.
     * {@inheritDoc}
     */
    @Override
    public boolean enablePrefSilentShareOption() {
        return true;
    }

    /**
     * CBUS Hardware will make its own decision on preferred option.
     * <p>
     * This is the default for scripts that do NOT have a GUI for asking what to do when
     * a steal / share decision is required.
     * {@inheritDoc}
     */
    @Override
    protected void makeHardwareDecision(LocoAddress address,DecisionType question){
        // no need to check if share / steal currently enabled on command station,
        // this has already been done to produce the correct question
        switch (question) {
            case STEAL:
                // share has been disabled in command station
                responseThrottleDecision(address, null, DecisionType.STEAL );
                break;
            case SHARE:
                // steal has been disabled in command station
                responseThrottleDecision(address, null, DecisionType.SHARE );
                break;
            default: // case STEAL_OR_SHARE:
                if ( InstanceManager.getDefault(ThrottlesPreferences.class).isSilentSteal() ){
                    responseThrottleDecision(address, null, DecisionType.STEAL );
                }
                else {
                    responseThrottleDecision(address, null, DecisionType.SHARE );
                }
                break;
        }
    }

    /**
     * Send a request to steal or share a requested throttle.
     * <p>
     * {@inheritDoc}
     *
     */
    @Override
    public void responseThrottleDecision(LocoAddress address, ThrottleListener l, DecisionType decision) {
        log.debug("Received {} response for Loco {}, listener {}",decision,address,l);
        requestThrottleSetup(address, decision, false);
    }

    /**
     * Start waiting for the command station to respond to RLOC or GLOC for
     * one loco address. Replaces, and stops the timer of, any earlier request
     * for the same address.
     */
    private void startRequest(PendingRequest request) {
        request.timer = new TimerTask() {
            @Override
            public void run() {
                timeout(request);
            }
        };
        PendingRequest previous = pendingRequests.put(request.address, request);
        if (previous != null && previous.timer != null) {
            previous.timer.cancel();
        }
        TimerUtil.scheduleOnLayoutThread(request.timer, THROTTLE_TIMEOUT);
    }

    /**
     * Finish a request: stop its timer and stop waiting for it.
     * @param request the request
     * @return true if the request was still waiting, false if it had already
     *         been answered, timed out or replaced by a later request
     */
    private boolean finishRequest(PendingRequest request) {
        if (request.timer != null) {
            request.timer.cancel();
        }
        return pendingRequests.remove(request.address, request);
    }

    /**
     * Take the request waiting for an answer for a loco, if any: stop its
     * timer and stop waiting for it.
     * @param address the loco address the command station answered for
     * @return the request, or null if none was waiting for that address
     */
    private PendingRequest takeRequest(DccLocoAddress address) {
        PendingRequest request = pendingRequests.remove(address);
        if (request != null && request.timer != null) {
            request.timer.cancel();
        }
        return request;
    }

    /**
     * Number of session requests waiting for the command station.
     * Package access for testing.
     * @return the number of outstanding requests
     */
    int getPendingRequestCount() {
        return pendingRequests.size();
    }

    /**
     * Internal routine to notify failed throttle request a timeout
     */
    private void timeout(PendingRequest request) {
        if (!finishRequest(request)) {
            return; // answered, or replaced by a later request for the same loco
        }
        DccLocoAddress addr = request.address;
        log.debug("Throttle request (RLOC or PLOC) timed out for {}", addr);
        if (request.recovery){
            log.warn("Session recovery not possible for {}",addr);
            forceDisposeThrottle( addr ); // remove from JMRI share list

            for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
                CbusThrottle throttle = entry.getValue();
                if (Objects.equals(throttle.getLocoAddress(), addr)) {
                    throttle.throttleDispose();
                    showSessionCancelDialogue(addr);
                    // handle is now -1, remove by map key
                    softThrottles.remove(entry.getKey());
                }
            }
        }
        else { // not in recovery, normal request timeout, is command station connected?
            failedThrottleRequest(addr, Bundle.getMessage("ERR_THROTTLE_TIMEOUT"));
        }
    }

    /**
     * MERG CBUS Throttle sessions default to 128 SS.
     * This can be changed by a subsequent message from Throttle to CS,
     * or by message from Command Station to CbusThrottle.
     * Supported modes are 128, 28 and 14.
     * {@inheritDoc }
     */
    @Override
    public EnumSet<SpeedStepMode> supportedSpeedModes() {
        return EnumSet.of(SpeedStepMode.NMRA_DCC_128
                , SpeedStepMode.NMRA_DCC_28
                , SpeedStepMode.NMRA_DCC_14);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean disposeThrottle(DccThrottle t, ThrottleListener l) {
        log.debug("disposeThrottle called for {}", t);
        if (t instanceof CbusThrottle) {
            log.debug("Cbus Dispose calling abstract Throttle manager dispose");
            if (super.disposeThrottle(t, l)) {

                CbusThrottle lnt = (CbusThrottle) t;
                lnt.releaseFromCommandStation();
                lnt.throttleDispose();
                // forceDisposeThrottle( (DccLocoAddress) lnt.getLocoAddress() );
                log.debug("called throttleDispose");
                // The KLOC sent by releaseFromCommandStation is echoed back to message()
                // after the handle has been set to -1, so it will not match there;
                // remove the Throttle from the managed list here.
                removeSoftThrottle(lnt);
                _singleThrottleInUse = false;
                return true;
            }
        }
        return false;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    protected void forceDisposeThrottle(LocoAddress la) {
        super.forceDisposeThrottle(la);
        _singleThrottleInUse = false;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    protected void updateNumUsers( LocoAddress la, int numUsers ){
        log.debug("throttle {} notification that num. users is now {}",la,numUsers);
        for (Map.Entry<Integer, CbusThrottle> entry : softThrottles.entrySet()) {
            CbusThrottle throttle = entry.getValue();
            if (Objects.equals(throttle.getLocoAddress(), la)) {
                if ((numUsers == 1) && throttle.getSpeedSetting() > 0) {
                    throttle.setDispatchActive(true);
                    return;
                }
                throttle.setDispatchActive(false);
            }
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void cancelThrottleRequest(LocoAddress address, ThrottleListener l) {

        // calling super removes the ThrottleListener from the callback list,
        // The listener which has just sent the cancel doesn't need notification
        // of the cancel but other listeners might
        super.cancelThrottleRequest(address, l);
        failedThrottleRequest(address, "Throttle Request " + address + " Cancelled.");
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CbusThrottleManager.class);

}
