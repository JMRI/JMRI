package jmri.jmrit.trainrecord.swing;

import java.awt.BorderLayout;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;

import jmri.InstanceManager;
import jmri.implementation.TrainTrackingPreferences;
import jmri.profile.ProfileManager;
import jmri.swing.PreferencesPanel;
import jmri.swing.PreferencesSubPanel;
import jmri.util.swing.WrapLayout;

import org.openide.util.lookup.ServiceProvider;

/**
 * The Block Values tab of the Train Tracking preferences: whether Block values
 * follow train tracking.
 *
 * @see TrainTrackingPreferencesPanel
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
@ServiceProvider(service = PreferencesPanel.class)
public class BlockValuesPreferencesPanel implements PreferencesSubPanel {

    private final JPanel panel = new JPanel(new BorderLayout());
    private PreferencesPanel parent = null;

    private final JCheckBox blockValuesFollowTrains =
            new JCheckBox(Bundle.getMessage("PreferencesBlockValuesFollowTrains"));

    /** Make the tab, showing the preference as it is. */
    public BlockValuesPreferencesPanel() {
        blockValuesFollowTrains.setToolTipText(Bundle.getMessage("PreferencesBlockValuesFollowTrainsToolTip"));
        blockValuesFollowTrains.setSelected(preferences().isBlockValuesFollowTrains());
        JPanel values = new JPanel(new WrapLayout(WrapLayout.LEFT));
        values.add(blockValuesFollowTrains);
        panel.add(values, BorderLayout.NORTH);
    }

    private static TrainTrackingPreferences preferences() {
        return InstanceManager.getDefault(TrainTrackingPreferences.class);
    }

    /**
     * @return true if Block values following train tracking is ticked
     */
    boolean isBlockValuesFollowTrains() {
        return blockValuesFollowTrains.isSelected();
    }

    /**
     * @param follow true to tick Block values following train tracking
     */
    void setBlockValuesFollowTrains(boolean follow) {
        blockValuesFollowTrains.setSelected(follow);
    }

    /** {@inheritDoc} */
    @Override
    public String getPreferencesItem() {
        return "TRAINTRACKING"; // NOI18N
    }

    /** {@inheritDoc} */
    @Override
    public String getPreferencesItemText() {
        return Bundle.getMessage("MenuTrainTracking");
    }

    /** {@inheritDoc} */
    @Override
    public String getTabbedPreferencesTitle() {
        return Bundle.getMessage("PreferencesBlockValues");
    }

    /** {@inheritDoc} */
    @Override
    public String getLabelKey() {
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public JComponent getPreferencesComponent() {
        return panel;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isPersistant() {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public String getPreferencesTooltip() {
        return null;
    }

    /** {@inheritDoc} The main tab, so that this one comes after it. */
    @Override
    public String getParentClassName() {
        return TrainTrackingPreferencesPanel.class.getName();
    }

    /** {@inheritDoc} */
    @Override
    public void setParent(PreferencesPanel parent) {
        this.parent = parent;
    }

    /** {@inheritDoc} */
    @Override
    public PreferencesPanel getParent() {
        return parent;
    }

    /** {@inheritDoc} */
    @Override
    public void savePreferences() {
        TrainTrackingPreferences p = preferences();
        p.setBlockValuesFollowTrains(isBlockValuesFollowTrains());
        p.savePreferences(ProfileManager.getDefault().getActiveProfile());
    }

    /** {@inheritDoc} */
    @Override
    public boolean isDirty() {
        return isBlockValuesFollowTrains() != preferences().isBlockValuesFollowTrains();
    }

    /** {@inheritDoc} */
    @Override
    public boolean isRestartRequired() {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isPreferencesValid() {
        return true;
    }
}
