package jmri.jmrit.trainrecord.swing;

import java.beans.PropertyChangeListener;

import javax.swing.JCheckBoxMenuItem;

import jmri.InstanceManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.trainrecord.TrainHolds;
import jmri.util.ThreadingUtil;

/**
 * The Train Tracking menu's check box for {@link TrainHolds}: whether each
 * Block is given the trains a part of which may still be in it. Off unless
 * turned on.
 * <p>
 * Making the menu doesn't start holding: the setting is read from the user's
 * preferences, and {@link TrainHolds} is only made once the check box is
 * changed, or if it is already running.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public class HoldBlocksMenuItem extends JCheckBoxMenuItem {

    private final transient PropertyChangeListener listener = e ->
            ThreadingUtil.runOnGUIEventually(this::showSetting);
    private transient TrainHolds listenedTo = null;

    /**
     * Make the check box.
     */
    public HoldBlocksMenuItem() {
        super(Bundle.getMessage("MenuItemHoldBlocks"));
        setToolTipText(Bundle.getMessage("MenuItemHoldBlocksHint"));
        showSetting();
        addActionListener(e -> {
            boolean hold = isSelected();
            ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainHolds.class).setEnabled(hold));
            listen();
        });
    }

    /** {@inheritDoc} */
    @Override
    public void addNotify() {
        super.addNotify();
        listen();
        showSetting();
    }

    /** {@inheritDoc} */
    @Override
    public void removeNotify() {
        if (listenedTo != null) {
            listenedTo.removePropertyChangeListener(TrainHolds.PROPERTY_ENABLED, listener);
            listenedTo = null;
        }
        super.removeNotify();
    }

    /**
     * Follow changes made elsewhere, if holding is running.
     */
    private void listen() {
        if (listenedTo == null && InstanceManager.containsDefault(TrainHolds.class)) {
            listenedTo = InstanceManager.getDefault(TrainHolds.class);
            listenedTo.addPropertyChangeListener(TrainHolds.PROPERTY_ENABLED, listener);
        }
    }

    private void showSetting() {
        setSelected(InstanceManager.getOptionalDefault(UserPreferencesManager.class)
                .map(p -> p.getSimplePreferenceState(TrainHolds.PREFERENCE_NAME))
                .orElse(false));
    }
}
