package jmri.jmrit.dispatcher;

import java.io.File;
import java.util.Set;
import java.util.function.IntConsumer;

import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.ScaleManager;
import jmri.configurexml.AbstractXmlAdapter.EnumIO;
import jmri.configurexml.AbstractXmlAdapter.EnumIoNamesNumbers;
import jmri.jmrit.dispatcher.DispatcherFrame.TrainsFrom;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.util.FileUtil;

import org.jdom2.Document;
import org.jdom2.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles reading and writing of Dispatcher options to disk as an XML file
 * called "dispatcher-options.xml" in the user's preferences area.
 * <p>
 * This class manipulates the files conforming to the dispatcher-options DTD
 * <p>
 * The file is written when the user requests that options be saved. If the
 * dispatcheroptions.xml file is present when Dispatcher is started, it is read
 * and options set accordingly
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
 * @author Dave Duchamp Copyright (C) 2008
 */
public class OptionsFile extends jmri.jmrit.XmlFile implements InstanceManagerAutoDefault {

    public OptionsFile() {
        super();
    }

    static final EnumIO<DispatcherFrame.TrainsFrom> trainsFromEnumMap = new EnumIoNamesNumbers<>(DispatcherFrame.TrainsFrom.class);

    // operational variables
    protected DispatcherFrame dispatcher = null;
    private static String defaultFileName = FileUtil.getUserFilesPath() + "dispatcher" + FileUtil.SEPARATOR + "dispatcheroptions.xml";
    private static String oldFileName = FileUtil.getUserFilesPath() + "dispatcheroptions.xml";

    public static void setDefaultFileName(String testLocation) {
        defaultFileName = testLocation;
    }
    private Document doc = null;
    private Element root = null;

