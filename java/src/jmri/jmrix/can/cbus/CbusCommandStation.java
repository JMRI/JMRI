package jmri.jmrix.can.cbus;

import javax.annotation.CheckForNull;
import jmri.CommandStation;
import jmri.jmrix.AbstractMRMessage;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.TrafficController;
import jmri.jmrix.can.cbus.node.CbusNode;
import jmri.jmrix.can.cbus.node.CbusNodeTableDataModel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * CommandStation for CBUS communications.
 *
 * Unlike some other systems, we will hold minimal command station state 
 * in the software model. The actual command station state
 * should always be referred to.
 *
 * @author Andrew Crosland Copyright (C) 2009
 * @author Steve Young Copyright (C) 2019
 */
public class CbusCommandStation implements CommandStation {

    public CbusCommandStation(CanSystemConnectionMemo memo) {
        tc = memo.getTrafficController();
        adapterMemo = memo;
        
    }
    
    private final TrafficController tc;
    private final CanSystemConnectionMemo adapterMemo;

    /**
     * Send a specific packet to the rails.
     *
     * @param packet  Byte array representing the packet, including the
     *                error-correction byte. Must not be null.
     * @param repeats Number of times to repeat the transmission, but is ignored
     *                in the current implementation
     */
    @Override
    public boolean sendPacket(byte[] packet, int repeats) {

        if (repeats < 1) {
            repeats = 1;
            log.warn("Ops Mode Accessory Packet 'Send count' of < 1 is illegal and is forced to 1.");
        }
        if (repeats > 8) {
            repeats = 8;
            log.warn("Ops Mode Accessory Packet 'Send count' reduced to 8.");
        }        

        CanMessage m = new CanMessage(2 + packet.length, tc.getCanid());     // Account for opcode and repeat

        m.setElement(0, CbusConstants.CBUS_RDCC3 + (((packet.length - 3) & 0x3) << 5));
        m.setElement(1, repeats);   // repeat

        // add each byte of the input message
        for (int j = 0; j < packet.length; j++) {
            m.setElement(j + 2, packet[j] & 0xFF);
        }

        tc.sendCanMessage(m, null);
        return true;
    }

    /**
     * Check that a session handle is valid before it is sent to the layout.
     * <p>
     * A CbusThrottle has a handle of -1 when disposed, or when its session has
     * been stolen and is awaiting recovery. A negative handle must never be
     * put on the CAN bus.
     *
     * @param handle the session handle to check
     * @param opName the operation, for logging
     * @return true if the handle is valid, else false
     */
    private boolean isValidHandle(int handle, String opName) {
        if (handle < 0) {
            log.warn("Invalid session handle {} for {}, not sent to layout", handle, opName);
            return false;
        }
        return true;
    }

    /**
     * Release a session freeing up the slot for reuse.
     *
     * @param handle the handle for the session to be released
     */
    protected void releaseSession(int handle) {
        if (!isValidHandle(handle, "KLOC")) {
            return;
        }
        // Send KLOC
        CanMessage msg = new CanMessage(2, tc.getCanid());
        msg.setOpCode(CbusConstants.CBUS_KLOC);
        msg.setElement(1, handle);
        log.debug("Release session handle {}", handle);
        tc.sendCanMessage(msg, null);
    }

    /**
     * Send keep alive (DKEEP) packet for a throttle.
     * @param handle    The handle of the session to which it applies
     */
    /**
     * Ask what a session is now: answered with PLOC, or with ERR if there is
     * no such session.
     * @param handle the session
     */
    void querySession(int handle) {
        if (!isValidHandle(handle, "QLOC")) {
            return;
        }
        CanMessage msg = new CanMessage(2, tc.getCanid());
        msg.setOpCode(CbusConstants.CBUS_QLOC);
        msg.setElement(1, handle);
        log.debug("Query session handle {}", handle);
        tc.sendCanMessage(msg, null);
    }

    protected void sendKeepAlive(int handle) {
        if (!isValidHandle(handle, "DKEEP")) {
            return;
        }
        CanMessage msg = new CanMessage(2, tc.getCanid());
        msg.setOpCode(CbusConstants.CBUS_DKEEP);
        msg.setElement(1, handle);
        log.debug("keep alive handle: {}", handle);
        tc.sendCanMessage(msg, null);
    }

    /**
     * Set loco speed and direction.
     *
     * @param handle    The handle of the session to which it applies
     * @param speed_dir Bit 7 is direction (1 = forward) 6:0 are speed
     */
    protected void setSpeedDir(int handle, int speed_dir) {
        setSpeedDir(handle, speed_dir, null);
    }

