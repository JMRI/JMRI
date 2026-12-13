package jmri.jmrit.simpleclock;

import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import jmri.InstanceManager;
import jmri.Timebase;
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

    private final JComboBox<String> startClockBox = new JComboBox<>(new String[]{
        Bundle.getMessage("None"), Bundle.getMessage("MenuItemNixieClock"), Bundle.getMessage("MenuItemAnalogClock"),
        Bundle.getMessage("MenuItemLcdClock"), Bundle.getMessage("MenuItemPragotronClock")});
    private final JCheckBox showStopButtonBox = new JCheckBox(Bundle.getMessage("DisplayOnOff"));
    private final JCheckBox use12HourDisplayBox = new JCheckBox(Bundle.getMessage("Display12Hour"));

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

        setStartClockOption(preferences().getStartClockOption());
        showStopButtonBox.setSelected(preferences().isShowStopButton());
        use12HourDisplayBox.setSelected(preferences().isUse12HourDisplay());

        // Setup Fast Clock and old panel files also change these preferences
        preferences().addPropertyChangeListener(TimePreferences.START_CLOCK_OPTION,
                evt -> setStartClockOption((Integer) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.SHOW_STOP_BUTTON,
                evt -> setShowStopButton((Boolean) evt.getNewValue()));
        preferences().addPropertyChangeListener(TimePreferences.USE_12_HOUR_DISPLAY,
                evt -> setUse12HourDisplay((Boolean) evt.getNewValue()));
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
     * The Timebase saves the preferences, and also tells the open clock windows
     * and the hardware clocks.
     */
    @Override
    public void savePreferences() {
        if (isDirty()) {
            Timebase clock = InstanceManager.getDefault(Timebase.class);
            clock.setStartClockOption(getStartClockOption());
            clock.setShowStopButton(isShowStopButton());
            clock.set12HourDisplay(isUse12HourDisplay(), true);
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean isDirty() {
        TimePreferences preferences = preferences();
        return getStartClockOption() != preferences.getStartClockOption()
                || isShowStopButton() != preferences.isShowStopButton()
                || isUse12HourDisplay() != preferences.isUse12HourDisplay();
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