    /**
     * Read Dispatcher Options from a file in the user's preferences directory.  The default
     * location is within the dispatcher directory.  The previous location is also supported.
     * If the file containing Dispatcher Options does not exist, this routine returns quietly.
     * <p>The lename attribute is deprecated at 5.1.3. The current value will be retained.
     *
     * @param f   The dispatcher instance.
     * @throws org.jdom2.JDOMException  if dispatcher parameter logically incorrect
     * @throws java.io.IOException    if dispatcher parameter not found
     */
    public void readDispatcherOptions(DispatcherFrame f) throws org.jdom2.JDOMException, java.io.IOException {
        // check if a file exists
        String optionsFileName = getOptionsFileLocation();
        if (optionsFileName != null) {
            // file is present,
            log.debug("Reading Dispatcher options from file {}", optionsFileName);
            root = rootFromName(optionsFileName);
            dispatcher = f;
            if (root != null) {
                // there is a file
                Element options = root.getChild("options");
                if (options != null) {
                    // there are options defined, read and set Dispatcher options
                    if (options.getAttribute("lename") != null) {
                        // there is a layout editor name selected
                        String leName = options.getAttribute("lename").getValue();

                        // get list of Layout Editor panels
                        // Note: While editor is deprecated, retain the value for backward compatibility.
                        Set<LayoutEditor> layoutEditorList = InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class);
                        if (layoutEditorList.isEmpty()) {
                            log.warn("Dispatcher options specify a Layout Editor panel that is not present.");
                        } else {
                            boolean found = false;
                            for (LayoutEditor editor : layoutEditorList) {
                                if (leName.equals(editor.getTitle())) {
                                    found = true;
                                    dispatcher.setLayoutEditor(editor);
                                }
                            }
                            if (!found) {
                                log.warn("Layout Editor panel - {} - not found.", leName);
                            }
                        }
                    }
                    if (options.getAttribute("usesignaltype") != null) {
                        switch (options.getAttribute("usesignaltype").getValue()) {
                            case "signalmast":
                                dispatcher.setSignalType(DispatcherFrame.SIGNALMAST);
                                break;
                            case "sectionsallocated":
                                dispatcher.setSignalType(DispatcherFrame.SECTIONSALLOCATED);
                                break;
                            default:
                                dispatcher.setSignalType(DispatcherFrame.SIGNALHEAD);
                        }
                    }
                    if (options.getAttribute("useconnectivity") != null) {
                        dispatcher.setUseConnectivity(true);
                        if (options.getAttribute("useconnectivity").getValue().equals("no")) {
                            dispatcher.setUseConnectivity(false);
                        }
                    }
                    if (options.getAttribute("trainsfrom") != null) {
                        dispatcher.setTrainsFrom(trainsFromEnumMap.inputFromAttribute(options.getAttribute("trainsfrom")));
                    } else {
                        log.warn("Old Style dispatcheroptions file found - will be converted when saved");
                    if (options.getAttribute("trainsfromroster") != null &&
                            options.getAttribute("trainsfromroster").getValue().equals("yes")) {
                        dispatcher.setTrainsFrom(TrainsFrom.TRAINSFROMROSTER);
                    } else if (options.getAttribute("trainsfromtrains") != null &&
                            options.getAttribute("trainsfromtrains").getValue().equals("no")) {
                        dispatcher.setTrainsFrom(TrainsFrom.TRAINSFROMOPS);
                    } else if (options.getAttribute("trainsfromuser") != null &&
                            options.getAttribute("trainsfromuser").getValue().equals("no")) {
                        dispatcher.setTrainsFrom(TrainsFrom.TRAINSFROMUSER);
                    }
                    }
                    if (options.getAttribute("autoallocate") != null) {
                        dispatcher.setAutoAllocate(false);
                        if (options.getAttribute("autoallocate").getValue().equals("yes")) {
                            dispatcher.setAutoAllocate(true);
                        }
                    }
                    if (options.getAttribute("autorelease") != null) {
                        dispatcher.setAutoRelease(false);
                        if (options.getAttribute("autorelease").getValue().equals("yes")) {
                            dispatcher.setAutoRelease(true);
                        }
                    }
                    if (options.getAttribute("autoturnouts") != null) {
                        dispatcher.setAutoTurnouts(true);
                        if (options.getAttribute("autoturnouts").getValue().equals("no")) {
                            dispatcher.setAutoTurnouts(false);
                        }
                    }
                    if (options.getAttribute("trustknownturnouts") != null) {
                        dispatcher.setTrustKnownTurnouts(false);
                        if (options.getAttribute("trustknownturnouts").getValue().equals("yes")) {
                            dispatcher.setTrustKnownTurnouts(true);
                        }
                    }
                    if (options.getAttribute("useturnoutconnectiondelay") != null) {
                        dispatcher.setUseTurnoutConnectionDelay(false);
                        if (options.getAttribute("useturnoutconnectiondelay").getValue().equals("yes")) {
                            dispatcher.setUseTurnoutConnectionDelay(true);
                        }
                    }
                    if (options.getAttribute("waitwheretrainscanstop") != null) {
                        dispatcher.setWaitWhereTrainsCanStop(
                                options.getAttribute("waitwheretrainscanstop").getValue().equals("yes"));
                    }
                    if (options.getAttribute("preventdeadlock") != null) {
                        dispatcher.setPreventDeadlock(options.getAttribute("preventdeadlock").getValue().equals("yes"));
                    }
                    if (options.getAttribute("useoccupiedtrackspeed") != null) {
                        dispatcher.setUseOccupiedTrackSpeed(false);
                        if (options.getAttribute("useoccupiedtrackspeed").getValue().equals("yes")) {
                            dispatcher.setUseOccupiedTrackSpeed(true);
                        }
                    }
                    if (options.getAttribute("keepoffentryexitroutes") != null) {
                        dispatcher.setKeepOffEntryExitRoutes(
                                options.getAttribute("keepoffentryexitroutes").getValue().equals("yes"));
                    }
                    // written only when on
                    dispatcher.setStopForBlockAheadTooSoon(options.getAttribute("stopforblockaheadtoosoon") != null
                            && options.getAttribute("stopforblockaheadtoosoon").getValue().equals("yes"));
                    if (options.getAttribute("keepofftrackaheadoftrains") != null) {
                        dispatcher.setKeepOffTrackAheadOfTrains(
                                options.getAttribute("keepofftrackaheadoftrains").getValue().equals("yes"));
                    }
                    if (options.getAttribute("keepoffwarranttrack") != null) {
                        dispatcher.setKeepOffWarrantTrack(
                                options.getAttribute("keepoffwarranttrack").getValue().equals("yes"));
                    }
                    if (options.getAttribute("usestricttraintracking") != null) {
                        dispatcher.setUseStrictTrainTracking(true);
                        if (options.getAttribute("usestricttraintracking").getValue().equals("no")) {
                            dispatcher.setUseStrictTrainTracking(false);
                        }
                    }
                    if (options.getAttribute("usedarkblocks") != null) {
                        dispatcher.setUseDarkBlocks(
                                options.getAttribute("usedarkblocks").getValue().equals("yes"));
                    }
                    if (options.getAttribute("stopbydistanceasbefore") != null) {
                        dispatcher.setStopByDistanceAsBefore(
                                options.getAttribute("stopbydistanceasbefore").getValue().equals("yes"));
                    }
                    if (options.getAttribute("stopsensorsatfirstreport") != null) {
                        dispatcher.setStopSensorsAtFirstReport(
                                options.getAttribute("stopsensorsatfirstreport").getValue().equals("yes"));
                    }
                    if (options.getAttribute("emergencystoppaststoppingsensor") != null) {
                        dispatcher.setEmergencyStopPastStoppingSensor(
                                options.getAttribute("emergencystoppaststoppingsensor").getValue().equals("yes"));
                    }
                    if (options.getAttribute("stopresponsetime") != null) {
                        String s = options.getAttribute("stopresponsetime").getValue();
                        try {
                            dispatcher.setStopResponseTime(Integer.parseInt(s));
                        } catch (IllegalArgumentException e) {
                            log.warn("Dispatcher options: stop response time \"{}\" not used: {}", s, e.getMessage());
                        }
                    }
                    readNumber(options, "minthrottleinterval", dispatcher::setMinThrottleInterval);
                    readNumber(options, "fullramptime", dispatcher::setFullRampTime);
                    if (options.getAttribute("holdturnouts") != null) {
                        dispatcher.setHoldTurnouts(options.getAttribute("holdturnouts").getValue().equals("yes"));
                    }
                    if (options.getAttribute("holdtrainswhilepoweroff") != null) {
                        dispatcher.setHoldTrainsWhilePowerOff(
                                options.getAttribute("holdtrainswhilepoweroff").getValue().equals("yes"));
                    }
                    readNumber(options, "powerresumedelay", dispatcher::setPowerResumeDelay);
                    if (options.getAttribute("hasoccupancydetection") != null) {
                        dispatcher.setHasOccupancyDetection(true);
                        if (options.getAttribute("hasoccupancydetection").getValue().equals("no")) {
                            dispatcher.setHasOccupancyDetection(false);
                        }
                    }
                    if (options.getAttribute("sslcheckdirectionsensors") != null) {
                        dispatcher.setSetSSLDirectionalSensors(true);
                        if (options.getAttribute("sslcheckdirectionsensors").getValue().equals("no")) {
                            dispatcher.setSetSSLDirectionalSensors(false);
                        }
                    }
                    if (options.getAttribute("shortactivetrainnames") != null) {
                        dispatcher.setShortActiveTrainNames(true);
                        if (options.getAttribute("shortactivetrainnames").getValue().equals("no")) {
                            dispatcher.setShortActiveTrainNames(false);
                        }
                    }
                    if (options.getAttribute("shortnameinblock") != null) {
                        dispatcher.setShortNameInBlock(true);
                        if (options.getAttribute("shortnameinblock").getValue().equals("no")) {
                            dispatcher.setShortNameInBlock(false);
                        }
                    }
                    if (options.getAttribute("extracolorforallocated") != null) {
                        dispatcher.setExtraColorForAllocated(true);
                        if (options.getAttribute("extracolorforallocated").getValue().equals("no")) {
                            dispatcher.setExtraColorForAllocated(false);
                        }
                    }
                    if (options.getAttribute("nameinallocatedblock") != null) {
                        dispatcher.setNameInAllocatedBlock(true);
                        if (options.getAttribute("nameinallocatedblock").getValue().equals("no")) {
                            dispatcher.setNameInAllocatedBlock(false);
                        }
                    }
                    if (options.getAttribute("supportvsdecoder") != null) {
                        dispatcher.setSupportVSDecoder(true);
                        if (options.getAttribute("supportvsdecoder").getValue().equals("no")) {
                            dispatcher.setSupportVSDecoder(false);
                        }
                    }
                    if (options.getAttribute("layoutscale") != null) {
                        String s = (options.getAttribute("layoutscale")).getValue();
                        dispatcher.setScale(ScaleManager.getScale(s));
                    }
                    if (options.getAttribute("usescalemeters") != null) {
                        dispatcher.setUseScaleMeters(true);
                        if (options.getAttribute("usescalemeters").getValue().equals("no")) {
                            dispatcher.setUseScaleMeters(false);
                        }
                    }
                    if (options.getAttribute("userosterentryinblock") != null) {
                        dispatcher.setRosterEntryInBlock(false);
                        if (options.getAttribute("userosterentryinblock").getValue().equals("yes")) {
                            dispatcher.setRosterEntryInBlock(true);
                        }
                    }
                    if (options.getAttribute("stoppingspeedname") != null) {
                        dispatcher.setStoppingSpeedName((options.getAttribute("stoppingspeedname")).getValue());
                    }

                    log.debug("  Options: {}, Detection={}, AutoAllocate={}, AutoTurnouts={}, SetSSLDirectionSensors={}",
                            (dispatcher.getSignalTypeString()),
                            (dispatcher.getAutoAllocate()?"yes":"no"),
                            (dispatcher.getAutoTurnouts()?"yes":"no"),
                            (dispatcher.getSetSSLDirectionalSensors()?"yes":"no"));
                }
            }
        } else {
            log.debug("No Dispatcher options file found at {} or {}, using defaults", defaultFileName, oldFileName);
        }
    }

    /**
     * Read an option that is a whole number. One that can't be read is left
     * as it is, with a warning, so that Dispatcher still opens.
     */
    private static void readNumber(Element options, String name, IntConsumer option) {
        String s = options.getAttributeValue(name);
        if (s == null) {
            return;
        }
        int number;
        try {
            number = Integer.parseInt(s);
        } catch (NumberFormatException e) {
            log.warn("Dispatcher options: {} \"{}\" not used: {}", name, s, e.getMessage());
            return;
        }
        option.accept(number);
    }

    /**
     * Select a file location.
     * @return which location to use or null if none.
     */
    private String getOptionsFileLocation() {
        if (checkFile(defaultFileName)) {
            if (checkFile(oldFileName)) {
                // Both files exist, check file modification times
                try {
                    long newFileTime = FileUtil.getFile(defaultFileName).lastModified();
                    long oldFileTime = FileUtil.getFile(oldFileName).lastModified();
                    if (oldFileTime > newFileTime) {
                        return oldFileName;
                    }
                } catch (java.io.IOException ioe) {
                    log.error("IO Exception while selecting which file to load :: {}", ioe.getMessage());
                }
            }
            return defaultFileName;
        } else if (checkFile(oldFileName)) {
            return oldFileName;
        }
        return null;
    }

    /**
     * Write out Dispatcher options to a file in the user's preferences directory.
     * <p>The lename attribute is deprecated at 5.1.3.  The current value will be retained.
     * @param f Dispatcher instance.
     * @throws java.io.IOException Thrown if dispatcher option file not found
     */
    public void writeDispatcherOptions(DispatcherFrame f) throws java.io.IOException {
        log.debug("Saving Dispatcher options to file {}", defaultFileName);
        dispatcher = f;
        root = new Element("dispatcheroptions");
        doc = newDocument(root, dtdLocation + "dispatcher-options.dtd");
        // add XSLT processing instruction
        // <?xml-stylesheet type="text/xsl" href="XSLT/block-values.xsl"?>
        java.util.Map<String, String> m = new java.util.HashMap<>();
        m.put("type", "text/xsl");
        m.put("href", xsltLocation + "dispatcheroptions.xsl");
        org.jdom2.ProcessingInstruction p = new org.jdom2.ProcessingInstruction("xml-stylesheet", m);
        doc.addContent(0, p);

        // save Dispatcher Options in xml format
        Element options = new Element("options");
        LayoutEditor le = dispatcher.getLayoutEditor();
        if (le != null) {
            options.setAttribute("lename", le.getTitle());
        }
        options.setAttribute("useconnectivity", "" + (dispatcher.getUseConnectivity() ? "yes" : "no"));
        options.setAttribute("trainsfrom", trainsFromEnumMap.outputFromEnum(dispatcher.getTrainsFrom()));
        options.setAttribute("autoallocate", "" + (dispatcher.getAutoAllocate() ? "yes" : "no"));
        options.setAttribute("autorelease", "" + (dispatcher.getAutoRelease() ? "yes" : "no"));
        options.setAttribute("autoturnouts", "" + (dispatcher.getAutoTurnouts() ? "yes" : "no"));
        options.setAttribute("trustknownturnouts", "" + (dispatcher.getTrustKnownTurnouts() ? "yes" : "no"));
        options.setAttribute("useturnoutconnectiondelay", "" + (dispatcher.getUseTurnoutConnectionDelay() ? "yes" : "no"));
        options.setAttribute("useoccupiedtrackspeed", "" + (dispatcher.getUseOccupiedTrackSpeed() ? "yes" : "no"));
        if (dispatcher.getKeepOffWarrantTrack()) {
            options.setAttribute("keepoffwarranttrack", "yes");
        }
        if (dispatcher.getKeepOffTrackAheadOfTrains()) {
            options.setAttribute("keepofftrackaheadoftrains", "yes");
        }
        if (dispatcher.getKeepOffEntryExitRoutes()) {
            options.setAttribute("keepoffentryexitroutes", "yes");
        }
        if (dispatcher.getStopForBlockAheadTooSoon()) {
            options.setAttribute("stopforblockaheadtoosoon", "yes");
        }
        options.setAttribute("waitwheretrainscanstop", "" + (dispatcher.getWaitWhereTrainsCanStop() ? "yes" : "no"));
        options.setAttribute("preventdeadlock", "" + (dispatcher.getPreventDeadlock() ? "yes" : "no"));
        options.setAttribute("usestricttraintracking", "" + (dispatcher.getUseStrictTrainTracking() ? "yes" : "no"));
        options.setAttribute("stopbydistanceasbefore", "" + (dispatcher.getStopByDistanceAsBefore() ? "yes" : "no"));
        options.setAttribute("stopsensorsatfirstreport", "" + (dispatcher.getStopSensorsAtFirstReport() ? "yes" : "no"));
        options.setAttribute("emergencystoppaststoppingsensor",
                "" + (dispatcher.getEmergencyStopPastStoppingSensor() ? "yes" : "no"));
        options.setAttribute("usedarkblocks", "" + (dispatcher.getUseDarkBlocks() ? "yes" : "no"));
        options.setAttribute("minthrottleinterval", "" + (dispatcher.getMinThrottleInterval()));
        options.setAttribute("stopresponsetime", "" + dispatcher.getStopResponseTime());
        options.setAttribute("fullramptime", "" + (dispatcher.getFullRampTime()));
        options.setAttribute("holdturnouts", "" + (dispatcher.getHoldTurnouts() ? "yes" : "no"));
        if (dispatcher.getHoldTrainsWhilePowerOff()) {
            options.setAttribute("holdtrainswhilepoweroff", "yes");
        }
        options.setAttribute("powerresumedelay", "" + dispatcher.getPowerResumeDelay());
        options.setAttribute("hasoccupancydetection", "" + (dispatcher.getHasOccupancyDetection() ? "yes" : "no"));
        options.setAttribute("sslcheckdirectionsensors", "" + (dispatcher.getSetSSLDirectionalSensors() ? "yes" : "no"));
        options.setAttribute("shortactivetrainnames", "" + (dispatcher.getShortActiveTrainNames() ? "yes" : "no"));
        options.setAttribute("shortnameinblock", "" + (dispatcher.getShortNameInBlock() ? "yes" : "no"));
        options.setAttribute("extracolorforallocated", "" + (dispatcher.getExtraColorForAllocated() ? "yes" : "no"));
        options.setAttribute("nameinallocatedblock", "" + (dispatcher.getNameInAllocatedBlock() ? "yes" : "no"));
        options.setAttribute("supportvsdecoder", "" + (dispatcher.getSupportVSDecoder() ? "yes" : "no"));
        options.setAttribute("layoutscale", dispatcher.getScale().getScaleName());
        options.setAttribute("usescalemeters", "" + (dispatcher.getUseScaleMeters() ? "yes" : "no"));
        options.setAttribute("userosterentryinblock", "" + (dispatcher.getRosterEntryInBlock() ? "yes" : "no"));
        options.setAttribute("stoppingspeedname", dispatcher.getStoppingSpeedName());
        switch (dispatcher.getSignalType()) {
            case DispatcherFrame.SIGNALMAST:
                options.setAttribute("usesignaltype", "signalmast");
                break;
            case DispatcherFrame.SECTIONSALLOCATED:
                options.setAttribute("usesignaltype", "sectionsallocated");
                break;
            default:
                options.setAttribute("usesignaltype", "signalhead");
        }
        root.addContent(options);

        // write out the file
        try {
            if (!checkFile(defaultFileName)) {
                // file does not exist, create it
                File file = new File(defaultFileName);
                if (file.getParentFile() != null) {
                    FileUtil.createDirectory(file.getParentFile()); // a new profile hasn't the folder yet
                }
                if (!file.createNewFile()) // create new file and check result
                {
                    log.error("createNewFile failed");
                }
            }
            // write content to file
            writeXML(findFile(defaultFileName), doc);
            updateOldLocation();
        } catch (java.io.IOException ioe) {
            log.error("IO Exception {}", ioe.getMessage());
            throw (ioe);
        }
    }

    /**
     * To maintain backward support, the updated options file is copied to the old location.
     */
    private void updateOldLocation() {
        if (checkFile(oldFileName)) {
            log.debug("Replace {} with a copy of {}", oldFileName, defaultFileName);
            try {
                File source = FileUtil.getFile(defaultFileName);
                File dest = FileUtil.getFile(oldFileName);
                FileUtil.copy(source, dest);
            } catch (java.io.IOException ioe) {
                log.error("IO Exception while updating old file :: {}", ioe.getMessage());
            }
        }
    }

    private static final Logger log = LoggerFactory.getLogger(OptionsFile.class);
}
