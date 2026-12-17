package jmri.jmrix.can.cbus.swing;

import javax.annotation.Nonnull;
import javax.swing.JCheckBoxMenuItem;

import jmri.CabSignalManager;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.cbus.CbusCabSignalManager;
import jmri.jmrix.can.cbus.CbusPreferences;

/**
 * Menu item to switch on, for one CBUS connection, Cab Signals sending an
 * aspect for any signal system, not only BR-2003. Off unless switched on.
 * Changing it sends the connection's cab signals again.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class CbusCabSignalAspectMenuItem extends JCheckBoxMenuItem {

    private final transient CanSystemConnectionMemo memo;
    private final String connectionPrefix;

    /**
     * @param memo the CBUS connection
     */
    public CbusCabSignalAspectMenuItem(@Nonnull CanSystemConnectionMemo memo) {
        super(Bundle.getMessage("MenuItemCabSignalAspectFromSpeed"));
        this.memo = memo;
        this.connectionPrefix = memo.getSystemPrefix();
        setToolTipText(Bundle.getMessage("TipCabSignalAspectFromSpeed"));
        CbusPreferences preferences = memo.get(CbusPreferences.class);
        setEnabled(preferences != null);
        setSelected(preferences != null && preferences.getCabSignalAspectFromSpeed(connectionPrefix));
        addActionListener(e -> changed());
    }

    private void changed() {
        CbusPreferences preferences = memo.get(CbusPreferences.class);
        if (preferences == null) {
            return;
        }
        preferences.setCabSignalAspectFromSpeed(connectionPrefix, isSelected());
        // only a manager the connection already has; none means no cab signals to send
        Object manager = memo.getFromMap(CabSignalManager.class);
        if (manager instanceof CbusCabSignalManager) {
            ((CbusCabSignalManager) manager).resendCabSignals();
        }
    }

}
