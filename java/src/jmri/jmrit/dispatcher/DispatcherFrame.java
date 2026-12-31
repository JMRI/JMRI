package jmri.jmrit.dispatcher;

import java.awt.BorderLayout;
import java.awt.Container;
import java.awt.FlowLayout;
import java.awt.SecondaryLoop;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JMenuBar;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.TableColumn;

import jmri.Block;
import jmri.EntryPoint;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.JmriException;
import jmri.Scale;
import jmri.ScaleManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.Sensor;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.Timebase;
import jmri.Transit;
import jmri.TransitManager;
import jmri.TransitSection;
import jmri.Turnout;
import jmri.NamedBean.DisplayOptions;
import jmri.Transit.TransitType;
import jmri.implementation.SignalSpeedMap;
import jmri.jmrit.dispatcher.TaskAllocateRelease.TaskAction;
import jmri.jmrit.dispatcher.ActiveTrain.TrainDetection;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockConnectivityTools;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutCrossings;
import jmri.jmrit.display.layoutEditor.LayoutDoubleXOver;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LayoutTrackExpectedState;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.LevelXing;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.swing.JTablePersistenceManager;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;
import jmri.util.swing.JmriJOptionPane;
import jmri.util.swing.JmriMouseAdapter;
import jmri.util.swing.JmriMouseEvent;
import jmri.util.swing.JmriMouseListener;
import jmri.util.swing.XTableColumnModel;
import jmri.util.table.ButtonEditor;
import jmri.util.table.ButtonRenderer;

/**
 * Dispatcher functionality, working with Sections, Transits and ActiveTrain.
 * <p>
 * Dispatcher serves as the manager for ActiveTrains. All allocation of Sections
 * to ActiveTrains is performed here.
 * <p>
 * Programming Note: Use the managed instance returned by
 * {@link jmri.InstanceManager#getDefault(java.lang.Class)} to access the
 * running Dispatcher.
 * <p>
 * Dispatcher listens to fast clock minutes to handle all ActiveTrain items tied
 * to fast clock time.
 * <p>
 * Delayed start of manual and automatic trains is enforced by not allocating
 * Sections for trains until the fast clock reaches the departure time.
 * <p>
 * This file is part of JMRI.
 * <p>
 * JMRI is open source software; you can redistribute it and/or modify it under
 * the terms of version 2 of the GNU General Public License as published by the
 * Free Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Dave Duchamp Copyright (C) 2008-2011
 */
public class DispatcherFrame extends jmri.util.JmriJFrame implements InstanceManagerAutoDefault {

    public static boolean dispatcherSystemSchedulingInOperation = false;    // required for Dispatcher System
                                // to inhibit error message if train being scheduled is not in required station

    // true while the constructor runs
    private boolean constructing = true;
    // the message that Auto Allocate needs a panel is queued, while constructing
    private boolean autoAllocateMessageQueued = false;

    public DispatcherFrame() {
        super(true, true); // remember size a position.

        // set the close short cut
        setDefaultCloseOperation(javax.swing.WindowConstants.HIDE_ON_CLOSE);

        editorManager = InstanceManager.getDefault(EditorManager.class);
        autoTurnouts = new AutoTurnouts(this);
        initializeOptions();
        openDispatcherWindow();
        InstanceManager.getDefault(jmri.SectionManager.class).initializeBlockingSensors();
        getActiveTrainFrame();
        // told when other systems let go of track; it looks again only as its options, or manual trains, need
        InstanceManager.getDefault(jmri.BlockHolders.class).addSource(_holdersSource);

        if (fastClock == null) {
            log.error("Failed to instantiate a fast clock when constructing Dispatcher");
        } else {
            lastFastClockTime = fastClock.getTime();
            minuteChangeListener = new java.beans.PropertyChangeListener() {
                @Override
                public void propertyChange(java.beans.PropertyChangeEvent e) {
                    //process change to new minute
                    newFastClockMinute();
                }
            };
            fastClock.addMinuteChangeListener(minuteChangeListener);
        }
        jmri.InstanceManager.getDefault(jmri.ShutDownManager.class).register(new DispatcherShutDownTask("Dispatch Shutdown"));
        constructing = false;
    }

