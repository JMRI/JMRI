package jmri.jmrit.trainrecord.swing;

import java.beans.PropertyChangeListener;

import javax.swing.JCheckBoxMenuItem;

import jmri.InstanceManager;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.managers.DefaultTrainRecordManager;
import jmri.util.ThreadingUtil;

/**
 * The Train Tracking menu's check box for
 * {@link TrainRecordManager#isReportersUsed()}: whether a train is where a
 * Reporter reports it. Off unless turned on.
 * <p>
 * Making the menu doesn't start train tracking: the setting is read from the
 * user's preferences, and the {@link TrainRecordManager} is only used once
 * the check box is changed, or if it is already running.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class ReportersMenuItem extends JCheckBoxMenuItem {

    private final transient PropertyChangeListener listener = e ->
            ThreadingUtil.runOnGUIEventually(this::showSetting);
    private transient TrainRecordManager listenedTo = null;

    /**
     * Make the check box.
     */
    public ReportersMenuItem() {
        super(Bundle.getMessage("MenuItemReporters"));
        setToolTipText(Bundle.getMessage("MenuItemReportersHint"));
        showSetting();
        addActionListener(e -> {
            boolean use = isSelected();
            ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainRecordManager.class)
                    .setReportersUsed(use));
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
            listenedTo.removePropertyChangeListener(TrainRecordManager.PROPERTY_REPORTERS_USED, listener);
            listenedTo = null;
        }
        super.removeNotify();
    }

    /**
     * Follow changes made elsewhere, if train tracking is running.
     */
    private void listen() {
        if (listenedTo == null && InstanceManager.containsDefault(TrainRecordManager.class)) {
            listenedTo = InstanceManager.getDefault(TrainRecordManager.class);
            listenedTo.addPropertyChangeListener(TrainRecordManager.PROPERTY_REPORTERS_USED, listener);
        }
    }

    private void showSetting() {
        setSelected(InstanceManager.getOptionalDefault(UserPreferencesManager.class)
                .map(p -> p.getSimplePreferenceState(DefaultTrainRecordManager.REPORTERS_PREFERENCE))
                .orElse(false));
    }
}
