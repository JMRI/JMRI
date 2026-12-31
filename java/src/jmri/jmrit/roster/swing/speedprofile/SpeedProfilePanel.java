package jmri.jmrit.roster.swing.speedprofile;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import jmri.*;
import jmri.jmrit.logix.WarrantPreferences;
import jmri.jmrit.roster.BrakingFit;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.roster.swing.RosterEntryComboBox;
import jmri.profile.ProfileManager;
import jmri.profile.ProfileUtils;
import jmri.util.jdom.JDOMUtil;
import jmri.util.swing.BeanSelectCreatePanel;
import jmri.util.swing.JmriJOptionPane;

import org.jdom2.Element;
import org.jdom2.JDOMException;

/**
 * Set up and run automated speed table calibration.
 * <p>
 * Uses three sensors in a row (see diagram in window help):
 * <ul>
 * <li>Start sensor: Track where locomotive starts
 * <li>Block sensor: Middle track. This time through this is used to measure the
 * speed.
 * <li>Finish sensor: Track where locomotive stops before repeating.
 * </ul>
 * The expected sequence is:
 * <ul>
 * <li>Start moving with Start sensor on, others off.
 * <li>Block (middle) sensor goes active: startListener calls startTiming
 * <li>Finish sensor goes active: finishListener calls stopCurrentSpeedStep
 * <li>Block (middle) sensor goes inactive: startListener calls stopLoco, which
 * stops loco after 2.5 seconds
 * </ul>
 * After a forward run, the Start and Finish sensors are swapped for a run in
 * reverse.
 */
@SuppressFBWarnings(value = {
    "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
    "AT_NONATOMIC_64BIT_PRIMITIVE",
    "AT_STALE_THREAD_WRITE_OF_PRIMITIVE"},
    justification = "This class is not thread safe.")

class SpeedProfilePanel extends jmri.util.swing.JmriPanel implements ThrottleListener {

    public static final String XML_ROOT = "speedprofiler-config";
    public static final String XML_NAMESPACE = "http://jmri.org/xml/schema/speedometer-3-9-3.xsd";
    JButton profileButton = new JButton(Bundle.getMessage("ButtonStart"));
    JButton cancelButton = new JButton(Bundle.getMessage("ButtonCancel"));
    JButton testButton = new JButton(Bundle.getMessage("ButtonTest"));
    JButton testCancelButton = new JButton(Bundle.getMessage("ButtonCancel"));
    JButton brakingButton = new JButton(Bundle.getMessage("ButtonBrakingTest"));
    JButton brakingCancelButton = new JButton(Bundle.getMessage("ButtonCancel"));
    JTextField brakingSpeeds = new JTextField(10);
    JTextField startDelayForward = new JTextField(5);
    JTextField startDelayReverse = new JTextField(5);
    JButton startDelayFromDecoderButton = new JButton(Bundle.getMessage("ButtonStartDelayFromDecoder"));
    JButton startDelayKeepButton = new JButton(Bundle.getMessage("ButtonStartDelayKeep"));
    JTextField decoderStopForward = new JTextField(5);
    JTextField decoderStopReverse = new JTextField(5);
    JButton decoderStopKeepButton = new JButton(Bundle.getMessage("ButtonStartDelayKeep"));
    JButton clearNewDataButton = new JButton(Bundle.getMessage("ButtonClearNewData"));
    JButton viewNewButton = new JButton(Bundle.getMessage("ButtonViewNew"));
    JButton viewMergedButton = new JButton(Bundle.getMessage("ButtonViewMerged"));
    JButton viewButton = new JButton(Bundle.getMessage("ButtonViewCurrent"));
    JButton viewRepeatsButton = new JButton(Bundle.getMessage("ButtonViewRepeats"));
    JCheckBox createSensorsCheckBox = new JCheckBox(Bundle.getMessage("CreateSensorsIfNotDefined"));
    JCheckBox useCurrentSpeedStepsCheckBox = new JCheckBox(Bundle.getMessage("UseCurrentSpeedSteps"));

    JButton updateProfileButton = new JButton(Bundle.getMessage("ButtonUpdateProfile"));
    JButton replaceProfileButton = new JButton(Bundle.getMessage("ButtonSaveProfile"));
    JButton deleteProfileButton = new JButton(Bundle.getMessage("ButtonDeleteProfile"));
    JButton saveDefaultsButton = new JButton(Bundle.getMessage("ButtonSaveDefaults"));
    JTextField lengthField = new JTextField(10);
    JRadioButton lengthUnitInches = new JRadioButton(Bundle.getMessage("in"));
    JRadioButton lengthUnitMm = new JRadioButton(Bundle.getMessage("mm"));
    ButtonGroup lengthUnit = new ButtonGroup();
    JTextField sensorDelay = new JTextField(5);
    JTextField runTimeout = new JTextField(5);
    JTextField speedStepTest = new JTextField(5);
    JTextField speedStepTestFwd = new JTextField(10);
    JTextField speedStepTestRev = new JTextField(10);
    JTextField speedStepFrom = new JTextField(5);
    JTextField speedStepTo = new JTextField(5);
    JTextField speedStepIncr = new JTextField(5);
    JTextField repeatLowestSteps = new JTextField(5);
    JTextField repeatTimes = new JTextField(5);
    MakeLabelPanel labelSpeedStepIncrement;
    JLabel warrentScaleLabel = new JLabel();

    // Start or finish sensor
    BeanSelectCreatePanel<Sensor> sensorAPanel = new BeanSelectCreatePanel<>(InstanceManager.sensorManagerInstance(), null);

    // Finish or start sensor
    BeanSelectCreatePanel<Sensor> sensorBPanel = new BeanSelectCreatePanel<>(InstanceManager.sensorManagerInstance(), null);

    // Block sensor
    BeanSelectCreatePanel<Sensor> sensorCPanel = new BeanSelectCreatePanel<>(InstanceManager.sensorManagerInstance(), null);

    RosterEntryComboBox reBox = new RosterEntryComboBox();
    JLabel throttleStatus = new JLabel();

    SpeedProfileTable table = null;
    boolean profile = false;
    boolean test = false;
    boolean braking = false;
    boolean matching = false;
    final SpeedMatchPanel matchPanel = new SpeedMatchPanel();
    SpeedMatch speedMatch = null;
    private SpeedMatch.Options matchOptions = null;
    private List<Float> brakingSettings = new ArrayList<>();
    private BrakingTest brakingTest = null;
    float testSpeedFwd = 0.0f;
    float testSpeedRev = 0.0f;
    boolean save = false;

    private final JLabel sourceLabel;

    /*
     * Capture changes in speed steps
     */
    private final PropertyChangeListener throttleListener = new PropertyChangeListener() {
        @Override
        public void propertyChange(PropertyChangeEvent evt) {
            if (evt == null) {
                return;
            }
            if (Throttle.SPEEDSTEPS.compareTo(evt.getPropertyName()) == 0) {
                 throttleSpeedSteps = ((SpeedStepMode) evt.getNewValue()).numSteps;
                 log.debug("propertyChange: {} ",Throttle.SPEEDSTEPS);
            }
        }
    };

