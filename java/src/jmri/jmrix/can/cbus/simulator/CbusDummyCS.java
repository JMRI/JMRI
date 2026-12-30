package jmri.jmrix.can.cbus.simulator;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.annotation.Nonnull;
import jmri.SpeedStepMode;
import jmri.jmrix.AbstractMessage;
import jmri.jmrix.can.CanReply;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.cbus.CbusConstants;
import jmri.jmrix.can.cbus.swing.simulator.CsPane;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Simulating a MERG CBUS Command Station.
 * Can operate as stand-alone or managed via @CbusSimulator.
 *
 * @author Steve Young Copyright (C) 2018 2019
 * @see CbusSimulator
 * @see CbusDummyCSSession
 * @since 4.15.2
 */
public class CbusDummyCS extends CbusSimCanListener {
    
    private ArrayList<CbusDummyCSSession> _csSessions;
    private int _simType;
    private int _maxSessions;
    private int _currentSessions;
    private boolean _trackOn;
    private boolean _estop;
    private CsPane _pane;
    private boolean stealAllowed = true;
    private boolean shareAllowed = true;

    /**
     * The type that lets cabs share and steal sessions, as CANCMD firmware v4
     * does: see its source, commands.c.
     * @since 5.19.4
     */
    public static final int SHARE_STEAL = 2;
    /** How many cabs more than one can share a session, as in CANCMD v4. */
    private static final int MOST_SHARES = 3;

    public ArrayList<String> csTypes = new ArrayList<>();
    public ArrayList<String> csTypesTip = new ArrayList<>();
    
    protected static int DEFAULT_CS_TIMEOUT = 60000; // ms
    protected static int DEFAULT_SESSION_START_SPDDIR = 128;  // default DCC speed direction on start session
    
    public CbusDummyCS( CanSystemConnectionMemo sysmemo ){
        super(sysmemo,null);
        init();
    }

    private void init() {
        
        _csSessions = new ArrayList<>();
        _maxSessions = 32;
        _currentSessions = 0;
        setDelay(100);
        _trackOn = true;
        _estop = false;
        _pane = null;

        csTypes.add(Bundle.getMessage("cSDisabled"));
        csTypesTip.add(null);
        csTypes.add(Bundle.getMessage("csStandard"));
        csTypesTip.add("Based on CANCMD v3");
        csTypes.add(Bundle.getMessage("csShareSteal"));
        csTypesTip.add("Based on CANCMD v4");
        setDummyType(1);
    }

    public int getNumberSessions(){
        return _currentSessions;
    }
    
    public void resetCS() {
        // a copy: destroySession removes each from the list
        for (CbusDummyCSSession session : new ArrayList<>(_csSessions)) {
            destroySession(session);
        }
        _csSessions = null;
        _csSessions = new ArrayList<>();
        _currentSessions = 0;
        if ( _pane  != null ){
            _pane.setNumSessions(_currentSessions);
        }
    }
    
    public void setDummyType(int type){
        _simType = type;
        if ( type == 0 ){
            resetCS();
        }
        log.info("Simulated Command Station: {}", csTypes.get(_simType) );
    }
    
    public int getDummyType() {
        return _simType;
    }
    
    /**
     * Whether a command station of type {@link #SHARE_STEAL} lets cabs steal
     * and share sessions, as a user can set in a CANCMD. It does at first.
     *
     * @param steal true to let them steal
     * @param share true to let them share
     * @since 5.19.4
     */
    public void setStealShareAllowed(boolean steal, boolean share) {
        stealAllowed = steal;
        shareAllowed = share;
    }

    public void setPane(CsPane pane) {
        _pane = pane;
    }
    
    // move to private in future
    public boolean getResponseRSTAT() {
        log.debug("estop {}",_estop);
        return false;
    } 
    
