package jmri.jmrit.beantable;

import javax.annotation.Nonnull;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenu;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;

import jmri.InstanceManager;
import jmri.SignalMastLogicManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.trainrecord.TrainHolds;

/**
 * Chooses whether Blocks a train may still be in count as occupied for Signal
 * Mast Logic. It says so when that does nothing, as train tracking isn't
 * holding such Blocks.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
class TrainMayBeInMenuItem extends JCheckBoxMenuItem {

    /**
     * @param menu the menu it goes in: what it shows is brought up to date
     *             each time that opens
     */
    TrainMayBeInMenuItem(@Nonnull JMenu menu) {
        showSetting();
        addActionListener(e -> InstanceManager.getDefault(SignalMastLogicManager.class)
                .setTrainMayBeInOccupied(isSelected()));
        menu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                showSetting();
            }

            @Override
            public void menuDeselected(MenuEvent e) {
                // nothing to do
            }

            @Override
            public void menuCanceled(MenuEvent e) {
                // nothing to do
            }
        });
    }

    final void showSetting() {
        boolean held = InstanceManager.getOptionalDefault(UserPreferencesManager.class)
                .map(p -> p.getSimplePreferenceState(TrainHolds.PREFERENCE_NAME)).orElse(false);
        setText(Bundle.getMessage(held ? "MenuItemTrainMayBeIn" : "MenuItemTrainMayBeInNoEffect"));
        setToolTipText(Bundle.getMessage(held ? "MenuItemTrainMayBeInHint" : "MenuItemTrainMayBeInNoEffectHint"));
        setSelected(InstanceManager.getDefault(SignalMastLogicManager.class).isTrainMayBeInOccupied());
    }
}