    public SpeedProfilePanel() {
        JPanel main = new JPanel();

        GridBagLayout gb = new GridBagLayout();
        GridBagConstraints c = new GridBagConstraints();
        main.setLayout(gb);
        int gridRow = 0;
        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 1.0;
        c.anchor = GridBagConstraints.CENTER;
        JLabel label = new JLabel(Bundle.getMessage("LabelLengthOfBlock"));
        JPanel lengthPanel = new JPanel();
        lengthUnitMm.setActionCommand("MM");
        lengthUnitInches.setActionCommand("IN");
        lengthPanel.add(lengthField);
        lengthUnit.add(lengthUnitMm);
        lengthUnit.add(lengthUnitInches);
        lengthPanel.add(lengthUnitMm);
        lengthPanel.add(lengthUnitMm);
        lengthPanel.add(lengthUnitInches);
        addRow(main, gb, c, gridRow++, label, lengthPanel);
        label = new JLabel(Bundle.getMessage("LabelSensorDelay"));
        addRow(main, gb, c, gridRow++, label, sensorDelay);
        label = new JLabel(Bundle.getMessage("MakeLabel", Bundle.getMessage("LabelRunTimeout")));
        runTimeout.setToolTipText(Bundle.getMessage("RunTimeoutToolTip"));
        addRow(main, gb, c, gridRow++, label, runTimeout);
        label = new JLabel("");
        createSensorsCheckBox.setToolTipText(Bundle.getMessage("CreateSensorsIfNotDefinedHint"));
        addRow(main, gb, c, gridRow++, label, createSensorsCheckBox);
        label = new JLabel(Bundle.getMessage("MakeLabel", Bundle.getMessage("LabelStartSensor")));
        addRow(main, gb, c, gridRow++, label, sensorAPanel);
        label = new JLabel(Bundle.getMessage("MakeLabel", Bundle.getMessage("LabelBlockSensor")));
        addRow(main, gb, c, gridRow++, label, sensorCPanel);
        label = new JLabel(Bundle.getMessage("MakeLabel", Bundle.getMessage("LabelFinishSensor")));
        addRow(main, gb, c, gridRow++, label, sensorBPanel);
        label = new JLabel(Bundle.getMessage("LabelSelectRoster"));
        JPanel left = makePadPanel(label);
        JPanel right = makePadPanel(reBox);
        addRow(main, gb, c, gridRow++, left, right);
        label = new JLabel(Bundle.getMessage("LabelThrottleType"));
        left = makePadPanel(label);
        right = makePadPanel(throttleStatus);
        throttleStatus.setText("");
        addRow(main, gb, c, gridRow++, left, right);
        JPanel panelViews = new JPanel();
        panelViews.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleView")));
        panelViews.setLayout(new BoxLayout(panelViews, BoxLayout.LINE_AXIS));
        panelViews.add(clearNewDataButton);
        panelViews.add(viewNewButton);
        panelViews.add(viewMergedButton);
        panelViews.add(viewButton);
        panelViews.add(viewRepeatsButton);
        left = makePadPanel(panelViews);
        JPanel panelProfileControl = new JPanel();
        panelProfileControl.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("ButtonProfile")));
        panelProfileControl.setLayout(new BoxLayout(panelProfileControl, BoxLayout.LINE_AXIS));
        panelProfileControl.add(profileButton);
        panelProfileControl.add(cancelButton);
        right = makePadPanel(panelProfileControl);
        addRow(main, gb, c, gridRow++, left, right);

        left = new JPanel();
        left.add(Box.createRigidArea(new java.awt.Dimension(20, 10)));
        left.setLayout(new BoxLayout(left, BoxLayout.PAGE_AXIS));
        left.add(new MakeLabelPanel("LabelStartStep", speedStepFrom));
        speedStepFrom.setToolTipText(Bundle.getMessage("StartStepToolTip"));
        left.add(new MakeLabelPanel("LabelFinishStep", speedStepTo));
        speedStepTo.setToolTipText(Bundle.getMessage("FinishStepToolTip"));
        // we will be updating this one, so we need to save it.
        labelSpeedStepIncrement = new MakeLabelPanel("LabelStepIncr", speedStepIncr);
        left.add(labelSpeedStepIncrement);
        speedStepIncr.setToolTipText(Bundle.getMessage("StepIncrToolTip"));
        left.add(useCurrentSpeedStepsCheckBox);
        left.add(new MakeLabelPanel("LabelRepeatLowestSteps", repeatLowestSteps));
        repeatLowestSteps.setToolTipText(Bundle.getMessage("RepeatLowestStepsToolTip"));
        left.add(new MakeLabelPanel("LabelRepeatTimes", repeatTimes));
        repeatTimes.setToolTipText(Bundle.getMessage("RepeatTimesToolTip"));
        right = matchPanel;
        addRow(main, gb, c, gridRow++, left, right);


        JPanel testDataPanel = new JPanel();
        testDataPanel.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TestProfileData")));
        testDataPanel.setLayout(new BoxLayout(testDataPanel, BoxLayout.LINE_AXIS));
        testDataPanel.add(new MakeLabelPanel("LabelTestStep", speedStepTest));
        speedStepTest.setToolTipText(Bundle.getMessage("StepTestToolTip"));
        speedStepTestFwd.setEditable(false);
        speedStepTestFwd.setPreferredSize(new JTextField("99999.99 WWWWW ").getPreferredSize());
        testDataPanel.add(new MakeLabelPanel("LabelTestStepFwd", speedStepTestFwd));
        speedStepTestFwd.setToolTipText(Bundle.getMessage("ForwardTestToolTip"));
        speedStepTestRev.setPreferredSize(new JTextField("99999.99 WWWWW ").getPreferredSize());
        speedStepTestRev.setEditable(false);
        testDataPanel.add(new MakeLabelPanel("LabelTestStepRev", speedStepTestRev));
        speedStepTestRev.setToolTipText(Bundle.getMessage("ReverseTestToolTip"));
        left = makePadPanel(testDataPanel);

        JPanel testProfileControl = new JPanel();
        testProfileControl.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleTestProfile")));
        testProfileControl.setLayout(new BoxLayout(testProfileControl, BoxLayout.LINE_AXIS));
        testProfileControl.add(testButton);
        testProfileControl.add(testCancelButton);
        right = makePadPanel(testProfileControl);

        addRow(main, gb, c, gridRow++, left, right);

        JPanel brakingDataPanel = new JPanel();
        brakingDataPanel.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleBrakingData")));
        brakingDataPanel.setLayout(new BoxLayout(brakingDataPanel, BoxLayout.LINE_AXIS));
        brakingDataPanel.add(new MakeLabelPanel("LabelBrakingSpeeds", brakingSpeeds));
        brakingSpeeds.setToolTipText(Bundle.getMessage("BrakingSpeedsToolTip"));
        left = makePadPanel(brakingDataPanel);
        JPanel brakingControl = new JPanel();
        brakingControl.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleBrakingTest")));
        brakingControl.setLayout(new BoxLayout(brakingControl, BoxLayout.LINE_AXIS));
        brakingControl.add(brakingButton);
        brakingButton.setToolTipText(Bundle.getMessage("BrakingTestToolTip"));
        brakingControl.add(brakingCancelButton);
        right = makePadPanel(brakingControl);
        addRow(main, gb, c, gridRow++, left, right);

        JPanel startDelayPanel = new JPanel();
        startDelayPanel.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleStartDelay")));
        startDelayPanel.setLayout(new BoxLayout(startDelayPanel, BoxLayout.LINE_AXIS));
        startDelayPanel.add(new MakeLabelPanel("LabelStartDelayForward", startDelayForward));
        startDelayPanel.add(new MakeLabelPanel("LabelStartDelayReverse", startDelayReverse));
        startDelayForward.setToolTipText(Bundle.getMessage("StartDelayToolTip"));
        startDelayReverse.setToolTipText(Bundle.getMessage("StartDelayToolTip"));
        left = makePadPanel(startDelayPanel);
        JPanel startDelayControl = new JPanel();
        startDelayControl.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleStartDelay")));
        startDelayControl.setLayout(new BoxLayout(startDelayControl, BoxLayout.LINE_AXIS));
        startDelayControl.add(startDelayFromDecoderButton);
        startDelayFromDecoderButton.setToolTipText(Bundle.getMessage("StartDelayFromDecoderToolTip"));
        startDelayControl.add(startDelayKeepButton);
        startDelayKeepButton.setToolTipText(Bundle.getMessage("StartDelayKeepToolTip"));
        right = makePadPanel(startDelayControl);
        addRow(main, gb, c, gridRow++, left, right);

        JPanel decoderStopPanel = new JPanel();
        decoderStopPanel.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleDecoderStop")));
        decoderStopPanel.setLayout(new BoxLayout(decoderStopPanel, BoxLayout.LINE_AXIS));
        decoderStopPanel.add(new MakeLabelPanel("LabelDecoderStopForward", decoderStopForward));
        decoderStopPanel.add(new MakeLabelPanel("LabelDecoderStopReverse", decoderStopReverse));
        decoderStopForward.setToolTipText(Bundle.getMessage("DecoderStopToolTip"));
        decoderStopReverse.setToolTipText(Bundle.getMessage("DecoderStopToolTip"));
        left = makePadPanel(decoderStopPanel);
        JPanel decoderStopControl = new JPanel();
        decoderStopControl.setBorder(BorderFactory.createTitledBorder(Bundle.getMessage("TitleDecoderStop")));
        decoderStopControl.setLayout(new BoxLayout(decoderStopControl, BoxLayout.LINE_AXIS));
        decoderStopControl.add(decoderStopKeepButton);
        decoderStopKeepButton.setToolTipText(Bundle.getMessage("DecoderStopKeepToolTip"));
        right = makePadPanel(decoderStopControl);
        addRow(main, gb, c, gridRow++, left, right);

        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridx = 0;
        c.gridy = gridRow++;
        c.gridwidth = 2;
        sourceLabel = new JLabel("   ");
        sourceLabel.setBackground(Color.white);
        left = makePadPanel(sourceLabel);
        gb.setConstraints(left, c);
        main.add(left);

        WarrantPreferences preferences = WarrantPreferences.getDefault();
        warrentScaleLabel.setText(Bundle.getMessage("LabelLayoutScale") + " 1:" + Float.toString(preferences.getLayoutScale()));
        warrentScaleLabel.setBackground(Color.white);
        warrentScaleLabel.setToolTipText(Bundle.getMessage("LayoutScaleHint"));
        left = makePadPanel(warrentScaleLabel);
        c.gridy = gridRow++;
        gb.setConstraints(left, c);
        main.add(left);

        c.gridy = gridRow++;
        JPanel southBtnPanel = new JPanel();
        southBtnPanel.add(clearNewDataButton);
        southBtnPanel.add(updateProfileButton);
        southBtnPanel.add(replaceProfileButton);
        southBtnPanel.add(deleteProfileButton);
        southBtnPanel.add(saveDefaultsButton);
        main.add(southBtnPanel, c);

        add(main, BorderLayout.CENTER);
        useCurrentSpeedStepsCheckBox.addActionListener((ActionEvent e) -> {
            useCurrentSpeedSteps = ((JCheckBox) e.getSource()).isSelected();
            speedStepFrom.setEnabled(!useCurrentSpeedSteps);
            speedStepIncr.setEnabled(!useCurrentSpeedSteps);
            speedStepTo.setEnabled(!useCurrentSpeedSteps);
        });
        DocumentListener docListener = new DocumentListener() {
            @Override
            public void changedUpdate(DocumentEvent e) {
                warn();
              }
            @Override
              public void removeUpdate(DocumentEvent e) {
                warn();
              }
            @Override
              public void insertUpdate(DocumentEvent e) {
                warn();
              }
              public void warn() {
                  int sf;
                  int st;
                  try {
                      sf =Integer.parseInt(speedStepFrom.getText());
                  } catch(NumberFormatException ex) {
                      sf = 0;
                  }
                  try {
                      st =Integer.parseInt(speedStepTo.getText());
                  } catch(NumberFormatException ex) {
                      st = 128;
                  }

                  if (st > sf) {
                      labelSpeedStepIncrement.updateLabel(Bundle.getMessage("LabelStepIncr"));
                  } else {
                      labelSpeedStepIncrement.updateLabel(Bundle.getMessage("LabelStepDecr"));
                  }
              }
        };

        speedStepFrom.getDocument().addDocumentListener(docListener);
        speedStepTo.getDocument().addDocumentListener(docListener);

        reBox.addActionListener(e -> {
            getSpeedSteps();
            showStartDelay();
        });
        startDelayFromDecoderButton.addActionListener((ActionEvent e) -> {
            startDelayFromDecoder();
        });
        startDelayKeepButton.addActionListener((ActionEvent e) -> {
            keepStartDelay();
        });
        decoderStopKeepButton.addActionListener((ActionEvent e) -> {
            keepDecoderStopDistance();
        });
        profileButton.addActionListener((ActionEvent e) -> {
            profile = true;
            setupProfile();
        });
        cancelButton.addActionListener((ActionEvent e) -> {
            cancelButton();
        });
        testButton.addActionListener((ActionEvent e) -> {
            test = true;
            testButton();
        });
        testCancelButton.addActionListener((ActionEvent e) -> {
            cancelButton();
        });
        brakingButton.addActionListener((ActionEvent e) -> {
            brakingSettings = parseBrakingSpeeds(brakingSpeeds.getText());
            if (brakingSettings.isEmpty()) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorBrakingSpeeds"));
                return;
            }
            braking = true;
            setupProfile();
        });
        brakingCancelButton.addActionListener((ActionEvent e) -> {
            cancelButton();
        });
        matchPanel.matchButton.addActionListener((ActionEvent e) -> {
            matchButton();
        });
        matchPanel.stopButton.addActionListener((ActionEvent e) -> {
            cancelButton();
        });
        viewButton.addActionListener((ActionEvent e) -> {
            viewRosterProfileData();
        });

        viewNewButton.addActionListener((ActionEvent e) -> {
            viewNewProfileData();
        });

        viewRepeatsButton.addActionListener((ActionEvent e) -> {
            viewRepeats();
        });

        saveDefaultsButton.addActionListener((ActionEvent e) -> {
            doSaveSettings();
        });
        clearNewDataButton.addActionListener((ActionEvent e) -> {
            clearNewData();
        });
        viewMergedButton.addActionListener((ActionEvent e) -> {
            viewMergedData();
        });
        updateProfileButton.addActionListener((ActionEvent e) -> {
            updateSpeedProfileWithResults();
        });
        replaceProfileButton.addActionListener((ActionEvent e) -> {
            removeSpeedProfile();
            updateSpeedProfileWithResults();
        });
        deleteProfileButton.addActionListener((ActionEvent e) -> {
            removeSpeedProfile();
        });

        setButtonStates(true);
        // Attempt to reload last values */
        doLoad();

    }

    static void addRow(JPanel main, GridBagLayout gb, GridBagConstraints c, int row, Component left, Component right) {
        c.gridx = 0;
        c.gridy = row;
        gb.setConstraints(left, c);
        main.add(left);
        c.gridx = 1;
        gb.setConstraints(right, c);
        main.add(right);
    }

    static JPanel makePadPanel(Component comp) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.PAGE_AXIS));
        panel.add(Box.createRigidArea(new java.awt.Dimension(20, 20)));
        panel.add(comp);
        return panel;
    }

    private static class MakeLabelPanel extends JPanel
    {
        private final Component comp;
        private final JLabel label;
        public MakeLabelPanel (String text, Component comp) {
            this.comp = comp;
            this.label = new JLabel(Bundle.getMessage(text));
            this.setLayout(new BoxLayout(this, BoxLayout.LINE_AXIS));
            this.add(this.label);
            this.add(this.comp);
        }
        public void updateLabel(String text) {
            this.label.setText(text);
        }
    }

    SensorDetails sensorA;
    SensorDetails sensorB;
    RosterEntry re;
    DccThrottle t;
    int throttleSpeedSteps;
    int finishSpeedStep;
    protected int stepIncr;
    protected int profileStep;
    protected float profileSpeed;
    protected float profileIncrement;
    protected int profileSpeedStepMode;
    protected float profileSensorDelay;
    protected float profileBlockLength;
    protected boolean useCurrentSpeedSteps;
    protected int useCurrentSpeedSteps_index;
    protected List<Integer> speedSettingsToUse;

    protected float profileSpeedAtStart;

    /** Repeats of each of the lowest steps, when the number is not given. */
    static final int DEFAULT_REPEATS = 3;
    /** The most repeats of each of the lowest steps. */
    static final int MAX_REPEATS = 99;
    /** How many of the lowest steps to repeat at the end of a profile; 0 for none. */
    protected int repeatCount;
    /** How many times to repeat each of them. */
    protected int repeatEach;
    /** The runs made in the profile so far, before any repeats. */
    private final List<SpeedStepRepeats.Run> profiledRuns = new ArrayList<>();
    /** The runs that repeat the lowest steps; null until the profile itself is done. */
    private List<SpeedStepRepeats.Run> repeatRuns = null;
    private int repeatIndex = 0;
    /** The speeds measured for the repeated steps in the last profile. */
    final SpeedStepRepeats repeats = new SpeedStepRepeats();

    void setupProfile() {
        String text;
        finishSpeedStep = 0;
        stepIncr = 1;
        profileStep = 1;
        profileSensorDelay = 0.0f;
        useCurrentSpeedSteps = useCurrentSpeedStepsCheckBox.isSelected();
        useCurrentSpeedSteps_index = 0;
        speedSettingsToUse = new ArrayList<Integer>();
        try {
            profileBlockLength = Float.parseFloat(lengthField.getText());
            if (lengthUnit.getSelection() != null && "IN".equals(lengthUnit.getSelection().getActionCommand())) {
                profileBlockLength = profileBlockLength * 25.4f ;
            }
        } catch (NumberFormatException e) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorLengthInvalid"));
            return;
        }
        text = sensorDelay.getText();
        if (text != null && text.trim().length() > 0) {
            try {
                profileSensorDelay = Float.parseFloat(sensorDelay.getText());
            } catch (Exception e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSensorDelayInvalid"));
                return;
            }
        }
        runTimeoutSeconds = 0;
        text = runTimeout.getText();
        if (text != null && text.trim().length() > 0) {
            runTimeoutSeconds = parseRepeat(text, 1, MAX_RUN_TIMEOUT, "LabelRunTimeout");
            if (runTimeoutSeconds < 0) {
                runTimeoutSeconds = 0;
                return;
            }
        }
        setButtonStates(false);
        if (sensorA == null) {
            try {
                sensorA = new SensorDetails(sensorAPanel.getNamedBean());
            } catch (JmriException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSensorNotFound", Bundle.getMessage("LabelStartSensor")));
                setButtonStates(true);
                return;
            }
        } else {
            Sensor tmpSen;
            try {
                tmpSen = sensorAPanel.getNamedBean();
            } catch (JmriException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSensorNotFound", Bundle.getMessage("LabelStartSensor")));
                setButtonStates(true);
                return;
            }
            if (tmpSen != sensorA.getSensor()) {
                sensorA.resetDetails();
                sensorA = new SensorDetails(tmpSen);
            }
        }
        if (sensorB == null) {
            try {
                sensorB = new SensorDetails(sensorBPanel.getNamedBean());
            } catch (JmriException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSensorNotFound", Bundle.getMessage("LabelFinishSensor")));
                setButtonStates(true);
                return;
            }

        } else {
            Sensor tmpSen = null;
            try {
                tmpSen = sensorBPanel.getNamedBean();
            } catch (JmriException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSensorNotFound", Bundle.getMessage("LabelFinishSensor")));
                setButtonStates(true);
                return;
            }
            if (tmpSen != sensorB.getSensor()) {
                sensorB.resetDetails();
                sensorB = new SensorDetails(tmpSen);
            }
        }
        if (middleBlockSensor == null) {
            try {
                middleBlockSensor = new SensorDetails(sensorCPanel.getNamedBean());
            } catch (JmriException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSensorNotFound", Bundle.getMessage("LabelBlockSensor")));
                setButtonStates(true);
                return;
            }
        } else {
            Sensor tmpSen;
            try {
                tmpSen = sensorCPanel.getNamedBean();
            } catch (JmriException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSensorNotFound", Bundle.getMessage("LabelBlockSensor")));
                setButtonStates(true);
                return;
            }
            if (tmpSen != middleBlockSensor.getSensor()) {
                middleBlockSensor.resetDetails();
                middleBlockSensor = new SensorDetails(tmpSen);
            }
        }
        if ( re == null ) {
        //if (reBox.getSelectedRosterEntries().length == 0) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorNoRosterSelected"));
            log.warn("No Roster Entry selected.");
            setButtonStates(true);
            return;
        }
        if (braking && (re.getSpeedProfile() == null || !re.getSpeedProfile().hasForwardSpeeds()
                || !re.getSpeedProfile().hasReverseSpeeds())) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorBrakingNoProfile"));
            setButtonStates(true);
            return;
        }

        text = speedStepFrom.getText();
        if (text != null && text.trim().length() > 0) {
            try {
                profileStep = Integer.parseInt(text);
                if (!speedStepNumOK(profileStep, "LabelStartStep")) {
                    setButtonStates(true);
                    return;
                }
            } catch (NumberFormatException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSpeedStep", Bundle.getMessage("LabelStartStep")));
                setButtonStates(true);
                return;
            }
        }
        text = speedStepTo.getText();
        if (text != null && text.trim().length() > 0) {
            try {
                finishSpeedStep = Integer.parseInt(text);
                if (!speedStepNumOK(finishSpeedStep, "LabelFinishStep")) {
                    setButtonStates(true);
                    return;
                }
            } catch (NumberFormatException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSpeedStep", Bundle.getMessage("LabelFinishStep")));
                setButtonStates(true);
                return;
            }
        } else {
            finishSpeedStep = throttleSpeedSteps;
        }
        text = speedStepIncr.getText();
        if (text != null && text.trim().length() > 0) {
            try {
                stepIncr = Integer.parseInt(text);
            } catch (NumberFormatException e) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSpeedStep", Bundle.getMessage("LabelStepIncr")));
                setButtonStates(true);
                return;
            }
            // just incase someone uses the old way.
            stepIncr = Math.abs(stepIncr);
            if (!speedStepNumOK(stepIncr, "LabelStepIncr")) {
                setButtonStates(true);
                return;
            }
            // now set the increment negative if required.
            if (profileStep > finishSpeedStep ) {
                stepIncr *= -1;
            }
        } else {
            speedSettingsToUse = new ArrayList<Integer>();
            for ( var speedEntry : speeds.entrySet() ) {
                speedSettingsToUse.add(speedEntry.getKey());
            }
        }
        repeatCount = 0;
        repeatEach = DEFAULT_REPEATS;
        profiledRuns.clear();
        repeatRuns = null;
        repeatIndex = 0;
        if (profile) {
            text = repeatLowestSteps.getText();
            if (text != null && text.trim().length() > 0) {
                repeatCount = parseRepeat(text, 0, throttleSpeedSteps, "LabelRepeatLowestSteps");
                if (repeatCount < 0) {
                    return;
                }
            }
            text = repeatTimes.getText();
            if (repeatCount > 0 && text != null && text.trim().length() > 0) {
                repeatEach = parseRepeat(text, 1, MAX_REPEATS, "LabelRepeatTimes");
                if (repeatEach < 0) {
                    return;
                }
            }
            repeats.clear();
        }
        throttleState = 0;
        if (re.getSpeedProfile() != null
                && re.getSpeedProfile().getProfileSpeeds() != null
                && !re.getSpeedProfile().getProfileSpeeds().entrySet().isEmpty()) {
            for ( var speedEntry : re.getSpeedProfile().getProfileSpeeds().entrySet() ) {
                speedSettingsToUse.add(speedEntry.getKey());
            }
        }
        boolean ok = InstanceManager.throttleManagerInstance().requestThrottle(re, this, true); // we have a mechanism for steal / share
        if (!ok) {
            log.warn("Throttle for locomotive {} could not be set up.", re.getId());
            setButtonStates(true);
            return;
        }
        boolean match = matching;
        // Wait for throttle be correct and then run the profile
        jmri.util.ThreadingUtil.newThread(new Runnable() {
                @Override
                public void run() {
                    int count = 0;
                    int trys = 10;
                    while (throttleState == 0 && count < trys) {
                        try {
                            Thread.sleep(1000);
                            log.debug("Wait");
                        } catch (InterruptedException ex) {
                            log.warn("Throttle for locomotive {} could not be set up.", re.getId());
                            setButtonStates(true);
                            return;
                        }
                        count++;
                    }
                    log.debug("Run");
                    if (throttleState != 1) {
                        log.warn("No Throttle, Aborting");
                        setButtonStates(true);
                        return;
                    }
                    if (match) {
                        jmri.util.ThreadingUtil.runOnGUI(() -> runSpeedMatch());
                        return;
                    }
                    if (braking) {
                        jmri.util.ThreadingUtil.runOnGUI(() -> runBrakingTest());
                        return;
                    }
                    runProfile();
                }
            }).start();

    }

    /**
     * Read a number of repeats, showing an error if it is not valid.
     *
     * @param text  the text entered
     * @param min   the least valid number
     * @param max   the greatest valid number
     * @param label the key of the field's label
     * @return the number, or -1 if it is not valid
     */
    private int parseRepeat(String text, int min, int max, String label) {
        int n;
        try {
            n = Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            n = -1;
        }
        if (n < min || n > max) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorRepeatCount", Bundle.getMessage(label), min, max));
            setButtonStates(true);
            return -1;
        }
        return n;
    }

    boolean speedStepNumOK(int num, String step) {
        if (num < 1 || num > throttleSpeedSteps ) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSpeedStep", Bundle.getMessage(step), throttleSpeedSteps));
            setButtonStates(true);
            return false;
        }
        return true;
    }

    private volatile int throttleState = 0;   // zero waiting, -1 no throttle (message already shown), 1

    void getSpeedSteps() {
        if (! (reBox.getSelectedItem() instanceof RosterEntry)) {
            throttleStatus.setText("");
            return;
        }
        re = (RosterEntry)reBox.getSelectedItem();
        // release existing throttle if present
        throttleState = 0;
        throttleStatus.setText(Bundle.getMessage("ThrottleAcquiring"));
        boolean ok = InstanceManager.throttleManagerInstance().requestThrottle(re, this, true); // we have a mechanism for steal / share
        if (!ok) {
            throttleStatus.setText(Bundle.getMessage("ThrottleErrorNotAquired"));
            log.warn("Throttle for locomotive {} could not be set up.", re.getId());
            setButtonStates(true);
            return;
        }
        // Wait for throttle and set up maxspeedsteps
        jmri.util.ThreadingUtil.newThread(new Runnable() {
            @Override
            public void run() {
                int count = 0;
                int trys = 10;
                while (throttleState == 0 && count < trys) {
                    try {
                        Thread.sleep(1000);
                        log.debug("Wait");
                    } catch (InterruptedException ex) {
                        log.warn("Throttle for locomotive {} could not be set up.", re.getId());
                        return;
                    }
                    count++;
                }
                log.debug("Run");
                if (throttleState != 1) {
                    log.warn("No Throttle, Aborting");
                    setButtonStates(true);
                    return;
                }
                throttleSpeedSteps = t.getSpeedStepMode().numSteps;
                throttleStatus.setText(Bundle.getMessage("ThrottleAcquired",t.getLocoAddress(),throttleSpeedSteps));
                releaseThrottle();
            }
        }).start();

    }

    @Override
    public void notifyThrottleFound(DccThrottle _throttle) {
        t = _throttle;
        if (t == null) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorThrottleNotFound"));
            log.warn("null throttle returned for train {} during automatic initialization.", re.getId());
            setButtonStates(true);
            throttleState = -1;
            return;
        }
        if (log.isDebugEnabled()) {
            log.debug("throttle address = {}", t.getLocoAddress().toString());
        }
        t.addPropertyChangeListener(throttleListener);
        throttleState = 1;
    }

    private void runProfile() {
        if (!useCurrentSpeedSteps) {
            SpeedStepMode speedStepMode = t.getSpeedStepMode();
            profileIncrement = t.getSpeedIncrement();
            profileSpeedStepMode = speedStepMode.numSteps;
            if (finishSpeedStep == 0) {
                if (profileIncrement < 0) {
                    finishSpeedStep = 2;
                } else {
                    finishSpeedStep = profileSpeedStepMode;
                }
            }
            log.debug("Speed step mode {}", profileSpeedStepMode);
            profileSpeedAtStart= Math.min(finishSpeedStep, profileStep) * profileIncrement ;
            profileSpeed = profileIncrement * profileStep;
        } else {
            profileSpeed = (float)speedSettingsToUse.get(useCurrentSpeedSteps_index)/1000;
            profileSpeedAtStart = profileSpeed;
        }
        if (profile) {
            startSensor = middleBlockSensor.getSensor();
            finishSensor = sensorB.getSensor();
            startListener = (PropertyChangeEvent e) -> {
                if (e.getPropertyName().equals("KnownState")) {
                    if (((Integer) e.getNewValue()) == Sensor.ACTIVE) {
                        startTiming();
                    }
                    if (((Integer) e.getNewValue()) == Sensor.INACTIVE) {
                        stopLoco();
                    }
                }
            };
            finishListener = (PropertyChangeEvent e) -> {
                if (e.getPropertyName().equals("KnownState")) {
                    if (((Integer) e.getNewValue()) == Sensor.ACTIVE) {
                        stopCurrentSpeedStep();
                    }
                }
            };

            isForward = true;
            startProfile();
        } else {
            // Speed test.
            // Once back and forth
            stepIncr = 1;
            profileStep = Integer.parseInt(speedStepTest.getText());
            finishSpeedStep = profileStep;
            profileSpeed = profileIncrement * profileStep;
            startSensor = middleBlockSensor.getSensor();
            finishSensor = sensorB.getSensor();
            startListener = (PropertyChangeEvent e) -> {
                if (e.getPropertyName().equals("KnownState")) {
                    if (((Integer) e.getNewValue()) == Sensor.ACTIVE) {
                        startTiming();
                    }
                    if (((Integer) e.getNewValue()) == Sensor.INACTIVE) {
                        stopLoco();
                    }
                }
            };
            finishListener = (PropertyChangeEvent e) -> {
                if (e.getPropertyName().equals("KnownState")) {
                    if (((Integer) e.getNewValue()) == Sensor.ACTIVE) {
                        stopCurrentSpeedStep();
                    }
                }
            };

            isForward = true;
            startProfile();
        }
    }

    final void setButtonStates(boolean state) {
        cancelButton.setEnabled(!state);
        profileButton.setEnabled(state);
        testButton.setEnabled(state);
        testCancelButton.setEnabled(!state);
        brakingButton.setEnabled(state);
        brakingCancelButton.setEnabled(!state);
        matchPanel.setRunning(!state);
        viewButton.setEnabled(state);
        deleteProfileButton.setEnabled(state);
        viewRepeatsButton.setEnabled(state && repeats.hasRepeats());
        if (state && !speeds.isEmpty()) {
            viewNewButton.setEnabled(true);
            viewMergedButton.setEnabled(true);
            replaceProfileButton.setEnabled(true);
            updateProfileButton.setEnabled(true);
            clearNewDataButton.setEnabled(true);
        } else {
            viewNewButton.setEnabled(false);
            viewMergedButton.setEnabled(false);
            replaceProfileButton.setEnabled(false);
            updateProfileButton.setEnabled(false);
            clearNewDataButton.setEnabled(false);
        }
        if (state) {
            sourceLabel.setText("   ");
            profile = false;
            test = false;
            braking = false;
            matching = false;
        }
        if (sensorA != null) {
            sensorA.resetDetails();
        }
        if (sensorB != null) {
            sensorB.resetDetails();
        }
        if (middleBlockSensor != null) {
            middleBlockSensor.resetDetails();
        }
    }

    @Override
    public void notifyFailedThrottleRequest(jmri.LocoAddress address, String reason) {
        throttleStatus.setText(Bundle.getMessage("ThrottleErrorNotAquiredWithReason", reason));
        JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorFailThrottleRequest"));
        log.error("Throttle request for {} failed because {}", address, reason);
        setButtonStates(true);
        throttleState = -1;
    }

    /**
    * Profiling on a stolen or shared throttle is invalid
    * <p>
    * {@inheritDoc}
    */
    @Override
    public void notifyDecisionRequired(jmri.LocoAddress address, DecisionType question) {
        JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorNoStealing"));
        throttleStatus.setText(Bundle.getMessage("ErrorNoStealing"));
        InstanceManager.throttleManagerInstance().cancelThrottleRequest(address, this);
        setButtonStates(true);
        throttleState = -1;
    }

    PropertyChangeListener startListener = null;
    PropertyChangeListener finishListener = null;
    PropertyChangeListener middleListener = null;

    Sensor startSensor;
    Sensor finishSensor;
    SensorDetails middleBlockSensor;

    void startProfile() {
        stepCalculated = false;
        sourceLabel.setText(Bundle.getMessage("StatusLabelNextRun"));
        if (isForward) {
            finishSensor = sensorB.getSensor();
        } else {
            finishSensor = sensorA.getSensor();
        }
        startSensor = middleBlockSensor.getSensor();
        startSensor.addPropertyChangeListener(startListener);
        finishSensor.addPropertyChangeListener(finishListener);
        t.setIsForward(!isForward);
        // this switching back and forward helps if the throttle was stolen.
        // the sleeps are needed as some systems dont like a speed setting right after a direction setting.
        // If we had guarenteed access to the Dispatcher frame we could use
        // Thread.sleep(InstanceManager.getDefault(DispatcherFrame.class).getMinThrottleInterval() * 2)
        try {
            Thread.sleep(250);
        } catch (InterruptedException e) {
            // Nothing I can do.
        }

        t.setIsForward(isForward);
        try {
            Thread.sleep(250);
        } catch (InterruptedException e) {
            // Nothing I can do.
        }

        log.debug("Set speed to [{}] isForward [{}] Increment [{}] Step [{}] SpeedStepMode [{}]",
                profileSpeed, isForward, profileIncrement, profileStep, profileSpeedStepMode);
        t.setSpeedSetting(profileSpeed);
        sourceLabel.setText(Bundle.getMessage("StatusLabelBlockToGoActive"));
        startRunTimer("TimedOutReaching", startSensor);
    }

    boolean isForward = true;

    void startTiming() {
        startTime = System.nanoTime();
        startRunTimer("TimedOutReaching", finishSensor);
        if (repeatRuns != null) {
            sourceLabel.setText(Bundle.getMessage("StatusLabelRepeatRun",
                (isForward ? Bundle.getMessage("LabelTestStepFwd") : Bundle.getMessage("LabelTestStepRev")),
                (profileStep > 0 ? Integer.toString(profileStep) : Float.toString(profileSpeed * 100.0f) + "%"),
                repeatIndex + 1, repeatRuns.size()));
        } else if (!useCurrentSpeedSteps) {
            sourceLabel.setText(Bundle.getMessage("StatusLabelCurrentRun",
                (isForward ? Bundle.getMessage("LabelTestStepFwd") : Bundle.getMessage("LabelTestStepRev")),
                profileStep, finishSpeedStep));
        } else {
            sourceLabel.setText(Bundle.getMessage("StatusLabelCurrentRun",
                    (isForward ? Bundle.getMessage("LabelTestStepFwd") : Bundle.getMessage("LabelTestStepRev")),
                    Float.toString(profileSpeed*100.0f) + "%", Float.toString((float)speedSettingsToUse.get(speedSettingsToUse.size()-1)/10)+"%"));
        }
    }

    boolean stepCalculated = false;

    void stopCurrentSpeedStep() {
        finishTime = System.nanoTime();
        stepCalculated = true;
        finishSensor.removePropertyChangeListener(finishListener);
        sourceLabel.setText(Bundle.getMessage("StatusLabelCalculating"));
        if (profileSpeed/2 > profileSpeedAtStart) {
            log.debug("Divide by [{}] [{}]",profileSpeed/2,profileSpeedAtStart);
            t.setSpeedSetting(profileSpeed / 2);
        } else {
            t.setSpeedSetting(profileSpeedAtStart);
        }

        calculateSpeed();
        sourceLabel.setText(Bundle.getMessage("StatusLabelWaitingToClear"));
        startRunTimer("TimedOutClearing", startSensor);
    }

    void stopLoco() {

        if (!stepCalculated) {
            return;
        }
        stopRunTimer();

        startSensor.removePropertyChangeListener(startListener);
        finishSensor.removePropertyChangeListener(finishListener);

        isForward = !isForward;
        // Increment and test
        if (isForward && repeatRuns != null) {
            // repeating the lowest steps
            repeatIndex++;
            if (repeatIndex >= repeatRuns.size()) {
                finishProfile();
                return;
            }
            setRun(repeatRuns.get(repeatIndex));
        } else if (isForward) {
            if (profile) {
                profiledRuns.add(currentRun());
            }
            if (!useCurrentSpeedSteps) {
                profileSpeed = profileIncrement * stepIncr + profileSpeed;
                profileStep += stepIncr;
            } else {
               useCurrentSpeedSteps_index++;
               if (useCurrentSpeedSteps_index < speedSettingsToUse.size()) {
                   profileSpeed = (float)speedSettingsToUse.get(useCurrentSpeedSteps_index)/1000;
               }
            }
            if (( !useCurrentSpeedSteps && stepIncr > 0  && profileStep > finishSpeedStep)
                    || ( !useCurrentSpeedSteps && stepIncr < 0  && profileStep < finishSpeedStep)
                    || (useCurrentSpeedSteps && useCurrentSpeedSteps_index >= speedSettingsToUse.size())) {
                List<SpeedStepRepeats.Run> runs = profile && repeatCount > 0
                        ? SpeedStepRepeats.plan(profiledRuns, repeatCount, repeatEach)
                        : new ArrayList<>();
                if (runs.isEmpty()) {
                    finishProfile();
                    return;
                }
                // the profile is done: repeat its lowest steps, now the loco is warm
                repeatRuns = runs;
                repeatIndex = 0;
                setRun(repeatRuns.get(0));
            }
        }
        // Loco may have been brought to half-speed in stopCurrentSpeedStep, so wait for that to take effect then stop & restart
        javax.swing.Timer stopTimer = new javax.swing.Timer(2500, new java.awt.event.ActionListener() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {

                // finally command the stop
                t.setSpeedSetting(0.0f);
                // and a second later, restart going the other way
                javax.swing.Timer restartTimer = new javax.swing.Timer(1000, new java.awt.event.ActionListener() {
                    @Override
                    public void actionPerformed(java.awt.event.ActionEvent e) {
                        startProfile();
                    }
                });
                restartTimer.setRepeats(false);
                restartTimer.start();
            }
        });
        stopTimer.setRepeats(false);
        stopTimer.start();
    }

    /**
     * Stop the loco and finish a profile or test.
     */
    private void finishProfile() {
        stopRunTimer();
        t.setSpeedSetting(0.0f);
        boolean profiled = profile;
        if (!profile) {
            // there are only the 2 fields on screen to be updated after a test
            speedStepTestFwd.setText(RosterSpeedProfile.convertMMSToScaleSpeedWithUnits(testSpeedFwd,true));
            speedStepTestRev.setText(RosterSpeedProfile.convertMMSToScaleSpeedWithUnits(testSpeedRev,true));
        }
        releaseThrottle();
        repeatRuns = null;
        setButtonStates(true);
        if (profiled) {
            notRising = speedsNotRising(speeds);
            if (!notRising.isEmpty()) {
                sourceLabel.setText(Bundle.getMessage("SpeedsNotRising", String.join(", ", notRising)));
            }
        }
    }

    /** The longest time-out for one sensor, in seconds. */
    static final int MAX_RUN_TIMEOUT = 3600;

    /** How long to wait for each sensor, in seconds; 0 waits for ever. */
    int runTimeoutSeconds = 0;

    /** The time-out of the sensor being waited for, if any. */
    private javax.swing.Timer runTimer = null;

    /** Why the last profile or test was stopped by its time-out, or null. */
    String timedOut = null;

    /** The speeds of the last profile that are no faster than a lower setting's. */
    List<String> notRising = new ArrayList<>();

    /**
     * Wait for a sensor for no longer than the time-out, if one is set.
     *
     * @param key    the message to show if it times out
     * @param sensor the sensor waited for
     */
    private void startRunTimer(String key, Sensor sensor) {
        stopRunTimer();
        timedOut = null;
        if (runTimeoutSeconds <= 0) {
            return;
        }
        int seconds = runTimeoutSeconds;
        String name = sensor == null ? "" : sensor.getDisplayName();
        runTimer = new javax.swing.Timer(seconds * 1000, e -> runTimedOut(Bundle.getMessage(key, name, seconds)));
        runTimer.setRepeats(false);
        runTimer.start();
    }

    private void stopRunTimer() {
        if (runTimer != null) {
            runTimer.stop();
            runTimer = null;
        }
    }

    /**
     * The loco didn't reach or clear a sensor in time: stop it, and end the
     * profile or test, keeping the speeds measured so far.
     *
     * @param why what was waited for
     */
    private void runTimedOut(String why) {
        runTimer = null;
        if (t == null) {
            return;
        }
        log.info("Speed profiling of {} stopped: {}", re == null ? "" : re.getId(), why);
        if (startSensor != null) {
            startSensor.removePropertyChangeListener(startListener);
        }
        if (finishSensor != null) {
            finishSensor.removePropertyChangeListener(finishListener);
        }
        t.setSpeedSetting(0.0f);
        finishProfile();
        timedOut = why;
        sourceLabel.setText(why);
    }

    /**
     * Find the speeds that are no faster than a lower throttle setting's in
     * the same direction: a loco slipping, stalling or held back, a dirty
     * stretch of track, or a sensor that changed late.
     *
     * @param measured the speeds measured, by throttle setting
     * @return each such setting, as a percentage, with its direction
     */
    static List<String> speedsNotRising(java.util.SortedMap<Integer, SpeedStep> measured) {
        List<String> found = new ArrayList<>();
        float fastestForward = 0.0f;
        float fastestReverse = 0.0f;
        for (Map.Entry<Integer, SpeedStep> entry : measured.entrySet()) {
            String setting = entry.getKey() / 10.0f + "%";
            float forward = entry.getValue().getForwardSpeed();
            float reverse = entry.getValue().getReverseSpeed();
            if (forward > 0.0f) {
                if (forward <= fastestForward) {
                    found.add(Bundle.getMessage("SpeedNotRisingForward", setting));
                }
                fastestForward = Math.max(fastestForward, forward);
            }
            if (reverse > 0.0f) {
                if (reverse <= fastestReverse) {
                    found.add(Bundle.getMessage("SpeedNotRisingReverse", setting));
                }
                fastestReverse = Math.max(fastestReverse, reverse);
            }
        }
        return found;
    }

    /**
     * @return the run being made now
     */
    private SpeedStepRepeats.Run currentRun() {
        return new SpeedStepRepeats.Run(profileSpeed, useCurrentSpeedSteps ? 0 : profileStep);
    }

    /**
     * Make the next run at a given throttle setting.
     *
     * @param run the run
     */
    private void setRun(SpeedStepRepeats.Run run) {
        profileSpeed = run.speed;
        profileStep = run.step;
    }

    void calculateSpeed() {
        float duration = (((float) (finishTime - startTime)) / 1000000000); // convert to seconds
        duration = duration - (profileSensorDelay / 1000); // allow for time differences between sensor delays
        float speed = profileBlockLength / duration;
        log.debug("Step: {} duration: {} length: {} speed: {}",
                profileStep, duration, profileBlockLength, speed);


        if (profile) {
            // save results to table
            int iSpeedStep = Math.round(profileSpeed * 1000);
            if (!speeds.containsKey(iSpeedStep)) {
                speeds.put(iSpeedStep, new SpeedStep());
            }
            SpeedStep ss = speeds.get(iSpeedStep);
            if (repeatRuns != null) {
                // a repeated step: the profile gets the mean of its repeats
                speed = repeats.recordRepeat(currentRun(), isForward, speed);
            } else {
                repeats.recordFirst(currentRun(), isForward, speed);
            }
            if (isForward) {
                ss.setForwardSpeed(speed);
            } else {
                ss.setReverseSpeed(speed);
            }
            save = true;
        } else {
            // testing, save results to the 2 fields.
            if (isForward) {
                testSpeedFwd = speed;
            } else {
                testSpeedRev = speed;
            }
        }
    }

    /**
     * Merge the new data into the existing speedprofile, or create if not
     * current, and save. Clear new data.
     */
    void updateSpeedProfileWithResults() {
        cancelButton();
        RosterSpeedProfile rosterSpeedProfile = re.getSpeedProfile();
        if (rosterSpeedProfile == null) {
            rosterSpeedProfile = new RosterSpeedProfile(re);
            re.setSpeedProfile(rosterSpeedProfile);
        }
        for (Map.Entry<Integer, SpeedStep> entry : speeds.entrySet()) {
            rosterSpeedProfile.setSpeed(entry.getKey(), entry.getValue().getForwardSpeed(), entry.getValue().getReverseSpeed());
        }
        re.updateFile();
        Roster.getDefault().writeRoster();
        clearNewData();
        setButtonStates(true);
        save = false;
    }

    /**
     * Merge the current profile with the new data in a temp area and show.
     */
    void viewMergedData() {
        // create a new temporay rosterspeedentry
        RosterEntry tmpRe = new RosterEntry();
        RosterSpeedProfile tmpRsp = new RosterSpeedProfile(tmpRe);
        // reference the current one.
        RosterSpeedProfile rosterSpeedProfile = re.getSpeedProfile();
        //copy across the profile data
        for (Integer i : rosterSpeedProfile.getProfileSpeeds().keySet()) {
            tmpRsp.setSpeed(i, rosterSpeedProfile.getProfileSpeeds().get(i).getForwardSpeed(), rosterSpeedProfile.getProfileSpeeds().get(i).getReverseSpeed());
        }
        //copy, merge the newdata speed points
        for (Map.Entry<Integer, SpeedStep> entry : speeds.entrySet()) {
            tmpRsp.setSpeed(entry.getKey(), entry.getValue().getForwardSpeed(), entry.getValue().getReverseSpeed());
        }
        // show, its a bit convoluted, to get the speed table
        // we have to set the new profile in the tmp rosterentry
        // and ask for it back as a speedtable.
        tmpRe.setSpeedProfile(tmpRsp);
        RosterSpeedProfile tmpSp = tmpRe.getSpeedProfile();
        if (tmpSp != null) {
            if (table != null) {
                table.dispose();
            }
            table = new SpeedProfileTable(tmpSp, tmpRe.getId());
            table.setVisible(true);
            return;
        }
        JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorNoSpeedProfile"));
        setButtonStates(true);
    }

    void clearNewData() {
        speeds.clear();
        repeats.clear();
        viewRepeatsButton.setEnabled(false);
    }

    /**
     * View the speed steps repeated at the end of the last profile.
     */
    void viewRepeats() {
        if (repeatsTable != null) {
            repeatsTable.dispose();
        }
        repeatsTable = new SpeedStepRepeatsTable(repeats, re == null ? "" : re.getId());
        repeatsTable.setVisible(true);
    }

    SpeedStepRepeatsTable repeatsTable = null;

    void removeSpeedProfile() {
        if (re != null) {
            cancelButton();
            RosterSpeedProfile rosterSpeedProfile = re.getSpeedProfile();
            if (rosterSpeedProfile != null) {
                rosterSpeedProfile.clearCurrentProfile();
            }
            re.updateFile();
            Roster.getDefault().writeRoster();
            save = false;
        } else {
            log.info("There is no roster entry");
        }
    }

    /**
     * View the new data collected we create a dummy entry and file with
     * collected data
     */
    void viewNewProfileData() {
        RosterEntry tmpRe = new RosterEntry();
        RosterSpeedProfile rosterSpeedProfile = tmpRe.getSpeedProfile();
        if (rosterSpeedProfile == null) {
            rosterSpeedProfile = new RosterSpeedProfile(tmpRe);
            tmpRe.setSpeedProfile(rosterSpeedProfile);
        }
        for (Map.Entry<Integer, SpeedStep> entry : speeds.entrySet()) {
            rosterSpeedProfile.setSpeed(entry.getKey(), entry.getValue().getForwardSpeed(), entry.getValue().getReverseSpeed());
        }

        RosterSpeedProfile speedProfile = tmpRe.getSpeedProfile();
        if (speedProfile != null) {
            if (table != null) {
                table.dispose();
            }
            table = new SpeedProfileTable(speedProfile, tmpRe.getId());
            table.setVisible(true);
            return;
        }

        JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorNoSpeedProfile"));
        setButtonStates(true);
    }

    /**
     * View the current speedprofile table entrys
     */
    void viewRosterProfileData() {
        if (reBox.getSelectedRosterEntries().length == 0) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorNoRosterSelected"));
            setButtonStates(true);
            return;
        }
        re = reBox.getSelectedRosterEntries()[0];
        if (re != null) {
            RosterSpeedProfile speedProfile = re.getSpeedProfile();
            if (speedProfile != null) {
                if (table != null) {
                    table.dispose();
                }
                table = new SpeedProfileTable(re.getSpeedProfile(), re.getId());
                table.setVisible(true);
                return;
            }
        }
        JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorNoSpeedProfile"));
        setButtonStates(true);
    }

    /**
     * If we have a throttle, set speed zero and release
     */
    private void releaseThrottle() {
        if (t != null) {
            t.removePropertyChangeListener(throttleListener);
            t.setSpeedSetting(0.0f);
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                log.warn("Wait interupted, release throttle immediatlely");
            }
            log.debug("releaseing[{}]", t.getLocoAddress().getNumber());
            InstanceManager.throttleManagerInstance().releaseThrottle(t, this);
            t = null;
        }
    }

    /**
     * We are canceling, release throttle, reset sensors.
     */

    void cancelButton() {
        stopRunTimer();
        if (speedMatch != null) {
            speedMatch.stop();
        }
        BrakingTest b = brakingTest;
        brakingTest = null;
        if (b != null) {
            b.cancel();
        }
        releaseThrottle();
        if (t != null) {
            t.removePropertyChangeListener(throttleListener);
            t.setSpeedSetting(0.0f);
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                // Nothing I can do.
            }

            InstanceManager.throttleManagerInstance().releaseThrottle(t, this);
            t = null;
        }
        if (startSensor != null) {
            startSensor.removePropertyChangeListener(startListener);
        }
        if (finishSensor != null) {
            finishSensor.removePropertyChangeListener(finishListener);
        }
        if (middleListener != null) {
            middleBlockSensor.getSensor().removePropertyChangeListener(middleListener);
        }
        setButtonStates(true);
        if (speedMatch != null) {
            // it has the loco's momentum to put back first, and says when it has
            setButtonStates(false);
            matchPanel.stopButton.setEnabled(false);
            sourceLabel.setText(Bundle.getMessage("MatchStopping"));
        }
    }

    /**
     * Match the selected loco's speed table to what the Match area says, once
     * all it needs is known.
     */
    void matchButton() {
        matchOptions = matchPanel.prepare(selectedEntry());
        if (matchOptions == null) {
            return;
        }
        matching = true;
        setupProfile();
        if (profileButton.isEnabled()) {
            matching = false; // something was wrong with the settings, and has been said
        }
    }

    /**
     * Run the speed match, with the throttle and sensors set up.
     */
    void runSpeedMatch() {
        if (t == null || !matching || speedMatch != null) { // cancelled while the throttle was found
            if (profileButton.isEnabled()) { // nothing else has been started since
                releaseThrottle();
            }
            return;
        }
        AddressedProgrammerManager apm = InstanceManager.getNullableDefault(AddressedProgrammerManager.class);
        DccLocoAddress address = re.getDccLocoAddress();
        AddressedProgrammer programmer = apm == null || !apm.isAddressedModePossible(address) ? null
                : apm.getAddressedProgrammer(address);
        String problem = programmer == null ? Bundle.getMessage("MatchNoProgrammer")
                : !ThrottleSteps.isSupported(t.getSpeedStepMode().numSteps) ? Bundle.getMessage("MatchSpeedSteps") : null;
        if (problem != null) {
            if (apm != null && programmer != null) {
                apm.releaseAddressedProgrammer(programmer);
            }
            releaseThrottle();
            setButtonStates(true);
            matchPanel.questions.refuse(problem);
            return;
        }
        ThrottleSteps steps = new ThrottleSteps(t.getSpeedStepMode().numSteps, t.getSpeedIncrement());
        TimedBlockRuns runs = new TimedBlockRuns(t, sensorA.getSensor(), middleBlockSensor.getSensor(),
                sensorB.getSensor(), profileBlockLength, profileSensorDelay / 1000.0, steps.getSetting(MATCH_MOVE_STEP),
                SpeedMatchPanel::getSpreadSeconds, System::nanoTime);
        speedMatch = new SpeedMatch(programmer, runs, steps, profileBlockLength, runTimeoutSeconds, matchOptions,
                new SpeedMatch.Listener() {
            @Override
            public void status(String status) {
                sourceLabel.setText(status);
            }

            @Override
            public void profiled(java.util.SortedMap<Integer, float[]> measured) {
                keepMatchedProfile(re, measured);
            }

            @Override
            public void finished(String outcome, String details) {
                speedMatch = null;
                if (apm != null) { // it was, or this wasn't started
                    apm.releaseAddressedProgrammer(programmer);
                }
                releaseThrottle();
                setButtonStates(true);
                showStartDelay();
                sourceLabel.setText(outcome);
                if (isShowing()) {
                    showMatchDetails(details);
                }
            }
        });
        speedMatch.start();
    }

    /** The speed table step a loco is moved at while it isn't timed. */
    private static final int MATCH_MOVE_STEP = 10;

    private void showMatchDetails(String details) {
        javax.swing.JTextArea text = new javax.swing.JTextArea(details, 8, 50);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        JmriJOptionPane.showMessageDialog(this, new javax.swing.JScrollPane(text), Bundle.getMessage("TitleMatch"),
                JmriJOptionPane.INFORMATION_MESSAGE);
    }

    /**
     * Give a loco the speeds measured once it was matched, in place of those
     * of its speed profile; all else in the profile stays.
     *
     * @param entry    the loco's roster entry
     * @param measured forward and reverse speeds, mm/s, by throttle setting in
     *                 thousandths
     */
    static void keepMatchedProfile(RosterEntry entry, java.util.SortedMap<Integer, float[]> measured) {
        RosterSpeedProfile sp = entry.getSpeedProfile();
        if (sp == null) {
            sp = new RosterSpeedProfile(entry);
            entry.setSpeedProfile(sp);
        }
        sp.clearCurrentProfile();
        for (Map.Entry<Integer, float[]> m : measured.entrySet()) {
            sp.setSpeed(m.getKey(), m.getValue()[0], m.getValue()[1]);
        }
        entry.updateFile();
        Roster.getDefault().writeRoster();
    }

    /**
     * Show the selected roster entry's start delay, in seconds.
     */
    void showStartDelay() {
        RosterEntry entry = selectedEntry();
        RosterSpeedProfile sp = entry == null ? null : entry.getSpeedProfile();
        startDelayForward.setText(sp == null ? "" : formatSeconds(sp.getStartDelay(true)));
        startDelayReverse.setText(sp == null ? "" : formatSeconds(sp.getStartDelay(false)));
        decoderStopForward.setText(sp == null ? "" : formatMm(sp.getDecoderStopDistance(true)));
        decoderStopReverse.setText(sp == null ? "" : formatMm(sp.getDecoderStopDistance(false)));
    }

    /**
     * Keep the decoder stopping distance typed in, in the selected roster
     * entry's speed profile.
     */
    void keepDecoderStopDistance() {
        RosterEntry entry = selectedEntry();
        if (entry == null) {
            return;
        }
        float forward = parseSeconds(decoderStopForward.getText());  // a plain number of 0 or more
        float reverse = parseSeconds(decoderStopReverse.getText());
        if (forward < 0.0f || reverse < 0.0f) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorDecoderStop"));
            return;
        }
        RosterSpeedProfile sp = entry.getSpeedProfile();
        if (sp == null) {
            sp = new RosterSpeedProfile(entry);
            entry.setSpeedProfile(sp);
        }
        sp.setDecoderStopDistance(true, forward);
        sp.setDecoderStopDistance(false, reverse);
        entry.updateFile();
        Roster.getDefault().writeRoster();
    }

    private static String formatMm(float mm) {
        return java.text.NumberFormat.getIntegerInstance().format(Math.round(mm));
    }

    /**
     * Fill in the start delay from the selected roster entry's decoder
     * settings, where they give one.
     */
    void startDelayFromDecoder() {
        RosterEntry entry = selectedEntry();
        if (entry == null) {
            return;
        }
        float ms = jmri.jmrit.roster.DecoderStartDelay.fromRoster(entry);
        if (ms < 0.0f) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("StartDelayNotInDecoder"));
            return;
        }
        startDelayForward.setText(formatSeconds(ms));
        startDelayReverse.setText(formatSeconds(ms));
    }

    /**
     * Keep the start delay typed in, in the selected roster entry's speed
     * profile.
     */
    void keepStartDelay() {
        RosterEntry entry = selectedEntry();
        if (entry == null) {
            return;
        }
        float forward = parseSeconds(startDelayForward.getText());
        float reverse = parseSeconds(startDelayReverse.getText());
        if (forward < 0.0f || reverse < 0.0f) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorStartDelay"));
            return;
        }
        RosterSpeedProfile sp = entry.getSpeedProfile();
        if (sp == null) {
            sp = new RosterSpeedProfile(entry);
            entry.setSpeedProfile(sp);
        }
        sp.setStartDelay(true, forward * 1000.0f);
        sp.setStartDelay(false, reverse * 1000.0f);
        entry.updateFile();
        Roster.getDefault().writeRoster();
    }

    private RosterEntry selectedEntry() {
        RosterEntry[] entries = reBox.getSelectedRosterEntries();
        return entries.length == 0 ? null : entries[0];
    }

    private static String formatSeconds(float ms) {
        return java.text.NumberFormat.getNumberInstance().format(Math.round(ms / 100.0f) / 10.0f);
    }

    /**
     * @param text seconds, such as "2.5"; empty means 0
     * @return the seconds, or -1 if the text is not a number of 0 or more
     */
    static float parseSeconds(String text) {
        if (text == null || text.trim().isEmpty()) {
            return 0.0f;
        }
        try {
            float s = java.text.NumberFormat.getNumberInstance().parse(text.trim()).floatValue();
            return s >= 0.0f ? s : -1.0f;
        } catch (java.text.ParseException e) {
            return -1.0f;
        }
    }

    /**
     * Read the speeds to run the braking test at.
     *
     * @param text percentages of full throttle, separated by commas or spaces,
     *             such as "40, 70"
     * @return the throttle settings, 0 to 1; empty if the text is not a list
     *         of percentages above 0 and up to 100
     */
    static List<Float> parseBrakingSpeeds(String text) {
        List<Float> settings = new ArrayList<>();
        if (text == null) {
            return settings;
        }
        for (String part : text.trim().split("[,;\\s]+")) {
            if (part.isEmpty()) {
                continue;
            }
            float percent;
            try {
                percent = Float.parseFloat(part.replace("%", ""));
            } catch (NumberFormatException e) {
                return new ArrayList<>();
            }
            if (!(percent > 0.0f && percent <= 100.0f)) {
                return new ArrayList<>();
            }
            settings.add(percent / 100.0f);
        }
        return settings;
    }

    /**
     * Run the braking test, with the throttle and sensors set up.
     */
    void runBrakingTest() {
        RosterSpeedProfile sp = re.getSpeedProfile();
        Integer lowest = sp.getProfileSpeeds().isEmpty() ? null : sp.getProfileSpeeds().firstKey();
        float slow = lowest == null ? 0.1f : Math.max(lowest / 1000.0f, t.getSpeedIncrement());
        brakingTest = new BrakingTest(t, sp, sensorA.getSensor(), middleBlockSensor.getSensor(),
                sensorB.getSensor(), profileBlockLength, brakingSettings, slow, new BrakingTest.Listener() {
            @Override
            public void status(String status) {
                jmri.util.ThreadingUtil.runOnGUIEventually(() -> sourceLabel.setText(status));
            }

            @Override
            public void finished(BrakingFit forward, BrakingFit reverse, int stoppedShort) {
                jmri.util.ThreadingUtil.runOnGUIEventually(() -> brakingFinished(forward, reverse, stoppedShort));
            }

            @Override
            public void failed(String reason) {
                jmri.util.ThreadingUtil.runOnGUIEventually(() -> {
                    if (brakingTest != null) {
                        brakingTest = null;
                        JmriJOptionPane.showMessageDialog(SpeedProfilePanel.this, reason);
                    }
                    releaseThrottle();
                    setButtonStates(true);
                });
            }
        }, System::nanoTime);
        brakingTest.start();
    }

    /**
     * Show what the braking test found, and keep it in the speed profile if
     * the user wants.
     */
    private void brakingFinished(BrakingFit forward, BrakingFit reverse, int stoppedShort) {
        brakingTest = null;
        releaseThrottle();
        String text = brakingResult(forward, reverse, stoppedShort);
        if (forward == null && reverse == null) {
            JmriJOptionPane.showMessageDialog(this, text);
        } else if (JmriJOptionPane.showConfirmDialog(this, text, Bundle.getMessage("TitleBrakingTest"),
                JmriJOptionPane.YES_NO_OPTION) == JmriJOptionPane.YES_OPTION) {
            keepBraking(re.getSpeedProfile(), forward, reverse);
            re.updateFile();
            Roster.getDefault().writeRoster();
        }
        setButtonStates(true);
    }

    /**
     * Keep what the braking test found in a speed profile: the deceleration,
     * and the delay as the overrun time where it was found from the runs.
     *
     * @param sp      the speed profile
     * @param forward the fit of the forward runs, or null
     * @param reverse the fit of the reverse runs, or null
     */
    static void keepBraking(RosterSpeedProfile sp, BrakingFit forward, BrakingFit reverse) {
        if (forward != null) {
            sp.setBrakingDeceleration(true, forward.decelerationMms2);
            sp.setBrakingBySpeed(true, forward.bySpeed);
            if (forward.delayFitted) {
                sp.setOverRunTimeForward(forward.delaySec * 1000.0f);
            }
        }
        if (reverse != null) {
            sp.setBrakingDeceleration(false, reverse.decelerationMms2);
            sp.setBrakingBySpeed(false, reverse.bySpeed);
            if (reverse.delayFitted) {
                sp.setOverRunTimeReverse(reverse.delaySec * 1000.0f);
            }
        }
    }

    static String brakingResult(BrakingFit forward, BrakingFit reverse, int stoppedShort) {
        StringBuilder sb = new StringBuilder();
        sb.append(brakingLine("LabelTestStepFwd", forward)).append('\n');
        sb.append(brakingLine("LabelTestStepRev", reverse)).append('\n');
        if (stoppedShort > 0) {
            sb.append(Bundle.getMessage("BrakingStoppedShort", stoppedShort)).append('\n');
        }
        if (forward != null || reverse != null) {
            sb.append(Bundle.getMessage("BrakingKeep"));
        }
        return sb.toString();
    }

    private static String brakingLine(String direction, BrakingFit fit) {
        if (fit == null) {
            return Bundle.getMessage("BrakingNone", Bundle.getMessage(direction));
        }
        return Bundle.getMessage(fit.delayFitted ? "BrakingFound" : "BrakingFoundGivenDelay",
                Bundle.getMessage(direction), Math.round(fit.decelerationMms2), Math.round(fit.delaySec * 1000.0f),
                fit.runsUsed, Math.round(fit.rmsErrorMm));
    }

    void testButton() {
        // TODO Should also test that the step is no greater than those available on the throttle.
        try {
            Integer.valueOf(speedStepTest.getText());
        } catch (NumberFormatException e) {
            JmriJOptionPane.showMessageDialog(this,
                    Bundle.getMessage("ErrorSpeedStep", Bundle.getMessage("LabelTestStep")));
            return;
        }
        setupProfile();

    }

    // Removed for now
    // Doesnot work
    // not referenced
    /*
    void stopTrainTest() {
        float sectionlength;
        try {
            sectionlength = Float.parseFloat(lengthField.getText());
            if ("IN".equals(lengthUnit.getSelection().getActionCommand())) {
                sectionlength = sectionlength * 25.4f ;
            }
        } catch (Exception e) {
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorLengthInvalid"));
            return;
        }
        re.getSpeedProfile().changeLocoSpeed(t, sectionlength, 0.0f);
        setButtonStates(true);
        startSensor.removePropertyChangeListener(startListener);
    }
    */

    long startTime;
    long finishTime;

    static class SensorDetails {

        Sensor sensor = null;
        long inactiveDelay = 0;
        long activeDelay = 0;
        boolean usingGlobal = false;

        SensorDetails(Sensor sen) {
            sensor = sen;
            usingGlobal = sen.getUseDefaultTimerSettings();
            activeDelay = sen.getSensorDebounceGoingActiveTimer();
            inactiveDelay = sen.getSensorDebounceGoingInActiveTimer();
        }

        void resetDetails() {
            sensor.setUseDefaultTimerSettings(usingGlobal);
            sensor.setSensorDebounceGoingActiveTimer(activeDelay);
            sensor.setSensorDebounceGoingInActiveTimer(inactiveDelay);
        }

        Sensor getSensor() {
            return sensor;
        }

    }

    TreeMap<Integer, SpeedStep> speeds = new TreeMap<>();

    static class SpeedStep {

        float forward = 0.0f;
        float reverse = 0.0f;

        SpeedStep() {
        }

        void setForwardSpeed(float speed) {
            forward = speed;
        }

        void setReverseSpeed(float speed) {
            reverse = speed;
        }

        float getForwardSpeed() {
            return forward;
        }

        float getReverseSpeed() {
            return reverse;
        }
    }

    /*
     *  Start of code for saving and restoring the settings
     */

    /**
     * Save current sensor and block information to file
     */
    private void doSaveSettings() {
        log.debug("Start storing SpeedProfiler settings...");

        // Create root element
        Element root = new Element(XML_ROOT, XML_NAMESPACE);

        Element values;

        // Store configuration
        root.addContent(values = new Element("configuration"));
        if (lengthField.getText().length() > 0) {
            values.addContent(new Element("length").addContent(lengthField.getText()));
        }
        if (createSensorsCheckBox.isSelected()) {
            values.addContent(new Element("createMissingSensors").addContent("true"));
        }
        if (lengthUnit.getSelection() != null) {
            String selectedValue = lengthUnit.getSelection().getActionCommand();
            values.addContent(new Element("lengthUnit").addContent(selectedValue));
        }
        if (sensorDelay.getText().length() > 0) {
            values.addContent(new Element("sensordelay").addContent(sensorDelay.getText()));
        }
        if (runTimeout.getText().trim().length() > 0) {
            values.addContent(new Element("runTimeout").addContent(runTimeout.getText().trim()));
        }
        // Store values
        //if (sensorAPanel.getNamedBean(). > 0) {
        // Create sensors element
        root.addContent(values = new Element("sensors"));

        // Store start sensor
        Element e = new Element("sensor");
        e.addContent(new Element("sensorname").addContent("sensorAPanel"));
        e.addContent(new Element("sensorvalue").addContent(sensorAPanel.getDisplayName()));
        values.addContent(e);
        e = new Element("sensor");
        e.addContent(new Element("sensorname").addContent("sensorBPanel"));
        e.addContent(new Element("sensorvalue").addContent(sensorBPanel.getDisplayName()));
        values.addContent(e);
        e = new Element("sensor");
        e.addContent(new Element("sensorname").addContent("sensorCPanel"));
        e.addContent(new Element("sensorvalue").addContent(sensorCPanel.getDisplayName()));
        values.addContent(e);
        root.addContent(values = new Element("steps"));
        if (speedStepFrom.getText().length() > 0) {
            values.addContent(new Element("speedStepFrom").addContent(speedStepFrom.getText()));
        }
        if (speedStepTo.getText().length() > 0) {
            values.addContent(new Element("speedStepTo").addContent(speedStepTo.getText()));
        }
        if (speedStepIncr.getText().length() > 0) {
            values.addContent(new Element("speedStepIncr").addContent(speedStepIncr.getText()));
        }
        if (repeatLowestSteps.getText().length() > 0) {
            values.addContent(new Element("repeatLowestSteps").addContent(repeatLowestSteps.getText()));
        }
        if (repeatTimes.getText().length() > 0) {
            values.addContent(new Element("repeatTimes").addContent(repeatTimes.getText()));
        }

        try {
            ProfileUtils.getAuxiliaryConfiguration(ProfileManager.getDefault().getActiveProfile())
                    .putConfigurationFragment(JDOMUtil.toW3CElement(root), true);
        } catch (JDOMException ex) {
            log.error("Unable to create create XML", ex);
        }

        log.debug("...done");
    }

    /**
     * Load the Block and sensor information previously saved.
     */
    private void doLoad() {
        Element root;

        //set default
        lengthUnitMm.setSelected(true);

        log.debug("Check if there's anything to load");
        var activeProfile = ProfileManager.getDefault().getActiveProfile();
        if (activeProfile == null) {
            // expected if never saved before
            log.debug("Nothing to load");
            return;
        }
        var config = ProfileUtils.getAuxiliaryConfiguration(activeProfile)
                .getConfigurationFragment(XML_ROOT, XML_NAMESPACE, true);
        if (config == null) {
            // expected if never saved before
            log.debug("Nothing to load");
            return;
        }
        root = JDOMUtil.toJDOMElement(config);

        log.debug("Start loading SpeedProfiler settings...");

        // First read configuration
        if (root.getChild("configuration") != null) {
            List<Element> l = root.getChild("configuration").getChildren();
            if (log.isDebugEnabled()) {
                log.debug("readFile sees {} configurations", l.size());
            }
            for (int i = 0; i < l.size(); i++) {
                Element e = l.get(i);
                switch (e.getName()) {
                    case "length":
                        lengthField.setText(e.getValue());
                        break;
                    case "sensordelay":
                        sensorDelay.setText(e.getValue());
                        break;
                    case "runTimeout":
                        runTimeout.setText(e.getValue());
                        break;
                    case "lengthUnit":
                        if ("IN".equals(e.getValue())) {
                            lengthUnitInches.setSelected(true);
                        } else {
                            lengthUnitMm.setSelected(true);
                        }
                        break;
                    case "createMissingSensors":
                        if ("true".equals(e.getValue())) {
                            createSensorsCheckBox.setSelected(true);
                        }
                        break;

                    default:
                        log.warn("Invalid field in PanelProSpeedProfiler.xml");
                }
            }
        }
        // Now read sensor information
        if (root.getChild("sensors") != null) {
            List<Element> l = root.getChild("sensors").getChildren("sensor");
            if (log.isDebugEnabled()) {
                log.debug("readFile sees {} sensors", l.size());
            }
            SensorManager manager = InstanceManager.getDefault(SensorManager.class);
            for (int i = 0; i < l.size(); i++) {
                Element e = l.get(i);
                String sensorType = e.getChild("sensorname").getText();
                if (createSensorsCheckBox.isSelected() && manager.getSensor(e.getChild("sensorvalue").getText()) == null) {
                    try {
                        manager.newSensor(e.getChild("sensorvalue").getText(),null);
                    } catch (IllegalArgumentException iex) {
                        try {
                            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("ErrorSensorCannotCreate", e.getChild("sensorvalue").getText()));
                        } catch (HeadlessException e2) {
                            // This cannot happen since we would not be here if JMRI is headless.
                            // But Spotbugs fails on throwing exception in constructor.
                        }
                    }
                }
                switch (sensorType) {
                    case "sensorAPanel":
                        sensorAPanel.setDefaultNamedBean(manager.getSensor(e.getChild("sensorvalue").getText()));
                        break;
                    case "sensorBPanel":
                        sensorBPanel.setDefaultNamedBean(manager.getSensor(e.getChild("sensorvalue").getText()));
                        break;
                    case "sensorCPanel":
                        sensorCPanel.setDefaultNamedBean(manager.getSensor(e.getChild("sensorvalue").getText()));
                        break;
                    default:
                        log.warn("Invalid Sensor found in DecoderProSpeedProfile.xml");
                }
            }
        }
        if (root.getChild("steps") != null) {
            List<Element> l = root.getChild("steps").getChildren();
            for (int i = 0; i < l.size(); i++) {
                Element e = l.get(i);
                switch (e.getName()) {
                    case "speedStepFrom":
                        speedStepFrom.setText(e.getValue());
                        break;
                    case "speedStepTo":
                        speedStepTo.setText(e.getValue());
                        break;
                    case "speedStepIncr":
                        speedStepIncr.setText(e.getValue());
                        break;
                    case "repeatLowestSteps":
                        repeatLowestSteps.setText(e.getValue());
                        break;
                    case "repeatTimes":
                        repeatTimes.setText(e.getValue());
                        break;
                    default:
                        log.warn("Invalid field in steps of PanelProSpeedProfiler.xml");
                }
            }
        }

        log.debug("...done");
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SpeedProfilePanel.class);

}
