package jmri.jmrit.simpleclock.configurexml;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Locale;
import jmri.InstanceManager;
import jmri.Timebase;
import jmri.time.TimePreferences;
import jmri.time.implementation.TimeProviderStateKeeper;
import org.jdom2.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static jmri.Timebase.ClockInitialRunState.DO_NOTHING;
import static jmri.Timebase.ClockInitialRunState.DO_START;
import static jmri.Timebase.ClockInitialRunState.DO_STOP;

/**
 * Handle XML persistance of SimpleTimebase objects.
 *
 * @author Bob Jacobsen Copyright (c) 2003, 2008, 2017
 */
public class SimpleTimebaseXml extends jmri.configurexml.AbstractXmlAdapter {

    public SimpleTimebaseXml() {
    }

    /**
     * Default implementation for storing the contents of a SimpleTimebase.
     *
     * @param o Object to start process, but not actually used
     * @return Element containing the complete info
     */
    @Override
    public Element store(Object o) {

        Timebase clock = InstanceManager.getDefault(jmri.Timebase.class);

        Element elem = new Element("timebase");
        elem.setAttribute("class", this.getClass().getName());

        var loadAndStorePreferences = InstanceManager.getDefault(jmri.configurexml.LoadAndStorePreferences.class);
        if (! loadAndStorePreferences.isExcludeTimebase() ) {
            elem.setAttribute("time", clock.getStartTime().toString());
        }

        elem.setAttribute("rate", "" + clock.userGetRate());
        elem.setAttribute("startrate", "" + clock.getStartRate());
        elem.setAttribute("run", (clock.getClockInitialRunState() == DO_START ? "yes" : "no"));
        elem.setAttribute("master", (clock.getInternalMaster() ? "yes" : "no"));
        if (!clock.getInternalMaster()) {
            elem.setAttribute("mastername", clock.getMasterName());
        }
        elem.setAttribute("sync", (clock.getSynchronize() ? "yes" : "no"));
        elem.setAttribute("correct", (clock.getCorrectHardware() ? "yes" : "no"));
        elem.setAttribute("display", (clock.use12HourDisplay() ? "yes" : "no"));
        elem.setAttribute("startstopped", (clock.getClockInitialRunState() == DO_STOP ? "yes" : "no"));
        elem.setAttribute("startrunning", ((clock.getClockInitialRunState() == DO_START) ? "yes" : "no"));
        elem.setAttribute("startsettime", (clock.getStartSetTime() ? "yes" : "no"));
        elem.setAttribute("startclockoption", Integer.toString(
                clock.getStartClockOption()));
        elem.setAttribute("showbutton", (clock.getShowStopButton() ? "yes" : "no"));
        elem.setAttribute("startsetrate", (clock.getSetRateAtStart() ? "yes" : "no"));

        return elem;
    }