    private int getNextSession() {
        log.debug("max sessions {}",_maxSessions);
        ArrayList<Integer> nxtSessionList = new ArrayList<>();
        for ( int i=0 ; (i < _csSessions.size()) ; i++) {
            nxtSessionList.add(_csSessions.get(i).getSessionNum());
        }
        for ( int i=1 ; (i < 257 ) ; i++) {
            if (!nxtSessionList.contains(i)){
                return i;
            }
        }            
        return 1000;
    }
    
    private void setTrackPower(Boolean trueorfalse) {
        _trackOn = trueorfalse;
        CanReply r = new CanReply(1); // num elements
        if (_trackOn) {
            r.setElement(0, CbusConstants.CBUS_TON);
        } else {
            r.setElement(0, CbusConstants.CBUS_TOF);
        }
        send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
    }

    protected void setEstop(Boolean estop) {
        _estop = estop;
        if (_estop) {
            CanReply r = new CanReply(1);
            r.setElement(0, CbusConstants.CBUS_ESTOP);
           send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
            for ( int i=0 ; (i < _csSessions.size()) ; i++) {
                _csSessions.get(i).emergencyStop();
            }
        }
    }        
    
    private int getExistingSession( int rcvdIntAddr, Boolean rcvdIsLong ) {
        for ( int i=0 ; (i < _csSessions.size()) ; i++) {
            if ( 
                ( _csSessions.get(i).getrcvdIntAddr() == rcvdIntAddr ) &&
                ( _csSessions.get(i).getisLong().equals(rcvdIsLong) )  && 
                ( _csSessions.get(i).getIsDispatched() == false ) 
            ) {
                return _csSessions.get(i).getSessionNum();
            }
        }
        return -1;
    }
    
    /** Refuse a session: the loco is taken. */
    private void sendTaken(int locoAddr, boolean isLong) {
        int a = isLong ? locoAddr | 0xC000 : locoAddr;
        CanReply r = new CanReply(4);
        r.setElement(0, CbusConstants.CBUS_ERR);
        r.setElement(1, a / 256); // addr hi
        r.setElement(2, a & 0xff);  // addr low
        r.setElement(3, CbusConstants.ERR_LOCO_ADDRESS_TAKEN);
        send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
    }

    /**
     * A request to steal or share a session (GLOC). Of a stolen one its cabs
     * are told that they have lost it (ERR, session cancelled); it goes on
     * with its number, speed and functions as they are, and is reported to
     * all, as is a shared one.
     */
    private void processGloc(int locoAddr, boolean isLong, int flags) {
        int existing = getExistingSession(locoAddr, isLong);
        if (existing < 0) {
            processrloc(locoAddr, isLong);
            return;
        }
        CbusDummyCSSession session = _csSessions.stream().filter(x -> x.getSessionNum() == existing).findFirst()
                .orElseThrow();
        if ((flags & 1) != 0 && stealAllowed) {
            session.setShares(0);
            CanReply r = new CanReply(4);
            r.setElement(0, CbusConstants.CBUS_ERR);
            r.setElement(1, existing);
            r.setElement(2, 0);
            r.setElement(3, CbusConstants.ERR_SESSION_CANCELLED);
            send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
            session.sendPloc();
        } else if ((flags & 2) != 0 && shareAllowed && session.getShares() < MOST_SHARES) {
            session.setShares(session.getShares() + 1);
            session.sendPloc();
        } else {
            sendTaken(locoAddr, isLong);
        }
    }

    private void processrloc( int rcvdIntAddr, Boolean rcvdIsLong ) {

        for (CbusDummyCSSession x : _csSessions) {
            if (x.getIsDispatched() && x.getrcvdIntAddr() == rcvdIntAddr && x.getisLong().equals(rcvdIsLong)) {
                x.setDispatched(false); // left running with no cab: taken over as it runs
                x.sendPloc();
                return;
            }
        }
        
        // check for existing session
        int exSession = getExistingSession( rcvdIntAddr, rcvdIsLong );
        if ( exSession > -1 )  {
            sendTaken(rcvdIntAddr, rcvdIsLong);
            return;
        }

        int sessionid=getNextSession();
        
        CbusDummyCSSession session = new CbusDummyCSSession( this, sessionid,rcvdIntAddr, rcvdIsLong);
        _csSessions.add(session);
        _currentSessions++;
        sessionChanged(session);
        if ( _pane  != null ){
            _pane.setNumSessions(_currentSessions);
        }
        session.sendPloc();
    }
    