    /**
     *  reads thru all the traininfo files found in the dispatcher directory
     *  and loads the ones flagged as "loadAtStartup".
     *  This is called as needed after the completion of file loading.
     */
    public void loadAtStartup() {
        log.debug("Loading saved trains flagged as LoadAtStartup");
        TrainInfoFile tif = new TrainInfoFile();
        String[] names = tif.getTrainInfoFileNames();
        if (names.length > 0) {
            for (int i = 0; i < names.length; i++) {
                TrainInfo info;
                try {
                    info = tif.readTrainInfo(names[i]);
                } catch (java.io.IOException ioe) {
                    log.error("IO Exception when reading train info file {}", names[i], ioe);
                    continue;
                } catch (org.jdom2.JDOMException jde) {
                    log.error("JDOM Exception when reading train info file {}", names[i], jde);
                    continue;
                }
                if (info != null && info.getLoadAtStartup()) {
                    if (loadTrainFromTrainInfo(info) != 0) {
                        /*
                         * Error loading occurred The error will have already
                         * been sent to the log and to screen
                         */
                    } else {
                        /* give time to set up throttles etc */
                        try {
                            Thread.sleep(500);
                        } catch (InterruptedException e) {
                            log.warn("Sleep Interrupted in loading trains, likely being stopped", e);
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            }
        }
    }

    @Override
    public void dispose( ) {
        disposed = true;
        super.dispose();
        if (autoAllocate != null) {
            autoAllocate.setAbort();
        }
        _powerOffHold.dispose();
        autoTurnouts.close();
        autoTurnouts.getHolds().releaseAll();
        InstanceManager.getDefault(jmri.BlockHolders.class).removeSource(_holdersSource);
    }

    // set when disposed: a task the allocation thread was already running then
    // makes no more changes to the layout
    private volatile boolean disposed = false;

    /**
     * Constants for the override type
     */
    public static final String OVERRIDETYPE_NONE = "NONE";
    public static final String OVERRIDETYPE_USER = "USER";
    public static final String OVERRIDETYPE_DCCADDRESS = "DCCADDRESS";
    public static final String OVERRIDETYPE_OPERATIONS = "OPERATIONS";
    public static final String OVERRIDETYPE_ROSTER = "ROSTER";

    /**
     * Loads a train into the Dispatcher from a traininfo file
     *
     * @param traininfoFileName  the file name of a traininfo file.
     * @return 0 good, -1 create failure, -2 -3 file errors, -9 bother.
     */
    public int loadTrainFromTrainInfo(String traininfoFileName) {
        return loadTrainFromTrainInfo(traininfoFileName, "NONE", "");
    }

    /**
     * Loads a train into the Dispatcher from a traininfo file, overriding
     * dccaddress
     *
     * @param traininfoFileName  the file name of a traininfo file.
     * @param overRideType  "NONE", "USER", "ROSTER" or "OPERATIONS"
     * @param overRideValue  "" , dccAddress, RosterEntryName or Operations
     *            trainname.
     * @return 0 good, -1 create failure, -2 -3 file errors, -9 bother.
     */
    public int loadTrainFromTrainInfo(String traininfoFileName, String overRideType, String overRideValue) {
        //read xml data from selected filename and move it into trainfo
        try {
            // maybe called from jthon protect our selves
            TrainInfoFile tif = new TrainInfoFile();
            TrainInfo info;
            try {
                info = tif.readTrainInfo(traininfoFileName);
            } catch (java.io.FileNotFoundException fnfe) {
                log.error("Train info file not found {}", traininfoFileName);
                return -2;
            } catch (java.io.IOException ioe) {
                log.error("IO Exception when reading train info file {}", traininfoFileName, ioe);
                return -2;
            } catch (org.jdom2.JDOMException jde) {
                log.error("JDOM Exception when reading train info file {}", traininfoFileName, jde);
                return -3;
            }
            if (info == null) {
                // readTrainInfo returns null, with no exception, when there is no such file
                log.error("Train info file \"{}\" is not in the train info folder: no train loaded",
                        traininfoFileName);
                return -2;
            }
            return loadTrainFromTrainInfo(info, overRideType, overRideValue);
        } catch (RuntimeException ex) {
            log.error("Unexpected, uncaught exception loading traininfofile [{}]", traininfoFileName, ex);
            return -9;
        }
    }

    /**
     * Loads a train into the Dispatcher
     *
     * @param info  a completed TrainInfo class.
     * @return 0 good, -1 failure
     */
    public int loadTrainFromTrainInfo(TrainInfo info) {
        return loadTrainFromTrainInfo(info, "NONE", "");
    }

    /**
     * Loads a train into the Dispatcher
     * returns an integer. Messages written to log.
     * @param info  a completed TrainInfo class.
     * @param overRideType  "NONE", "USER", "ROSTER" or "OPERATIONS"
     * @param overRideValue  "" , dccAddress, RosterEntryName or Operations
     *            trainName.
     * @return 0 good, -1 failure
     */
    public int loadTrainFromTrainInfo(TrainInfo info, String overRideType, String overRideValue) {
        try {
            loadTrainFromTrainInfoThrowsException( info, overRideType, overRideValue);
            return 0;
        } catch (IllegalArgumentException ex) {
            return -1;
        }
    }

    /**
     * Loads a train into the Dispatcher
     * throws IllegalArgumentException on errors
     * @param info  a completed TrainInfo class.
     * @param overRideType  "NONE", "USER", "ROSTER" or "OPERATIONS"
     * @param overRideValue  "" , dccAddress, RosterEntryName or Operations
     *            trainName.
     * @throws IllegalArgumentException validation errors.
     */
    public void loadTrainFromTrainInfoThrowsException(TrainInfo info, String overRideType, String overRideValue)
                throws IllegalArgumentException {

        log.debug("loading train:{}, startblockname:{}, destinationBlockName:{}", info.getTrainName(),
                info.getStartBlockName(), info.getDestinationBlockName());
        String lengthError = checkTrainLength(info);
        if (lengthError != null) {
            log.error("Train not loaded: {}", lengthError);
            throw new IllegalArgumentException(lengthError);
        }
        // create a new Active Train

        //set up defaults from traininfo
        int tSource = 0;
        if (info.getTrainFromRoster()) {
            tSource = ActiveTrain.ROSTER;
        } else if (info.getTrainFromTrains()) {
            tSource = ActiveTrain.OPERATIONS;
        } else if (info.getTrainFromUser()) {
            tSource = ActiveTrain.USER;
        }
        String dccAddressToUse = info.getDccAddress();
        String trainNameToUse = info.getTrainUserName();
        String rosterIDToUse = info.getRosterId();
        //process override
        switch (overRideType) {
            case "":
            case OVERRIDETYPE_NONE:
                break;
            case OVERRIDETYPE_USER:
            case OVERRIDETYPE_DCCADDRESS:
                tSource = ActiveTrain.USER;
                dccAddressToUse = overRideValue;
                if (trainNameToUse.isEmpty()) {
                    trainNameToUse = overRideValue;
                }
                break;
            case OVERRIDETYPE_OPERATIONS:
                tSource = ActiveTrain.OPERATIONS;
                trainNameToUse = overRideValue;
                break;
            case OVERRIDETYPE_ROSTER:
                tSource = ActiveTrain.ROSTER;
                rosterIDToUse = overRideValue;
                RosterEntry re = Roster.getDefault().getEntryForId(rosterIDToUse);
                if (re != null) {
                    dccAddressToUse = re.getDccAddress();
                }
                if (trainNameToUse.isEmpty()) {
                    trainNameToUse = overRideValue;
                }
                break;
            default:
                /* just leave as in traininfo */
        }
        if (info.getDynamicTransit()) {
            // attempt to build transit
            Transit tmpTransit = createTemporaryTransit(InstanceManager.getDefault(jmri.BlockManager.class).getBlock(info.getStartBlockName()),
                    InstanceManager.getDefault(jmri.BlockManager.class).getBlock(info.getDestinationBlockName()),
                    InstanceManager.getDefault(jmri.BlockManager.class).getBlock(info.getViaBlockName()));
            if (tmpTransit == null ) {
                throw new IllegalArgumentException(Bundle.getMessage("Error51"));
            }
            info.setTransitName(tmpTransit.getDisplayName());
            info.setTransitId(tmpTransit.getDisplayName());
            info.setDestinationBlockSeq(tmpTransit.getMaxSequence());
        }
        if (tSource == 0) {
            log.warn("Invalid Trains From [{}]",
                    tSource);
            throw new IllegalArgumentException(Bundle.getMessage("Error21"));
        }
        if (!isTrainFree(trainNameToUse)) {
            log.warn("TrainName [{}] already in use",
                    trainNameToUse);
            throw new IllegalArgumentException(Bundle.getMessage("Error24",trainNameToUse));
        }
        ActiveTrain at = createActiveTrain(info.getTransitId(), trainNameToUse, tSource,
                info.getStartBlockId(), info.getStartBlockSeq(), info.getDestinationBlockId(),
                info.getDestinationBlockSeq(),
                info.getAutoRun(), dccAddressToUse, info.getPriority(),
                info.getResetWhenDone(), info.getReverseAtEnd(), true, null, info.getAllocationMethod());
        if (at != null) {
            if (tSource == ActiveTrain.ROSTER) {
            RosterEntry re = Roster.getDefault().getEntryForId(rosterIDToUse);
                if (re != null) {
                    at.setRosterEntry(re);
                    at.setDccAddress(re.getDccAddress());
                } else {
                    log.warn("Roster Entry '{}' not found, could not create ActiveTrain '{}'",
                            trainNameToUse, info.getTrainName());
                    throw new IllegalArgumentException(Bundle.getMessage("Error40",rosterIDToUse));
                }
            }
            at.setTrainDetection(info.getTrainDetection());
            at.setDetectionMarkers(info.getDetectionMarkers());
            at.setMaxTrainLengthMM((long) (info.getMaxTrainLengthScaleMeters() * 1000.0 * getScale().getScaleFactor()));
            ActiveTrainRecords.link(at);
            at.setAllocateMethod(info.getAllocationMethod());
            at.setDelayedStart(info.getDelayedStart()); //this is a code: NODELAY, TIMEDDELAY, SENSORDELAY
            at.setDepartureTimeHr(info.getDepartureTimeHr()); // hour of day (fast-clock) to start this train
            at.setDepartureTimeMin(info.getDepartureTimeMin()); //minute of hour to start this train
            at.setDelayedRestart(info.getDelayedRestart()); //this is a code: NODELAY, TIMEDDELAY, SENSORDELAY
            at.setRestartDelay(info.getRestartDelayMin()); //this is number of minutes to delay between runs
            at.setDelaySensor(info.getDelaySensor());
            at.setResetStartSensor(info.getResetStartSensor());
            if ((isFastClockTimeGE(at.getDepartureTimeHr(), at.getDepartureTimeMin()) &&
                    info.getDelayedStart() != ActiveTrain.SENSORDELAY) ||
                    info.getDelayedStart() == ActiveTrain.NODELAY) {
                at.setStarted();
            }
            at.setRestartSensor(info.getRestartSensor());
            at.setResetRestartSensor(info.getResetRestartSensor());
            at.setReverseDelayRestart(info.getReverseDelayedRestart());
            at.setReverseRestartDelay(info.getReverseRestartDelayMin());
            at.setReverseDelaySensor(info.getReverseRestartSensor());
            at.setReverseResetRestartSensor(info.getReverseResetRestartSensor());
            at.setTrainType(info.getTrainType());
            at.setTerminateWhenDone(info.getTerminateWhenDone());
            at.setNextTrain(info.getNextTrain());
            at.setUseStopSensor(info.getUseStopSensor());  // Honour "Override stop sensors" from TrainInfo
            if (info.getAutoRun()) {
                AutoActiveTrain aat = new AutoActiveTrain(at);
                aat.setSpeedFactor(info.getSpeedFactor());
                aat.setMaxSpeed(info.getMaxSpeed());
                aat.setSpeedFactor(info.getSpeedFactor());
                aat.setMaxSpeed(info.getMaxSpeed());
                // NEW: scale km/h cap (uses roster speed profile + layout scale at runtime)
                aat.setMaxSpeedScaleKmh(info.getMaxSpeedScaleKmh());
                aat.setMinReliableOperatingSpeed(info.getMinReliableOperatingSpeed());
                aat.setMinReliableOperatingSpeed(info.getMinReliableOperatingSpeed());
                aat.setRampRate(AutoActiveTrain.getRampRateFromName(info.getRampRate()));
                aat.setRunInReverse(info.getRunInReverse());
                aat.setSoundDecoder(info.getSoundDecoder());
                aat.setMaxTrainLength(info.getMaxTrainLengthScaleMeters(),getScale().getScaleFactor());
                aat.setStopBySpeedProfile(info.getStopBySpeedProfile());
                aat.setStopBySpeedProfileAdjust(info.getStopBySpeedProfileAdjust());
                aat.setUseSpeedProfile(info.getUseSpeedProfile());
                aat.setStopByDistanceMm(info.getStopByDistanceMm());
                aat.setStopByDistanceRefTail(info.getStopByDistanceRef() == TrainInfo.StopReference.TAIL);
                aat.setMomentumBraking(info.getMomentumBraking());
                aat.setReckonInBlock(info.getReckonInBlock());
                aat.setApproachStops(info.getApproachStops());
                aat.setAllowStartDelay(info.getAllowStartDelay());
                aat.setFunctionsOffAtStart(info.getFunctionsOffAtStart());
                aat.setBrakeFunctionAtStops(info.getBrakeFunctionAtStops());
                // Physics: runtime parameters from TrainInfo
                aat.setAdditionalTrainWeightMetricTonnes(info.getAdditionalTrainWeightMetricTonnes());
                aat.setRollingResistanceCoeff(info.getRollingResistanceCoeff());
                aat.setDriverPowerPercent(info.getDriverPowerPercent());
                aat.setFunctionLight(info.getFNumberLight());
                aat.setFunctionBell(info.getFNumberBell());
                aat.setFunctionHorn(info.getFNumberHorn());
                getAutoTrainsFrame().addAutoActiveTrain(aat);
                if (!aat.initialize()) {
                    log.error("ERROR initializing autorunning for train {}", at.getTrainName());
                    throw new IllegalArgumentException(Bundle.getMessage("Error27",at.getTrainName()));
                }
            }
            // we can go no further without attaching this.
            at.setDispatcher(this);
            allocateNewActiveTrain(at);
            newTrainDone(at);

        } else {
            log.warn("failed to create Active Train '{}'", trainNameToUse);
            throw new IllegalArgumentException(Bundle.getMessage("Error48", trainNameToUse));
        }
    }

    /**
     * Get a list of {@link jmri.jmrit.display.layoutEditor.LayoutBlock} that represent a route
     * @param start First Block
     * @param dest Last Block
     * @param via Next Block
     * @return null if a route cannot be found, else the list.
     */
    protected List<LayoutBlock> getAdHocRoute(Block start, Block dest, Block via) {
        LayoutBlockManager lBM = jmri.InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock lbStart = lBM.getByUserName(start.getDisplayName(DisplayOptions.USERNAME));
        LayoutBlock lbEnd = lBM.getByUserName(dest.getDisplayName(DisplayOptions.USERNAME));
        LayoutBlock lbVia =  lBM.getByUserName(via.getDisplayName(DisplayOptions.USERNAME));
        List<LayoutBlock> blocks = new ArrayList<LayoutBlock>();
        try {
            boolean result = lBM.getLayoutBlockConnectivityTools().checkValidDest(
                    lbStart, lbVia, lbEnd, blocks, LayoutBlockConnectivityTools.Routing.NONE);
            if (!result) {
                JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("Error51"),
                    Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
            blocks = lBM.getLayoutBlockConnectivityTools().getLayoutBlocks(
                    lbStart, lbEnd, lbVia, false, LayoutBlockConnectivityTools.Routing.NONE);
        } catch (JmriException JEx) {
            log.error("Finding route {}",JEx.getMessage());
            return null;
        }
        return blocks;
    }

    /**
     * Converts a list of {@link jmri.jmrit.display.layoutEditor.LayoutBlock} that represent a route to a transit.
     * @param start First Block
     * @param dest Last Block
     * @param via Next Block
     * @return null if the transit is valid. Else an AdHoc transit
     */
    protected Transit createTemporaryTransit(Block start, Block dest, Block via) {
        List<LayoutBlock> blocks =  getAdHocRoute( start,  dest,  via);
        if (blocks == null) {
            return null;
        }
        SectionManager sm = jmri.InstanceManager.getDefault(SectionManager.class);
        Transit tempTransit = null;
        int wNo = 0;
        String baseTransitName = "-" + start.getDisplayName() + "-" + dest.getDisplayName();
        while (tempTransit == null && wNo < 99) {
            wNo++;
            try {
                tempTransit = transitManager.createNewTransit("#" + Integer.toString(wNo) + baseTransitName);
            } catch (Exception ex) {
                log.trace("Transit [{}} already used, try next.", "#" + Integer.toString(wNo) + baseTransitName);
            }
        }
        if (tempTransit == null) {
            log.error("Limit of Dynamic Transits for [{}] has been exceeded!", baseTransitName);
            JmriJOptionPane.showMessageDialog(this, Bundle.getMessage("DynamicTransitsExceeded",baseTransitName),
                    Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            return null;
        }
        tempTransit.setTransitType(TransitType.DYNAMICADHOC);
        int seq = 1;
        TransitSection prevTs = null;
        TransitSection curTs = null;
        for (LayoutBlock lB : blocks) {
            Block b = lB.getBlock();
            Section currentSection = sm.createNewSection(tempTransit.getUserName() + Integer.toString(seq) + "-" + b.getDisplayName());
            currentSection.setSectionType(Section.DYNAMICADHOC);
            currentSection.addBlock(b);
            if (curTs == null) {
                //first block shove it in.
                curTs = new TransitSection(currentSection, seq, Section.FORWARD);
            } else {
                prevTs = curTs;
                EntryPoint fEp = new EntryPoint(prevTs.getSection().getBlockBySequenceNumber(0),b,"up");
                fEp.setTypeReverse();
                prevTs.getSection().addToReverseList(fEp);
                EntryPoint rEp = new EntryPoint(b,prevTs.getSection().getBlockBySequenceNumber(0),"down");
                rEp.setTypeForward();
                currentSection.addToForwardList(rEp);
                curTs = new TransitSection(currentSection, seq, Section.FORWARD);
            }
            curTs.setTemporary(true);
            tempTransit.addTransitSection(curTs);
            seq++;
        }
        return tempTransit;
    }

    protected enum TrainsFrom {
        TRAINSFROMROSTER,
        TRAINSFROMOPS,
        TRAINSFROMUSER,
        TRAINSFROMSETLATER
    }

    // Dispatcher options (saved to disk if user requests, and restored if present)
    private LayoutEditor _LE = null;
    public static final int SIGNALHEAD = 0x00;
    public static final int SIGNALMAST = 0x01;
    public static final int SECTIONSALLOCATED = 2;
    private int _SignalType = SIGNALHEAD;
    private String _StoppingSpeedName = "RestrictedSlow";
    private boolean _UseConnectivity = false;
    private boolean _HasOccupancyDetection = false; // "true" if blocks have occupancy detection
    private boolean _SetSSLDirectionalSensors = true;
    private TrainsFrom _TrainsFrom = TrainsFrom.TRAINSFROMROSTER;
    private boolean _AutoAllocate = false;
    private boolean _AutoRelease = false;
    private boolean _AutoTurnouts = false;
    private boolean _TrustKnownTurnouts = false;
    private boolean _UseOccupiedTrackSpeed = false;
    private boolean _PreventDeadlock = false;
    private boolean _useStrictTrainTracking = true;
    private boolean _WaitWhereTrainsCanStop = false;
    private boolean _StopByDistanceAsBefore = false;
    private boolean _stopSensorsAtFirstReport = false;
    private boolean _emergencyStopPastStoppingSensor = false;
    private boolean _useDarkBlocks = false;
    private boolean _useTurnoutConnectionDelay = false;
    private boolean _ShortActiveTrainNames = false;
    private boolean _ShortNameInBlock = true;
    private boolean _RosterEntryInBlock = false;
    private boolean _ExtraColorForAllocated = true;
    private boolean _NameInAllocatedBlock = false;
    private boolean _UseScaleMeters = false;  // "true" if scale meters, "false" for scale feet
    private Scale _LayoutScale = ScaleManager.getScale("HO");
    private boolean _SupportVSDecoder = false;
    private int _MinThrottleInterval = 100; //default time (in ms) between consecutive throttle commands
    /** The default of {@link #getStopResponseTime()}, as in earlier versions. */
    public static final int DEFAULT_STOP_RESPONSE_TIME = 1500;
    /** The largest stop response time, in ms. */
    public static final int MAX_STOP_RESPONSE_TIME = 5000;
    private int _StopResponseTime = DEFAULT_STOP_RESPONSE_TIME;
    private int _FullRampTime = 10000; //default time (in ms) for RAMP_FAST to go from 0% to 100%
    private boolean _HoldTrainsWhilePowerOff = false;
    private int _PowerResumeDelay = 5; // seconds after track power returns before held trains resume
    private final PowerOffHold _powerOffHold = new PowerOffHold(this);
    private float maximumLineSpeed = 0.0f;

    // operational instance variables
    private Thread autoAllocateThread ;
    private static final jmri.NamedBean.DisplayOptions USERSYS = jmri.NamedBean.DisplayOptions.USERNAME_SYSTEMNAME;
    // changed and read on several threads, such as the layout thread's and the Auto Allocator's, as are the
    // allocated Sections: each reader works on the list as it was at one moment
    private final List<ActiveTrain> activeTrainsList = new CopyOnWriteArrayList<>();  // list of ActiveTrain objects
    private final List<java.beans.PropertyChangeListener> _atListeners
            = new ArrayList<>();
    private final List<ActiveTrain> delayedTrains = new ArrayList<>();  // list of delayed Active Trains
    private final List<ActiveTrain> restartingTrainsList = new ArrayList<>();  // list of Active Trains with restart requests
    private final TransitManager transitManager = InstanceManager.getDefault(jmri.TransitManager.class);
    // List of AllocatedRequest objects. Changed by the layout thread (Swing
    // thread), the Auto Allocator and throttle threads, and read by the Auto
    // Allocator and the requests table, so each change is made whole and each
    // reader works on a copy taken at one moment.
    private final List<AllocationRequest> allocationRequests = new CopyOnWriteArrayList<>();
    protected final List<AllocatedSection> allocatedSections = new CopyOnWriteArrayList<>();  // List of AllocatedSection objects
    private boolean optionsRead = false;
    private AutoTurnouts autoTurnouts = null;
    private AutoAllocate autoAllocate = null;

    /**
     * For tests: automated allocation.
     *
     * @return the allocator, or null with no Layout Editor panel
     */
    AutoAllocate getAllocator() {
        return autoAllocate;
    }

    private OptionsMenu optionsMenu = null;
    private ActivateTrainFrame atFrame = null;
    private EditorManager editorManager = null;

    public ActivateTrainFrame getActiveTrainFrame() {
        if (atFrame == null) {
            atFrame = new ActivateTrainFrame(this);
        }
        return atFrame;
    }
    private boolean newTrainActive = false;

    public boolean getNewTrainActive() {
        return newTrainActive;
    }

    public void setNewTrainActive(boolean boo) {
        newTrainActive = boo;
    }
    private AutoTrainsFrame _autoTrainsFrame = null;
    private final Timebase fastClock = InstanceManager.getNullableDefault(jmri.Timebase.class);
    private final Sensor fastClockSensor = InstanceManager.sensorManagerInstance().provideSensor("ISCLOCKRUNNING");
    private transient java.beans.PropertyChangeListener minuteChangeListener = null;
    private java.util.Date lastFastClockTime = null;  // fast clock time at the last minute change

    // dispatcher window variables
    protected JmriJFrame dispatcherFrame = null;
    private Container contentPane = null;
    public ActiveTrainsTableModel activeTrainsTableModel = null;
    private JButton addTrainButton = null;
    private JButton terminateTrainButton = null;
    private JButton cancelRestartButton = null;
    private JButton allocateExtraButton = null;
    private JCheckBox autoReleaseBox = null;
    private JCheckBox autoAllocateBox = null;
    private AllocationRequestTableModel allocationRequestTableModel = null;
    private AllocatedSectionTableModel allocatedSectionTableModel = null;

    void initializeOptions() {
        if (optionsRead) {
            return;
        }
        optionsRead = true;
        try {
            InstanceManager.getDefault(OptionsFile.class).readDispatcherOptions(this);
        } catch (org.jdom2.JDOMException jde) {
            log.error("JDOM Exception when retrieving dispatcher options", jde);
        } catch (java.io.IOException ioe) {
            log.error("I/O Exception when retrieving dispatcher options", ioe);
        }
    }

    void openDispatcherWindow() {
        if (dispatcherFrame == null) {
            if (editorManager.getAll(LayoutEditor.class).size() > 0 && autoAllocate == null) {
                autoAllocate = new AutoAllocate(this, allocationRequests);
                autoAllocateThread = jmri.util.ThreadingUtil.newThread(autoAllocate, "Auto Allocator ");
                autoAllocateThread.start();
            }
            dispatcherFrame = this;
            dispatcherFrame.setTitle(Bundle.getMessage("TitleDispatcher"));
            JMenuBar menuBar = new JMenuBar();
            optionsMenu = new OptionsMenu(this);
            menuBar.add(optionsMenu);
            setJMenuBar(menuBar);
            dispatcherFrame.addHelpMenu("package.jmri.jmrit.dispatcher.Dispatcher", true);
            contentPane = dispatcherFrame.getContentPane();
            contentPane.setLayout(new BoxLayout(contentPane, BoxLayout.Y_AXIS));

            // set up active trains table
            JPanel p11 = new JPanel();
            p11.setLayout(new FlowLayout());
            p11.add(new JLabel(Bundle.getMessage("ActiveTrainTableTitle")));
            contentPane.add(p11);
            JPanel p12 = new JPanel();
            p12.setLayout(new BorderLayout());
             activeTrainsTableModel = new ActiveTrainsTableModel();
            JTable activeTrainsTable = new JTable(activeTrainsTableModel);
            activeTrainsTable.setName(this.getClass().getName().concat(":activeTrainsTableModel"));
            activeTrainsTable.setRowSelectionAllowed(false);
            activeTrainsTable.setPreferredScrollableViewportSize(new java.awt.Dimension(950, 160));
            activeTrainsTable.setColumnModel(new XTableColumnModel());
            activeTrainsTable.createDefaultColumnsFromModel();
            XTableColumnModel activeTrainsColumnModel = (XTableColumnModel)activeTrainsTable.getColumnModel();
            // Button Columns
            TableColumn allocateButtonColumn = activeTrainsColumnModel.getColumn(ActiveTrainsTableModel.ALLOCATEBUTTON_COLUMN);
            allocateButtonColumn.setCellEditor(new ButtonEditor(new JButton()));
            allocateButtonColumn.setResizable(true);
            ButtonRenderer buttonRenderer = new ButtonRenderer();
            activeTrainsTable.setDefaultRenderer(JButton.class, buttonRenderer);
            JButton sampleButton = new JButton("WWW..."); //by default 3 letters and elipse
            activeTrainsTable.setRowHeight(sampleButton.getPreferredSize().height);
            allocateButtonColumn.setPreferredWidth((sampleButton.getPreferredSize().width) + 2);
            TableColumn terminateTrainButtonColumn = activeTrainsColumnModel.getColumn(ActiveTrainsTableModel.TERMINATEBUTTON_COLUMN);
            terminateTrainButtonColumn.setCellEditor(new ButtonEditor(new JButton()));
            terminateTrainButtonColumn.setResizable(true);
            buttonRenderer = new ButtonRenderer();
            activeTrainsTable.setDefaultRenderer(JButton.class, buttonRenderer);
            sampleButton = new JButton("WWW...");
            activeTrainsTable.setRowHeight(sampleButton.getPreferredSize().height);
            terminateTrainButtonColumn.setPreferredWidth((sampleButton.getPreferredSize().width) + 2);

            addMouseListenerToHeader(activeTrainsTable);

            activeTrainsTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            JScrollPane activeTrainsTableScrollPane = new JScrollPane(activeTrainsTable);
            p12.add(activeTrainsTableScrollPane, BorderLayout.CENTER);
            contentPane.add(p12);

            JPanel p13 = new JPanel();
            p13.setLayout(new FlowLayout());
            p13.add(addTrainButton = new JButton(Bundle.getMessage("InitiateTrain") + "..."));
            addTrainButton.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (!newTrainActive) {
                        getActiveTrainFrame().initiateTrain(e);
                        newTrainActive = true;
                    } else {
                        getActiveTrainFrame().showActivateFrame();
                    }
                }
            });
            addTrainButton.setToolTipText(Bundle.getMessage("InitiateTrainButtonHint"));
            p13.add(new JLabel("   "));
            p13.add(new JLabel("   "));
            p13.add(allocateExtraButton = new JButton(Bundle.getMessage("AllocateExtra") + "..."));
            allocateExtraButton.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    allocateExtraSection(e);
                }
            });
            allocateExtraButton.setToolTipText(Bundle.getMessage("AllocateExtraButtonHint"));
            p13.add(new JLabel("   "));
            p13.add(cancelRestartButton = new JButton(Bundle.getMessage("CancelRestart") + "..."));
            cancelRestartButton.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (!newTrainActive) {
                        cancelRestart(e);
                    } else if (restartingTrainsList.size() > 0) {
                        getActiveTrainFrame().showActivateFrame();
                        JmriJOptionPane.showMessageDialog(dispatcherFrame, Bundle.getMessage("Message2"),
                                Bundle.getMessage("MessageTitle"), JmriJOptionPane.INFORMATION_MESSAGE);
                    } else {
                        getActiveTrainFrame().showActivateFrame();
                    }
                }
            });
            cancelRestartButton.setToolTipText(Bundle.getMessage("CancelRestartButtonHint"));
            p13.add(new JLabel("   "));
            p13.add(terminateTrainButton = new JButton(Bundle.getMessage("TerminateTrain"))); // immediate if there is only one train
            terminateTrainButton.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (!newTrainActive) {
                        terminateTrain(e);
                    } else if (activeTrainsList.size() > 0) {
                        getActiveTrainFrame().showActivateFrame();
                        JmriJOptionPane.showMessageDialog(dispatcherFrame, Bundle.getMessage("Message1"),
                                Bundle.getMessage("MessageTitle"), JmriJOptionPane.INFORMATION_MESSAGE);
                    } else {
                        getActiveTrainFrame().showActivateFrame();
                    }
                }
            });
            terminateTrainButton.setToolTipText(Bundle.getMessage("TerminateTrainButtonHint"));
            contentPane.add(p13);

            // Reset and then persist the table's ui state
            JTablePersistenceManager tpm = InstanceManager.getNullableDefault(JTablePersistenceManager.class);
            if (tpm != null) {
                tpm.resetState(activeTrainsTable);
                tpm.persist(activeTrainsTable);
            }

            // set up pending allocations table
            contentPane.add(new JSeparator());
            JPanel p21 = new JPanel();
            p21.setLayout(new FlowLayout());
            p21.add(new JLabel(Bundle.getMessage("RequestedAllocationsTableTitle")));
            contentPane.add(p21);
            JPanel p22 = new JPanel();
            p22.setLayout(new BorderLayout());
            allocationRequestTableModel = new AllocationRequestTableModel();
            JTable allocationRequestTable = new JTable(allocationRequestTableModel);
            allocationRequestTable.setName(this.getClass().getName().concat(":allocationRequestTable"));
            allocationRequestTable.setRowSelectionAllowed(false);
            allocationRequestTable.setPreferredScrollableViewportSize(new java.awt.Dimension(950, 100));
            allocationRequestTable.setColumnModel(new XTableColumnModel());
            allocationRequestTable.createDefaultColumnsFromModel();
            XTableColumnModel allocationRequestColumnModel = (XTableColumnModel)allocationRequestTable.getColumnModel();
            // Button Columns
            TableColumn allocateColumn = allocationRequestColumnModel.getColumn(AllocationRequestTableModel.ALLOCATEBUTTON_COLUMN);
            allocateColumn.setCellEditor(new ButtonEditor(new JButton()));
            allocateColumn.setResizable(true);
            buttonRenderer = new ButtonRenderer();
            allocationRequestTable.setDefaultRenderer(JButton.class, buttonRenderer);
            sampleButton = new JButton(Bundle.getMessage("AllocateButton"));
            allocationRequestTable.setRowHeight(sampleButton.getPreferredSize().height);
            allocateColumn.setPreferredWidth((sampleButton.getPreferredSize().width) + 2);
            TableColumn cancelButtonColumn = allocationRequestColumnModel.getColumn(AllocationRequestTableModel.CANCELBUTTON_COLUMN);
            cancelButtonColumn.setCellEditor(new ButtonEditor(new JButton()));
            cancelButtonColumn.setResizable(true);
            cancelButtonColumn.setPreferredWidth((sampleButton.getPreferredSize().width) + 2);
            // add listener
            addMouseListenerToHeader(allocationRequestTable);
            allocationRequestTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            JScrollPane allocationRequestTableScrollPane = new JScrollPane(allocationRequestTable);
            p22.add(allocationRequestTableScrollPane, BorderLayout.CENTER);
            contentPane.add(p22);
            if (tpm != null) {
                tpm.resetState(allocationRequestTable);
                tpm.persist(allocationRequestTable);
            }

            // set up allocated sections table
            contentPane.add(new JSeparator());
            JPanel p30 = new JPanel();
            p30.setLayout(new FlowLayout());
            p30.add(new JLabel(Bundle.getMessage("AllocatedSectionsTitle") + "    "));
            autoAllocateBox = new JCheckBox(Bundle.getMessage("AutoDispatchItem"));
            p30.add(autoAllocateBox);
            autoAllocateBox.setToolTipText(Bundle.getMessage("AutoAllocateBoxHint"));
            autoAllocateBox.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    handleAutoAllocateChanged(e);
                }
            });
            autoAllocateBox.setSelected(_AutoAllocate);
            autoReleaseBox = new JCheckBox(Bundle.getMessage("AutoReleaseBoxLabel"));
            p30.add(autoReleaseBox);
            autoReleaseBox.setToolTipText(Bundle.getMessage("AutoReleaseBoxHint"));
            autoReleaseBox.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    handleAutoReleaseChanged(e);
                }
            });
            autoReleaseBox.setSelected(_AutoAllocate); // initialize autoRelease to match autoAllocate
            _AutoRelease = _AutoAllocate;
            contentPane.add(p30);
            JPanel p31 = new JPanel();
            p31.setLayout(new BorderLayout());
            allocatedSectionTableModel = new AllocatedSectionTableModel();
            JTable allocatedSectionTable = new JTable(allocatedSectionTableModel);
            allocatedSectionTable.setName(this.getClass().getName().concat(":allocatedSectionTable"));
            allocatedSectionTable.setRowSelectionAllowed(false);
            allocatedSectionTable.setPreferredScrollableViewportSize(new java.awt.Dimension(730, 200));
            allocatedSectionTable.setColumnModel(new XTableColumnModel());
            allocatedSectionTable.createDefaultColumnsFromModel();
            XTableColumnModel allocatedSectionColumnModel = (XTableColumnModel)allocatedSectionTable.getColumnModel();
            // Button columns
            TableColumn releaseColumn = allocatedSectionColumnModel.getColumn(AllocatedSectionTableModel.RELEASEBUTTON_COLUMN);
            releaseColumn.setCellEditor(new ButtonEditor(new JButton()));
            releaseColumn.setResizable(true);
            allocatedSectionTable.setDefaultRenderer(JButton.class, buttonRenderer);
            JButton sampleAButton = new JButton(Bundle.getMessage("ReleaseButton"));
            allocatedSectionTable.setRowHeight(sampleAButton.getPreferredSize().height);
            releaseColumn.setPreferredWidth((sampleAButton.getPreferredSize().width) + 2);
            JScrollPane allocatedSectionTableScrollPane = new JScrollPane(allocatedSectionTable);
            p31.add(allocatedSectionTableScrollPane, BorderLayout.CENTER);
            // add listener
            addMouseListenerToHeader(allocatedSectionTable);
            allocatedSectionTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            contentPane.add(p31);
            if (tpm != null) {
                tpm.resetState(allocatedSectionTable);
                tpm.persist(allocatedSectionTable);
            }
        }
        ThreadingUtil.runOnGUI( () -> {
            dispatcherFrame.pack();
            dispatcherFrame.setVisible(true);
        });
    }

    /**
     * Release an Allocated Section when the dispatcher clicks its Release
     * button in the Allocated Sections table.
     * <p>
     * Only a train's oldest Section, once the train has left it, or its
     * furthest allocated Section, if the train has not reached it, can be
     * released, so that the train's route is never left with a gap. The
     * Section directly ahead of the train can only be released while the
     * train is stopped, and the dispatcher is then offered to terminate the
     * train. With Auto Allocate on, a release ahead of the train puts the
     * train's allocation on hold, so that the Section is not allocated to it
     * again straight away. Scripts and Dispatcher's own releases are not
     * restricted.
     *
     * @param index the row of the Allocated Section in the table
     */
    void releaseAllocatedSectionFromTable(int index) {
        AllocatedSection as = allocatedSections.get(index);
        String refusal = getManualReleaseRefusal(as);
        if (refusal != null) {
            JmriJOptionPane.showMessageDialog(dispatcherFrame, refusal,
                    Bundle.getMessage("WarningTitle"), JmriJOptionPane.WARNING_MESSAGE);
            return;
        }
        ActiveTrain at = as.getActiveTrain();
        boolean aheadOfTrain = !as.getEntered();
        boolean nextOfTrain = aheadOfTrain && isNextSectionOfTrain(as);
        if (aheadOfTrain && _AutoAllocate) {
            // before the release is queued, so that the allocator cannot allocate it again first
            at.holdAllocation(true);
            activeTrainsTableModel.fireTableDataChanged();
        }
        releaseAllocatedSection(as, false);
        if (nextOfTrain) {
            int selectedValue = JmriJOptionPane.showOptionDialog(dispatcherFrame,
                    java.text.MessageFormat.format(Bundle.getMessage("QuestionTerminateAfterRelease"),
                            new Object[]{as.getSectionName(), at.getActiveTrainName()}),
                    Bundle.getMessage("MessageTitle"),
                    JmriJOptionPane.DEFAULT_OPTION, JmriJOptionPane.QUESTION_MESSAGE, null,
                    new Object[]{Bundle.getMessage("ButtonYes"), Bundle.getMessage("ButtonNo")},
                    Bundle.getMessage("ButtonNo"));
            if (selectedValue == 0) { // array position 0, Yes pressed
                terminateActiveTrain(at, true, false);
            }
        }
    }

    /**
     * Get why the dispatcher may not release an Allocated Section from the
     * Allocated Sections table.
     *
     * @param as the Allocated Section
     * @return the reason, to show to the dispatcher, or null if it may be
     *         released
     */
    @CheckForNull
    String getManualReleaseRefusal(@Nonnull AllocatedSection as) {
        if (as.getSection().getOccupancy() == Section.OCCUPIED) {
            return java.text.MessageFormat.format(Bundle.getMessage("ReleaseRefusedOccupied"),
                    new Object[]{as.getSectionName()});
        }
        AllocatedSection oldest = null;
        AllocatedSection furthest = null;
        for (AllocatedSection a : as.getActiveTrain().getAllocatedSectionList()) {
            if (oldest == null || a.getAllocationNumber() < oldest.getAllocationNumber()) {
                oldest = a;
            }
            if (furthest == null || a.getAllocationNumber() > furthest.getAllocationNumber()) {
                furthest = a;
            }
        }
        if (as == oldest && as.getExited()) {
            return null;
        }
        if (as == furthest && !as.getEntered()) {
            if (isNextSectionOfTrain(as) && !isTrainStopped(as.getActiveTrain())) {
                return java.text.MessageFormat.format(Bundle.getMessage("ReleaseRefusedMoving"),
                        new Object[]{as.getSectionName(), as.getActiveTrain().getActiveTrainName()});
            }
            return null;
        }
        return java.text.MessageFormat.format(Bundle.getMessage("ReleaseRefusedMiddle"),
                new Object[]{as.getSectionName(), as.getActiveTrain().getActiveTrainName()});
    }

    /**
     * Whether an Allocated Section is the one directly ahead of its train:
     * the train has not entered it, nor any Section allocated before it.
     */
    private boolean isNextSectionOfTrain(@Nonnull AllocatedSection as) {
        if (as.getEntered()) {
            return false;
        }
        for (AllocatedSection a : as.getActiveTrain().getAllocatedSectionList()) {
            if (a != as && !a.getEntered() && a.getAllocationNumber() < as.getAllocationNumber()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a train is stopped, so that the Section ahead of it may be
     * released: an automatic train's engineer must have stopped it, and any
     * other train must be STOPPED or WAITING.
     */
    private boolean isTrainStopped(@Nonnull ActiveTrain at) {
        if (at.getMode() == ActiveTrain.AUTOMATIC && at.getAutoActiveTrain() != null) {
            AutoActiveTrain.AutoEngineer engineer = at.getAutoActiveTrain().getAutoEngineer();
            return engineer == null || engineer.isStopped();
        }
        return at.getStatus() == ActiveTrain.STOPPED || at.getStatus() == ActiveTrain.WAITING;
    }

    // allocate extra window variables
    private JmriJFrame extraFrame = null;
    private Container extraPane = null;
    private final JComboBox<String> atSelectBox = new JComboBox<>();
    private final JComboBox<String> extraBox = new JComboBox<>();
    private final List<Section> extraBoxList = new ArrayList<>();
    private int atSelectedIndex = -1;

    public void allocateExtraSection(ActionEvent e, ActiveTrain at) {
        allocateExtraSection(e);
        if (_ShortActiveTrainNames) {
            atSelectBox.setSelectedItem(at.getTrainName());
        } else {
            atSelectBox.setSelectedItem(at.getActiveTrainName());
        }
    }

    // allocate an extra Section to an Active Train
    private void allocateExtraSection(ActionEvent e) {
        if (extraFrame == null) {
            extraFrame = new JmriJFrame(Bundle.getMessage("ExtraTitle"));
            extraFrame.addHelpMenu("package.jmri.jmrit.dispatcher.AllocateExtra", true);
            extraPane = extraFrame.getContentPane();
            extraPane.setLayout(new BoxLayout(extraFrame.getContentPane(), BoxLayout.Y_AXIS));
            JPanel p1 = new JPanel();
            p1.setLayout(new FlowLayout());
            p1.add(new JLabel(Bundle.getMessage("ActiveColumnTitle") + ":"));
            p1.add(atSelectBox);
            atSelectBox.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    handleATSelectionChanged(e);
                }
            });
            atSelectBox.setToolTipText(Bundle.getMessage("ATBoxHint"));
            extraPane.add(p1);
            JPanel p2 = new JPanel();
            p2.setLayout(new FlowLayout());
            p2.add(new JLabel(Bundle.getMessage("ExtraBoxLabel") + ":"));
            p2.add(extraBox);
            extraBox.setToolTipText(Bundle.getMessage("ExtraBoxHint"));
            extraPane.add(p2);
            JPanel p7 = new JPanel();
            p7.setLayout(new FlowLayout());
            JButton cancelButton = null;
            p7.add(cancelButton = new JButton(Bundle.getMessage("ButtonCancel")));
            cancelButton.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    cancelExtraRequested(e);
                }
            });
            cancelButton.setToolTipText(Bundle.getMessage("CancelExtraHint"));
            p7.add(new JLabel("    "));
            JButton aExtraButton = null;
            p7.add(aExtraButton = new JButton(Bundle.getMessage("AllocateButton")));
            aExtraButton.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    addExtraRequested(e);
                }
            });
            aExtraButton.setToolTipText(Bundle.getMessage("AllocateButtonHint"));
            extraPane.add(p7);
        }
        initializeATComboBox();
        initializeExtraComboBox();
        extraFrame.pack();
        extraFrame.setVisible(true);
    }

    private void handleAutoAllocateChanged(ActionEvent e) {
        setAutoAllocate(autoAllocateBox.isSelected());
        stopStartAutoAllocateRelease();
        if (autoAllocateBox != null) {
            autoAllocateBox.setSelected(_AutoAllocate);
        }

        if (optionsMenu != null) {
            optionsMenu.initializeMenu();
        }
        if (_AutoAllocate ) {
            queueScanOfAllocationRequests();
        }
    }

    /*
     * Queue a scan
     */
    protected void queueScanOfAllocationRequests() {
        // there is none while the message that Auto Allocate needs a panel waits to be answered
        if (_AutoAllocate && autoAllocate != null) {
            autoAllocate.scanAllocationRequests(new TaskAllocateRelease(TaskAction.SCAN_REQUESTS));
        }
    }

    /*
     * Queue a release all reserved sections for a train.
     */
    protected void queueReleaseOfReservedSections(String trainName) {
        if (_AutoRelease || _AutoAllocate) {
            autoAllocate.scanAllocationRequests(new TaskAllocateRelease(TaskAction.RELEASE_RESERVED, trainName));
        }
    }

    /*
     * Queue a release all reserved sections for a train.
     */
    protected void queueAllocate(AllocationRequest aRequest) {
        if (_AutoRelease || _AutoAllocate) {
            autoAllocate.scanAllocationRequests(new TaskAllocateRelease(TaskAction.ALLOCATE_IMMEDIATE, aRequest));
        }
    }

    /*
     * Wait until every task already queued, including the one being run now,
     * has been completed.
     * On the GUI thread, events are still handled while waiting.
     */
    protected void queueWaitForEmpty() {
        Thread allocatorThread = autoAllocateThread;
        if (!_AutoAllocate || autoAllocate == null || allocatorThread == null
                || Thread.currentThread() == allocatorThread) {
            // nothing to wait for, or called by a task: tasks run one at a time
            return;
        }
        CountDownLatch done = new CountDownLatch(1);
        autoAllocate.scanAllocationRequests(new TaskAllocateRelease(TaskAction.BARRIER, done::countDown));
        if (ThreadingUtil.isGUIThread()) {
            SecondaryLoop loop = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
            javax.swing.Timer check = new javax.swing.Timer(10, e -> {
                if (done.getCount() == 0 || !allocatorThread.isAlive()) {
                    loop.exit();
                }
            });
            check.start();
            loop.enter();
            check.stop();
            return;
        }
        try {
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                if (!allocatorThread.isAlive()) {
                    return;
                }
            }
        } catch (InterruptedException iex) {
            // we closing do done
            Thread.currentThread().interrupt();
        }
    }

    /*
     * Queue a general release of completed sections
     */
    protected void queueReleaseOfCompletedAllocations() {
        // there is none while the message that Auto Release needs a panel waits to be answered
        if (_AutoRelease && autoAllocate != null) {
            autoAllocate.scanAllocationRequests(new TaskAllocateRelease(TaskAction.AUTO_RELEASE));
        }
    }

    /*
     * autorelease option has been changed
     */
    private void handleAutoReleaseChanged(ActionEvent e) {
        _AutoRelease = autoReleaseBox.isSelected();
        stopStartAutoAllocateRelease();
        if (autoReleaseBox != null) {
            autoReleaseBox.setSelected(_AutoRelease);
        }
        if (_AutoRelease) {
            queueReleaseOfCompletedAllocations();
        }
    }

    /* Check trainName not in use */
    protected boolean isTrainFree(String rName) {
        for (ActiveTrain at : activeTrainsList) {
            if (rName.equals(at.getTrainName())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Check DCC not already in use
     * @param addr DCC address.
     * @return true / false
     */
    public boolean isAddressFree(int addr) {
        for (ActiveTrain at : activeTrainsList) {
            if (addr == Integer.parseInt(at.getDccAddress())) {
                return false;
            }
        }
        return true;
    }

    private void handleATSelectionChanged(ActionEvent e) {
        atSelectedIndex = atSelectBox.getSelectedIndex();
        initializeExtraComboBox();
        extraFrame.pack();
        extraFrame.setVisible(true);
    }

    private void initializeATComboBox() {
        atSelectedIndex = -1;
        atSelectBox.removeAllItems();
        for (int i = 0; i < activeTrainsList.size(); i++) {
            ActiveTrain at = activeTrainsList.get(i);
            if (_ShortActiveTrainNames) {
                atSelectBox.addItem(at.getTrainName());
            } else {
                atSelectBox.addItem(at.getActiveTrainName());
            }
        }
        if (activeTrainsList.size() > 0) {
            atSelectBox.setSelectedIndex(0);
            atSelectedIndex = 0;
        }
    }

    private void initializeExtraComboBox() {
        extraBox.removeAllItems();
        extraBoxList.clear();
        if (atSelectedIndex < 0) {
            return;
        }
        ActiveTrain at = activeTrainsList.get(atSelectedIndex);
        //Transit t = at.getTransit();
        List<AllocatedSection> allocatedSectionList = at.getAllocatedSectionList();
        for (Section s : InstanceManager.getDefault(jmri.SectionManager.class).getNamedBeanSet()) {
            if (s.getState() == Section.FREE) {
                // not already allocated, check connectivity to this train's allocated sections
                boolean connected = false;
                for (int k = 0; k < allocatedSectionList.size(); k++) {
                    if (connected(s, allocatedSectionList.get(k).getSection())) {
                        connected = true;
                    }
                }
                if (connected) {
                    // add to the combo box, not allocated and connected to allocated
                    extraBoxList.add(s);
                    extraBox.addItem(getSectionName(s));
                }
            }
        }
        if (extraBoxList.size() > 0) {
            extraBox.setSelectedIndex(0);
        }
    }

    private boolean connected(Section s1, Section s2) {
        if ((s1 != null) && (s2 != null)) {
            List<EntryPoint> s1Entries = s1.getEntryPointList();
            List<EntryPoint> s2Entries = s2.getEntryPointList();
            for (int i = 0; i < s1Entries.size(); i++) {
                Block b = s1Entries.get(i).getFromBlock();
                for (int j = 0; j < s2Entries.size(); j++) {
                    if (b == s2Entries.get(j).getBlock()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public String getSectionName(Section sec) {
        String s = sec.getDisplayName();
        return s;
    }

    private void cancelExtraRequested(ActionEvent e) {
        extraFrame.setVisible(false);
        extraFrame.dispose();   // prevent listing in the Window menu.
        extraFrame = null;
    }

    private void addExtraRequested(ActionEvent e) {
        int index = extraBox.getSelectedIndex();
        if ((atSelectedIndex < 0) || (index < 0)) {
            cancelExtraRequested(e);
            return;
        }
        ActiveTrain at = activeTrainsList.get(atSelectedIndex);
        Section s = extraBoxList.get(index);
        if (s == at.getNextSectionToAllocate() && at.getTransit().containsSection(s)) {
            // this is a request that the next section in the transit be allocated
            allocateNextRequested(atSelectedIndex);
            return;
        }
        allocateExtraSection(at, s, extraFrame);
        if (extraFrame != null) {
            extraFrame.setVisible(false);
            extraFrame.dispose();   // prevent listing in the Window menu.
            extraFrame = null;
        }
    }

    /**
     * Allocate a Section to a train as Allocate Extra does, other than the
     * next Section of its Transit.
     *
     * @param at    the train
     * @param s     the Section
     * @param frame the window asking, for messages; may be null
     */
    void allocateExtraSection(ActiveTrain at, Section s, JmriJFrame frame) {
        Transit t = at.getTransit();
        AllocationRequest ar = null;
        boolean requested = false;
        if (t.containsSection(s)) {
            // requesting allocation of a section in the Transit, but not the next Section
            int seq = -99;
            List<Integer> seqList = t.getSeqListBySection(s);
            if (seqList.size() > 0) {
                seq = seqList.get(0);
            }
            if (seqList.size() > 1) {
                // this section is in the Transit multiple times
                int test = at.getNextSectionSeqNumber() - 1;
                int diff = java.lang.Math.abs(seq - test);
                for (int i = 1; i < seqList.size(); i++) {
                    if (diff > java.lang.Math.abs(test - seqList.get(i))) {
                        seq = seqList.get(i);
                        diff = java.lang.Math.abs(seq - test);
                    }
                }
            }
            requested = requestAllocation(at, s, at.getAllocationDirectionFromSectionAndSeq(s, seq),
                    seq, true, frame);
            ar = findAllocationRequestInQueue(s, seq,
                    at.getAllocationDirectionFromSectionAndSeq(s, seq), at);
        } else {
            // requesting allocation of a section outside of the Transit, in
            // the direction the train would enter it from its allocated track
            int direction = getExtraSectionDirection(s, at);
            requested = requestAllocation(at, s, direction, -99, true, frame);
            ar = findAllocationRequestInQueue(s, -99, direction, at);
        }
        // if allocation request is OK, allocate the Section, if not already allocated
        if (requested && (ar != null)) {
            allocateExtraRequest(ar);
        }
    }

    /**
     * Allocate an extra Section asked for from the Dispatcher window or by
     * {@link #extendActiveTrainsPath}. With automatic allocation on, the
     * request is already in the list the Auto Allocator scans, so it is
     * allocated by the Auto Allocator, in turn with its scan, and this waits
     * for it; allocating it here at the same time could find it half done, or
     * dispose of it while the Auto Allocator is looking at it.
     *
     * @param ar the request
     */
    private void allocateExtraRequest(@Nonnull AllocationRequest ar) {
        if (_AutoAllocate && autoAllocate != null && autoAllocateThread != null
                && autoAllocateThread.isAlive() && Thread.currentThread() != autoAllocateThread) {
            queueAllocate(ar);
            queueWaitForEmpty();
        } else {
            allocateSection(ar, null);
        }
    }

    /**
     * Get the direction a train would travel through a Section that is not in
     * its Transit, entering it from the track allocated to it: the direction
     * whose entry points include one from the train's most recently allocated
     * Section that adjoins it. A train running its Transit's Sections in their
     * reverse direction enters an adjoining Section in its reverse direction
     * too, if that is how the Section is defined.
     *
     * @param s  the Section to be allocated
     * @param at the train
     * @return {@link Section#FORWARD} or {@link Section#REVERSE};
     *         {@link Section#FORWARD} if no allocated Section leads into it
     */
    int getExtraSectionDirection(Section s, ActiveTrain at) {
        List<AllocatedSection> allocated = at.getAllocatedSectionList();
        for (int i = allocated.size() - 1; i >= 0; i--) {
            Section from = allocated.get(i).getSection();
            if (s.getEntryPointFromSection(from, Section.FORWARD) != null) {
                return Section.FORWARD;
            }
            if (s.getEntryPointFromSection(from, Section.REVERSE) != null) {
                return Section.REVERSE;
            }
        }
        return Section.FORWARD;
    }

    /**
     * Extend the allocation of a section to a active train. Allows a dispatcher
     * to manually route a train to its final destination.
     *
     * @param s      the section to allocate
     * @param at     the associated train
     * @param jFrame the window to update
     * @return true if section was allocated; false otherwise
     */
    public boolean extendActiveTrainsPath(Section s, ActiveTrain at, JmriJFrame jFrame) {
        // the train enters the new Section from its end Section, in the
        // Section's forward direction or in its reverse direction
        Section endSection = at.getEndBlockSection();
        if (endSection == null) {
            return false;
        }
        int direction;
        if (s.getEntryPointFromSection(endSection, Section.FORWARD) != null) {
            direction = Section.FORWARD;
        } else if (s.getEntryPointFromSection(endSection, Section.REVERSE) != null) {
            direction = Section.REVERSE;
        } else {
            return false;
        }
        if (at.getNextSectionToAllocate() == null) {

            int seq = at.getEndBlockSectionSequenceNumber() + 1;
            if (!at.addEndSection(s, seq)) {
                return false;
            }
            jmri.TransitSection ts = new jmri.TransitSection(s, seq, direction);
            ts.setTemporary(true);
            at.getTransit().addTransitSection(ts);

            boolean requested = requestAllocation(at, s, direction, seq, true, jFrame);

            AllocationRequest ar = findAllocationRequestInQueue(s, seq, direction, at);
            // if allocation request is OK, force an allocation the Section so that the dispatcher can then allocate futher paths through
            if (requested && (ar != null)) {
                allocateExtraRequest(ar);
                return true;
            }
        }
        return false;
    }

    public boolean removeFromActiveTrainPath(Section s, ActiveTrain at, JmriJFrame jFrame) {
        if (s == null || at == null) {
            return false;
        }
        if (at.getEndBlockSection() != s) {
            log.error("Active trains end section {} is not the same as the requested section to remove {}", at.getEndBlockSection().getDisplayName(USERSYS), s.getDisplayName(USERSYS));
            return false;
        }
        // what the train is letting go of may still wait for the Auto Allocator
        queueWaitForEmpty();
        if (at.getAllocatedSectionList().stream().allMatch(as -> as.getSection() == s)) {
            // the train has come into it, and let go of all behind it: it has nowhere else to end
            log.debug("{}: section [{}] not taken off its route, it is all the train has", at.getTrainName(),
                    s.getDisplayName(USERSYS));
            return false;
        }
        if (!at.getTransit().removeLastTemporarySection(s)) {
            return false;
        }

        //Need to find allocation and remove from list.
        for (AllocatedSection as : allocatedSections) {
            if (at == as.getActiveTrain() && as.getSection() == s) {
                releaseAllocatedSection(as, true);
            }
        }
        // the Section may be released by the Auto Allocator: until it is, it is still the train's last one
        queueWaitForEmpty();
        at.removeLastAllocatedSection();
        return true;
    }

    /**
     * Whether a holding is that of the Entry/Exit route a Section was added to
     * the end of a train's Transit for, by {@link #extendActiveTrainsPath}: it
     * is set for the train, though the train may not have come to it yet.
     */
    private static boolean isRouteAddedTo(@CheckForNull ActiveTrain at, Section s, Block b, jmri.BlockHolders.Holding h) {
        return at != null && h.getKind() == jmri.BlockHolders.Kind.ENTRY_EXIT && s == at.getEndBlockSection()
                && s.containsBlock(b) && at.getTransit().getTransitSectionList().stream()
                        .anyMatch(ts -> ts.getSection() == s && ts.isTemporary());
    }

    // cancel the automatic restart request of an Active Train from the button in the Dispatcher window
    void cancelRestart(ActionEvent e) {
        ActiveTrain at = null;
        if (restartingTrainsList.size() == 1) {
            at = restartingTrainsList.get(0);
        } else if (restartingTrainsList.size() > 1) {
            Object choices[] = new Object[restartingTrainsList.size()];
            for (int i = 0; i < restartingTrainsList.size(); i++) {
                if (_ShortActiveTrainNames) {
                    choices[i] = restartingTrainsList.get(i).getTrainName();
                } else {
                    choices[i] = restartingTrainsList.get(i).getActiveTrainName();
                }
            }
            Object selName = JmriJOptionPane.showInputDialog(dispatcherFrame,
                    Bundle.getMessage("CancelRestartChoice"),
                    Bundle.getMessage("CancelRestartTitle"), JmriJOptionPane.QUESTION_MESSAGE, null, choices, choices[0]);
            if (selName == null) {
                return;
            }
            for (int j = 0; j < restartingTrainsList.size(); j++) {
                if (selName.equals(choices[j])) {
                    at = restartingTrainsList.get(j);
                }
            }
        }
        if (at != null) {
            at.setResetWhenDone(false);
            for (int j = restartingTrainsList.size(); j > 0; j--) {
                if (restartingTrainsList.get(j - 1) == at) {
                    restartingTrainsList.remove(j - 1);
                    return;
                }
            }
        }
    }

    // terminate an Active Train from the button in the Dispatcher window
    void terminateTrain(ActionEvent e) {
        ActiveTrain at = null;
        if (activeTrainsList.size() == 1) {
            at = activeTrainsList.get(0);
        } else if (activeTrainsList.size() > 1) {
            Object choices[] = new Object[activeTrainsList.size()];
            for (int i = 0; i < activeTrainsList.size(); i++) {
                if (_ShortActiveTrainNames) {
                    choices[i] = activeTrainsList.get(i).getTrainName();
                } else {
                    choices[i] = activeTrainsList.get(i).getActiveTrainName();
                }
            }
            Object selName = JmriJOptionPane.showInputDialog(dispatcherFrame,
                    Bundle.getMessage("TerminateTrainChoice"),
                    Bundle.getMessage("TerminateTrainTitle"), JmriJOptionPane.QUESTION_MESSAGE, null, choices, choices[0]);
            if (selName == null) {
                return;
            }
            for (int j = 0; j < activeTrainsList.size(); j++) {
                if (selName.equals(choices[j])) {
                    at = activeTrainsList.get(j);
                }
            }
        }
        if (at != null) {
            terminateActiveTrain(at,true,false);
        }
    }

    /**
     * Checks that exit Signal Heads are in place for all Sections in this
     * Transit and for Block boundaries at turnouts or level crossings within
     * Sections of the Transit for the direction defined in this Transit. Signal
     * Heads are not required at anchor point block boundaries where both blocks
     * are within the same Section, and for turnouts with two or more
     * connections in the same Section.
     *
     * <p>
     * Moved from Transit in JMRI 4.19.7
     *
     * @param t The transit being checked.
     * @return 0 if all Sections have all required signals or the number of
     *         Sections missing required signals; -1 if the panel is null
     */
    private int checkSignals(Transit t) {
        int numErrors = 0;
        for (TransitSection ts : t.getTransitSectionList() ) {
            numErrors = numErrors + ts.getSection().placeDirectionSensors();
        }
        return numErrors;
    }

    /**
     * Validates connectivity through a Transit. Returns the number of errors
     * found. Sends log messages detailing the errors if break in connectivity
     * is detected. Checks all Sections before quitting.
     *
     * <p>
     * Moved from Transit in JMRI 4.19.7
     *
     * To support multiple panel dispatching, this version uses a null panel reference to bypass
     * the Section layout block connectivity checks. The assumption is that the existing block / path
     * relationships are valid.  When a section does not span panels, the layout block process can
     * result in valid block paths being removed.
     *
     * @return number of invalid sections
     */
    private int validateConnectivity(Transit t) {
        // A Section rewrites the Paths of its Blocks as it validates, which is safe on one thread at a
        // time only: so on the layout thread, whichever thread is creating the train (a script's own, say).
        // a one-element array, so that the count can be passed back from the code run on the layout thread
        int[] numErrors = {0};
        ThreadingUtil.runOnLayout(() -> {
            for (int i = 0; i < t.getTransitSectionList().size(); i++) {
                String s = t.getTransitSectionList().get(i).getSection().validate();
                if (!s.isEmpty()) {
                    log.error(s);
                    numErrors[0]++;
                }
            }
        });
        return numErrors[0];
    }

    // allocate the next section for an ActiveTrain at dispatcher's request
    void allocateNextRequested(int index) {
        // set up an Allocation Request
        ActiveTrain at = activeTrainsList.get(index);
        allocateNextRequestedForTrain(at);
    }

    // allocate the next section for an ActiveTrain
    protected void allocateNextRequestedForTrain(ActiveTrain at) {
        // set up an Allocation Request
        Section next = at.getNextSectionToAllocate();
        if (next == null) {
            return;
        }
        int seqNext = at.getNextSectionSeqNumber();
        int dirNext = at.getAllocationDirectionFromSectionAndSeq(next, seqNext);
        if (requestAllocation(at, next, dirNext, seqNext, true, dispatcherFrame)) {
            AllocationRequest ar = findAllocationRequestInQueue(next, seqNext, dirNext, at);
            if (ar == null) {
                return;
            }
            // attempt to allocate
            allocateSection(ar, null);
        }
    }

    /**
     * Creates a new ActiveTrain, and registers it with Dispatcher.
     *
     * @param transitID                       system or user name of a Transit
     *                                        in the Transit Table
     * @param trainID                         any text that identifies the train
     * @param tSource                         either ROSTER, OPERATIONS, or USER
     *                                        (see ActiveTrain.java)
     * @param startBlockName                  system or user name of Block where
     *                                        train currently resides
     * @param startBlockSectionSequenceNumber sequence number in the Transit of
     *                                        the Section containing the
     *                                        startBlock (if the startBlock is
     *                                        within the Transit), or of the
     *                                        Section the train will enter from
     *                                        the startBlock (if the startBlock
     *                                        is outside the Transit)
     * @param endBlockName                    system or user name of Block where
     *                                        train will end up after its
     *                                        transit
     * @param endBlockSectionSequenceNumber   sequence number in the Transit of
     *                                        the Section containing the
     *                                        endBlock.
     * @param autoRun                         set to "true" if computer is to
     *                                        run the train automatically,
     *                                        otherwise "false"
     * @param dccAddress                      required if "autoRun" is "true",
     *                                        set to null otherwise
     * @param priority                        any integer, higher number is
     *                                        higher priority. Used to arbitrate
     *                                        allocation request conflicts
     * @param resetWhenDone                   set to "true" if the Active Train
     *                                        is capable of continuous running
     *                                        and the user has requested that it
     *                                        be automatically reset for another
     *                                        run thru its Transit each time it
     *                                        completes running through its
     *                                        Transit.
     * @param reverseAtEnd                    true if train should automatically
     *                                        reverse at end of transit; false
     *                                        otherwise
     * @param showErrorMessages               "true" if error message dialogs
     *                                        are to be displayed for detected
     *                                        errors Set to "false" to suppress
     *                                        error message dialogs from this
     *                                        method.
     * @param frame                           window request is from, or "null"
     *                                        if not from a window
     * @param allocateMethod                  How allocations will be performed.
     *                                        999 - Allocate as many section from start to finish as it can
     *                                        0 - Allocate to the next "Safe" section. If it cannot allocate all the way to
     *                                        the next "safe" section it does not allocate any sections. It will
     *                                        not allocate beyond the next safe section until it arrives there. This
     *                                        is useful for bidirectional single track running.
     *                                        Any other positive number (in reality thats 1-150 as the create transit
     *                                        allows a max of 150 sections) allocate the specified number of sections a head.
     * @return a new ActiveTrain or null on failure
     */
    public ActiveTrain createActiveTrain(String transitID, String trainID, int tSource, String startBlockName,
            int startBlockSectionSequenceNumber, String endBlockName, int endBlockSectionSequenceNumber,
            boolean autoRun, String dccAddress, int priority, boolean resetWhenDone, boolean reverseAtEnd,
            boolean showErrorMessages, JmriJFrame frame, int allocateMethod) {
        log.debug("trainID:{}, tSource:{}, startBlockName:{}, startBlockSectionSequenceNumber:{}, endBlockName:{}, endBlockSectionSequenceNumber:{}",
                trainID,tSource,startBlockName,startBlockSectionSequenceNumber,endBlockName,endBlockSectionSequenceNumber);
        // validate input
        Transit t = transitManager.getTransit(transitID);
        if (t == null) {
            log.error("Bad Transit name '{}' when attempting to create an Active Train for '{}'", transitID, trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error1"), new Object[]{transitID}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if (t.getState() != Transit.IDLE) {
            log.error("Transit '{}' not IDLE, cannot create an Active Train for '{}'", transitID, trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error2"), new Object[]{transitID}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if ((trainID == null) || trainID.equals("")) {
            log.error("TrainID string not provided, cannot create an Active Train");
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, Bundle.getMessage("Error3"),
                        Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if ((tSource != ActiveTrain.ROSTER) && (tSource != ActiveTrain.OPERATIONS)
                && (tSource != ActiveTrain.USER)) {
            log.error("Train source is invalid - {} - cannot create an Active Train for '{}'", tSource, trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, Bundle.getMessage("Error21"),
                        Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        Block startBlock = InstanceManager.getDefault(jmri.BlockManager.class).getBlock(startBlockName);
        if (startBlock == null) {
            log.error("Bad startBlockName '{}' when attempting to create an Active Train for '{}'",
                    startBlockName, trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error4"), new Object[]{startBlockName}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if (isInAllocatedSection(startBlock)) {
            log.error("Start block '{}' in allocated Section, cannot create an Active Train for '{}'",
                    startBlock.getDisplayName(USERSYS), trainID);
            if (showErrorMessages && !DispatcherFrame.dispatcherSystemSchedulingInOperation) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error5"), new Object[]{startBlock.getDisplayName()}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if (_HasOccupancyDetection && (!(startBlock.getState() == Block.OCCUPIED))) {
            log.error("No train in start block '{}', cannot create an Active Train for '{}'",
                    startBlock.getDisplayName(USERSYS), trainID);
            if (showErrorMessages && !DispatcherFrame.dispatcherSystemSchedulingInOperation) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error6"), new Object[]{startBlock.getDisplayName()}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if (startBlockSectionSequenceNumber <= 0) {
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, Bundle.getMessage("Error12"),
                        Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
        } else if (startBlockSectionSequenceNumber > t.getMaxSequence()) {
            log.error("Invalid sequence number '{}' when attempting to create an Active Train for '{}'",
                    startBlockSectionSequenceNumber, trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error13"), new Object[]{"" + startBlockSectionSequenceNumber}),
                        Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        Block endBlock = InstanceManager.getDefault(jmri.BlockManager.class).getBlock(endBlockName);
        if ((endBlock == null) || (!t.containsBlock(endBlock))) {
            log.error("Bad endBlockName '{}' when attempting to create an Active Train for '{}'",
                    endBlockName, trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error7"), new Object[]{endBlockName}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if ((endBlockSectionSequenceNumber <= 0) && (t.getBlockCount(endBlock) > 1)) {
            JmriJOptionPane.showMessageDialog(frame, Bundle.getMessage("Error8"),
                    Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
        } else if (endBlockSectionSequenceNumber > t.getMaxSequence()) {
            log.error("Invalid sequence number '{}' when attempting to create an Active Train for '{}'",
                    endBlockSectionSequenceNumber, trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error9"), new Object[]{"" + endBlockSectionSequenceNumber}),
                        Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if ((!reverseAtEnd) && resetWhenDone && (!t.canBeResetWhenDone())) {
            log.error("Incompatible Transit set up and request to Reset When Done when attempting to create an Active Train for '{}'",
                    trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error26"), new Object[]{(t.getDisplayName())}),
                        Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if (autoRun && ((dccAddress == null) || dccAddress.equals(""))) {
            log.error("AutoRun requested without a dccAddress when attempting to create an Active Train for '{}'",
                    trainID);
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, Bundle.getMessage("Error10"),
                        Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
            return null;
        }
        if (autoRun) {
            if (_autoTrainsFrame == null) {
                // This is the first automatic active train--check if all required options are present
                //   for automatic running.  First check for layout editor panel
                if (!_UseConnectivity || (editorManager.getAll(LayoutEditor.class).size() == 0)) {
                    if (showErrorMessages) {
                        log.error("AutoRun requested without a LayoutEditor panel for connectivity.");
                        JmriJOptionPane.showMessageDialog(frame, Bundle.getMessage("Error33"),
                                Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
                        return null;
                    }
                }
                if (!_HasOccupancyDetection) {
                    if (showErrorMessages) {
                        log.error("AutoRun requested without occupancy detection.");
                        JmriJOptionPane.showMessageDialog(frame, Bundle.getMessage("Error35"),
                                Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
                        return null;
                    }
                }
                // get Maximum line speed once. We need to use this when the current signal mast is null.
                for (var panel : editorManager.getAll(LayoutEditor.class)) {
                    for (int iSM = 0; iSM < panel.getSignalMastList().size();  iSM++ )  {
                        float msl = panel.getSignalMastList().get(iSM).getSignalMast().getSignalSystem().getMaximumLineSpeed();
                        if ( msl > maximumLineSpeed ) {
                            maximumLineSpeed = msl;
                        }
                    }
                }
            }
            // check/set Transit specific items for automatic running
            // validate connectivity for all Sections in this transit
            int numErrors = validateConnectivity(t);

            if (numErrors != 0) {
                if (showErrorMessages) {
                    JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                            "Error34"), new Object[]{("" + numErrors)}),
                            Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
                }
                return null;
            }
            // check/set direction sensors in signal logic for all Sections in this Transit.
            if (getSignalType() == SIGNALHEAD && getSetSSLDirectionalSensors()) {
                numErrors = checkSignals(t);
                if (numErrors == 0) {
                    t.initializeBlockingSensors();
                }
                if (numErrors != 0) {
                    if (showErrorMessages) {
                        JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                                "Error36"), new Object[]{("" + numErrors)}),
                                Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
                    }
                    return null;
                }
            }
            // TODO: Need to check signalMasts as well
            // this train is OK, activate the AutoTrains window, if needed
            if (_autoTrainsFrame == null) {
                _autoTrainsFrame = new AutoTrainsFrame(this);
            } else {
                ThreadingUtil.runOnGUI( () -> _autoTrainsFrame.setVisible(true));
            }
        } else if (_UseConnectivity && (editorManager.getAll(LayoutEditor.class).size() > 0)) {
            // not auto run, set up direction sensors in signals since use connectivity was requested
            if (getSignalType() == SIGNALHEAD) {
                int numErrors = checkSignals(t);
                if (numErrors == 0) {
                    t.initializeBlockingSensors();
                }
                if (numErrors != 0) {
                    if (showErrorMessages) {
                        JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                                "Error36"), new Object[]{("" + numErrors)}),
                                Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
                    }
                    return null;
                }
            }
        }
        // all information checks out - create
        ActiveTrain at = new ActiveTrain(t, trainID, tSource);
        //if (at==null) {
        // if (showErrorMessages) {
        //JmriJOptionPaneane.showMessageDialog(frame,java.text.MessageFormat.format(Bundle.getMessage(
        //    "Error11"),new Object[] { transitID, trainID }), Bundle.getMessage("ErrorTitle"),
        //     JmriJOptionPane.ERROR_MESSAGE);
        // }
        // log.error("Creating Active Train failed, Transit - "+transitID+", train - "+trainID);
        // return null;
        //}
        activeTrainsList.add(at);
        java.beans.PropertyChangeListener listener = null;
        at.addPropertyChangeListener(listener = new java.beans.PropertyChangeListener() {
            @Override
            public void propertyChange(java.beans.PropertyChangeEvent e) {
                handleActiveTrainChange(e);
            }
        });
        _atListeners.add(listener);
        t.setState(Transit.ASSIGNED);
        at.setStartBlock(startBlock);
        at.setStartBlockSectionSequenceNumber(startBlockSectionSequenceNumber);
        at.setEndBlock(endBlock);
        at.setEndBlockSection(t.getSectionFromBlockAndSeq(endBlock, endBlockSectionSequenceNumber));
        at.setEndBlockSectionSequenceNumber(endBlockSectionSequenceNumber);
        at.setResetWhenDone(resetWhenDone);
        if (resetWhenDone) {
            restartingTrainsList.add(at);
        }
        at.setReverseAtEnd(reverseAtEnd);
        at.setAllocateMethod(allocateMethod);
        at.setPriority(priority);
        at.setDccAddress(dccAddress);
        at.setAutoRun(autoRun);
        return at;
    }

    public void allocateNewActiveTrain(ActiveTrain at) {
        if (at.getDelayedStart() == ActiveTrain.SENSORDELAY && at.getDelaySensor() != null && !at.getStarted()) {
            // starts the train at once if the sensor is active already
            at.initializeDelaySensor();
        }
        AllocationRequest ar = at.initializeFirstAllocation();
        if (ar == null) {
            log.debug("First allocation returned null, normal for auotallocate");
        }
        // removed. initializeFirstAllocation already does this.
        /* if (ar != null) {
            if ((ar.getSection()).containsBlock(at.getStartBlock())) {
                // Active Train is in the first Section, go ahead and allocate it
                AllocatedSection als = allocateSection(ar, null);
                if (als == null) {
                    log.error("Problem allocating the first Section of the Active Train - {}", at.getActiveTrainName());
                }
            }
        } */
        activeTrainsTableModel.fireTableDataChanged();
        if (allocatedSectionTableModel != null) {
            allocatedSectionTableModel.fireTableDataChanged();
        }
    }

    private void handleActiveTrainChange(java.beans.PropertyChangeEvent e) {
        activeTrainsTableModel.fireTableDataChanged();
        if (e.getSource() instanceof ActiveTrain && (ActiveTrain.PROPERTY_MODE.equals(e.getPropertyName())
                || ActiveTrain.PROPERTY_STATUS.equals(e.getPropertyName()))) {
            autoTurnouts.getHolds().driverMayHaveChanged((ActiveTrain) e.getSource());
        }
    }

    private boolean isInAllocatedSection(jmri.Block b) {
        for (AllocatedSection as : allocatedSections) {
            if (as.getSection().containsBlock(b)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Terminate an Active Train and remove it from the Dispatcher. The
     * ActiveTrain object should not be used again after this method is called.
     *
     * @param at the train to terminate
     * @param terminateNow TRue if doing a full terminate, not just an end of transit.
     * @param runNextTrain if false the next traininfo is not run.
     */
    public void terminateActiveTrain(final ActiveTrain at, boolean terminateNow, boolean runNextTrain) {
        // ensure there is a train to terminate
        if (at == null) {
            log.error("Null ActiveTrain pointer when attempting to terminate an ActiveTrain");
            return;
        }
        if (terminateNow) {
            // before its Sections are released: a Block change still waiting to be
            // handled would otherwise find the train with no Sections
            at.setTerminating();
        }
        // terminate the train - remove any allocation requests. With automatic
        // allocation, a full terminate removes them on the allocation thread
        // (below), where they may be being worked on.
        if (autoAllocate == null || !terminateNow) {
            removeAllocationRequests(at);
        }
        // remove any allocated sections
        // except, if not a full termination, those occupied and those the train may still stand in
        // from a copy: they can be released on another thread meanwhile
        List<AllocatedSection> sections = new ArrayList<>(allocatedSections);
        List<AllocatedSection> stoodIn = terminateNow ? List.of() : sectionsTrainMayStandIn(at);
        for (int k = sections.size(); k > 0; k--) {
            AllocatedSection as = sections.get(k - 1);
            try {
                if (at == as.getActiveTrain()) {
                    if (stoodIn.contains(as)) {
                        log.debug("{}: Section [{}] kept, the train may still be in it", at.getTrainName(),
                                as.getSectionName());
                    } else if (terminateNow || as.getSection().getOccupancy() != Section.OCCUPIED) {
                        releaseAsTripEnds(as, terminateNow);
                    } else {
                        log.debug("Section[{}] State [{}]", as.getSection().getUserName(), as.getSection().getState());
                    }
                }
            } catch (RuntimeException e) {
                log.warn("releaseAllocatedSection failed - maybe the AllocatedSection was removed due to a terminating train?? {}", e.getMessage());
            }
        }
        // remove from restarting trains list, if present
        for (int j = restartingTrainsList.size(); j > 0; j--) {
            if (at == restartingTrainsList.get(j - 1)) {
                restartingTrainsList.remove(j - 1);
            }
        }
        if (autoAllocate != null) {
            queueReleaseOfReservedSections(at.getTrainName());
            if (terminateNow) {
                // An allocation for this train may already be under way on the
                // allocation thread. Once every task queued so far is done, no
                // more can be made for it (it is terminating), so release
                // whatever it was given in the meantime.
                autoAllocate.scanAllocationRequests(new TaskAllocateRelease(TaskAction.BARRIER,
                        () -> releaseTerminatedTrain(at)));
            }
        }
        // terminate the train
        if (terminateNow) {
            for (int m = activeTrainsList.size(); m > 0; m--) {
                if (at == activeTrainsList.get(m - 1)) {
                    activeTrainsList.remove(m - 1);
                    at.removePropertyChangeListener(_atListeners.get(m - 1));
                    _atListeners.remove(m - 1);
                }
            }
            if (at.getAutoRun()) {
                AutoActiveTrain aat = at.getAutoActiveTrain();
                aat.terminate();
                aat.dispose();
            }
            removeHeldMast(null, at);

            at.terminate();
            if (runNextTrain && !at.getNextTrain().isEmpty() && !at.getNextTrain().equals("None")) {
                log.debug("Loading Next Train[{}]", at.getNextTrain());
                // must wait at least 2 secs to allow dispose to fully complete.
                if (at.getRosterEntry() != null) {
                    jmri.util.ThreadingUtil.runOnLayoutDelayed(()-> {
                        loadTrainFromTrainInfo(at.getNextTrain(),"ROSTER",at.getRosterEntry().getId());},2000);
                } else {
                    jmri.util.ThreadingUtil.runOnLayoutDelayed(()-> {
                        loadTrainFromTrainInfo(at.getNextTrain(),"USER",at.getDccAddress());},2000);
                }
            }
            at.dispose();
        }
        activeTrainsTableModel.fireTableDataChanged();
        if (allocatedSectionTableModel != null) {
            allocatedSectionTableModel.fireTableDataChanged();
        }
        allocationRequestTableModel.fireTableDataChanged();
    }

    /*
     * Release a Section of a train that ends its trip. With automatic allocation
     * the allocation thread does it, later. Without, it is done here, on the
     * layout thread (Swing thread): but a trip can end on the thread that handles
     * the train's Block changes, holding a lock of the train that the layout
     * thread may be waiting for, so this doesn't wait for it.
     */
    private void releaseAsTripEnds(AllocatedSection as, boolean terminateNow) {
        if (_AutoAllocate) {
            releaseAllocatedSection(as, terminateNow);
        } else {
            onLayoutThreadWithoutWaiting(() -> releaseAllocatedSection(as, terminateNow));
        }
    }

    private void removeAllocationRequests(ActiveTrain at) {
        for (AllocationRequest ar : allocationRequests) {
            if (at == ar.getActiveTrain() && allocationRequests.remove(ar)) {
                ar.dispose();
            }
        }
    }

    /**
     * Remove what a terminated train still has: its allocation requests, and
     * any Section allocated to it while it was being terminated. Run on the
     * allocation thread, after every task queued before the train was
     * terminated.
     *
     * @param at the terminated train
     */
    private void releaseTerminatedTrain(ActiveTrain at) {
        removeAllocationRequests(at);
        for (AllocatedSection as : new ArrayList<>(allocatedSections)) {
            if (as.getActiveTrain() == at) {
                log.debug("{}: releasing [{}], allocated while the train was terminated",
                        at.getTrainName(), as.getSectionName());
                doReleaseAllocatedSection(as, true);
            }
        }
        ThreadingUtil.runOnGUIEventually(() -> {
            allocationRequestTableModel.fireTableDataChanged();
            if (allocatedSectionTableModel != null) {
                allocatedSectionTableModel.fireTableDataChanged();
            }
        });
    }

    /**
     * Creates an Allocation Request, and registers it with Dispatcher
     * <p>
     * Required input entries:
     *
     * @param activeTrain       ActiveTrain requesting the allocation
     * @param section           Section to be allocated
     * @param direction         direction of travel in the allocated Section
     * @param seqNumber         sequence number of the Section in the Transit of
     *                          the ActiveTrain. If the requested Section is not
     *                          in the Transit, a sequence number of -99 should
     *                          be entered.
     * @param showErrorMessages "true" if error message dialogs are to be
     *                          displayed for detected errors Set to "false" to
     *                          suppress error message dialogs from this method.
     * @param frame             window request is from, or "null" if not from a
     *                          window
     * @param firstAllocation           True if first allocation
     * @return true if successful; false otherwise
     */
    protected boolean requestAllocation(ActiveTrain activeTrain, Section section, int direction,
            int seqNumber, boolean showErrorMessages, JmriJFrame frame,boolean firstAllocation) {
        // check input entries
        if (activeTrain == null) {
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, Bundle.getMessage("Error16"),
                        Bundle.getMessage("ErrorTitle"), JmriJOptionPane.ERROR_MESSAGE);
            }
            log.error("Missing ActiveTrain specification");
            return false;
        }
        if (section == null) {
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error17"), new Object[]{activeTrain.getActiveTrainName()}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            log.error("Missing Section specification in allocation request from {}", activeTrain.getActiveTrainName());
            return false;
        }
        if (activeTrain.isTerminating()) {
            log.debug("{}: terminating, no allocation of [{}] requested", activeTrain.getTrainName(),
                    section.getDisplayName(USERSYS));
            return false;
        }
        if (((seqNumber <= 0) || (seqNumber > (activeTrain.getTransit().getMaxSequence()))) && (seqNumber != -99)) {
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error19"), new Object[]{"" + seqNumber, activeTrain.getActiveTrainName()}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            log.error("Out-of-range sequence number *{}* in allocation request", seqNumber);
            return false;
        }
        if ((direction != Section.FORWARD) && (direction != Section.REVERSE)) {
            if (showErrorMessages) {
                JmriJOptionPane.showMessageDialog(frame, java.text.MessageFormat.format(Bundle.getMessage(
                        "Error18"), new Object[]{"" + direction, activeTrain.getActiveTrainName()}), Bundle.getMessage("ErrorTitle"),
                        JmriJOptionPane.ERROR_MESSAGE);
            }
            log.error("Invalid direction '{}' specification in allocation request", direction);
            return false;
        }
        // check if this allocation has already been requested
        AllocationRequest ar = findAllocationRequestInQueue(section, seqNumber, direction, activeTrain);
        if (ar == null) {
            ar = new AllocationRequest(section, seqNumber, direction, activeTrain);
            if (!firstAllocation && _AutoAllocate) {
                allocationRequests.add(ar);
                if (_AutoAllocate) {
                    queueScanOfAllocationRequests();
                }
            } else if (_AutoAllocate) {  // It is auto allocate and First section
                queueAllocate(ar);
            } else {
                // manual
                allocationRequests.add(ar);
            }
        }
        activeTrainsTableModel.fireTableDataChanged();
        allocationRequestTableModel.fireTableDataChanged();
        return true;
    }

    protected boolean requestAllocation(ActiveTrain activeTrain, Section section, int direction,
            int seqNumber, boolean showErrorMessages, JmriJFrame frame) {
        return requestAllocation( activeTrain,  section,  direction,
                 seqNumber,  showErrorMessages,  frame, false);
    }

    // ensures there will not be any duplicate allocation requests
    protected AllocationRequest findAllocationRequestInQueue(Section s, int seq, int dir, ActiveTrain at) {
        for (AllocationRequest ar : allocationRequests) {
            if ((ar.getActiveTrain() == at) && (ar.getSection() == s) && (ar.getSectionSeqNumber() == seq)
                    && (ar.getSectionDirection() == dir)) {
                return ar;
            }
        }
        return null;
    }

    private void cancelAllocationRequest(int index) {
        AllocationRequest ar = getAllocationRequest(index);
        if (ar != null && allocationRequests.remove(ar)) {
            ar.dispose();
        }
        allocationRequestTableModel.fireTableDataChanged();
    }

    /**
     * Get the allocation request at a row of the requests table.
     *
     * @param index the row
     * @return the request, or null if there is no longer one at that row
     */
    private AllocationRequest getAllocationRequest(int index) {
        Object[] requests = allocationRequests.toArray();
        return (index >= 0 && index < requests.length) ? (AllocationRequest) requests[index] : null;
    }

    /**
     * Cancel an allocation request, if it is still queued.
     *
     * @param ar the allocation request to cancel
     */
    protected void cancelAllocationRequest(AllocationRequest ar) {
        if (allocationRequests.remove(ar)) {
            ar.dispose();
            allocationRequestTableModel.fireTableDataChanged();
        }
    }

    private void allocateRequested(int index) {
        AllocationRequest ar = getAllocationRequest(index);
        if (ar == null) {
            return;
        }
        if (_AutoAllocate && autoAllocate != null) {
            // the auto allocator may be scanning this very request: allocate it
            // in its turn, on the allocator's thread
            queueAllocate(ar);
        } else {
            allocateSection(ar, null);
        }
    }

    protected void addDelayedTrain(ActiveTrain at, int restartType, Sensor delaySensor, boolean resetSensor) {
        if (restartType == ActiveTrain.TIMEDDELAY) {
            if (!delayedTrains.contains(at)) {
                delayedTrains.add(at);
            }
        } else if (restartType == ActiveTrain.SENSORDELAY) {
            if (delaySensor != null) {
                at.initializeRestartSensor(delaySensor, resetSensor);
            }
        }
        activeTrainsTableModel.fireTableDataChanged();
    }

    /**
     * Allocates a Section to an Active Train according to the information in an
     * AllocationRequest.
     * <p>
     * If successful, returns an AllocatedSection and removes the
     * AllocationRequest from the queue. If not successful, returns null and
     * leaves the AllocationRequest in the queue.
     * <p>
     * To be allocatable, a Section must be FREE and UNOCCUPIED. If a Section is
     * OCCUPIED, the allocation is rejected unless the dispatcher chooses to
     * override this restriction. To be allocatable, the Active Train must not
     * be waiting for its start time. If the start time has not been reached,
     * the allocation is rejected, unless the dispatcher chooses to override the
     * start time.
     *
     * @param ar the request containing the section to allocate
     * @param ns the next section; use null to allow the next section to be
     *           automatically determined, if the next section is the last
     *           section, of if an extra section is being allocated
     * @return the allocated section or null if not successful
     */
    public AllocatedSection allocateSection(@Nonnull AllocationRequest ar, Section ns) {
        List<Section> taken = new ArrayList<>();
        try {
            return allocateSection(ar, ns, taken);
        } finally {
            taken.forEach(beingAllocated::remove);
            if (!taken.isEmpty() && refusedMeanwhile.getAndSet(false) && _AutoAllocate) {
                queueScanOfAllocationRequests(); // for the train that asked for one of them meanwhile
            }
        }
    }

    /*
     * As allocateSection(AllocationRequest, Section), adding to taken the
     * Sections it takes for the train while it allocates them.
     */
    private AllocatedSection allocateSection(AllocationRequest ar, Section ns, List<Section> taken) {
        if (ar.getActiveTrain() == null || ar.getSection() == null) {
            // already allocated, or cancelled, and disposed of: for example
            // an extra Section allocated by a scan queued before this request
            return null;
        }
        log.trace("{}: Checking Section [{}]", ar.getActiveTrain().getTrainName(), (ns != null ? ns.getDisplayName(USERSYS) : "auto"));
        AllocatedSection as = null;
        Section nextSection = null;
        int nextSectionSeqNo = 0;
        ActiveTrain at = ar.getActiveTrain();
        Section s = ar.getSection();
        if (at.isTerminating()) {
            log.debug("{}: terminating, [{}] not allocated", at.getTrainName(), s.getDisplayName(USERSYS));
            return null;
        }
        if (at.reachedRestartPoint()) {
            log.debug("{}: waiting for restart, [{}] not allocated", at.getTrainName(), s.getDisplayName(USERSYS));
            return null;
        }
        if (at.holdAllocation()) {
            log.debug("{}: allocation is held, [{}] not allocated", at.getTrainName(), s.getDisplayName(USERSYS));
            return null;
        }
        if (SectionTrainTypes.isClosedTo(s, at)) {
            log.debug("{}: section [{}] is not for train type {}", at.getTrainName(), s.getDisplayName(USERSYS),
                    at.getTrainTypeText());
            if (!_AutoAllocate) {
                JmriJOptionPane.showMessageDialog(dispatcherFrame,
                        Bundle.getMessage("SectionNotForTrainType", s.getDisplayName(USERSYS), at.getTrainTypeText()),
                        Bundle.getMessage("WarningTitle"), JmriJOptionPane.WARNING_MESSAGE);
            }
            return null;
        }
        // A train that reverses, or goes back to the start of its Transit, may
        // still hold the next Section of its Transit, as it stands in it: the
        // Section it came through, kept while its tail is in it. It goes on
        // through the allocation it holds.
        AllocatedSection held = at.getAllocationToGoBackThrough(s, ar.getSectionSeqNumber());
        if (held != null) {
            return goBackThrough(ar, held);
        }

        jmri.BlockHolders.Holding other = heldFrom(at, s);
        if (other != null) {
            sayHeld(at, s, other);
        } else {
            sayNotHeld(at);
        }
        if (s.getState() != Section.FREE) {
            log.debug("{}: section [{}] is not free", at.getTrainName(), s.getDisplayName(USERSYS));
            return null;
        }
        if (other != null) {
            if (!_AutoAllocate) {
                JmriJOptionPane.showMessageDialog(dispatcherFrame,
                        Bundle.getMessage("SectionHeldElsewhere", s.getDisplayName(USERSYS), other.getDescription()),
                        Bundle.getMessage("WarningTitle"), JmriJOptionPane.WARNING_MESSAGE);
            }
            return null;
        }
        // skip occupancy check if this is the first allocation and the train is occupying the Section
        boolean checkOccupancy = true;
        if ((at.getLastAllocatedSection() == null) && (s.containsBlock(at.getStartBlock()))) {
            checkOccupancy = false;
        }
        // check if section is occupied, other than by this train alone
        String onlyThisTrain = checkOccupancy && s.getOccupancy() == Section.OCCUPIED ? onlyThisTrain(at, s) : null;
        if (onlyThisTrain == null && checkOccupancy && (s.getOccupancy() == Section.OCCUPIED)) {
            reportIfOwnTail(at, s);
            if (_AutoAllocate) {
                return null;  // autoAllocate never overrides occupancy
            }
            int selectedValue = JmriJOptionPane.showOptionDialog(dispatcherFrame,
                    Bundle.getMessage("Question1"), Bundle.getMessage("WarningTitle"),
                    JmriJOptionPane.DEFAULT_OPTION, JmriJOptionPane.QUESTION_MESSAGE, null,
                    new Object[]{Bundle.getMessage("ButtonOverride"), Bundle.getMessage("ButtonNo")},
                    Bundle.getMessage("ButtonNo"));
            if (selectedValue != 0 ) { // array position 0, override not pressed
                return null;   // return without allocating if "No" or "Cancel" response
            }
        }
        // check if train has reached its start time if delayed start
        if (checkOccupancy && (!at.getStarted()) && at.getDelayedStart() != ActiveTrain.NODELAY) {
            if (_AutoAllocate) {
                return null;  // autoAllocate never overrides start time
            }
            int selectedValue = JmriJOptionPane.showOptionDialog(dispatcherFrame,
                    Bundle.getMessage("Question4"), Bundle.getMessage("WarningTitle"),
                    JmriJOptionPane.DEFAULT_OPTION, JmriJOptionPane.QUESTION_MESSAGE, null,
                    new Object[]{Bundle.getMessage("ButtonOverride"), Bundle.getMessage("ButtonNo")},
                    Bundle.getMessage("ButtonNo"));
            if (selectedValue != 0 ) { // array position 0, override not pressed
                return null;
            } else {
                at.setStarted();
                for (int i = delayedTrains.size() - 1; i >= 0; i--) {
                    if (delayedTrains.get(i) == at) {
                        delayedTrains.remove(i);
                    }
                }
            }
        }
        //check here to see if block is already assigned to an allocated section;
        if (checkBlocksNotInAllocatedSection(s, ar) != null) {
            return null;
        }
        // Programming
        // Note: if ns is not null, the program will not check for end Block, but will use ns.
        // Calling code must do all validity checks on a non-null ns.
        if (ns != null) {
            nextSection = ns;
        } else if ((ar.getSectionSeqNumber() != -99) && (at.getNextSectionSeqNumber() == ar.getSectionSeqNumber())
                && (!((s == at.getEndBlockSection()) && (ar.getSectionSeqNumber() == at.getEndBlockSectionSequenceNumber())))
                && (!(at.isAllocationReversed() && (ar.getSectionSeqNumber() == at.getSequenceNumberComesBackTo())))) {
            // not at either end - determine the next section
            int seqNum = ar.getSectionSeqNumber();
            if (at.isAllocationReversed()) {
                seqNum -= 1;
            } else {
                seqNum += 1;
            }
            List<Section> secList = SectionTrainTypes.openTo(at.getTransit().getSectionListBySeq(seqNum), at);
            if (secList.size() == 1) {
                nextSection = secList.get(0);

            } else if (secList.size() > 1) {
                if (_AutoAllocate) {
                    nextSection = autoChoice(secList, ar, seqNum);
                } else {
                    nextSection = dispatcherChoice(secList, ar);
                }
            }
            nextSectionSeqNo = seqNum;
        } else if (at.getReverseAtEnd() && (!at.isAllocationReversed()) && (s == at.getEndBlockSection())
                && (ar.getSectionSeqNumber() == at.getEndBlockSectionSequenceNumber())) {
            // need to reverse Transit direction when train is in the last Section, set next section.
            at.holdAllocation(true);
            nextSectionSeqNo = at.getEndBlockSectionSequenceNumber() - 1;
            at.setAllocationReversed(true);
            List<Section> secList = SectionTrainTypes.openTo(at.getTransit().getSectionListBySeq(nextSectionSeqNo), at);
            if (secList.size() == 1) {
                nextSection = secList.get(0);
            } else if (secList.size() > 1) {
                if (_AutoAllocate) {
                    nextSection = autoChoice(secList, ar, nextSectionSeqNo);
                } else {
                    nextSection = dispatcherChoice(secList, ar);
                }
            }
        } else if (((!at.isAllocationReversed()) && (s == at.getEndBlockSection())
                && (ar.getSectionSeqNumber() == at.getEndBlockSectionSequenceNumber()))
                || (at.isAllocationReversed()
                        && (ar.getSectionSeqNumber() == at.getSequenceNumberComesBackTo()))) {
            // request to allocate the last block in the Transit, or the Transit is reversed and has reached
            //      where the train started in it--check for automatic restart
            if (at.getResetWhenDone()) {
                if (at.getDelayedRestart() != ActiveTrain.NODELAY) {
                    log.debug("{}: setting allocation to held", at.getTrainName());
                    at.holdAllocation(true);
                }
                nextSectionSeqNo = at.isAllocationReversed() ? at.getSequenceNumberComesBackTo() + 1 : 2;
                nextSection = nextSectionSeqNo == 2 ? at.getSecondAllocatedSection() : null;
                if (nextSection == null) {
                    // a train started part way along its Transit has not been given sequence 2 yet
                    nextSection = chooseSectionAtSequence(at.getTransit().getSectionListBySeq(nextSectionSeqNo), ar,
                            nextSectionSeqNo);
                }
                at.setAllocationReversed(false);
            }
        }

        //This might be the location to check to see if we have an intermediate section that we then need to perform extra checks on.
        //Working on the basis that if the nextsection is not null, then we are not at the end of the transit.
        List<Section> intermediateSections = new ArrayList<>();
        Section mastHeldAtSection = null;
        Object imSecProperty = ar.getSection().getProperty("intermediateSection");
        if (nextSection != null
            && imSecProperty != null
                && ((Boolean) imSecProperty)) {

            String property = "forwardMast";
            if (at.isAllocationReversed()) {
                property = "reverseMast";
            }

            Object sectionDirProp = ar.getSection().getProperty(property);
            if ( sectionDirProp != null) {
                SignalMast endMast = InstanceManager.getDefault(jmri.SignalMastManager.class).getSignalMast(sectionDirProp.toString());
                if (endMast != null) {
                    if (endMast.getHeld()) {
                        mastHeldAtSection = ar.getSection();
                    }
                }
            }
            List<TransitSection> tsList = ar.getActiveTrain().getTransit().getTransitSectionList();
            boolean found = false;
            if (at.isAllocationReversed()) {
                for (int i = tsList.size() - 1; i > 0; i--) {
                    TransitSection ts = tsList.get(i);
                    if (ts.getSection() == ar.getSection() && ts.getSequenceNumber() == ar.getSectionSeqNumber()) {
                        found = true;
                    } else if (found) {
                        Object imSecProp = ts.getSection().getProperty("intermediateSection");
                        if ( imSecProp != null) {
                            if ((Boolean) imSecProp) {
                                intermediateSections.add(ts.getSection());
                            } else {
                                //we add the section after the last intermediate in, so that the last allocation request can be built correctly
                                intermediateSections.add(ts.getSection());
                                break;
                            }
                        }
                    }
                }
            } else {
                for (int i = 0; i <= tsList.size() - 1; i++) {
                    TransitSection ts = tsList.get(i);
                    if (ts.getSection() == ar.getSection() && ts.getSequenceNumber() == ar.getSectionSeqNumber()) {
                        found = true;
                    } else if (found) {
                        Object imSecProp = ts.getSection().getProperty("intermediateSection");
                        if ( imSecProp != null ){
                            if ((Boolean) imSecProp) {
                                intermediateSections.add(ts.getSection());
                            } else {
                                //we add the section after the last intermediate in, so that the last allocation request can be built correctly
                                intermediateSections.add(ts.getSection());
                                break;
                            }
                        }
                    }
                }
            }
            boolean intermediatesOccupied = false;

            for (int i = 0; i < intermediateSections.size() - 1; i++) {  // ie do not check last section which is not an intermediate section
                Section se = intermediateSections.get(i);
                if (se.getState() == Section.FREE  && se.getOccupancy() == Section.UNOCCUPIED) {
                    jmri.BlockHolders.Holding elsewhere = heldFrom(at, se);
                    if (elsewhere != null) {
                        sayHeld(at, se, elsewhere);
                        return null;
                    }
                    //If the section state is free, we need to look to see if any of the blocks are used else where
                    Section conflict = checkBlocksNotInAllocatedSection(se, null);
                    if (conflict != null) {
                        //We have a conflicting path
                        //We might need to find out if the section which the block is allocated to is one in our transit, and if so is it running in the same direction.
                        return null;
                    } else {
                        if (mastHeldAtSection == null) {
                            Object heldProp = se.getProperty(property);
                            if (heldProp != null) {
                                SignalMast endMast = InstanceManager.getDefault(jmri.SignalMastManager.class).getSignalMast(heldProp.toString());
                                if (endMast != null && endMast.getHeld()) {
                                    mastHeldAtSection = se;
                                }
                            }
                        }
                    }
                } else if (se.getState() != Section.FREE
                                && at.getLastAllocatedSection() != null
                                && se.getState() != at.getLastAllocatedSection().getState())  {
                    // train coming other way...
                    return null;
                } else {
                    intermediatesOccupied = true;
                    break;
                }
            }
            //If the intermediate sections are already occupied or allocated then we clear the intermediate list and only allocate the original request.
            if (intermediatesOccupied) {
                intermediateSections = new ArrayList<>();
            }
        }

        // the track to be allocated is the train's from here on, for anything else that holds track, as setting
        // its turnouts takes time: the last of the intermediate Sections isn't one, and isn't allocated with them
        List<Section> wanted = new ArrayList<>(List.of(s));
        if (!intermediateSections.isEmpty()) {
            wanted.addAll(intermediateSections.subList(0, intermediateSections.size() - 1));
        }
        if (!take(at, wanted, taken)) {
            return null;
        }

        // check/set turnouts if requested or if autorun
        // Note: If "Use Connectivity..." is specified in the Options window, turnouts are checked. If
        //   turnouts are not set correctly, allocation will not proceed without dispatcher override.
        //   If in addition Auto setting of turnouts is requested, the turnouts are set automatically
        //   if not in the correct position.
        // Note: Turnout checking and/or setting is not performed when allocating an extra section.
        List<LayoutTrackExpectedState<LayoutTurnout>> expectedTurnOutStates = null;
        if ((_UseConnectivity) && (ar.getSectionSeqNumber() != -99)) {
            expectedTurnOutStates = checkTurnoutStates(s, ar.getSectionSeqNumber(), nextSection, at, at.getLastAllocatedSection());
            if (expectedTurnOutStates == null) {
                return null;
            }
            Section preSec = s;
            Section tmpcur = nextSection;
            int tmpSeqNo = nextSectionSeqNo;
            //The first section in the list will be the same as the nextSection, so we skip that.
            for (int i = 1; i < intermediateSections.size(); i++) {
                Section se = intermediateSections.get(i);
                if (preSec == mastHeldAtSection) {
                    log.debug("Section is beyond held mast do not set turnouts {}", (tmpcur != null ? tmpcur.getDisplayName(USERSYS) : "null"));
                    break;
                }
                if (checkTurnoutStates(tmpcur, tmpSeqNo, se, at, preSec) == null) {
                    return null;
                }
                preSec = tmpcur;
                tmpcur = se;
                if (at.isAllocationReversed()) {
                    tmpSeqNo -= 1;
                } else {
                    tmpSeqNo += 1;
                }
            }
        }

        as = allocateSection(at, s, ar.getSectionSeqNumber(), nextSection, nextSectionSeqNo, ar.getSectionDirection(), expectedTurnOutStates);
        if (onlyThisTrain != null) {
            log.info("{}: Section {} is allocated, though occupied, as the train itself is all that occupies it ({})",
                    at.getTrainName(), s.getDisplayName(USERSYS), onlyThisTrain);
        }
        autoTurnouts.getHolds().hold(as, expectedTurnOutStates);

        if (intermediateSections.size() > 1 && mastHeldAtSection != s) {
            Section tmpcur = nextSection;
            int tmpSeqNo = nextSectionSeqNo;
            int tmpNxtSeqNo = tmpSeqNo;
            if (at.isAllocationReversed()) {
                tmpNxtSeqNo -= 1;
            } else {
                tmpNxtSeqNo += 1;
            }
            //The first section in the list will be the same as the nextSection, so we skip that.
            for (int i = 1; i < intermediateSections.size(); i++) {
                if (tmpcur == mastHeldAtSection) {
                    log.debug("Section is beyond held mast do not allocate any more sections {}", (tmpcur != null ? tmpcur.getDisplayName(USERSYS) : "null"));
                    break;
                }
                Section se = intermediateSections.get(i);
                 // intermediateSections always have signal mast protection
                 // so we can pass null as turnout settings.
                as = allocateSection(at, tmpcur, tmpSeqNo, se, tmpNxtSeqNo, ar.getSectionDirection(), null);
                tmpcur = se;
                if (at.isAllocationReversed()) {
                    tmpSeqNo -= 1;
                    tmpNxtSeqNo -= 1;
                } else {
                    tmpSeqNo += 1;
                    tmpNxtSeqNo += 1;
                }
            }
        }
        allocationRequests.remove(ar);
        ar.dispose();
        allocationRequestTableModel.fireTableDataChanged();
        activeTrainsTableModel.fireTableDataChanged();
        if (allocatedSectionTableModel != null) {
            allocatedSectionTableModel.fireTableDataChanged();
        }
        if (extraFrame != null) {
            cancelExtraRequested(null);
        }
        if (_AutoAllocate) {
            requestNextAllocation(at);
            queueScanOfAllocationRequests();
        }
        return as;
    }

    /*
     * The Section to allocate next from the Sections at one sequence number of
     * the Transit, or null if there are none.
     */
    private Section chooseSectionAtSequence(List<Section> secList, AllocationRequest ar, int seqNum) {
        if (secList.size() == 1) {
            return secList.get(0);
        } else if (secList.size() > 1) {
            if (_AutoAllocate) {
                return autoChoice(secList, ar, seqNum);
            } else {
                return dispatcherChoice(secList, ar);
            }
        }
        return null;
    }

    /*
     * Run a change to the layout on the layout thread (Swing thread), waiting
     * for it when called from another thread, such as the auto allocator's.
     * The auto allocator's thread holds no lock that the layout thread takes.
     * Once this Dispatcher has been disposed, no change is made: the
     * allocation thread may still be finishing a task it had started.
     */
    private void onLayoutThread(Runnable change) {
        Runnable unlessDisposed = () -> {
            if (disposed) {
                log.debug("Dispatcher disposed, layout change not made");
            } else {
                change.run();
            }
        };
        if (ThreadingUtil.isLayoutThread()) {
            unlessDisposed.run();
        } else {
            ThreadingUtil.runOnLayout(unlessDisposed::run);
        }
    }

    /**
     * Make a change to the layout on the layout thread (Swing thread): now if
     * this is that thread, and otherwise later, without waiting for it. For a
     * change made by a thread that may hold a lock the layout thread takes.
     *
     * @param change the change
     */
    static void onLayoutThreadWithoutWaiting(ThreadingUtil.ThreadAction change) {
        if (ThreadingUtil.isLayoutThread()) {
            change.run();
        } else {
            ThreadingUtil.runOnLayoutEventually(change);
        }
    }

    /*
     * A train goes on through a Section it holds already, as the next Section
     * of its Transit: after it reverses, or goes back to its start, with its
     * tail still in the Section it came through. The allocation it holds is
     * given the direction and the next Section of the way it now goes, as a
     * new allocation would be. Its turnouts are left as they lie: the train
     * came through them, and stands on them. A Section held at either end of
     * the Transit is not gone back through: what follows there is decided
     * when the Section is free.
     */
    private AllocatedSection goBackThrough(AllocationRequest ar, AllocatedSection held) {
        ActiveTrain at = ar.getActiveTrain();
        Section s = held.getSection();
        int nextSectionSeqNo = at.isAllocationReversed() ? ar.getSectionSeqNumber() - 1 : ar.getSectionSeqNumber() + 1;
        if (nextSectionSeqNo < 1 || nextSectionSeqNo > at.getTransit().getMaxSequence()) {
            log.debug("{}: section [{}] is not free", at.getTrainName(), s.getDisplayName(USERSYS));
            return null;
        }
        Section nextSection = chooseSectionAtSequence(
                SectionTrainTypes.openTo(at.getTransit().getSectionListBySeq(nextSectionSeqNo), at), ar,
                nextSectionSeqNo);
        held.setNextSection(null, 0);
        held.setNextSection(nextSection, nextSectionSeqNo);
        held.setNextSectionSequence(nextSectionSeqNo);
        setDirectionAndMasts(at, s, ar.getSectionDirection());
        at.goBackThrough(held);
        log.debug("{}: goes back through section [{}], which it holds", at.getTrainName(), s.getDisplayName(USERSYS));
        allocationRequests.remove(ar);
        ar.dispose();
        allocationRequestTableModel.fireTableDataChanged();
        activeTrainsTableModel.fireTableDataChanged();
        if (allocatedSectionTableModel != null) {
            allocatedSectionTableModel.fireTableDataChanged();
        }
        if (_AutoAllocate) {
            requestNextAllocation(at);
            queueScanOfAllocationRequests();
        }
        return held;
    }

    private AllocatedSection allocateSection(ActiveTrain at, Section s, int seqNum, Section nextSection,
            int nextSectionSeqNo, int direction, List<LayoutTrackExpectedState<LayoutTurnout>> expectedTurnOutStates) {
        AllocatedSection as = null;
        // allocate the section
        as = new AllocatedSection(s, at, seqNum, nextSection, nextSectionSeqNo);
        if (_SupportVSDecoder) {
            as.addPropertyChangeListener(InstanceManager.getDefault(jmri.jmrit.vsdecoder.VSDecoderManager.class));
        }
        setDirectionAndMasts(at, s, direction);
        as.setAutoTurnoutsResponse(expectedTurnOutStates);
        at.addAllocatedSection(as);
        allocatedSections.add(as);
        log.debug("{}: Allocated section [{}]", at.getTrainName(), as.getSection().getDisplayName(USERSYS));
        return as;
    }

    /*
     * Set a Section's direction for the train it is allocated to, holding the
     * Signal Mast at its end and releasing the one at the end of the train's
     * last allocated Section.
     */
    private void setDirectionAndMasts(ActiveTrain at, Section s, int direction) {
        // Setting the Section's direction and holding or releasing Signal Masts runs
        // their listeners, so it is done on the layout thread (Swing thread), also
        // when the auto allocator's thread allocates the Section.
        onLayoutThread(() -> {
            s.setState(direction/*ar.getSectionDirection()*/);
            // record which train holds the Section, cleared when it is set FREE
            s.setAllocatedTo(at);
            if (getSignalType() == SIGNALMAST) {
                String property = "forwardMast";
                if (s.getState() == Section.REVERSE) {
                    property = "reverseMast";
                }
                Object smProperty = s.getProperty(property);
                if (smProperty != null) {
                    SignalMast toHold = InstanceManager.getDefault(jmri.SignalMastManager.class).getSignalMast(smProperty.toString());
                    if (toHold != null) {
                        if (!toHold.getHeld()) {
                            heldMasts.add(new HeldMastDetails(toHold, at));
                            toHold.setHeld(true);
                        }
                    }

                }

                Section lastOccSec = at.getLastAllocatedSection();
                if (lastOccSec != null) {
                    smProperty = lastOccSec.getProperty(property);
                    if ( smProperty != null) {
                        SignalMast toRelease = InstanceManager.getDefault(jmri.SignalMastManager.class).getSignalMast(smProperty.toString());
                        if (toRelease != null && isMastHeldByDispatcher(toRelease, at)) {
                            removeHeldMast(toRelease, at);
                            //heldMasts.remove(toRelease);
                            toRelease.setHeld(false);
                        }
                    }
                }
            }
        });
    }

    /**
     * Check an active train has an occupied section
     * @param at  ActiveTRain object
     * @return true / false
     */
    protected boolean hasTrainAnOccupiedSection(ActiveTrain at) {
        for (AllocatedSection asItem : at.getAllocatedSectionList()) {
            if (asItem.getSection().getOccupancy() == Section.OCCUPIED) {
                return true;
            }
        }
        return false;
    }

    /**
     *
     * @param s Section to check
     * @param sSeqNum Sequence number of section
     * @param nextSection section after
     * @param at the active train
     * @param prevSection the section before
     * @return null if error else a list of the turnouts and their expected states.
     */
    List<LayoutTrackExpectedState<LayoutTurnout>> checkTurnoutStates(Section s, int sSeqNum, Section nextSection, ActiveTrain at, Section prevSection) {
        List<LayoutTrackExpectedState<LayoutTurnout>> turnoutsOK;
        if (_AutoTurnouts || at.getAutoRun()) {
            // automatically set the turnouts for this section before allocation
            turnoutsOK = autoTurnouts.setTurnoutsInSection(s, sSeqNum, nextSection,
                    at, _TrustKnownTurnouts, prevSection, _useTurnoutConnectionDelay);
        } else {
            // check that turnouts are correctly set before allowing allocation to proceed
            turnoutsOK = autoTurnouts.checkTurnoutsInSection(s, sSeqNum, nextSection,
                    at, prevSection, _useTurnoutConnectionDelay);
        }
        if (turnoutsOK == null) {
            if (_AutoAllocate) {
                return turnoutsOK;
            } else {
                // give the manual dispatcher a chance to override turnouts not OK
                int selectedValue = JmriJOptionPane.showOptionDialog(dispatcherFrame,
                        Bundle.getMessage("Question2"), Bundle.getMessage("WarningTitle"),
                        JmriJOptionPane.DEFAULT_OPTION, JmriJOptionPane.QUESTION_MESSAGE, null,
                        new Object[]{Bundle.getMessage("ButtonOverride"), Bundle.getMessage("ButtonNo")},
                        Bundle.getMessage("ButtonNo"));
                if (selectedValue != 0 ) { // array position 0, override not pressed
                    return null;
                }
                // return empty list
                turnoutsOK = new ArrayList<>();
            }
        }
        return turnoutsOK;
    }

    List<HeldMastDetails> heldMasts = new ArrayList<>();

    static class HeldMastDetails {

        SignalMast mast = null;
        ActiveTrain at = null;

        HeldMastDetails(SignalMast sm, ActiveTrain a) {
            mast = sm;
            at = a;
        }

        ActiveTrain getActiveTrain() {
            return at;
        }

        SignalMast getMast() {
            return mast;
        }
    }

    public boolean isMastHeldByDispatcher(SignalMast sm, ActiveTrain at) {
        for (HeldMastDetails hmd : heldMasts) {
            if (hmd.getMast() == sm && hmd.getActiveTrain() == at) {
                return true;
            }
        }
        return false;
    }

    private void removeHeldMast(SignalMast sm, ActiveTrain at) {
        List<HeldMastDetails> toRemove = new ArrayList<>();
        for (HeldMastDetails hmd : heldMasts) {
            if (hmd.getActiveTrain() == at) {
                if (sm == null) {
                    toRemove.add(hmd);
                } else if (sm == hmd.getMast()) {
                    toRemove.add(hmd);
                }
            }
        }
        for (HeldMastDetails hmd : toRemove) {
            hmd.getMast().setHeld(false);
            heldMasts.remove(hmd);
        }
    }

    /*
     * returns a list of level crossings (0 to n) in a section.
     */
    private List<LevelXing> containedLevelXing(Section s) {
        List<LevelXing> _levelXingList = new ArrayList<>();
        if (s == null) {
            log.error("null argument to 'containsLevelCrossing'");
            return _levelXingList;
        }

        for (var panel : editorManager.getAll(LayoutEditor.class)) {
            for (Block blk: s.getBlockList()) {
                for (LevelXing temLevelXing: panel.getConnectivityUtil().getLevelCrossingsThisBlock(blk)) {
                    // it is returned if the block is in the crossing or connected to the crossing
                    // we only need it if it is in the crossing
                    if (temLevelXing.getLayoutBlockAC().getBlock() == blk || temLevelXing.getLayoutBlockBD().getBlock() == blk ) {
                        _levelXingList.add(temLevelXing);
                    }
                }
            }
        }
        return _levelXingList;
    }

    /*
     * returns a list of XOvers  (0 to n) in a list of blocks
     */
    private List<LayoutTurnout> containedXOver( Section s ) {
        List<LayoutTurnout> _XOverList = new ArrayList<>();
        LayoutBlockManager lbm = InstanceManager.getDefault(jmri.jmrit.display.layoutEditor.LayoutBlockManager.class);
        for (var panel : editorManager.getAll(LayoutEditor.class)) {
            for (Block blk: s.getBlockList()) {
                LayoutBlock lb = lbm.getLayoutBlock(blk);
                List<LayoutTurnout> turnoutsInBlock = panel.getConnectivityUtil().getAllTurnoutsThisBlock(lb);
                for (LayoutTurnout lt: turnoutsInBlock) {
                    if (lt.isTurnoutTypeXover() && !_XOverList.contains(lt)) {
                        _XOverList.add(lt);
                    }
                }
            }
        }
        return _XOverList;
    }

    /**
     * Checks for a block in allocated section, except one
     * @param b - The Block
     * @param ignoreSection - ignore this section, can be null
     * @return true is The Block is being used in a section.
     */
    protected boolean checkForBlockInAllocatedSection ( Block b, Section ignoreSection ) {
        for ( AllocatedSection as : allocatedSections) {
            if (ignoreSection == null || as.getSection() != ignoreSection) {
                if (as.getSection().getBlockList().contains(b)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a Block is in a Section allocated to another train.
     *
     * @param b  the Block
     * @param at the train asking; its own Sections don't count
     * @return true if another train has a Section with the Block allocated
     */
    protected boolean blockAllocatedToAnotherTrain(Block b, ActiveTrain at) {
        for (AllocatedSection as : allocatedSections) {
            if (as.getActiveTrain() != at && as.getSection().getBlockList().contains(b)) {
                return true;
            }
        }
        return false;
    }

    /*
     * This is used to determine if the blocks in a section we want to allocate are already allocated to a section, or if they are now free.
     */
    protected Section checkBlocksNotInAllocatedSection(Section s, AllocationRequest ar) {
        ActiveTrain at = null;
        if (ar != null) {
            at = ar.getActiveTrain();
        }
        List<Block> bls = null;   // the Blocks to check, the same for every allocated section
        for (AllocatedSection as : allocatedSections) {
            if (as.getSection() != s) {
                List<Block> blas = as.getSection().getBlockList();
                //
                // When allocating the initial section for an Active Train,
                // we need not be concerned with any blocks in the initial section
                // which are unoccupied and to the rear of any occupied blocks in
                // the section as the train is not expected to enter those blocks.
                // When sections include the OS section these blocks prevented
                // allocation.
                //
                // The procedure is to remove those blocks (for the moment) from
                // the blocklist for the section during the initial allocation.
                //

                if (bls != null) {
                    // already worked out for an earlier allocated section
                } else if (ar != null && ar.getActiveTrain().getAllocatedSectionList().size() == 0) {
                    bls = new ArrayList<>();
                    int j;
                    if (ar.getSectionDirection() == Section.FORWARD) {
                        j = 0;
                        for (int i = 0; i < s.getBlockList().size(); i++) {
                            if (j == 0 && s.getBlockList().get(i).getState() == Block.OCCUPIED) {
                                j = 1;
                            }
                            if (j == 1) {
                                bls.add(s.getBlockList().get(i));
                            }
                        }
                    } else {
                        j = 0;
                        for (int i = s.getBlockList().size() - 1; i >= 0; i--) {
                            if (j == 0 && s.getBlockList().get(i).getState() == Block.OCCUPIED) {
                                j = 1;
                            }
                            if (j == 1) {
                                bls.add(s.getBlockList().get(i));
                            }
                        }
                    }
                } else {
                    bls = s.getBlockList();
                    // Add Blocks in any XCrossing, dont add ones already in the list
                    for ( LevelXing lx: containedLevelXing(s)) {
                        Block bAC = lx.getLayoutBlockAC().getBlock();
                        Block bBD = lx.getLayoutBlockBD().getBlock();
                        if (!bls.contains(bAC)) {
                            bls.add(bAC);
                        }
                        if (!bls.contains(bBD)) {
                            bls.add(bBD);
                        }
                    }
                    for (LayoutTurnout lx : containedXOver(s)) {
                        if (lx instanceof LayoutDoubleXOver) {
                            HashSet<Block> bhs = new HashSet<Block>(4);
                            /* quickest way to count number of unique blocks */
                            bhs.add(lx.getLayoutBlock().getBlock());
                            bhs.add(lx.getLayoutBlockB().getBlock());
                            bhs.add(lx.getLayoutBlockC().getBlock());
                            bhs.add(lx.getLayoutBlockD().getBlock());
                            if (bhs.size() == 4) {
                                for (Block b : bhs) {
                                    if ( checkBlockInAnyAllocatedSection(b, at)
                                            || b.getState() == Block.OCCUPIED) {
                                        // the die is cast and switch can not be changed.
                                        // Check diagonal. If we are going continuing or divergeing
                                        // we need to check the diagonal.
                                        if (lx.getTurnout().getKnownState() != Turnout.CLOSED) {
                                            if (bls.contains(lx.getLayoutBlock().getBlock()) ||
                                                    bls.contains(lx.getLayoutBlockC().getBlock())) {
                                                bls.add(lx.getLayoutBlockB().getBlock());
                                                bls.add(lx.getLayoutBlockD().getBlock());
                                            } else {
                                                bls.add(lx.getLayoutBlock().getBlock());
                                                bls.add(lx.getLayoutBlockC().getBlock());
                                            }
                                        }
                                    }
                                }
                            }
 /*                     If further processing needed for other crossover types it goes here.
                        } else if (lx instanceof LayoutRHXOver) {
                        } else if (lx instanceof LayoutLHXOver) {
                        } else {
*/
                        }
                    }
                }

                for (Block b : bls) {
                    if (blas.contains(b)) {
                        if (as.getActiveTrain().getTrainDetection() == TrainDetection.TRAINDETECTION_HEADONLY) {
                            // no clue where the tail is some must assume this block still in use.
                            return as.getSection();
                        }
                        if (as.getActiveTrain().getTrainDetection() == TrainDetection.TRAINDETECTION_HEADANDTAIL) {
                            // if this is in the oldest section then we treat as whole train..
                            // if there is a section that exited but occupied the tail is there
                            for (AllocatedSection tas : allocatedSections) {
                                if (tas.getActiveTrain() == as.getActiveTrain() && tas.getExited() && tas.getSection().getOccupancy() == Section.OCCUPIED ) {
                                    return as.getSection();
                                }
                            }
                        } else if (at != as.getActiveTrain() && as.getActiveTrain().getTrainDetection() != TrainDetection.TRAINDETECTION_WHOLETRAIN) {
                            return as.getSection();
                        }
                        if (as.getSection().getOccupancy() == Block.OCCUPIED) {
                            //The next check looks to see if the block has already been passed or not and therefore ready for allocation.
                            if (as.getSection().getState() == Section.FORWARD) {
                                for (int i = 0; i < blas.size(); i++) {
                                    //The block we get to is occupied therefore the subsequent blocks have not been entered
                                    if (blas.get(i).getState() == Block.OCCUPIED) {
                                        if (ar != null) {
                                            ar.setWaitingOnBlock(b);
                                        }
                                        return as.getSection();
                                    } else if (blas.get(i) == b) {
                                        break;
                                    }
                                }
                            } else {
                                for (int i = blas.size() - 1; i >= 0; i--) {
                                    //The block we get to is occupied therefore the subsequent blocks have not been entered
                                    if (blas.get(i).getState() == Block.OCCUPIED) {
                                        if (ar != null) {
                                            ar.setWaitingOnBlock(b);
                                        }
                                        return as.getSection();
                                    } else if (blas.get(i) == b) {
                                        break;
                                    }
                                }
                            }
                        } else if (as.getSection().getOccupancy() != Section.FREE) {
                            if (ar != null) {
                                ar.setWaitingOnBlock(b);
                            }
                            return as.getSection();
                        }
                    }
                }
            }
        }
        return null;
    }

    // check if block is being used by anyone else but us
    private boolean checkBlockInAnyAllocatedSection(Block b, ActiveTrain at) {
        for (AllocatedSection as : allocatedSections) {
            if (as.getActiveTrain() != at && as.getSection().getBlockList().contains(b)) {
                return true;
            }
        }
        return false;
    }

    // automatically make a choice of next section
    private Section autoChoice(List<Section> sList, AllocationRequest ar, int sectionSeqNo) {
        Section tSection = autoAllocate.autoNextSectionChoice(sList, ar, sectionSeqNo);
        if (tSection != null) {
            return tSection;
        }
        // if automatic choice failed, ask the dispatcher
        return dispatcherChoice(sList, ar);
    }

    // manually make a choice of next section
    private Section dispatcherChoice(List<Section> sList, AllocationRequest ar) {
        Object choices[] = new Object[sList.size()];
        for (int i = 0; i < sList.size(); i++) {
            Section s = sList.get(i);
            String txt = s.getDisplayName();
            choices[i] = txt;
        }
        Object secName = JmriJOptionPane.showInputDialog(dispatcherFrame,
                Bundle.getMessage("ExplainChoice", ar.getSectionName()),
                Bundle.getMessage("ChoiceFrameTitle"), JmriJOptionPane
                        .QUESTION_MESSAGE, null, choices, choices[0]);
        if (secName == null) {
            JmriJOptionPane.showMessageDialog(dispatcherFrame, Bundle.getMessage("WarnCancel"));
            return sList.get(0);
        }
        for (int j = 0; j < sList.size(); j++) {
            if (secName.equals(choices[j])) {
                return sList.get(j);
            }
        }
        return sList.get(0);
    }

    // submit an AllocationRequest for the next Section of an ActiveTrain
    private void requestNextAllocation(ActiveTrain at) {
        // set up an Allocation Request
        Section next = at.getNextSectionToAllocate();
        if (next == null) {
            return;
        }
        int seqNext = at.getNextSectionSeqNumber();
        int dirNext = at.getAllocationDirectionFromSectionAndSeq(next, seqNext);
        requestAllocation(at, next, dirNext, seqNext, true, dispatcherFrame);
    }

    /**
     * Check if any allocation requests need to be allocated, or if any
     * allocated sections need to be released
     */
    protected void checkAutoRelease() {
        if (_AutoRelease) {
            // Auto release of exited sections has been requested - because of possible noise in block detection
            //    hardware, allocated sections are automatically released in the order they were allocated only
            // Only unoccupied sections that have been exited are tested.
            // The next allocated section must be assigned to the same train, and it must have been entered for
            //    the exited Section to be released.
            // Extra allocated sections are not automatically released (allocation number = -1).
            // Each pass releases at most the first allocated section of each train; passes are
            // repeated until nothing more is released.
            boolean foundOne = true;
            boolean releasedOne = true;
            while ((allocatedSections.size() > 0) && releasedOne) {
                try {
                    releasedOne = false;
                    List<AllocatedSection> sectionsToCheck = new ArrayList<>(allocatedSections);
                    // for each train, its first allocation number and its number of allocated sections
                    HashMap<ActiveTrain, Integer> firstAllocationNumber = new HashMap<>();
                    HashMap<ActiveTrain, Integer> allocatedCounts = new HashMap<>();
                    for (AllocatedSection asx : sectionsToCheck) {
                        allocatedCounts.merge(asx.getActiveTrain(), 1, Integer::sum);
                        if (asx.getAllocationNumber() != -1) {
                            firstAllocationNumber.merge(asx.getActiveTrain(), asx.getAllocationNumber(), Math::min);
                        }
                    }
                    for (AllocatedSection as : sectionsToCheck) {
                        foundOne = false;
                        if (as.getExited() && (as.getSection().getOccupancy() != Section.OCCUPIED)
                                && (as.getAllocationNumber() != -1) && !as.getActiveTrain().isTerminating()) {
                            // possible candidate for deallocation (terminating a train releases its Sections
                            // itself, its occupied Section perhaps first) - check order
                            foundOne = (as.getAllocationNumber() == firstAllocationNumber.get(as.getActiveTrain()));

                            // The train must have one occupied section.
                            // The train may be sitting in one of its allocated section undetected.
                            if ( foundOne && !hasTrainAnOccupiedSection(as.getActiveTrain())) {
                                // an automatic train says so itself, with strict tracking, once it is lost for good
                                if (as.getActiveTrain().getAutoActiveTrain() == null || !getUseStrictTrainTracking()) {
                                    log.warn("[{}]:CheckAutoRelease release section [{}] failed, train has no occupied section",
                                            as.getActiveTrain().getActiveTrainName(),as.getSectionName());
                                }
                                foundOne = false;
                            }

                            if (foundOne) {
                                // check its not the last allocated section
                                if (allocatedCounts.get(as.getActiveTrain()) == 1) {
                                    foundOne = false;
                                }
                            }
                            if (foundOne) {
                                // check if the next section is allocated to the same train and has been entered
                                ActiveTrain at = as.getActiveTrain();
                                Section ns = as.getNextSection();
                                AllocatedSection nas = null;
                                for (AllocatedSection next : allocatedSections) {
                                    if (next.getSection() == ns) {
                                        nas = next;
                                        break;
                                    }
                                }
                                if ((nas == null) || (at.getStatus() == ActiveTrain.WORKING)
                                        || (at.getStatus() == ActiveTrain.STOPPED)
                                        || (at.getStatus() == ActiveTrain.READY)
                                        || (at.getMode() == ActiveTrain.MANUAL)) {
                                    // do not autorelease allocated sections from an Active Train that is
                                    //    STOPPED, READY, or WORKING, or is in MANUAL mode.
                                    foundOne = false;
                                    //But do so if the active train has reached its restart point
                                    if (nas != null && at.reachedRestartPoint()) {
                                        foundOne = true;
                                    }
                                } else {
                                    if ((nas.getActiveTrain() != as.getActiveTrain()) || (!nas.getEntered())) {
                                        foundOne = false;
                                    }
                                }
                                foundOne = sectionNotRequiredByTrainLength(foundOne,at,as);
                                if (foundOne) {
                                    log.debug("{}: releasing section [{}]", at.getTrainName(), as.getSection().getDisplayName(USERSYS));
                                    doReleaseAllocatedSection(as, false);
                                    releasedOne = true;
                                }
                            }
                        }
                    }
                } catch (RuntimeException e) {
                    log.warn("checkAutoRelease failed  - maybe the AllocatedSection was removed due to a terminating train? {}", e.toString());
                    continue;
                }
            }
        }
        if (_AutoAllocate) {
            queueScanOfAllocationRequests();
        }
    }

    /*
     * Final check before an exited Section is auto-released.
     * <p>
     * If the earlier checks in checkAutoRelease() have already decided the
     * Section must be kept (foundOne false) that decision stands.
     * <p>
     * For a "Head Only" train the Section can only be released once the train
     * must have cleared it, worked out from the train length: seeing the
     * Section clear is not enough, as the rest of the train is not detected.
     * See isClearByLength(). A "Head and Tail" train's tail is detected, and
     * the earlier checks don't release a Section ahead of its last occupied
     * one, so, as for an "Entire Train" train, nothing more is needed.
     */
    static boolean sectionNotRequiredByTrainLength(boolean foundOne, ActiveTrain at, AllocatedSection as) {
        if (!foundOne) {
            return false;
        }
        if (at.getTrainDetection() != TrainDetection.TRAINDETECTION_HEADONLY) {
            return true;
        }
        return isClearByLength(at, as);
    }

    /**
     * Check whether a train's length is set when its detection setting needs
     * one. A train whose tail is not always detected ("Head Only" or "Head and
     * Tail") must have a Max Train Length, so that Sections behind it are not
     * released while it may still be in them.
     *
     * @param info the train
     * @return an error message, or null if the length is acceptable
     */
    static String checkTrainLength(TrainInfo info) {
        TrainDetection detection = info.getTrainDetection();
        if (detection == TrainDetection.TRAINDETECTION_WHOLETRAIN || info.getMaxTrainLengthScaleMeters() > 0) {
            return null;
        }
        String detectionName = Bundle.getMessage(detection == TrainDetection.TRAINDETECTION_HEADONLY
                ? "TrainDetectionHeadOnly" : "TrainDetectionHeadAndTail");
        return Bundle.getMessage("Error52", info.getTrainName(), detectionName);
    }

    /*
     * Get the train length in mm: the length given when the train was
     * created, or for a train set up directly by a script, its automatic
     * running length.
     */
    static long getTrainLengthMM(ActiveTrain at) {
        long lengthMM = at.getMaxTrainLengthMM();
        if (lengthMM <= 0 && at.getAutoActiveTrain() != null) {
            lengthMM = at.getAutoActiveTrain().getMaxTrainLengthMM();
        }
        return lengthMM;
    }

    /*
     * Check, by length, whether a "Head Only" train must have cleared a
     * Section.
     * <p>
     * The first occupied Section holds the train's head. The exited Sections
     * in front of the one being released must be at least as long as the
     * train. The first occupied Section counts too when the train has stopped
     * in it, however it was stopped, and fits in it: the whole train is then
     * in that Section. If the train length is not known the Section is kept.
     */
    private static boolean isClearByLength(ActiveTrain at, AllocatedSection as) {
        long trainLengthMM = getTrainLengthMM(at);
        if (trainLengthMM <= 0) {
            if (at.firstNoLengthWarning()) {
                log.warn("{}: has no Max Train Length, Sections behind it will not be released automatically.",
                        at.getTrainName());
            }
            return false;
        }
        List<AllocatedSection> trainSections = at.getAllocatedSectionList();
        int firstOccupied = -1;
        for (int i = 0; i < trainSections.size(); i++) {
            if (trainSections.get(i).getSection().getOccupancy() == Section.OCCUPIED) {
                firstOccupied = i;
                break;
            }
        }
        long allocatedLengthMM = 0;
        for (int i = 0; i < trainSections.size(); i++) {
            AllocatedSection tas = trainSections.get(i);
            if (i == firstOccupied) {
                if (isStoppedAndFitsIn(at, tas, trainLengthMM)) {
                    allocatedLengthMM += tas.getSection().getActualLength();
                    log.debug("{}: isClearByLength stopped in Section [{}], including it in length.",
                            at.getTrainName(), tas.getSection().getDisplayName());
                } else {
                    log.debug("{}: isClearByLength Section [{}] excluded from length.",
                            at.getTrainName(), tas.getSection().getDisplayName());
                }
                break;
            }
            if (tas.getExited()) {
                allocatedLengthMM += tas.getSection().getActualLength();
            }
        }
        long releaseLengthMM = as.getSection().getActualLength();
        log.debug("[{}]:Release Section [{}] by Length allocated [{}] release [{}] train [{}]",
                at.getTrainName(), as.getSectionName(), allocatedLengthMM, releaseLengthMM, trainLengthMM);
        return (allocatedLengthMM - releaseLengthMM) >= trainLengthMM;
    }

    /*
     * Whether an automatic train has stopped in a Section and is no longer
     * than the Section, so that the whole train is in it. That is not so for a
     * train stopped as soon as it entered the Section, as a "Head Only" train
     * is, or one that won't fit: its tail may still be in the Sections behind.
     * Nor for one that train tracking has part way along it, with its head less
     * than the train's length in.
     */
    private static boolean isStoppedAndFitsIn(ActiveTrain at, AllocatedSection tas, long trainLengthMM) {
        AutoActiveTrain aat = at.getAutoActiveTrain();
        if (aat == null || aat.getAutoEngineer() == null || !aat.getAutoEngineer().isStopped()
                || aat.isStoppedShortIn(tas)) {
            return false;
        }
        if (trainLengthMM > tas.getSection().getActualLength()) {
            return false;
        }
        // one that stopped part way along may have its tail in the Sections behind, though it would fit
        float headMM = aat.getHeadAtLeastInto(tas);
        return headMM < 0.0f || headMM >= trainLengthMM;
    }

    /**
     * The Sections behind its head that a train may still stand in when its
     * trip ends, though they are not occupied: only part of the train is
     * detected.
     * <p>
     * A "Head and Tail" train is in every Section between the rearmost one it
     * occupies and its head. A "Head Only" train's head is taken to be at the
     * start of the Section it is in, unless the train has stopped wholly in
     * that Section: the Sections behind are then the train's, back to where
     * their lengths cover its length. With no length known there are none.
     *
     * @param at the train
     * @return the Allocated Sections; empty for an "Entire Train" train
     */
    static List<AllocatedSection> sectionsTrainMayStandIn(ActiveTrain at) {
        List<AllocatedSection> stoodIn = new ArrayList<>();
        TrainDetection detection = at.getTrainDetection();
        if (detection == TrainDetection.TRAINDETECTION_WHOLETRAIN) {
            return stoodIn;
        }
        List<AllocatedSection> sections = at.getAllocatedSectionList();
        int head = sections.size() - 1;
        while (head >= 0 && !sections.get(head).getEntered()) {
            head--;
        }
        if (detection == TrainDetection.TRAINDETECTION_HEADANDTAIL) {
            int tail = 0;
            while (tail < head && sections.get(tail).getSection().getOccupancy() != Section.OCCUPIED) {
                tail++;
            }
            for (int i = tail + 1; i < head; i++) {
                stoodIn.add(sections.get(i));
            }
            return stoodIn;
        }
        long trainLengthMM = getTrainLengthMM(at);
        if (head < 0 || trainLengthMM <= 0 || isStoppedAndFitsIn(at, sections.get(head), trainLengthMM)) {
            return stoodIn;
        }
        long behindMM = 0;
        for (int i = head - 1; i >= 0 && behindMM < trainLengthMM; i--) {
            stoodIn.add(sections.get(i));
            behindMM += sections.get(i).getSection().getActualLength();
        }
        return stoodIn;
    }

    /**
     * Releases an allocated Section, and removes it from the Dispatcher Input.
     *
     * @param as               the section to release
     * @param terminatingTrain true if the associated train is being terminated;
     *                         false otherwise
     */
    public void releaseAllocatedSection(AllocatedSection as, boolean terminatingTrain) {
        // Unless the train is termination it must have one occupied section.
        // The train may be sitting in an allocated section undetected.
        if ( !terminatingTrain && !hasTrainAnOccupiedSection(as.getActiveTrain())) {
                log.warn("[{}]: releaseAllocatedSection release section [{}] failed train has no occupied section",as.getActiveTrain().getActiveTrainName(),as.getSectionName());
            return;
        }
        if (_AutoAllocate ) {
            autoAllocate.scanAllocationRequests(new TaskAllocateRelease(TaskAction.RELEASE_ONE,as,terminatingTrain));
        } else {
            doReleaseAllocatedSection( as,  terminatingTrain);
        }
    }
    protected void doReleaseAllocatedSection(AllocatedSection as, boolean terminatingTrain) {
        if (!allocatedSections.contains(as)) {
            // Already released, for example by an automatic release that was
            // queued before this one. Its Section may now be allocated to
            // another train, so it must not be set free again.
            log.debug("Section [{}] already released", as.getSectionName());
            return;
        }
        // check that section is not occupied if not terminating train
        if (!terminatingTrain && (as.getSection().getOccupancy() == Section.OCCUPIED)) {
            // warn the manual dispatcher that Allocated Section is occupied
            int selectedValue = JmriJOptionPane.showOptionDialog(dispatcherFrame, java.text.MessageFormat.format(
                    Bundle.getMessage("Question5"), new Object[]{as.getSectionName()}), Bundle.getMessage("WarningTitle"),
                    JmriJOptionPane.DEFAULT_OPTION, JmriJOptionPane.QUESTION_MESSAGE, null,
                    new Object[]{Bundle.getMessage("ButtonRelease"), Bundle.getMessage("ButtonNo")},
                    Bundle.getMessage("ButtonNo"));
            if (selectedValue != 0 ) { // array position 0, release not pressed
                return;   // return without releasing if "No" or "Cancel" response
            }
        }
        // release the Allocated Section
        if (!allocatedSections.remove(as)) {
            log.debug("Section [{}] released meanwhile", as.getSectionName());
            return;
        }
        // setting the Section free runs its listeners, so do it on the layout thread
        onLayoutThread(() -> {
            as.getActiveTrain().releaseAllocatedSection(as);
            autoTurnouts.getHolds().release(as);
            as.dispose();
        });
        if (allocatedSectionTableModel != null) {
            allocatedSectionTableModel.fireTableDataChanged();
        }
        allocationRequestTableModel.fireTableDataChanged();
        activeTrainsTableModel.fireTableDataChanged();
        if (_AutoAllocate && !terminatingTrain && !as.getEntered() && as.getActiveTrain().holdAllocation()
                && as.getActiveTrain().getNextSectionToAllocate() == as.getSection()) {
            // a Section ahead of the train is released, and the train held so that it isn't allocated it again yet:
            // ask for it again, for when the train is held no longer
            requestNextAllocation(as.getActiveTrain());
        }
        if (_AutoAllocate) {
            queueScanOfAllocationRequests();
        }
    }

    /**
     * Updates display when occupancy of an allocated section changes Also
     * drives auto release if it is selected
     */
    public void sectionOccupancyChanged() {
        queueReleaseOfCompletedAllocations();
        if (allocatedSectionTableModel != null) {
            allocatedSectionTableModel.fireTableDataChanged();
        }
        allocationRequestTableModel.fireTableDataChanged();
    }

    /**
     * Handle activity that is triggered by the fast clock
     */
    protected void newFastClockMinute() {
        java.util.Date previousTime = lastFastClockTime;
        java.util.Date now = fastClock.getTime();
        lastFastClockTime = now;
        for (int i = delayedTrains.size() - 1; i >= 0; i--) {
            ActiveTrain at = delayedTrains.get(i);
            // check if this Active Train is waiting to start
            if ((!at.getStarted()) && at.getDelayedStart() != ActiveTrain.NODELAY) {
                // is it time to start?
                if (at.getDelayedStart() == ActiveTrain.TIMEDDELAY) {
                    if (isFastClockTimeReached(at.getDepartureTimeHr(), at.getDepartureTimeMin(), previousTime, now)) {
                        // allow this train to start
                        at.setStarted();
                        delayedTrains.remove(i);
                    }
                }
            } else if (at.getStarted() && at.getStatus() == ActiveTrain.READY && at.reachedRestartPoint()) {
                if (isFastClockTimeReached(at.getRestartDepartHr(), at.getRestartDepartMin(), previousTime, now)) {
                    at.restart();
                    delayedTrains.remove(i);
                }
            }
        }
        if (_AutoAllocate) {
            queueScanOfAllocationRequests();
        }
    }

    /**
     * This method tests time
     *
     * @param hr  the hour to test against (0-23)
     * @param min the minute to test against (0-59)
     * @return true if fast clock time and tested time are the same
     */
    public boolean isFastClockTimeGE(int hr, int min) {
        Calendar now = Calendar.getInstance();
        now.setTime(fastClock.getTime());
        int nowHours = now.get(Calendar.HOUR_OF_DAY);
        int nowMinutes = now.get(Calendar.MINUTE);
        return ((nowHours * 60) + nowMinutes) == ((hr * 60) + min);
    }

    /**
     * Check whether the fast clock has reached a time of day since the
     * previous minute change. The clock can move on by more than one minute
     * at a time, for example when it is set forward, runs at a high rate or
     * the minute change is handled late, so a time that was passed over still
     * counts as reached. If the clock has been set back, or the previous time
     * is not known, only the exact minute counts.
     * <p>
     * Departure and restart times are kept as an hour and minute with no
     * date, so the time is taken as its latest occurrence not after now: on
     * the fast clock's current day, or the day before if that is later than
     * now.
     *
     * @param hr       the hour to test against (0-23)
     * @param min      the minute to test against (0-59)
     * @param previous the fast clock time at the previous minute change, or
     *                 null if not known
     * @param now      the fast clock time now
     * @return true if the time is in the current minute, or is after
     *         previous and not after now
     */
    static boolean isFastClockTimeReached(int hr, int min, @CheckForNull java.util.Date previous,
            @Nonnull java.util.Date now) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(now);
        cal.set(Calendar.HOUR_OF_DAY, hr);
        cal.set(Calendar.MINUTE, min);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTime().after(now)) {
            cal.add(Calendar.DAY_OF_MONTH, -1);
        }
        java.util.Date time = cal.getTime();
        if (now.getTime() - time.getTime() < 60000L) {
            return true;  // the exact minute
        }
        if (previous == null || !previous.before(now)) {
            return false;
        }
        return time.after(previous);
    }

    // option access methods
    protected LayoutEditor getLayoutEditor() {
        return _LE;
    }

    protected void setLayoutEditor(LayoutEditor editor) {
        _LE = editor;
    }

    protected boolean getUseConnectivity() {
        return _UseConnectivity;
    }

    protected void setUseConnectivity(boolean set) {
        _UseConnectivity = set;
    }

    protected void setSignalType(int type) {
        _SignalType = type;
    }

    protected int getSignalType() {
        return _SignalType;
    }

    protected String getSignalTypeString() {
        switch (_SignalType) {
            case SIGNALHEAD:
                return Bundle.getMessage("SignalType1");
            case SIGNALMAST:
                return Bundle.getMessage("SignalType2");
            case SECTIONSALLOCATED:
                return Bundle.getMessage("SignalType3");
            default:
                return "Unknown";
        }
    }

    protected void setStoppingSpeedName(String speedName) {
        _StoppingSpeedName = speedName;
    }

    protected String getStoppingSpeedName() {
        return _StoppingSpeedName;
    }

    /**
     * Get the speed that is full throttle where a train run by Signal Masts
     * has no mast ahead of it: the highest any aspect of their signal systems
     * gives. From the masts with an icon on a panel; where no mast has one, as
     * a mast put at a Block boundary needn't, from every mast.
     *
     * @return the speed, above 0
     */
    protected float getMaximumLineSpeed() {
        if (maximumLineSpeed <= 0.0f) {
            for (SignalMast mast : InstanceManager.getDefault(SignalMastManager.class).getNamedBeanSet()) {
                maximumLineSpeed = Math.max(maximumLineSpeed, mast.getSignalSystem().getMaximumLineSpeed());
            }
        }
        if (maximumLineSpeed <= 0.0f) {
            maximumLineSpeed = InstanceManager.getDefault(SignalSpeedMap.class).getSpeed("Maximum");
        }
        return maximumLineSpeed;
    }

    protected void setTrainsFrom(TrainsFrom value ) {
        _TrainsFrom = value;
    }

    protected TrainsFrom getTrainsFrom() {
        return _TrainsFrom;
    }

    protected boolean getAutoAllocate() {
        return _AutoAllocate;
    }

    protected boolean getAutoRelease() {
        return _AutoRelease;
    }

    protected void stopStartAutoAllocateRelease() {
        if (_AutoAllocate || _AutoRelease) {
            if (editorManager.getAll(LayoutEditor.class).size() > 0) {
                if (autoAllocate == null) {
                    autoAllocate = new AutoAllocate(this,allocationRequests);
                    autoAllocateThread = jmri.util.ThreadingUtil.newThread(autoAllocate, "Auto Allocator ");
                    autoAllocateThread.start();
                }
            } else {
                if (constructing) {
                    // While the InstanceManager makes this Dispatcher, it holds
                    // its lock for the Dispatcher: a modal dialog now would keep
                    // every other thread asking for the Dispatcher waiting until
                    // the user closes it. Show the message once it is made, once
                    // for both options (Auto Allocate and Auto Release).
                    if (!autoAllocateMessageQueued) {
                        autoAllocateMessageQueued = true;
                        log.warn("Auto Allocate requires a Layout Editor panel; it is turned off");
                        ThreadingUtil.runOnGUIEventually(() -> JmriJOptionPane.showMessageDialog(dispatcherFrame,
                                Bundle.getMessage("Error39"), Bundle.getMessage("MessageTitle"),
                                JmriJOptionPane.INFORMATION_MESSAGE));
                    }
                } else {
                    JmriJOptionPane.showMessageDialog(dispatcherFrame, Bundle.getMessage("Error39"),
                            Bundle.getMessage("MessageTitle"), JmriJOptionPane.INFORMATION_MESSAGE);
                }
                // neither can work, and what would do so isn't there
                _AutoAllocate = false;
                _AutoRelease = false;
                if (autoAllocateBox != null) {
                    autoAllocateBox.setSelected(_AutoAllocate);
                }
                if (autoReleaseBox != null) {
                    autoReleaseBox.setSelected(_AutoRelease);
                }
                return;
            }
        } else {
            //no need for autoallocateRelease
            if (autoAllocate != null) {
                autoAllocate.setAbort();
                autoAllocate = null;
            }
        }

    }
    protected void setAutoAllocate(boolean set) {
        _AutoAllocate = set;
        stopStartAutoAllocateRelease();
        if (autoAllocateBox != null) {
            autoAllocateBox.setSelected(_AutoAllocate);
        }
    }

    protected void setAutoRelease(boolean set) {
        _AutoRelease = set;
        stopStartAutoAllocateRelease();
        if (autoReleaseBox != null) {
            autoReleaseBox.setSelected(_AutoRelease);
        }
    }

    protected AutoTurnouts getAutoTurnoutsHelper () {
        return autoTurnouts;
    }

    protected boolean getAutoTurnouts() {
        return _AutoTurnouts;
    }

    protected void setAutoTurnouts(boolean set) {
        _AutoTurnouts = set;
    }

    protected boolean getTrustKnownTurnouts() {
        return _TrustKnownTurnouts;
    }

    protected void setTrustKnownTurnouts(boolean set) {
        _TrustKnownTurnouts = set;
    }

    /**
     * Whether automatic allocation gives trains track only where they can all
     * keep running, from standing place to standing place.
     *
     * @return true to prevent deadlock; false, the default, to allocate as
     *         before
     */
    protected boolean getPreventDeadlock() {
        return _PreventDeadlock;
    }

    protected void setPreventDeadlock(boolean set) {
        _PreventDeadlock = set;
    }

    protected boolean getUseOccupiedTrackSpeed() {
        return _UseOccupiedTrackSpeed;
    }

    protected void setUseOccupiedTrackSpeed(boolean set) {
        _UseOccupiedTrackSpeed = set;
    }

    /**
     * Whether automatic allocation keeps an automatic train waiting in a
     * Section it can stop in, when the next Section is one it can't stop in
     * and the Sections beyond that are not free as far as one it can stop in.
     *
     * @return true to keep the train waiting; false, the default, to allocate
     *         the next Section whatever lies beyond it
     */
    protected boolean getWaitWhereTrainsCanStop() {
        return _WaitWhereTrainsCanStop;
    }

    protected void setWaitWhereTrainsCanStop(boolean set) {
        _WaitWhereTrainsCanStop = set;
    }

    /**
     * Whether automatic trains stop by distance as earlier versions of JMRI
     * did: the train's speed factor applied to the profile's settings a second
     * time, the overrun times read as seconds, and an approach held a little
     * above the minimum reliable speed.
     *
     * @return true to stop as earlier versions did; false, the default, to
     *         stop where the speed profile says
     */
    protected boolean getStopByDistanceAsBefore() {
        return _StopByDistanceAsBefore;
    }

    protected void setStopByDistanceAsBefore(boolean set) {
        _StopByDistanceAsBefore = set;
    }

    /**
     * Whether an automatic train waiting for its stopping sensor stops when
     * the sensor first reports active, before any debounce delay the sensor
     * has going active.
     *
     * @return true to stop at the sensor's first report; false, the default,
     *         to stop when the sensor goes active after its delay, as before
     * @since 5.19.3
     */
    protected boolean getStopSensorsAtFirstReport() {
        return _stopSensorsAtFirstReport;
    }

    /**
     * Set whether an automatic train stops at its stopping sensor's first
     * report. It applies to stops begun after it is set.
     *
     * @param set true to stop at the sensor's first report
     * @since 5.19.3
     */
    protected void setStopSensorsAtFirstReport(boolean set) {
        _stopSensorsAtFirstReport = set;
    }

    /**
     * Whether an automatic train that its stopping sensor has not stopped,
     * and that is leaving the Section it should have stopped in, is given an
     * emergency stop.
     *
     * @return true for an emergency stop; false, the default, to set its
     *         speed to zero, as before
     * @since 5.19.3
     */
    protected boolean getEmergencyStopPastStoppingSensor() {
        return _emergencyStopPastStoppingSensor;
    }

    /**
     * Set whether an automatic train that runs on past its stopping sensor is
     * given an emergency stop.
     *
     * @param set true for an emergency stop
     * @since 5.19.3
     */
    protected void setEmergencyStopPastStoppingSensor(boolean set) {
        _emergencyStopPastStoppingSensor = set;
    }

    /**
     * How long a stop by speed profile assumes a train runs on, at the speed
     * it had, after the stop is ordered: the stop is planned that much
     * sooner. {@value #DEFAULT_STOP_RESPONSE_TIME} ms unless set.
     *
     * @return the time in ms
     */
    public int getStopResponseTime() {
        return _StopResponseTime;
    }

    /**
     * @param ms the time in ms, from 0 to 5,000, that a stop by speed profile
     *           assumes a train runs on after the stop is ordered
     * @throws IllegalArgumentException if outside 0 to 5,000
     */
    public void setStopResponseTime(int ms) {
        if (ms < 0 || ms > MAX_STOP_RESPONSE_TIME) {
            throw new IllegalArgumentException("stop response time " + ms + " ms is outside 0 to "
                    + MAX_STOP_RESPONSE_TIME);
        }
        _StopResponseTime = ms;
    }

    /**
     * Whether Dispatcher tracks automatic trains through dark Blocks, Blocks
     * in Sections with no occupancy sensor, as it does through ghost Blocks.
     *
     * @return true to track trains through dark Blocks; false, the default,
     *         to stop a train at a dark Block, as before
     */
    protected boolean getUseDarkBlocks() {
        return _useDarkBlocks;
    }

    /**
     * Set whether Dispatcher tracks automatic trains through dark Blocks.
     * Turning it on shows every dark Block in a Section as unoccupied, so
     * that its Section's occupancy is known; turning it off shows them as
     * undetected again.
     *
     * @param set true to track trains through dark Blocks
     */
    protected void setUseDarkBlocks(boolean set) {
        _useDarkBlocks = set;
        for (Section section : InstanceManager.getDefault(SectionManager.class).getNamedBeanSet()) {
            for (Block b : section.getBlockList()) {
                if (b.getSensor() != null) {
                    continue;
                }
                if (set && b.getState() == Block.UNDETECTED) {
                    b.goingInactive();
                } else if (!set && b.getState() == Block.UNOCCUPIED) {
                    b.setState(Block.UNDETECTED);
                }
            }
        }
    }

    protected boolean getUseStrictTrainTracking() {
        return _useStrictTrainTracking;
    }

    private boolean _stopForBlockAheadTooSoon = false;

    /**
     * @return true if a train that reckons its position is stopped when the
     *         Block ahead of it shows occupied before the train can have
     *         reached it
     * @since 5.19.4
     */
    protected boolean getStopForBlockAheadTooSoon() {
        return _stopForBlockAheadTooSoon;
    }

    /**
     * @param set true to stop a train that reckons its position when the
     *            Block ahead of it shows occupied before the train can have
     *            reached it
     * @since 5.19.4
     */
    protected void setStopForBlockAheadTooSoon(boolean set) {
        _stopForBlockAheadTooSoon = set;
    }

    protected void setUseStrictTrainTracking(boolean set) {
        _useStrictTrainTracking = set;
    }

    protected boolean getUseTurnoutConnectionDelay() {
        return _useTurnoutConnectionDelay;
    }

    protected void setUseTurnoutConnectionDelay(boolean set) {
        _useTurnoutConnectionDelay = set;
    }

    private boolean _KeepOffWarrantTrack = false;
    private boolean _KeepOffTrackAheadOfTrains = false;
    private boolean _KeepOffEntryExitRoutes = false;
    // the Sections being allocated, each with its train, until their own state says so
    private final Map<Section, ActiveTrain> beingAllocated = new ConcurrentHashMap<>();
    // set when a train is refused a Section as another thread was allocating it
    private final java.util.concurrent.atomic.AtomicBoolean refusedMeanwhile =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    // looks again at waiting requests when another system lets go of track
    private final jmri.BlockHolders.Source _holdersSource = new jmri.BlockHolders.Source() {
        @Override
        public List<jmri.BlockHolders.Holding> getHoldings(Block track) {
            // the Sections allocated are read by BlockHolders itself: these are the ones about to be
            List<jmri.BlockHolders.Holding> list = new ArrayList<>();
            Map<Section, ActiveTrain> soon = new HashMap<>(beingAllocated);
            if (autoAllocate != null) {
                soon.putAll(autoAllocate.getReservations());
            }
            soon.forEach((s, at) -> {
                if (s.getState() == Section.FREE
                        && s.getBlockList().stream().anyMatch(b -> jmri.BlockHolders.isSameTrack(track, b))) {
                    jmri.TrainRecord record = at.getTrainRecord();
                    list.add(new jmri.BlockHolders.Holding(record != null ? record : at,
                            jmri.BlockHolders.Kind.DISPATCHER, Bundle.getMessage("HeldForTrain", s.getDisplayName(),
                                    at.getTrainName())));
                }
            });
            return list;
        }

        @Override
        public Map<String, String> getWaiting() {
            Map<String, String> waiting = new HashMap<>();
            for (ActiveTrain at : new ArrayList<>(activeTrainsList)) {
                String what = at.getWaitingFor();
                if (what != null) {
                    waiting.put(at.getTrainName(), what);
                }
            }
            return waiting;
        }

        @Override
        public void released(Block track) {
            if (_AutoAllocate && keepsOffTrack()) {
                queueScanOfAllocationRequests();
            }
        }
    };

    /**
     * @return true if a Section is not allocated while another system, such as
     *         a Warrant, holds the track of one of its Blocks
     */
    protected boolean getKeepOffWarrantTrack() {
        return _KeepOffWarrantTrack;
    }

    protected void setKeepOffWarrantTrack(boolean set) {
        _KeepOffWarrantTrack = set;
    }

    /**
     * The first holding, by something other than Dispatcher, of the track of
     * a Block in a Section, or of the other Block of a level crossing in it.
     *
     * @param s the Section
     * @return the holding, or null if none of its Blocks' track is held
     *         elsewhere
     */
    @CheckForNull
    protected jmri.BlockHolders.Holding getOtherHolding(@Nonnull Section s) {
        return getOtherHolding(s, null);
    }

    /**
     * What keeps a train out of a Section, held by something other than
     * Dispatcher's Sections: see {@link #getOtherHolding(Section, ActiveTrain)}.
     * Quick where there is nothing to keep off.
     *
     * @param at the train
     * @param s  the Section
     * @return the holding, or null if there is none
     */
    @CheckForNull
    jmri.BlockHolders.Holding heldFrom(@Nonnull ActiveTrain at, @Nonnull Section s) {
        return keepsOffTrack() ? getOtherHolding(s, at) : null;
    }

    /**
     * @return true if there is any track to keep off but Dispatcher's own
     *         Sections: an option to is on, or trains hold track
     */
    private boolean keepsOffTrack() {
        return _KeepOffWarrantTrack || _KeepOffTrackAheadOfTrains || _KeepOffEntryExitRoutes || manualTrainsHold()
                || jmri.jmrit.trainrecord.TrainHolds.isHolding();
    }

    /**
     * Take the track of Sections for a train that is to be allocated them, or
     * leave them if something else holds track in one.
     * <p>
     * Marked as the train's first and only then looked at, on the layout
     * thread (Swing thread), where a manual train looks for what others hold
     * and takes its own in one go: so the two never both have a Block.
     * <p>
     * A Section can also be asked for on two threads at once, as when a train
     * is started while the Auto Allocator runs: only the first to mark it gets
     * it.
     *
     * @param at       the train
     * @param sections the Sections
     * @param taken    the Sections taken, added to
     * @return true if they are the train's
     */
    private boolean take(ActiveTrain at, List<Section> sections, List<Section> taken) {
        for (Section s : sections) {
            if (taken.contains(s)) {
                continue;
            }
            if (beingAllocated.putIfAbsent(s, at) != null) {
                log.debug("{}: section [{}] is being allocated already", at.getTrainName(), s.getDisplayName(USERSYS));
                refusedMeanwhile.set(true);
                return false;
            }
            taken.add(s);
        }
        if (sections.get(0).getState() != Section.FREE) { // allocated since it was found free
            log.debug("{}: section [{}] is no longer free", at.getTrainName(), sections.get(0).getDisplayName(USERSYS));
            return false;
        }
        return !isHeldNow(at, sections);
    }

    /**
     * Whether something else holds track in Sections already marked as a
     * train's: being allocated, or reserved for it. See {@link #take}.
     *
     * @param at       the train
     * @param sections the Sections
     * @return true if it does, which is said to be what the train waits for
     */
    boolean isHeldNow(@Nonnull ActiveTrain at, @Nonnull List<Section> sections) {
        if (!keepsOffTrack()) {
            return false;
        }
        boolean[] held = {false};
        onLayoutThread(() -> {
            for (Section s : sections) {
                jmri.BlockHolders.Holding other = getOtherHolding(s, at);
                if (other != null) {
                    sayHeld(at, s, other);
                    held[0] = true;
                    return;
                }
            }
        });
        return held[0];
    }

    // what each train has been said to wait for, as another holds it, so that it is said once
    private final Map<ActiveTrain, String> saidHeld = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Say what a train waits for, with its status and once in the log, when
     * something else holds track in a Section it asks for.
     *
     * @param at    the train
     * @param s     the Section
     * @param other what holds track in it
     */
    void sayHeld(@Nonnull ActiveTrain at, @Nonnull Section s, @Nonnull jmri.BlockHolders.Holding other) {
        String now = Bundle.getMessage("WaitingForHeldTrack", s.getDisplayName(), other.getDescription());
        at.setWaitingFor(now);
        if (!now.equals(saidHeld.put(at, now))) {
            log.info("{}: waits for {}", at.getTrainName(), now);
        }
    }

    /**
     * No longer say that a train waits for track something else holds.
     *
     * @param at the train
     */
    void sayNotHeld(@Nonnull ActiveTrain at) {
        String before = saidHeld.remove(at);
        if (before != null && before.equals(at.getWaitingFor())) {
            at.setWaitingFor(null);
        }
    }

    /**
     * The first holding, by something other than Dispatcher, of the track of
     * a Block in a Section, or of one that crosses it on the level, that a
     * train must keep off.
     *
     * @param s  the Section
     * @param at the train that asks for it, which a Block a part of it may
     *           still be in doesn't keep back; null for any train
     * @return the holding, or null if none of its Blocks' track is held
     *         elsewhere
     * @since 5.19.4
     */
    @CheckForNull
    protected jmri.BlockHolders.Holding getOtherHolding(@Nonnull Section s, @CheckForNull ActiveTrain at) {
        jmri.BlockHolders holders = InstanceManager.getDefault(jmri.BlockHolders.class);
        // and the Blocks that cross its own on the level
        java.util.Set<Block> blocks = new java.util.LinkedHashSet<>(s.getBlockList());
        for (Block b : s.getBlockList()) {
            blocks.addAll(LayoutCrossings.getBlocksCrossing(b));
        }
        for (Block b : blocks) {
            jmri.BlockHolders.Holding h = holders.getHolding(b, x -> keepsOff(x, at) && !isRouteAddedTo(at, s, b, x));
            if (h != null) {
                return h;
            }
        }
        return null;
    }

    private boolean keepsOff(jmri.BlockHolders.Holding h, @CheckForNull ActiveTrain at) {
        switch (h.getKind()) {
            case WARRANT:
                return _KeepOffWarrantTrack;
            case ENTRY_EXIT:
                // not off a route that is set for the train itself
                return _KeepOffEntryExitRoutes && !(at != null && at.getTrainRecord() != null
                        && h.isFor(at.getTrainRecord()));
            case MOVING_TRAIN:
                return _KeepOffTrackAheadOfTrains && !(h.getHolder() instanceof jmri.TrainRecord
                        && isOwnTrain((jmri.TrainRecord) h.getHolder()));
            case MANUAL_TRAIN:    // there is none unless manual trains hold track
            case TRAIN_MAY_BE_IN: // there is none unless Hold Blocks a Train May Still Be In is on
                // always, and another of Dispatcher's trains too: one driven by hand holds track Dispatcher hasn't
                // allocated to it, and one it has let go of track for may still have some of itself there
                return at == null || h.getHolder() != at.getTrainRecord();
            default:
                return false;
        }
    }

    /**
     * @return true if a Section is not allocated while an Entry/Exit route
     *         holds the track of one of its Blocks
     */
    protected boolean getKeepOffEntryExitRoutes() {
        return _KeepOffEntryExitRoutes;
    }

    protected void setKeepOffEntryExitRoutes(boolean set) {
        _KeepOffEntryExitRoutes = set;
    }

    private static boolean manualTrainsHold() {
        // asked without making one, as there is none unless the preference has been on
        return InstanceManager.containsDefault(jmri.implementation.ManualTrainHolds.class)
                && InstanceManager.getDefault(jmri.implementation.ManualTrainHolds.class).isActive();
    }

    private boolean isOwnTrain(jmri.TrainRecord r) {
        for (ActiveTrain at : getActiveTrainsList()) {
            if (at.getTrainRecord() == r) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return true if a Section is not allocated while a moving train that
     *         Dispatcher isn't running is about to enter one of its Blocks
     */
    protected boolean getKeepOffTrackAheadOfTrains() {
        return _KeepOffTrackAheadOfTrains;
    }

    protected void setKeepOffTrackAheadOfTrains(boolean set) {
        _KeepOffTrackAheadOfTrains = set;
        if (set) {
            InstanceManager.getDefault(jmri.implementation.TrainHoldsBlockAhead.class).start();
        }
    }

    protected int getMinThrottleInterval() {
        return _MinThrottleInterval;
    }

    protected void setMinThrottleInterval(int set) {
        _MinThrottleInterval = set;
    }

    protected int getFullRampTime() {
        return _FullRampTime;
    }

    protected void setFullRampTime(int set) {
        _FullRampTime = set;
    }

    /**
     * @return true if the turnouts of allocated Sections are locked for their
     *         trains until the Sections are released
     */
    protected boolean getHoldTurnouts() {
        return autoTurnouts.getHolds().isEnabled();
    }

    protected void setHoldTurnouts(boolean set) {
        autoTurnouts.getHolds().setEnabled(set);
    }

    /**
     * @return true if automatic trains are stopped while track power is off,
     *         and set running again when it comes back
     */
    protected boolean getHoldTrainsWhilePowerOff() {
        return _HoldTrainsWhilePowerOff;
    }

    protected void setHoldTrainsWhilePowerOff(boolean set) {
        _HoldTrainsWhilePowerOff = set;
        jmri.util.ThreadingUtil.runOnLayout(() -> _powerOffHold.setEnabled(set));
    }

    /**
     * @return seconds after track power comes back before held trains are set
     *         running again
     */
    protected int getPowerResumeDelay() {
        return _PowerResumeDelay;
    }

    protected void setPowerResumeDelay(int seconds) {
        _PowerResumeDelay = Math.max(0, seconds);
    }

    protected PowerOffHold getPowerOffHold() {
        return _powerOffHold;
    }

    protected boolean getHasOccupancyDetection() {
        return _HasOccupancyDetection;
    }

    protected void setHasOccupancyDetection(boolean set) {
        _HasOccupancyDetection = set;
    }

    protected boolean getSetSSLDirectionalSensors() {
        return _SetSSLDirectionalSensors;
    }

    protected void setSetSSLDirectionalSensors(boolean set) {
        _SetSSLDirectionalSensors = set;
    }

    protected boolean getUseScaleMeters() {
        return _UseScaleMeters;
    }

    protected void setUseScaleMeters(boolean set) {
        _UseScaleMeters = set;
    }

    protected boolean getShortActiveTrainNames() {
        return _ShortActiveTrainNames;
    }

    protected void setShortActiveTrainNames(boolean set) {
        _ShortActiveTrainNames = set;
        if (allocatedSectionTableModel != null) {
            allocatedSectionTableModel.fireTableDataChanged();
        }
        if (allocationRequestTableModel != null) {
            allocationRequestTableModel.fireTableDataChanged();
        }
    }

    protected boolean getShortNameInBlock() {
        return _ShortNameInBlock;
    }

    protected void setShortNameInBlock(boolean set) {
        _ShortNameInBlock = set;
    }

    protected boolean getRosterEntryInBlock() {
        return _RosterEntryInBlock;
    }

    protected void setRosterEntryInBlock(boolean set) {
        _RosterEntryInBlock = set;
    }

    protected boolean getExtraColorForAllocated() {
        return _ExtraColorForAllocated;
    }

    protected void setExtraColorForAllocated(boolean set) {
        _ExtraColorForAllocated = set;
    }

    protected boolean getNameInAllocatedBlock() {
        return _NameInAllocatedBlock;
    }

    protected void setNameInAllocatedBlock(boolean set) {
        _NameInAllocatedBlock = set;
    }

    public Scale getScale() {
        return _LayoutScale;
    }

    protected void setScale(Scale sc) {
        _LayoutScale = sc;
    }

    public List<ActiveTrain> getActiveTrainsList() {
        return activeTrainsList;
    }

    protected List<AllocatedSection> getAllocatedSectionsList() {
        return allocatedSections;
    }

    public ActiveTrain getActiveTrainForName(String train) {
        for (ActiveTrain at : activeTrainsList) {
            if (at.getTrainName().equals(train)) {
                return at;
            }
        }
        return null;
    }

    public ActiveTrain getActiveTrainForRoster(RosterEntry re) {
        for (ActiveTrain at : activeTrainsList) {
            if (at.getRosterEntry() != null && at.getRosterEntry().equals(re)) {
                return at;
            }
        }
        return null;
    }

    protected boolean getSupportVSDecoder() {
        return _SupportVSDecoder;
    }

    protected void setSupportVSDecoder(boolean set) {
        _SupportVSDecoder = set;
    }

    // called by ActivateTrainFrame after a new train is all set up
    //      Dispatcher side of activating a new train should be completed here
    // Jay Janzen protection changed to public for access via scripting
    public void newTrainDone(ActiveTrain at) {
        if (at != null) {
            // a new active train was created, check for delayed start
            if (at.getDelayedStart() != ActiveTrain.NODELAY && (!at.getStarted())) {
                delayedTrains.add(at);
                fastClockWarn(true);
            } // djd needs work here
            // check for delayed restart
            else if (at.getDelayedRestart() == ActiveTrain.TIMEDDELAY) {
                fastClockWarn(false);
            }
        }
        if (atFrame != null) {
            ThreadingUtil.runOnGUI( () -> atFrame.setVisible(false));
            atFrame.dispose();
            atFrame = null;
        }
        newTrainActive = false;
    }

    protected void removeDelayedTrain(ActiveTrain at) {
        delayedTrains.remove(at);
    }

    private void fastClockWarn(boolean wMess) {
        if (fastClockSensor.getState() == Sensor.ACTIVE) {
            return;
        }
        // warn that the fast clock is not running
        String mess = "";
        if (wMess) {
            mess = Bundle.getMessage("FastClockWarn");
        } else {
            mess = Bundle.getMessage("FastClockWarn2");
        }
        int selectedValue = JmriJOptionPane.showOptionDialog(dispatcherFrame,
                mess, Bundle.getMessage("WarningTitle"),
                JmriJOptionPane.DEFAULT_OPTION, JmriJOptionPane.QUESTION_MESSAGE, null,
                new Object[]{Bundle.getMessage("ButtonYesStart"), Bundle.getMessage("ButtonNo")},
                Bundle.getMessage("ButtonNo"));
        if (selectedValue == 0) {
            try {
                fastClockSensor.setState(Sensor.ACTIVE);
            } catch (jmri.JmriException reason) {
                log.error("Exception when setting fast clock sensor");
            }
        }
    }

    // Jay Janzen
    // Protection changed to public to allow access via scripting
    public AutoTrainsFrame getAutoTrainsFrame() {
        return _autoTrainsFrame;
    }

    /**
     * Table model for Active Trains Table in Dispatcher window
     */
    public class ActiveTrainsTableModel extends javax.swing.table.AbstractTableModel implements
            java.beans.PropertyChangeListener {

        public static final int TRANSIT_COLUMN = 0;
        public static final int TRANSIT_COLUMN_U = 1;
        public static final int TRAIN_COLUMN = 2;
        public static final int TYPE_COLUMN = 3;
        public static final int STATUS_COLUMN = 4;
        public static final int MODE_COLUMN = 5;
        public static final int ALLOCATED_COLUMN = 6;
        public static final int ALLOCATED_COLUMN_U = 7;
        public static final int NEXTSECTION_COLUMN = 8;
        public static final int NEXTSECTION_COLUMN_U = 9;
        public static final int ALLOCATEBUTTON_COLUMN = 10;
        public static final int TERMINATEBUTTON_COLUMN = 11;
        public static final int RESTARTCHECKBOX_COLUMN = 12;
        public static final int ISAUTO_COLUMN = 13;
        public static final int CURRENTSIGNAL_COLUMN = 14;
        public static final int CURRENTSIGNAL_COLUMN_U = 15;
        public static final int DCC_ADDRESS = 16;
        public static final int ISHELDCHECKBOX_COLUMN = 17;
        public static final int CURRENTBLOCK_COLUMN = 18;
        public static final int NEXTBLOCK_COLUMN = 19;
        public static final int MAX_COLUMN = 19;

        public ActiveTrainsTableModel() {
            super();
        }

        @Override
        public void propertyChange(java.beans.PropertyChangeEvent e) {
            if (e.getPropertyName().equals("length")) {
                fireTableDataChanged();
            }
        }

        @Override
        public Class<?> getColumnClass(int col) {
            switch (col) {
                case ALLOCATEBUTTON_COLUMN:
                case TERMINATEBUTTON_COLUMN:
                    return JButton.class;
                case RESTARTCHECKBOX_COLUMN:
                case ISAUTO_COLUMN:
                case ISHELDCHECKBOX_COLUMN:
                    return Boolean.class;
                default:
                    return String.class;
            }
        }

        @Override
        public int getColumnCount() {
            return MAX_COLUMN + 1;
        }

        @Override
        public int getRowCount() {
            return (activeTrainsList.size());
        }

        @Override
        public boolean isCellEditable(int row, int col) {
            switch (col) {
                case ALLOCATEBUTTON_COLUMN:
                case TERMINATEBUTTON_COLUMN:
                case RESTARTCHECKBOX_COLUMN:
                case ISHELDCHECKBOX_COLUMN:
                    return (true);
                default:
                    return (false);
            }
        }

        @Override
        public String getColumnName(int col) {
            switch (col) {
                case TRANSIT_COLUMN:
                    return Bundle.getMessage("TransitColumnSysTitle");
                case TRANSIT_COLUMN_U:
                    return Bundle.getMessage("TransitColumnTitle");
                case TRAIN_COLUMN:
                    return Bundle.getMessage("TrainColumnTitle");
                case TYPE_COLUMN:
                    return Bundle.getMessage("TrainTypeColumnTitle");
                case STATUS_COLUMN:
                    return Bundle.getMessage("TrainStatusColumnTitle");
                case MODE_COLUMN:
                    return Bundle.getMessage("TrainModeColumnTitle");
                case ALLOCATED_COLUMN:
                    return Bundle.getMessage("AllocatedSectionColumnSysTitle");
                case ALLOCATED_COLUMN_U:
                    return Bundle.getMessage("AllocatedSectionColumnTitle");
                case NEXTSECTION_COLUMN:
                    return Bundle.getMessage("NextSectionColumnSysTitle");
                case NEXTSECTION_COLUMN_U:
                    return Bundle.getMessage("NextSectionColumnTitle");
                case RESTARTCHECKBOX_COLUMN:
                    return(Bundle.getMessage("AutoRestartColumnTitle"));
                case ALLOCATEBUTTON_COLUMN:
                    return(Bundle.getMessage("AllocateButton"));
                case TERMINATEBUTTON_COLUMN:
                    return(Bundle.getMessage("TerminateTrain"));
                case ISAUTO_COLUMN:
                    return(Bundle.getMessage("AutoColumnTitle"));
                case CURRENTSIGNAL_COLUMN:
                    return(Bundle.getMessage("CurrentSignalSysColumnTitle"));
                case CURRENTSIGNAL_COLUMN_U:
                    return(Bundle.getMessage("CurrentSignalColumnTitle"));
                case DCC_ADDRESS:
                    return(Bundle.getMessage("DccColumnTitleColumnTitle"));
                case ISHELDCHECKBOX_COLUMN:
                    return(Bundle.getMessage("IsHeldColumnTitle"));
                case CURRENTBLOCK_COLUMN:
                    return(Bundle.getMessage("CurrentBlockTitle"));
                case NEXTBLOCK_COLUMN:
                    return(Bundle.getMessage("NextBlockTitle"));

                default:
                    return "";
            }
        }

        @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value = "DB_DUPLICATE_SWITCH_CLAUSES",
                                justification="better to keep cases in column order rather than to combine")
        public int getPreferredWidth(int col) {
            switch (col) {
                case TRANSIT_COLUMN:
                case TRANSIT_COLUMN_U:
                case TRAIN_COLUMN:
                    return new JTextField(17).getPreferredSize().width;
                case TYPE_COLUMN:
                    return new JTextField(16).getPreferredSize().width;
                case STATUS_COLUMN:
                    return new JTextField(8).getPreferredSize().width;
                case MODE_COLUMN:
                    return new JTextField(11).getPreferredSize().width;
                case ALLOCATED_COLUMN:
                case ALLOCATED_COLUMN_U:
                case NEXTSECTION_COLUMN:
                case NEXTSECTION_COLUMN_U:
                case CURRENTBLOCK_COLUMN:
                case NEXTBLOCK_COLUMN:
                    return new JTextField(17).getPreferredSize().width;
                case ALLOCATEBUTTON_COLUMN:
                case TERMINATEBUTTON_COLUMN:
                case RESTARTCHECKBOX_COLUMN:
                case ISAUTO_COLUMN:
                case CURRENTSIGNAL_COLUMN:
                case CURRENTSIGNAL_COLUMN_U:
                case DCC_ADDRESS:
                case ISHELDCHECKBOX_COLUMN:
                    return new JTextField(5).getPreferredSize().width;
                default:
                    // fall through
                    break;
            }
            return new JTextField(5).getPreferredSize().width;
        }

        @Override
        public Object getValueAt(int r, int c) {
            Object[] trains = activeTrainsList.toArray(); // as it is now: another thread may take one out
            if (r >= trains.length) {
                return null;
            }
            ActiveTrain at = (ActiveTrain) trains[r];
            switch (c) {
                case TRANSIT_COLUMN:
                    return (at.getTransit().getSystemName());
                case TRANSIT_COLUMN_U:
                    if (at.getTransit() != null && at.getTransit().getUserName() != null) {
                        return (at.getTransit().getUserName());
                    } else {
                        return "";
                    }
                case TRAIN_COLUMN:
                    return (at.getTrainName());
                case TYPE_COLUMN:
                    return (at.getTrainTypeText());
                case STATUS_COLUMN:
                    return (at.getStatusText());
                case MODE_COLUMN:
                    return (at.getModeText());
                case ALLOCATED_COLUMN:
                    if (at.getLastAllocatedSection() != null) {
                        return (at.getLastAllocatedSection().getSystemName());
                    } else {
                        return "<none>";
                    }
                case ALLOCATED_COLUMN_U:
                    if (at.getLastAllocatedSection() != null && at.getLastAllocatedSection().getUserName() != null) {
                        return (at.getLastAllocatedSection().getUserName());
                    } else {
                        return "<none>";
                    }
                case NEXTSECTION_COLUMN:
                    if (at.getNextSectionToAllocate() != null) {
                        return (at.getNextSectionToAllocate().getSystemName());
                    } else {
                        return "<none>";
                    }
                case NEXTSECTION_COLUMN_U:
                    if (at.getNextSectionToAllocate() != null && at.getNextSectionToAllocate().getUserName() != null) {
                        return (at.getNextSectionToAllocate().getUserName());
                    } else {
                        return "<none>";
                    }
                case ALLOCATEBUTTON_COLUMN:
                    return Bundle.getMessage("AllocateButtonName");
                case TERMINATEBUTTON_COLUMN:
                    return Bundle.getMessage("TerminateTrain");
                case RESTARTCHECKBOX_COLUMN:
                    return at.getResetWhenDone();
                case ISAUTO_COLUMN:
                    return at.getAutoRun();
                case CURRENTSIGNAL_COLUMN:
                    if (at.getAutoRun()) {
                        return(at.getAutoActiveTrain().getCurrentSignal());
                    } else {
                        return("NA");
                    }
                case CURRENTSIGNAL_COLUMN_U:
                    if (at.getAutoRun()) {
                        return(at.getAutoActiveTrain().getCurrentSignalUserName());
                    } else {
                        return("NA");
                    }
                case DCC_ADDRESS:
                    if (at.getDccAddress() != null) {
                        return(at.getDccAddress());
                    } else {
                        return("NA");
                    }
                case ISHELDCHECKBOX_COLUMN:
                    return at.holdAllocation();
                case CURRENTBLOCK_COLUMN:
                    if (at.getAutoRun() && at.getAutoActiveTrain().getCurrentBlock() != null) {
                        return(at.getAutoActiveTrain().getCurrentBlock().getDisplayName());
                    } else {
                        return("NA");
                    }
                case NEXTBLOCK_COLUMN:
                    if (at.getAutoRun() && at.getAutoActiveTrain().getNextBlock() != null) {
                        return(at.getAutoActiveTrain().getNextBlock().getDisplayName());
                    } else {
                        return("NA");
                    }

                default:
                    return (" ");
            }
        }

        @Override
        public void setValueAt(Object value, int row, int col) {
            if (row >= activeTrainsList.size()) {
                return; // it has gone since it was clicked
            }
            if (col == ALLOCATEBUTTON_COLUMN) {
                // open an allocate window
                allocateNextRequested(row);
            }
            if (col == TERMINATEBUTTON_COLUMN) {
                if (activeTrainsList.get(row) != null) {
                    terminateActiveTrain(activeTrainsList.get(row),true,false);
                }
            }
            if (col == RESTARTCHECKBOX_COLUMN) {
                ActiveTrain at = null;
                at = activeTrainsList.get(row);
                if (activeTrainsList.get(row) != null) {
                    if (!at.getResetWhenDone()) {
                        at.setResetWhenDone(true);
                        return;
                    }
                    at.setResetWhenDone(false);
                    for (int j = restartingTrainsList.size(); j > 0; j--) {
                        if (restartingTrainsList.get(j - 1) == at) {
                            restartingTrainsList.remove(j - 1);
                            return;
                        }
                    }
                }
            }
            if (col == ISHELDCHECKBOX_COLUMN) {
                ActiveTrain at = null;
                at = activeTrainsList.get(row);
                if (activeTrainsList.get(row) != null) {
                    if (!at.holdAllocation()) {
                        at.holdAllocation(true);
                        return;
                    }
                    at.holdAllocation(false);
                    // the request it was held from is looked at now, not when something else changes
                    queueScanOfAllocationRequests();
                }
            }
        }
    }

    /**
     * Table model for Allocation Request Table in Dispatcher window
     */
    public class AllocationRequestTableModel extends javax.swing.table.AbstractTableModel implements
            java.beans.PropertyChangeListener {

        public static final int TRANSIT_COLUMN = 0;
        public static final int TRANSIT_COLUMN_U = 1;
        public static final int TRAIN_COLUMN = 2;
        public static final int PRIORITY_COLUMN = 3;
        public static final int TRAINTYPE_COLUMN = 4;
        public static final int SECTION_COLUMN = 5;
        public static final int SECTION_COLUMN_U = 6;
        public static final int STATUS_COLUMN = 7;
        public static final int OCCUPANCY_COLUMN = 8;
        public static final int SECTIONLENGTH_COLUMN = 9;
        public static final int ALLOCATEBUTTON_COLUMN = 10;
        public static final int CANCELBUTTON_COLUMN = 11;
        public static final int MAX_COLUMN = 11;

        public AllocationRequestTableModel() {
            super();
        }

        @Override
        public void propertyChange(java.beans.PropertyChangeEvent e) {
            if (e.getPropertyName().equals("length")) {
                fireTableDataChanged();
            }
        }

        @Override
        public Class<?> getColumnClass(int c) {
            if (c == CANCELBUTTON_COLUMN) {
                return JButton.class;
            }
            if (c == ALLOCATEBUTTON_COLUMN) {
                return JButton.class;
            }
            //if (c == CANCELRESTART_COLUMN) {
            //    return JButton.class;
            //}
            return String.class;
        }

        @Override
        public int getColumnCount() {
            return MAX_COLUMN + 1;
        }

        @Override
        public int getRowCount() {
            return (allocationRequests.size());
        }

        @Override
        public boolean isCellEditable(int r, int c) {
            if (c == CANCELBUTTON_COLUMN) {
                return (true);
            }
            if (c == ALLOCATEBUTTON_COLUMN) {
                return (true);
            }
            return (false);
        }

        @Override
        public String getColumnName(int col) {
            switch (col) {
                case TRANSIT_COLUMN:
                    return Bundle.getMessage("TransitColumnSysTitle");
                case TRANSIT_COLUMN_U:
                    return Bundle.getMessage("TransitColumnTitle");
                case TRAIN_COLUMN:
                    return Bundle.getMessage("TrainColumnTitle");
                case PRIORITY_COLUMN:
                    return Bundle.getMessage("PriorityLabel");
                case TRAINTYPE_COLUMN:
                    return Bundle.getMessage("TrainTypeColumnTitle");
                case SECTION_COLUMN:
                    return Bundle.getMessage("SectionColumnSysTitle");
                case SECTION_COLUMN_U:
                    return Bundle.getMessage("SectionColumnTitle");
                case STATUS_COLUMN:
                    return Bundle.getMessage("StatusColumnTitle");
                case OCCUPANCY_COLUMN:
                    return Bundle.getMessage("OccupancyColumnTitle");
                case SECTIONLENGTH_COLUMN:
                    return Bundle.getMessage("SectionLengthColumnTitle");
                case ALLOCATEBUTTON_COLUMN:
                    return Bundle.getMessage("AllocateButton");
                case CANCELBUTTON_COLUMN:
                    return Bundle.getMessage("ButtonCancel");
                default:
                    return "";
            }
        }

        public int getPreferredWidth(int col) {
            switch (col) {
                case TRANSIT_COLUMN:
                case TRANSIT_COLUMN_U:
                case TRAIN_COLUMN:
                    return new JTextField(17).getPreferredSize().width;
                case PRIORITY_COLUMN:
                    return new JTextField(8).getPreferredSize().width;
                case TRAINTYPE_COLUMN:
                    return new JTextField(15).getPreferredSize().width;
                case SECTION_COLUMN:
                    return new JTextField(25).getPreferredSize().width;
                case STATUS_COLUMN:
                    return new JTextField(15).getPreferredSize().width;
                case OCCUPANCY_COLUMN:
                    return new JTextField(10).getPreferredSize().width;
                case SECTIONLENGTH_COLUMN:
                    return new JTextField(8).getPreferredSize().width;
                case ALLOCATEBUTTON_COLUMN:
                    return new JTextField(12).getPreferredSize().width;
                case CANCELBUTTON_COLUMN:
                    return new JTextField(10).getPreferredSize().width;
                default:
                    // fall through
                    break;
            }
            return new JTextField(5).getPreferredSize().width;
        }

        @Override
        public Object getValueAt(int r, int c) {
            AllocationRequest ar = getAllocationRequest(r);
            if (ar == null) {
                return null;
            }
            // the auto allocator may dispose the request on its own thread as its row is drawn, which clears its train
            // and Section: read each once, and draw a disposed request's row empty until it is taken out
            ActiveTrain at = ar.getActiveTrain();
            Section section = ar.getSection();
            if (at == null || section == null) {
                return null;
            }
            Transit transit = at.getTransit();
            switch (c) {
                case TRANSIT_COLUMN:
                    return transit != null ? transit.getSystemName() : "";
                case TRANSIT_COLUMN_U:
                    if (transit != null && transit.getUserName() != null) {
                        return (transit.getUserName());
                    } else {
                        return "";
                    }
                case TRAIN_COLUMN:
                    return (at.getTrainName());
                case PRIORITY_COLUMN:
                    return ("   " + at.getPriority());
                case TRAINTYPE_COLUMN:
                    return (at.getTrainTypeText());
                case SECTION_COLUMN:
                    return (section.getSystemName());
                case SECTION_COLUMN_U:
                    if (section.getUserName() != null) {
                        return (section.getUserName());
                    } else {
                        return "<none>";
                    }
                case STATUS_COLUMN:
                    if (section.getState() == Section.FREE) {
                        return Bundle.getMessage("FREE");
                    }
                    return Bundle.getMessage("ALLOCATED");
                case OCCUPANCY_COLUMN:
                    if (!_HasOccupancyDetection) {
                        return Bundle.getMessage("UNKNOWN");
                    }
                    if (section.getOccupancy() == Section.OCCUPIED) {
                        return Bundle.getMessage("OCCUPIED");
                    }
                    return Bundle.getMessage("UNOCCUPIED");
                case SECTIONLENGTH_COLUMN:
                    return ("  " + section.getLengthI(_UseScaleMeters, _LayoutScale));
                case ALLOCATEBUTTON_COLUMN:
                    return Bundle.getMessage("AllocateButton");
                case CANCELBUTTON_COLUMN:
                    return Bundle.getMessage("ButtonCancel");
                default:
                    return (" ");
            }
        }

        @Override
        public void setValueAt(Object value, int row, int col) {
            if (col == ALLOCATEBUTTON_COLUMN) {
                // open an allocate window
                allocateRequested(row);
            }
            if (col == CANCELBUTTON_COLUMN) {
                // open an allocate window
                cancelAllocationRequest(row);
            }
        }
    }

    /**
     * Table model for Allocated Section Table
     */
    public class AllocatedSectionTableModel extends javax.swing.table.AbstractTableModel implements
            java.beans.PropertyChangeListener {

        public static final int TRANSIT_COLUMN = 0;
        public static final int TRANSIT_COLUMN_U = 1;
        public static final int TRAIN_COLUMN = 2;
        public static final int SECTION_COLUMN = 3;
        public static final int SECTION_COLUMN_U = 4;
        public static final int OCCUPANCY_COLUMN = 5;
        public static final int USESTATUS_COLUMN = 6;
        public static final int RELEASEBUTTON_COLUMN = 7;
        public static final int MAX_COLUMN = 7;

        public AllocatedSectionTableModel() {
            super();
        }

        @Override
        public void propertyChange(java.beans.PropertyChangeEvent e) {
            if (e.getPropertyName().equals("length")) {
                fireTableDataChanged();
            }
        }

        @Override
        public Class<?> getColumnClass(int c) {
            if (c == RELEASEBUTTON_COLUMN) {
                return JButton.class;
            }
            return String.class;
        }

        @Override
        public int getColumnCount() {
            return MAX_COLUMN + 1;
        }

        @Override
        public int getRowCount() {
            return (allocatedSections.size());
        }

        @Override
        public boolean isCellEditable(int r, int c) {
            if (c == RELEASEBUTTON_COLUMN) {
                return (true);
            }
            return (false);
        }

        @Override
        public String getColumnName(int col) {
            switch (col) {
                case TRANSIT_COLUMN:
                    return Bundle.getMessage("TransitColumnSysTitle");
                case TRANSIT_COLUMN_U:
                    return Bundle.getMessage("TransitColumnTitle");
                case TRAIN_COLUMN:
                    return Bundle.getMessage("TrainColumnTitle");
                case SECTION_COLUMN:
                    return Bundle.getMessage("AllocatedSectionColumnSysTitle");
                case SECTION_COLUMN_U:
                    return Bundle.getMessage("AllocatedSectionColumnTitle");
                case OCCUPANCY_COLUMN:
                    return Bundle.getMessage("OccupancyColumnTitle");
                case USESTATUS_COLUMN:
                    return Bundle.getMessage("UseStatusColumnTitle");
                case RELEASEBUTTON_COLUMN:
                    return Bundle.getMessage("ReleaseButton");
                default:
                    return "";
            }
        }

        public int getPreferredWidth(int col) {
            switch (col) {
                case TRANSIT_COLUMN:
                case TRANSIT_COLUMN_U:
                case TRAIN_COLUMN:
                    return new JTextField(17).getPreferredSize().width;
                case SECTION_COLUMN:
                case SECTION_COLUMN_U:
                    return new JTextField(25).getPreferredSize().width;
                case OCCUPANCY_COLUMN:
                    return new JTextField(10).getPreferredSize().width;
                case USESTATUS_COLUMN:
                    return new JTextField(15).getPreferredSize().width;
                case RELEASEBUTTON_COLUMN:
                    return new JTextField(12).getPreferredSize().width;
                default:
                    // fall through
                    break;
            }
            return new JTextField(5).getPreferredSize().width;
        }

        @Override
        public Object getValueAt(int r, int c) {
            Object[] sections = allocatedSections.toArray(); // as it is now: another thread may take one out
            if (r >= sections.length) {
                return null;
            }
            AllocatedSection as = (AllocatedSection) sections[r];
            switch (c) {
                case TRANSIT_COLUMN:
                    return (as.getActiveTrain().getTransit().getSystemName());
                case TRANSIT_COLUMN_U:
                    if (as.getActiveTrain().getTransit() != null && as.getActiveTrain().getTransit().getUserName() != null) {
                        return (as.getActiveTrain().getTransit().getUserName());
                    } else {
                        return "";
                    }
                case TRAIN_COLUMN:
                    return (as.getActiveTrain().getTrainName());
                case SECTION_COLUMN:
                    if (as.getSection() != null) {
                        return (as.getSection().getSystemName());
                    } else {
                        return "<none>";
                    }
                case SECTION_COLUMN_U:
                    if (as.getSection() != null && as.getSection().getUserName() != null) {
                        return (as.getSection().getUserName());
                    } else {
                        return "<none>";
                    }
                case OCCUPANCY_COLUMN:
                    if (!_HasOccupancyDetection) {
                        return Bundle.getMessage("UNKNOWN");
                    }
                    if (as.getSection().getOccupancy() == Section.OCCUPIED) {
                        return Bundle.getMessage("OCCUPIED");
                    }
                    return Bundle.getMessage("UNOCCUPIED");
                case USESTATUS_COLUMN:
                    if (!as.getEntered()) {
                        return Bundle.getMessage("NotEntered");
                    }
                    if (as.getExited()) {
                        return Bundle.getMessage("Exited");
                    }
                    return Bundle.getMessage("Entered");
                case RELEASEBUTTON_COLUMN:
                    return Bundle.getMessage("ReleaseButton");
                default:
                    return (" ");
            }
        }

        @Override
        public void setValueAt(Object value, int row, int col) {
            if (col == RELEASEBUTTON_COLUMN) {
                releaseAllocatedSectionFromTable(row);
            }
        }
    }

    /*
     * Mouse popup stuff
     */

    /**
     * Process the column header click
     * @param e     the evnt data
     * @param table the JTable
     */
    protected void showTableHeaderPopup(JmriMouseEvent e, JTable table) {
        JPopupMenu popupMenu = new JPopupMenu();
        XTableColumnModel tcm = (XTableColumnModel) table.getColumnModel();
        for (int i = 0; i < tcm.getColumnCount(false); i++) {
            TableColumn tc = tcm.getColumnByModelIndex(i);
            String columnName = table.getModel().getColumnName(i);
            if (columnName != null && !columnName.equals("")) {
                JCheckBoxMenuItem menuItem = new JCheckBoxMenuItem(table.getModel().getColumnName(i), tcm.isColumnVisible(tc));
                menuItem.addActionListener(new HeaderActionListener(tc, tcm));
                popupMenu.add(menuItem);
            }

        }
        popupMenu.show(e.getComponent(), e.getX(), e.getY());
    }

    /**
     * Adds the column header pop listener to a JTable using XTableColumnModel
     * @param table The JTable effected.
     */
    protected void addMouseListenerToHeader(JTable table) {
        JmriMouseListener mouseHeaderListener = new TableHeaderListener(table);
        table.getTableHeader().addMouseListener(JmriMouseListener.adapt(mouseHeaderListener));
    }

    protected static class HeaderActionListener implements ActionListener {

        TableColumn tc;
        XTableColumnModel tcm;

        HeaderActionListener(TableColumn tc, XTableColumnModel tcm) {
            this.tc = tc;
            this.tcm = tcm;
        }

        @Override
        public void actionPerformed(ActionEvent e) {
            JCheckBoxMenuItem check = (JCheckBoxMenuItem) e.getSource();
            //Do not allow the last column to be hidden
            if (!check.isSelected() && tcm.getColumnCount(true) == 1) {
                return;
            }
            tcm.setColumnVisible(tc, check.isSelected());
        }
    }

    /**
     * Class to support Columnheader popup menu on XTableColum model.
     */
    class TableHeaderListener extends JmriMouseAdapter {

        JTable table;

        TableHeaderListener(JTable tbl) {
            super();
            table = tbl;
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public void mousePressed(JmriMouseEvent e) {
            if (e.isPopupTrigger()) {
                showTableHeaderPopup(e, table);
            }
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public void mouseReleased(JmriMouseEvent e) {
            if (e.isPopupTrigger()) {
                showTableHeaderPopup(e, table);
            }
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public void mouseClicked(JmriMouseEvent e) {
            if (e.isPopupTrigger()) {
                showTableHeaderPopup(e, table);
            }
        }
    }

    /** For each train, the Sections it has been reported as waiting for because of its own tail. */
    private final java.util.Map<ActiveTrain, java.util.Set<Section>> reportedOwnTail = new java.util.WeakHashMap<>();

    /**
     * A train can't be allocated a Section because it is occupied: if it is
     * occupied by the train's own tail, say so, once for each train and
     * Section, with what to change. Nothing else changes: the Section is still
     * not allocated.
     *
     * @param at the train
     * @param s  the occupied Section
     */
    /**
     * Say why a Section is occupied only by the given train, where train
     * tracking is sure of it. Such a Section can be allocated to the train: it
     * is in it already, as when it ran past the end of the Section before.
     *
     * @param at the train
     * @param s  the Section
     * @return how it is known, or null if the Section is not known to be
     *         occupied only by the train
     */
    @CheckForNull
    String onlyThisTrain(@Nonnull ActiveTrain at, @Nonnull Section s) {
        return OwnTailCheck.onlyThisTrain(at.getTrainName(), at.getRosterEntry(), s,
                InstanceManager.getNullableDefault(jmri.TrainRecordManager.class));
    }

    private void reportIfOwnTail(ActiveTrain at, Section s) {
        synchronized (reportedOwnTail) {
            if (reportedOwnTail.containsKey(at) && reportedOwnTail.get(at).contains(s)) {
                return;
            }
        }
        List<Block> trainBlocks = new ArrayList<>();
        for (AllocatedSection as : at.getAllocatedSectionList()) {
            for (Block b : as.getSection().getBlockList()) {
                if (b.getState() == Block.OCCUPIED) {
                    trainBlocks.add(b);
                }
            }
        }
        String how = OwnTailCheck.ownTail(at.getTrainName(), at.getRosterEntry(), trainBlocks, s,
                InstanceManager.getNullableDefault(jmri.TrainRecordManager.class));
        if (how == null) {
            return;
        }
        synchronized (reportedOwnTail) {
            reportedOwnTail.computeIfAbsent(at, k -> new HashSet<>()).add(s);
        }
        log.warn("{}: Section {} can't be allocated, as the train's own tail occupies it ({})."
                + " The train waits for itself, and trains behind it wait too. This happens when a train"
                + " stops with its tail short of the end of the Section behind it, and its route then goes"
                + " back through that Section. Give the loco a speed profile, or the Section it stops in"
                + " a stopping sensor, so that it stops clear",
                at.getTrainName(), s.getDisplayName(USERSYS), how);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DispatcherFrame.class);

}