    @Override
    public boolean load(Element shared, Element perNode) {
        boolean result = true;
        Timebase clock = InstanceManager.getDefault(jmri.Timebase.class);
        // the display settings are now in Preferences
        boolean ignoreDisplay = InstanceManager.getDefault(TimePreferences.class).isIgnoreOldFileSettings();
        String val, val2;
        if (shared.getAttribute("master") != null) {
            val = shared.getAttributeValue("master");
            if (val.equals("yes")) {
                clock.setInternalMaster(true, false);
            }
            if (val.equals("no")) {
                clock.setInternalMaster(false, false);
                if (shared.getAttribute("mastername") != null) {
                    clock.setMasterName(shared.getAttributeValue("mastername"));
                }
            }
        }
        if (shared.getAttribute("sync") != null) {
            val = shared.getAttributeValue("sync");
            if (val.equals("yes")) {
                clock.setSynchronize(true, false);
            }
            if (val.equals("no")) {
                clock.setSynchronize(false, false);
            }
        }
        if (shared.getAttribute("correct") != null) {
            val = shared.getAttributeValue("correct");
            if (val.equals("yes")) {
                clock.setCorrectHardware(true, false);
            }
            if (val.equals("no")) {
                clock.setCorrectHardware(false, false);
            }
        }
        if (!ignoreDisplay && shared.getAttribute("display") != null) {
            val = shared.getAttributeValue("display");
            if (val.equals("yes")) {
                clock.set12HourDisplay(true, false);
            }
            if (val.equals("no")) {
                clock.set12HourDisplay(false, false);
            }
        }
        if (!ignoreDisplay && shared.getAttribute("showbutton") != null) {
            val = shared.getAttributeValue("showbutton");
            if (val.equals("yes")) {
                clock.setShowStopButton(true);
            }
            if (val.equals("no")) {
                clock.setShowStopButton(false);
            }
        }
        // the restored state replaces the start options, so restore it before they are applied
        InstanceManager.getDefault(TimeProviderStateKeeper.class).panelFileLoaded();
        if ("yes".equals(shared.getAttributeValue("startrunning"))) {
            setRun(clock, true);
            clock.setClockInitialRunState(DO_START);
        } else if ("yes".equals(shared.getAttributeValue("startstopped"))) {
            setRun(clock, false);
            clock.setClockInitialRunState(DO_STOP);
        } else if (shared.getAttribute("startrunning") != null){
            clock.setClockInitialRunState(DO_NOTHING);
        } else {
            // legacy XML
            if (shared.getAttribute("run") != null) {
                val = shared.getAttributeValue("run");
                if (val.equals("yes")) {
                    setRun(clock, true);
                    clock.setClockInitialRunState(DO_START);
                }
                if (val.equals("no")) {
                    setRun(clock, false);
                    clock.setClockInitialRunState(DO_STOP);
                }
            }
        }
        if (shared.getAttribute("startsetrate") != null) {
            val = shared.getAttributeValue("startsetrate");
            clock.setSetRateAtStart(!val.equals("no"));
        }
        boolean hasRate = false;
        if (shared.getAttribute("startrate") != null) {
            try {
                double r = shared.getAttribute("startrate").getDoubleValue();
                clock.setStartRate(r);
                hasRate = true;
            } catch (org.jdom2.DataConversionException e2) {
                log.error("Cannot convert start rate", e2);
                result = false;
            }
        }
        if (!hasRate && shared.getAttribute("rate") != null) {
            try {
                double r = shared.getAttribute("rate").getDoubleValue();
                clock.setStartRate(r);
                hasRate = true;
            } catch (org.jdom2.DataConversionException e2) {
                log.error("Cannot convert rate", e2);
                result = false;
            }
        }
        if (clock.getSetRateAtStart() && hasRate && !isRestored()) {
            try {
                clock.userSetRate(clock.getStartRate());
            } catch (jmri.TimebaseRateException e1) {
                log.error("Cannot restore rate: {}", clock.getStartRate(), e1);
                result = false;
            }
        }
        if (shared.getAttribute("startsettime") != null) {
            val = shared.getAttributeValue("startsettime");
            if (val.equals("yes")) {
                if (shared.getAttribute("time") != null) {
                    val2 = shared.getAttributeValue("time");
                    try {
                        clock.setStartSetTime(true, format.parse(val2));
                        setTime(clock, format.parse(val2));
                    } catch (ParseException e) {
                        // if non-invertable date format, just skip
                        log.warn("Cannot set date using value stored in file: {}", val2);
                        result = false;
                    }
                }
            } else if (val.equals("no")) {
                if (shared.getAttribute("time") != null) {
                    val2 = shared.getAttributeValue("time");
                    try {
                        clock.setStartSetTime(false, format.parse(val2));
                    } catch (ParseException e) {
                        // if non-invertable date format, just skip
                        log.warn("Cannot set date using value stored in file: {}", val2);
                        result = false;
                    }
                }
            }
        } else if (shared.getAttribute("time") != null) {
            // this only to preserve previous behavior for preexisting files
            val2 = shared.getAttributeValue("time");
            try {
                clock.setStartSetTime(true, format.parse(val2));
                setTime(clock, format.parse(val2));
            } catch (ParseException e) {
                // if non-invertable date format, just skip
                log.warn("Cannot set date using value stored in file: {}", val2);
                result = false;
            }
        }
        if (shared.getAttribute("startclockoption") != null) {
            if (!ignoreDisplay) {
                int option = Integer.parseInt(shared.getAttribute(
                        "startclockoption").getValue());
                clock.setStartClockOption(option);
            }
            clock.initializeClock();
        }
        clock.initializeHardwareClock();
        return result;
    }

    // Conversion format for dates created by Java Date.toString().
    // The Locale needs to be always US, irrelevant from computer's and program's settings!
    final SimpleDateFormat format = new SimpleDateFormat("EEE MMM dd HH:mm:ss zzz yyyy", Locale.US);

    @Override
    public int loadOrder() {
        return jmri.Manager.TIMEBASE;
    }

    // a later panel file must not replace the state from the previous session
    private static boolean isRestored() {
        return InstanceManager.getDefault(TimeProviderStateKeeper.class).isRestored();
    }

    // a clock that can't start or stop now still loads the rest of its settings
    private void setRun(Timebase clock, boolean run) {
        if (isRestored()) {
            return;
        }
        try {
            clock.setRun(run);
        } catch (IllegalStateException e) {
            log.warn("Stored run state not applied to clock {}: {}", clock.getClass().getName(), e.getMessage());
        }
    }

    // a clock that can't set its time now still loads the rest of its settings
    private void setTime(Timebase clock, java.util.Date time) {
        if (isRestored()) {
            return;
        }
        try {
            clock.setTime(time);
        } catch (IllegalStateException e) {
            log.warn("Stored time not applied to clock {}: {}", clock.getClass().getName(), e.getMessage());
        }
    }

    private static final Logger log = LoggerFactory.getLogger(SimpleTimebaseXml.class);

}
