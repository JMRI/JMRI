package jmri.jmrix.can.cbus;

import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.implementation.DefaultCabSignal;
import jmri.implementation.SignalSpeedMap;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.TrafficController;
import jmri.LocoAddress;
import jmri.SignalAppearanceMap;
import jmri.SignalMast;
import jmri.SignalSystem;

/**
 * CBUS implementation of a Cab Signal Object, describing the state of the 
 * track ahead relative to a locomotive with a given address.  This is 
 * effectively a mobile signal mast.
 * <p>
 * Uses an experimental MERG CBUS OPC
 * <p>
 * The aspect is sent for the BR-2003 aspect names, and for the aspects a
 * signal system marks as permissive, danger, held or dark. When switched on
 * for the connection in CBUS preferences, any other aspect is sent from its
 * speed (see {@link #firstAspectByteFromSpeed}); otherwise it is sent as
 * unknown.
 * todo - add semaphore flags
 * todo - add loco speed / block speed
 *
 * @author Steve Young Copyright (C) 2018
 * @author Paul Bender Copyright (C) 2019
 */
public class CbusCabSignal extends DefaultCabSignal {

    // first aspect byte values, as MERG's cbusdefs
    static final int ASPECT_DANGER = 0;
    static final int ASPECT_CAUTION = 1;
    static final int ASPECT_PROCEED = 3;
    static final int ASPECT_CALL_ON = 4; // call-on bit set, main aspect at danger
    static final int ASPECT_UNKNOWN = 0xff;

    private TrafficController tc;
    private CanSystemConnectionMemo memo;

    public CbusCabSignal(CanSystemConnectionMemo memo,LocoAddress address){
       super(address);
       this.memo = memo;
       tc = memo.getTrafficController();
       log.debug("created cab signal for {}",address);
    }

    /**
     * A method for cleaning up the cab signal 
     */
    @Override
    public void dispose(){
        super.dispose();
        tc=null;
        memo=null;
    }

