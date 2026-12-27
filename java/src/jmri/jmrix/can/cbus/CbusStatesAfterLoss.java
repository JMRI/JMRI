package jmri.jmrix.can.cbus;

import java.util.ArrayDeque;
import java.util.Deque;

import javax.swing.Timer;

import jmri.DigitalIO;
import jmri.Disposable;
import jmri.SensorManager;
import jmri.TurnoutManager;
import jmri.jmrix.can.CanListener;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.CanReply;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.TrafficController;

/**
 * Asks the layout for the state of every Sensor and Turnout of a CBUS
 * connection, once a lost connection is back: their events were missed
 * meanwhile. A Sensor left wrong leaves its Block wrong.
 * <p>
 * One is asked every output interval of the connection, Sensors first.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class CbusStatesAfterLoss implements CanListener, Disposable {

    private final CanSystemConnectionMemo memo;
    private final TrafficController tc;
    private final Deque<DigitalIO> toAsk = new ArrayDeque<>();
    private final Timer timer = new Timer(0, e -> askNext());

    public CbusStatesAfterLoss(CanSystemConnectionMemo memo) {
        this.memo = memo;
        tc = memo.getTrafficController();
        addTc(tc);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void connectionRestored() {
        // afresh, so that a connection lost again and again isn't flooded
        toAsk.clear();
        SensorManager sensors = memo.get(SensorManager.class);
        if (sensors != null) {
            toAsk.addAll(sensors.getNamedBeanSet());
        }
        TurnoutManager turnouts = memo.get(TurnoutManager.class);
        if (turnouts != null) {
            toAsk.addAll(turnouts.getNamedBeanSet());
        }
        timer.setDelay(memo.getOutputInterval());
        timer.restart();
    }

    private void askNext() {
        DigitalIO next = tc.isConnectionLost() ? null : toAsk.poll();
        if (next == null) {
            timer.stop();
            return;
        }
        next.requestUpdateFromLayout();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void message(CanMessage m) {
        // only the connection matters here
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void reply(CanReply m) {
        // only the connection matters here
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void dispose() {
        timer.stop();
        removeTc(tc);
    }

}
