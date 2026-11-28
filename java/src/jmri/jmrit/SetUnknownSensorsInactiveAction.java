package jmri.jmrit;

import java.awt.event.ActionEvent;

import javax.swing.AbstractAction;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.util.ThreadingUtil;

/**
 * Set each of the layout's Sensors that is still UNKNOWN to INACTIVE, as at
 * start-up before its hardware has reported, or with a simulator connection
 * that never reports. Internal Sensors, and Sensors already ACTIVE or INACTIVE,
 * are left as they are. It can be a start-up action.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SetUnknownSensorsInactiveAction extends AbstractAction {

    public SetUnknownSensorsInactiveAction() {
        this(Bundle.getMessage("SetUnknownSensorsInactiveAction"));
    }

    public SetUnknownSensorsInactiveAction(String name) {
        super(name);
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        ThreadingUtil.runOnLayout(SetUnknownSensorsInactiveAction::setUnknownInactive);
    }

    /**
     * Set each layout Sensor that is UNKNOWN, or INCONSISTENT, to INACTIVE.
     *
     * @return the number of Sensors set
     */
    public static int setUnknownInactive() {
        String internal = internalPrefix(InstanceManager.getDefault(SensorManager.class));
        int n = 0;
        for (Sensor s : InstanceManager.getDefault(SensorManager.class).getNamedBeanSet()) {
            int state = s.getKnownState();
            if (!s.getSystemName().startsWith(internal) && state != Sensor.ACTIVE && state != Sensor.INACTIVE) {
                try {
                    s.setKnownState(Sensor.INACTIVE);
                    n++;
                } catch (JmriException ex) {
                    log.warn("Could not set Sensor {} Inactive: {}", s.getDisplayName(), ex.getMessage());
                }
            }
        }
        log.info("Set {} Sensors that were Unknown to Inactive", n);
        return n;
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

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SetUnknownSensorsInactiveAction.class);
}