    private void processQloc( int session ) {
        for ( int i=0 ; (i < _csSessions.size()) ; i++) {
            if ( _csSessions.get(i).getSessionNum() == session  && (
            !_csSessions.get(i).getIsDispatched() )) {
                _csSessions.get(i).sendPloc();
                return;
            }
        }
        CanReply r = new CanReply(4);
        r.setElement(0, CbusConstants.CBUS_ERR);
        r.setElement(1, session);
        r.setElement(2, 0);
        r.setElement(3, 3);
        send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
    }
    
    private void processDspd ( int session, int speeddir) {
        for ( int i=0 ; (i < _csSessions.size()) ; i++) {
            if ( _csSessions.get(i).getSessionNum() == session  && (
            !_csSessions.get(i).getIsDispatched() ) ) {
                _csSessions.get(i).setSpd(speeddir);
                if ((speeddir & 0x7f) != 1) {
                    setEstop(false);
                }
                return;
            }
        }
        CanReply r = new CanReply(4);
        r.setElement(0, CbusConstants.CBUS_ERR);
        r.setElement(1, session);
        r.setElement(2, 0);
        r.setElement(3, 3);
        send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
    }
    
    private void processDkeep ( int session ) {
        for ( int i=0 ; (i < _csSessions.size()) ; i++) {
            if ( ( _csSessions.get(i).getSessionNum() == session ) && (
            !_csSessions.get(i).getIsDispatched() )) {
                _csSessions.get(i).keepAlive();
                return;
            }
        }
        // send error if no session present
        CanReply r = new CanReply(4);
        r.setElement(0, CbusConstants.CBUS_ERR);
        r.setElement(1, session);
        r.setElement(2, 0);
        r.setElement(3, 3);
        send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
    }

    protected void destroySession (CbusDummyCSSession session) {
        for ( int i=0 ; (i < _csSessions.size()) ; i++) {
            if ( _csSessions.get(i) == session ) {
                
                _csSessions.get(i).dispose();
                sessionEnded(session);
                
                _csSessions.set(i, null);
                _csSessions.remove(i);
                _currentSessions--;
                if ( _pane  != null ){
                    _pane.setNumSessions(_currentSessions);
                }
                return;
            }
        }
        log.error("session not found to destroy");
    }

    private void processStmod ( int session, int mode ) {
        for ( int i=0 ; (i < _csSessions.size()) ; i++) {
            if ( _csSessions.get(i).getSessionNum() == session  && (
            !_csSessions.get(i).getIsDispatched() )) {
                SpeedStepMode m;
                switch (mode & 0x03) {
                    case CbusConstants.CBUS_SS_14:
                        m = SpeedStepMode.NMRA_DCC_14;
                        break;
                    case CbusConstants.CBUS_SS_28_INTERLEAVE:
                    case CbusConstants.CBUS_SS_28:
                        m = SpeedStepMode.NMRA_DCC_28;
                        break;
                    default:
                        m = SpeedStepMode.NMRA_DCC_128;
                        break;
                }
                _csSessions.get(i).setSpeedStepMode(m);
                return;
            }
        }
        CanReply r = new CanReply(4);
        r.setElement(0, CbusConstants.CBUS_ERR);
        r.setElement(1, session);
        r.setElement(2, 0);
        r.setElement(3, 3);
        send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
    }

