package jmri.jmrix.can.cbus.swing;

import javax.annotation.Nonnull;
import javax.swing.ButtonGroup;
import javax.swing.JMenu;
import javax.swing.JRadioButtonMenuItem;

import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.cbus.CbusCabSpeedLimiter;
import jmri.jmrix.can.cbus.CbusCabSpeedLimiter.Mode;
import jmri.jmrix.can.cbus.CbusPreferences;

/**
 * Menu to choose, for one CBUS connection, whether JMRI keeps the locos its
 * cabs drive to their speed limits, and how: off, by sharing a loco with its
 * cab, or by taking it from the cab.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class CbusCabSpeedLimitMenu extends JMenu {

    /**
     * @param memo the CBUS connection
     */
    public CbusCabSpeedLimitMenu(@Nonnull CanSystemConnectionMemo memo) {
        super(Bundle.getMessage("MenuCabSpeedLimits"));
        CbusPreferences preferences = memo.get(CbusPreferences.class);
        setEnabled(preferences != null);
        Mode now = preferences == null ? Mode.OFF : preferences.getCabSpeedLimits(memo.getSystemPrefix());
        ButtonGroup group = new ButtonGroup();
        for (Mode mode : Mode.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(Bundle.getMessage("MenuCabSpeedLimits" + mode));
            item.setToolTipText(Bundle.getMessage("TipCabSpeedLimits" + mode));
            item.setSelected(mode == now);
            item.addActionListener(e -> CbusCabSpeedLimiter.setMode(memo, mode));
            group.add(item);
            add(item);
        }
    }
}
