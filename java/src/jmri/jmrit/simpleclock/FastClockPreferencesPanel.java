package jmri.jmrit.simpleclock;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;

import jmri.InstanceManager;
import jmri.Timebase;
import jmri.profile.ProfileManager;
import jmri.swing.PreferencesPanel;
import jmri.time.TimePreferences;
import jmri.util.swing.WrapLayout;

import org.openide.util.lookup.ServiceProvider;

/**
 * The Fast Clock tab of Preferences.
 *
 * @since 5.19.2
 */
@ServiceProvider(service = PreferencesPanel.class)
public class FastClockPreferencesPanel extends JPanel implements PreferencesPanel {

    // in the order of the items in startClockBox
    private static final int[] START_CLOCKS = {Timebase.NONE, Timebase.NIXIE_CLOCK, Timebase.ANALOG_CLOCK,
        Timebase.LCD_CLOCK, Timebase.PRAGOTRON_CLOCK};

    private static final int INDENT = 20;

    private final JComboBox<String> startClockBox = new JComboBox<>(new String[]{
        Bundle.getMessage("None"), Bundle.getMessage("MenuItemNixieClock"), Bundle.getMessage("MenuItemAnalogClock"),
        Bundle.getMessage("MenuItemLcdClock"), Bundle.getMessage("MenuItemPragotronClock")});
    private final JCheckBox showStopButtonBox = new JCheckBox(Bundle.getMessage("DisplayOnOff"));
    private final JCheckBox use12HourDisplayBox = new JCheckBox(Bundle.getMessage("Display12Hour"));

    private final JCheckBox ignoreOldFileSettingsBox = new JCheckBox(Bundle.getMessage("IgnoreOldFileSettings"));

    private final JCheckBox storeStatesBox = new JCheckBox(Bundle.getMessage("StoreStates"));
    // package-private so tests can check which options are enabled
    final JCheckBox storeStatesOnQuitBox = new JCheckBox(Bundle.getMessage("StoreStatesOnQuit"));
    final JCheckBox storeStatesRegularlyBox = new JCheckBox(Bundle.getMessage("StoreStatesRegularly"));
    final JSpinner storeStatesMinutesSpinner = new JSpinner(new SpinnerNumberModel(
        TimePreferences.MIN_STORE_STATES_MINUTES, TimePreferences.MIN_STORE_STATES_MINUTES,
        TimePreferences.MAX_STORE_STATES_MINUTES, 1));