    /**
     * Forward the command to the layout that sets the displayed signal
     * aspect for this address
     */
    @Override
    protected void forwardAspectToLayout(){
        LocoAddress locoaddr = getCabSignalAddress();
        SignalMast mast = getNextMast();

        int locoAddr = locoaddr.getNumber();
        if (locoaddr.getProtocol() == (LocoAddress.Protocol.DCC_LONG)) {
            locoAddr |= 0xC000;
        }
        // Calculate the two byte loco address value
        int locoD1 = locoAddr / 256;
        int locoD2 = locoAddr & 0xff;

        int sendAspect1 = 0xff; // default case, unknown.
        int sendAspect2 = 0x00; 
        int sendSpeed = 0xff; // default case, unknown.

        if ( mast != null ) {
            // String speed = (String) mast.getSignalSystem().getProperty(mast.getAspect(), "speed");
            String aspect = mast.getAspect();
            if ( aspect != null ) {
                switch( aspect ) { // in a future java, add null to switch case
                    case "Danger": // NOI18N
                    case "On": // NOI18N
                        sendAspect1 = 0;
                        break;
                    case "Caution": // NOI18N
                        sendAspect1 = 1;
                        break;
                    case "Preliminary Caution": // NOI18N
                        sendAspect1 = 2;
                        break;
                    case "Proceed": // NOI18N
                        sendAspect1 = 3;
                        break;
                    case "Off": // NOI18N
                        sendAspect1 = 4;
                        break;
                    case "Flash Caution": // NOI18N
                        sendAspect1 = 1;
                        sendAspect2 = 1;
                        break;
                    case "Flash Preliminary Caution": // NOI18N
                        sendAspect1 = 2;
                        sendAspect2 = 1;
                        break;
                    default: {
                        // if no matching speed in the list above, check for
                        // the constant values in the SignalAppearanceMap.
                        if(aspect.equals(mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.PERMISSIVE))){
                            sendAspect1 = 0x04;
                        } else if(aspect.equals(mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.DANGER))){
                            sendAspect1 = 0x00;
                        } else if(aspect.equals(mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.HELD))){
                            sendAspect1 = 0x00;
                        } else if(aspect.equals(mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.DARK))){
                            sendAspect1 = 0x00; // show nothing;
                        } else if (isAspectFromSpeed()) {
                            sendAspect1 = firstAspectByteFromSpeed(mast, aspect);
                        }
                    }
                }
            }
        }

        CanMessage m = new CanMessage(7,tc.getCanid());
        CbusMessage.setPri(m, CbusConstants.DEFAULT_DYNAMIC_PRIORITY * 4 + CbusConstants.DEFAULT_MINOR_PRIORITY);
        m.setElement(0, CbusConstants.CBUS_CABDAT);
        m.setElement(1, locoD1); // addr hi
        m.setElement(2, locoD2);  // addr low
        m.setElement(3, 1); // datcode type
        m.setElement(4, ( sendAspect1 )); // aspect 1
        m.setElement(5, ( sendAspect2 )); // aspect 2
        m.setElement(6, ( sendSpeed ) ); // speed
        tc.sendCanMessage(m, null);
    }

    /**
     * Forward the command to the layout that clears any displayed signal
     * for this address
     */
    @Override
    protected void resetLayoutCabSignal(){
        LocoAddress locoaddr = getCabSignalAddress();
        int locoAddr = locoaddr.getNumber();
        if (locoaddr.getProtocol()==(LocoAddress.Protocol.DCC_LONG)) {
            locoAddr |= 0xC000;
        }
        // Calculate the two byte loco address value
        int locoD1 = locoAddr / 256;
        int locoD2 = locoAddr & 0xff;

        CanMessage m = new CanMessage(7,tc.getCanid());
        CbusMessage.setPri(m, CbusConstants.DEFAULT_DYNAMIC_PRIORITY * 4 + CbusConstants.DEFAULT_MINOR_PRIORITY);
        m.setElement(0, CbusConstants.CBUS_CABDAT); // experimental cabdata opc
        m.setElement(1, locoD1); // addr hi
        m.setElement(2, locoD2);  // addr low
        m.setElement(3, 1); // datcode type
        m.setElement(4, ( 0xff )); // aspect 1
        m.setElement(5, ( 0 )); // aspect 2
        m.setElement(6, ( 0xff )); // speed
        tc.sendCanMessage(m, null);
    }

    /**
     * @return true if the connection's cab signals send an aspect for any
     *         signal system, as set in CBUS preferences
     */
    private boolean isAspectFromSpeed() {
        if (memo == null) {
            return false;
        }
        CbusPreferences preferences = memo.get(CbusPreferences.class);
        return preferences != null && preferences.getCabSignalAspectFromSpeed(memo.getSystemPrefix());
    }

    /**
     * The first aspect byte for an aspect of any signal system, from the
     * aspect's speed in its signal system ({@code speed}), as a speed name in
     * the Signal Speeds table or a number.
     * <p>
     * An aspect's speed is the speed allowed past the signal; it says nothing
     * of the signals beyond. So no aspect is sent as Preliminary Caution, which
     * tells the driver the next signal is not at danger: some signal systems
     * give an aspect meaning "stop at the next signal" (AAR-1946 Approach) the
     * speed BR-2003 gives Preliminary Caution. The speed is placed against the
     * table's Normal and Slow speeds:
     * <ul>
     * <li>Normal or faster: Proceed;</li>
     * <li>Slow or faster: Caution;</li>
     * <li>slower, but more than 0: call-on (main aspect at danger);</li>
     * <li>0: Danger.</li>
     * </ul>
     * A BR-2003 aspect sent this way gets the byte it has by name, except
     * Preliminary Caution, which is sent as Caution; the BR-2003 names are
     * sent by name, so this is used only for other aspects.
     * <p>
     * An aspect that warns of a signal beyond while allowing Normal speed
     * (AAR-1946 Advance Approach) is sent as Proceed: its speed is all the
     * signal system says of it.
     *
     * @param mast   the signal mast
     * @param aspect its aspect
     * @return the byte; {@link #ASPECT_UNKNOWN} if the aspect has no speed,
     *         or the speed or the table's Normal or Slow speed is not known
     */
    static int firstAspectByteFromSpeed(@Nonnull SignalMast mast, @Nonnull String aspect) {
        SignalSystem system = mast.getSignalSystem();
        if (system == null) {
            return ASPECT_UNKNOWN;
        }
        Object speedProperty = system.getProperty(aspect, "speed"); // NOI18N
        if (!(speedProperty instanceof String)) {
            return ASPECT_UNKNOWN;
        }
        String speedName = (String) speedProperty;
        SignalSpeedMap speeds = InstanceManager.getDefault(SignalSpeedMap.class);
        if (!speeds.checkSpeed("Normal") || !speeds.checkSpeed("Slow")) { // NOI18N
            log.debug("Signal Speeds has no Normal or Slow speed; aspect {} sent as unknown", aspect);
            return ASPECT_UNKNOWN;
        }
        float speed;
        try {
            speed = Float.parseFloat(speedName);
        } catch (NumberFormatException nx) {
            if (!speeds.checkSpeed(speedName)) {
                log.debug("speed {} of aspect {} not in Signal Speeds; sent as unknown", speedName, aspect);
                return ASPECT_UNKNOWN;
            }
            speed = speeds.getSpeed(speedName);
        }
        if (speed >= speeds.getSpeed("Normal")) { // NOI18N
            return ASPECT_PROCEED;
        } else if (speed >= speeds.getSpeed("Slow")) { // NOI18N
            return ASPECT_CAUTION;
        } else if (speed > 0.0f) {
            return ASPECT_CALL_ON;
        }
        return ASPECT_DANGER;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CbusCabSignal.class);

}