    private void processKloc ( int session ) {
        for ( int i=0 ; (i < _csSessions.size()) ; i++) {
            if ( _csSessions.get(i).getSessionNum() == session  && (
            !_csSessions.get(i).getIsDispatched() )) {
                CbusDummyCSSession released = _csSessions.get(i);
                if (getDummyType() == SHARE_STEAL && released.getShares() > 0) {
                    released.setShares(released.getShares() - 1); // the others keep it
                } else if (getDummyType() == SHARE_STEAL && released.isMoving()) {
                    released.setDispatched(true); // it runs on
                } else {
                    destroySession(released);
                }
                return;
            }
        }
        // session not present error sent
        CanReply r = new CanReply(4);
        r.setElement(0, CbusConstants.CBUS_ERR);
        r.setElement(1, session);
        r.setElement(2, 0);
        r.setElement(3, 3);
        send.sendWithDelay(r,getSendIn(),getSendOut(),getDelay());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    protected void startProcessFrame(AbstractMessage m) {
        // log.warn("dummy node canframe {}",m);
        if ( getDummyType() == 0 ) {
            return;
        }
        int opc = m.getElement(0);
        int session = m.getElement(1);
        switch (opc) {
            case CbusConstants.CBUS_RTON:
                setTrackPower(true);
                break;
            case CbusConstants.CBUS_RTOF:
                setTrackPower(false);
                break;
            case CbusConstants.CBUS_RESTP:
                setEstop(true);
                break;
            case CbusConstants.CBUS_RLOC:
                int rcvdIntAddr = (m.getElement(1) & 0x3f) * 256 + m.getElement(2);
                boolean rcvdIsLong = (m.getElement(1) & 0xc0) != 0;
                processrloc(rcvdIntAddr,rcvdIsLong);
                break;
            case CbusConstants.CBUS_GLOC:
                if (getDummyType() == SHARE_STEAL) {
                    processGloc((m.getElement(1) & 0x3f) * 256 + m.getElement(2), (m.getElement(1) & 0xc0) != 0,
                            m.getElement(3));
                }
                break;
            case CbusConstants.CBUS_QLOC:
                processQloc( session );
                break;
            case CbusConstants.CBUS_DSPD:
                processDspd( session, m.getElement(2) );
                break;
            case CbusConstants.CBUS_DKEEP:
                processDkeep( session );
                break;
            case CbusConstants.CBUS_KLOC:
                processKloc( session );
                break;
            case CbusConstants.CBUS_STMOD:
                processStmod( session, m.getElement(2) );
                break;
            default:
                break;
        }
    }
    
    /**
     * {@inheritDoc}
     */
    @Override
    public void dispose(){
        super.dispose();
        resetCS();
        sessionListeners.clear();
    }

    /**
     * Told when a session starts or its speed, direction or speed step mode
     * changes, and when it ends. Called on the thread the command station
     * handles frames on, the layout thread (Swing thread), or on the
     * thread that times a session out.
     *
     * @since 5.19.1
     */
    public interface SessionListener {

        /**
         * A session has started, or its speed, direction or speed step mode
         * has changed.
         *
         * @param session the session
         */
        void sessionChanged(@Nonnull CbusDummyCSSession session);

        /**
         * A session has ended: released, timed out or reset.
         *
         * @param session the session
         */
        void sessionEnded(@Nonnull CbusDummyCSSession session);
    }

    private final List<SessionListener> sessionListeners = new CopyOnWriteArrayList<>();

    /**
     * @param listener to be told of changes to sessions
     * @since 5.19.1
     */
    public void addSessionListener(@Nonnull SessionListener listener) {
        sessionListeners.add(listener);
    }

    /**
     * @param listener no longer to be told
     * @since 5.19.1
     */
    public void removeSessionListener(@Nonnull SessionListener listener) {
        sessionListeners.remove(listener);
    }

    /**
     * @return the sessions now open, in the order they started
     * @since 5.19.1
     */
    @Nonnull
    public List<CbusDummyCSSession> getSessions() {
        return new ArrayList<>(_csSessions);
    }

    void sessionChanged(CbusDummyCSSession session) {
        for (SessionListener l : sessionListeners) {
            l.sessionChanged(session);
        }
    }

    private void sessionEnded(CbusDummyCSSession session) {
        for (SessionListener l : sessionListeners) {
            l.sessionEnded(session);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(CbusDummyCS.class);

}