    /** Make the tab, showing the preferences as they are. */
    public FastClockPreferencesPanel() {
        setLayout(new BoxLayout(this, BoxLayout.PAGE_AXIS));

        JPanel row = new JPanel(new WrapLayout(WrapLayout.LEFT));
        JLabel label = new JLabel(Bundle.getMessage("StartClock"));
        label.setLabelFor(startClockBox);
        row.add(label);
        row.add(startClockBox);
        startClockBox.setToolTipText(Bundle.getMessage("TipClockStartOption"));
        add(row);

        row = new JPanel(new WrapLayout(WrapLayout.LEFT));
        row.add(showStopButtonBox);
        add(row);

        row = new JPanel(new WrapLayout(WrapLayout.LEFT));
        row.add(use12HourDisplayBox);
        use12HourDisplayBox.setToolTipText(Bundle.getMessage("TipDisplay"));
        add(row);

        row = new JPanel(new WrapLayout(WrapLayout.LEFT));
        row.add(ignoreOldFileSettingsBox);
        ignoreOldFileSettingsBox.setToolTipText(Bundle.getMessage("TipIgnoreOldFileSettings"));
        add(row);

        row = new JPanel(new WrapLayout(WrapLayout.LEFT));
        row.add(storeStatesBox);
        storeStatesBox.setToolTipText(Bundle.getMessage("TipStoreStates"));
        add(row);

        row = new JPanel(new WrapLayout(WrapLayout.LEFT));
        row.add(Box.createHorizontalStrut(INDENT));
        row.add(storeStatesOnQuitBox);
        add(row);

        row = new JPanel(new WrapLayout(WrapLayout.LEFT));
        row.add(Box.createHorizontalStrut(INDENT));
        row.add(storeStatesRegularlyBox);
        label = new JLabel(Bundle.getMessage("StoreStatesMinutes"));
        label.setLabelFor(storeStatesMinutesSpinner);
        row.add(label);
        row.add(storeStatesMinutesSpinner);
        add(row);

        storeStatesBox.addItemListener(evt -> enableStoreOptions());
        storeStatesRegularlyBox.addItemListener(evt -> enableStoreOptions());

        setStartClockOption(preferences().getStartClockOption());
        showStopButtonBox.setSelected(preferences().isShowStopButton());
        use12HourDisplayBox.setSelected(preferences().isUse12HourDisplay());
        ignoreOldFileSettingsBox.setSelected(preferences().isIgnoreOldFileSettings());
        storeStatesBox.setSelected(preferences().isStoreStates());
        storeStatesOnQuitBox.setSelected(preferences().isStoreStatesOnQuit());
        storeStatesRegularlyBox.setSelected(preferences().isStoreStatesRegularly());
        storeStatesMinutesSpinner.setValue(preferences().getStoreStatesMinutes());
        enableStoreOptions();

        // Setup Fast Clock and old panel files also change these preferences
        preferences().addPropertyChangeListener(TimePreferences.START_CLOCK_OPTION,
                evt -> setStartClockOption((Integer) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.SHOW_STOP_BUTTON,
                evt -> setShowStopButton((Boolean) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.USE_12_HOUR_DISPLAY,
                evt -> setUse12HourDisplay((Boolean) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.IGNORE_OLD_FILE_SETTINGS,
                evt -> setIgnoreOldFileSettings((Boolean) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.STORE_STATES,
                evt -> setStoreStates((Boolean) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.STORE_STATES_ON_QUIT,
                evt -> setStoreStatesOnQuit((Boolean) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.STORE_STATES_REGULARLY,
                evt -> setStoreStatesRegularly((Boolean) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.STORE_STATES_MINUTES,
                evt -> setStoreStatesMinutes((Integer) evt.getNewValue()));
    }

    // the sub options have no effect without a separate file
    private void enableStoreOptions() {
        storeStatesOnQuitBox.setEnabled(isStoreStates());
        storeStatesRegularlyBox.setEnabled(isStoreStates());
        storeStatesMinutesSpinner.setEnabled(isStoreStates() && isStoreStatesRegularly());
    }

    private static TimePreferences preferences() {
        return InstanceManager.getDefault(TimePreferences.class);
    }

    int getStartClockOption() {
        return START_CLOCKS[startClockBox.getSelectedIndex()];
    }

    final void setStartClockOption(int option) {
        for (int i = 0; i < START_CLOCKS.length; i++) {
            if (START_CLOCKS[i] == option) {
                startClockBox.setSelectedIndex(i);
            }
        }
    }

    boolean isShowStopButton() {
        return showStopButtonBox.isSelected();
    }

    final void setShowStopButton(boolean show) {
        showStopButtonBox.setSelected(show);
    }

    boolean isUse12HourDisplay() {
        return use12HourDisplayBox.isSelected();
    }

    final void setUse12HourDisplay(boolean use) {
        use12HourDisplayBox.setSelected(use);
    }

    boolean isIgnoreOldFileSettings() {
        return ignoreOldFileSettingsBox.isSelected();
    }

    final void setIgnoreOldFileSettings(boolean ignore) {
        ignoreOldFileSettingsBox.setSelected(ignore);
    }

    boolean isStoreStates() {
        return storeStatesBox.isSelected();
    }

    final void setStoreStates(boolean store) {
        storeStatesBox.setSelected(store);
    }

    boolean isStoreStatesOnQuit() {
        return storeStatesOnQuitBox.isSelected();
    }

    final void setStoreStatesOnQuit(boolean store) {
        storeStatesOnQuitBox.setSelected(store);
    }

    boolean isStoreStatesRegularly() {
        return storeStatesRegularlyBox.isSelected();
    }

    final void setStoreStatesRegularly(boolean store) {
        storeStatesRegularlyBox.setSelected(store);
    }

    int getStoreStatesMinutes() {
        return (Integer) storeStatesMinutesSpinner.getValue();
    }

    final void setStoreStatesMinutes(int minutes) {
        storeStatesMinutesSpinner.setValue(minutes);
    }

    /** {@inheritDoc} */
    @Override
    public String getPreferencesItem() {
        return "FASTCLOCK"; // NOI18N
    }

    /** {@inheritDoc} */
    @Override
    public String getPreferencesItemText() {
        return Bundle.getMessage("PreferencesFastClock");
    }

    /** {@inheritDoc} */
    @Override
    public String getTabbedPreferencesTitle() {
        return getPreferencesItemText();
    }

    /** {@inheritDoc} */
    @Override
    public String getLabelKey() {
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public JComponent getPreferencesComponent() {
        return this;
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

    /**
     * {@inheritDoc}
     * <p>
     * The Timebase saves the display preferences, and also tells the open clock
     * windows and the hardware clocks.
     */
    @Override
    public void savePreferences() {
        if (isDirty()) {
            Timebase clock = InstanceManager.getDefault(Timebase.class);
            clock.setStartClockOption(getStartClockOption());
            clock.setShowStopButton(isShowStopButton());
            clock.set12HourDisplay(isUse12HourDisplay(), true);

            TimePreferences preferences = preferences();
            preferences.setIgnoreOldFileSettings(isIgnoreOldFileSettings());
            preferences.setStoreStates(isStoreStates());
            preferences.setStoreStatesOnQuit(isStoreStatesOnQuit());
            preferences.setStoreStatesRegularly(isStoreStatesRegularly());
            preferences.setStoreStatesMinutes(getStoreStatesMinutes());
            preferences.savePreferences(ProfileManager.getDefault().getActiveProfile());
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean isDirty() {
        TimePreferences preferences = preferences();
        return getStartClockOption() != preferences.getStartClockOption()
                || isShowStopButton() != preferences.isShowStopButton()
                || isUse12HourDisplay() != preferences.isUse12HourDisplay()
                || isIgnoreOldFileSettings() != preferences.isIgnoreOldFileSettings()
                || isStoreStates() != preferences.isStoreStates()
                || isStoreStatesOnQuit() != preferences.isStoreStatesOnQuit()
                || isStoreStatesRegularly() != preferences.isStoreStatesRegularly()
                || getStoreStatesMinutes() != preferences.getStoreStatesMinutes();
    }

    /** {@inheritDoc} */
    @Override
    public boolean isRestartRequired() {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isPreferencesValid() {
        return true; // every choice is valid
    }
}