    /**
     * Set loco speed and direction, and be told when the message has been
     * sent.
     *
     * @param handle    The handle of the session to which it applies
     * @param speed_dir Bit 7 is direction (1 = forward) 6:0 are speed
     * @param sent      told when the message has been written to the
     *                  connection, or null; not told if no message is sent
     * @since 5.19.1
     */
    protected void setSpeedDir(int handle, int speed_dir, @CheckForNull AbstractMRMessage.SentListener sent) {
        if (!isValidHandle(handle, "DSPD")) {
            return;
        }
        CanMessage msg = new CanMessage(3, tc.getCanid());
        msg.setOpCode(CbusConstants.CBUS_DSPD);
        msg.setElement(1, handle);
        msg.setElement(2, speed_dir);
        msg.setSentListener(sent);
        log.debug("setSpeedDir session handle {} speedDir {}", handle, speed_dir);
        tc.sendCanMessage(msg, null);
    }

    /**
     * Send a CBUS message to set functions.
     *
     * @param group     The function group
     * @param handle    The handle of the session for the loco being controlled
     * @param functions Function bits
     */
    protected void setFunctions(int group, int handle, int functions) {
        if (!isValidHandle(handle, "DFUN")) {
            return;
        }
        log.debug("Set function group {} Fns {} for session handle {}", group, functions, handle);
        CanMessage msg = new CanMessage(4, tc.getCanid());
        msg.setOpCode(CbusConstants.CBUS_DFUN);
        msg.setElement(1, handle);
        msg.setElement(2, group);
        msg.setElement(3, functions);
        tc.sendCanMessage(msg, null);
    }

    /**
     * Send a CBUS message to change the session speed step mode.
     *
     * @param handle    The handle of the session to which it applies
     * @param mode the speed step mode
     */
    protected void setSpeedSteps(int handle, int mode) {
        if (!isValidHandle(handle, "STMOD")) {
            return;
        }
        log.debug("Set speed step mode {} for session handle {}", mode, handle);
        CanMessage msg = new CanMessage(3, tc.getCanid());
        msg.setOpCode(CbusConstants.CBUS_STMOD);
        msg.setElement(1, handle);
        msg.setElement(2, mode);
        tc.sendCanMessage(msg, null);
    }

    /**
     * Get the master command station from the CBUS Node Table
     * <p>
     * Full CBUS spec is defined as to comply with CBUS Developers Guide Version 6b
     * <p>
     * eg. CANCMD FW v3 supports the main loco OPCs but not full spec, will return null.
     * eg. CANCMD FW v4 supports the full steal / share spec, will return the CbusNode.
     *
     * @return the Master Command Station, else null if not found
     */
    @CheckForNull
    protected CbusNode getMasterCommandStation(){
        // if NodeTable already has the node stored, use it
        CbusNodeTableDataModel nodeModel =  adapterMemo.get(CbusNodeTableDataModel.class);
        if (nodeModel!=null && nodeModel.getCsByNum(0)!=null) {
            return nodeModel.getCsByNum(0);
        }
        return null;
    }
    
    // we can't rely on the command station flags at present so instead we check the
    // node variables of master command station 0
    
    /**
     * Get if Steal is available on the Command Station
     * <p>
     * Steal availability can change, so CbusThrottleManager checks this value
     * when it struggles on initial attempt to obtain a throttle
     * @return false if not available, defaults to true
     */
    protected boolean isStealAvailable() {
        CbusNode mCs = getMasterCommandStation();
        if ( mCs != null ) {
            log.debug("found master command station");
            if ( mCs.getNodeNvManager().getNV(2) > -1 ){
                log.debug("nv 2 has a value");
                return (( mCs.getNodeNvManager().getNV(2) >> 1 ) & 1) != 0; // NV2 bit 1 set
            }
        }
        return true;
    }
    
    /**
     * Get if Share is available on the Command Station.
     * <p>
     * Share availability can change, so CbusThrottleManager checks this value
     * when it struggles on initial attempt to obtain a throttle.
     * @return false if not available, defaults to true
    */
    protected boolean isShareAvailable() {
        CbusNode mCs = getMasterCommandStation();
        if ( mCs != null ) {
            if ( mCs.getNodeNvManager().getNV(2) > -1 ){ // NV2 is set
                return (( mCs.getNodeNvManager().getNV(2) >> 2 ) & 1) != 0; // NV2 bit 2 set
            }
        } 
        return true;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getUserName() {
        return adapterMemo.getUserName();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getSystemPrefix() {
        return adapterMemo.getSystemPrefix();
    }

    private static final Logger log = LoggerFactory.getLogger(CbusCommandStation.class);

}
