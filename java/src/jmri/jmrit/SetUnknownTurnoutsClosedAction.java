package jmri.jmrit;

import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractAction;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.util.ThreadingUtil;

/**
 * Close each of the layout's Turnouts whose state is still UNKNOWN, one at a
 * time, {@value #GAP_MS} ms apart so the command station is not flooded.
 * Internal Turnouts, and Turnouts already CLOSED or THROWN, are left as they
 * are. It can be a start-up action.
 * <p>
 * Before a TWOSENSOR Turnout is closed, its Thrown Sensor (the first) is set
 * INACTIVE if it is neither ACTIVE nor INACTIVE: the Turnout is being closed,
 * so its Thrown Sensor is not to show it thrown. Its Closed Sensor is left for
 * the layout to report, so the Turnout shows CLOSED only once it is seen to
 * be. A ONESENSOR Turnout's Sensor is left too, as its INACTIVE state is what
 * shows the Turnout CLOSED.
 * <p>
 * This moves Turnouts on the layout: as with any start-up action that sets
 * Turnouts, make sure no train stands on one whose state is unknown.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SetUnknownTurnoutsClosedAction extends AbstractAction {

    /** The gap between Turnout commands, in milliseconds. */
    public static final int GAP_MS = 125;

    public SetUnknownTurnoutsClosedAction() {
        this(Bundle.getMessage("SetUnknownTurnoutsClosedAction"));
    }

    public SetUnknownTurnoutsClosedAction(String name) {
        super(name);
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        List<Turnout> unknown = unknownTurnouts();
        ThreadingUtil.newThread(() -> close(unknown, GAP_MS), "Set Unknown Turnouts Closed").start();
    }

    /**
     * Find the layout Turnouts whose state is neither CLOSED nor THROWN.
     *
     * @return the Turnouts
     */
    public static List<Turnout> unknownTurnouts() {
        String internal = internalPrefix(InstanceManager.getDefault(TurnoutManager.class));
        List<Turnout> list = new ArrayList<>();
        for (Turnout t : InstanceManager.getDefault(TurnoutManager.class).getNamedBeanSet()) {
            int state = t.getKnownState();
            if (!t.getSystemName().startsWith(internal) && state != Turnout.CLOSED && state != Turnout.THROWN) {
                list.add(t);
            }
        }
        return list;
    }

    /**
     * Close Turnouts, a gap apart, on the layout thread.
     *
     * @param turnouts the Turnouts
     * @param gapMs    the gap between them, in milliseconds
     * @return the number closed; fewer if interrupted
     */
    public static int close(List<Turnout> turnouts, int gapMs) {
        int n = 0;
        for (Turnout t : turnouts) {
            ThreadingUtil.runOnLayout(() -> {
                clearThrownSensor(t);
                t.setCommandedState(Turnout.CLOSED);
            });
            n++;
            try {
                Thread.sleep(gapMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        log.info("Closed {} Turnouts that were Unknown", n);
        return n;
    }

    /**
     * For a TWOSENSOR Turnout, set its Thrown Sensor INACTIVE if it is neither
     * ACTIVE nor INACTIVE.
     *
     * @param t the Turnout about to be closed
     */
    static void clearThrownSensor(Turnout t) {
        Sensor thrown = t.getFirstSensor();
        if (t.getFeedbackMode() != Turnout.TWOSENSOR || thrown == null) {
            return;
        }
        int state = thrown.getKnownState();
        if (state != Sensor.ACTIVE && state != Sensor.INACTIVE) {
            try {
                thrown.setKnownState(Sensor.INACTIVE);
            } catch (JmriException ex) {
                log.warn("Could not set Sensor {} of Turnout {} Inactive: {}", thrown.getDisplayName(),
                        t.getDisplayName(), ex.getMessage());
            }
        }
    }

    /**
     * The system name prefix of the internal connection's beans of a manager,
     * such as "IS".
     */
    static String internalPrefix(jmri.Manager<?> m) {
        if (m instanceof jmri.managers.AbstractProxyManager) {
            return ((jmri.managers.AbstractProxyManager<?>) m).getInternalManager().getSystemNamePrefix();
        }
        return "I" + m.typeLetter();
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SetUnknownTurnoutsClosedAction.class);
}
