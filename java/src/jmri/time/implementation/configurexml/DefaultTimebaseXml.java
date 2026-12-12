package jmri.time.implementation.configurexml;

import jmri.InstanceManager;
import jmri.Timebase;

import org.jdom2.Element;

/**
 * Store and load the hardware clock settings of a DefaultTimebase.
 * <p>
 * The time providers store their own data, and the internal clock stores the
 * start options. {@link jmri.time.TimePreferences} has the display options.
 * <p>
 * The file uses the jmri.time words: the generator is the clock that the
 * others follow. The Timebase methods still say master: internalGenerator
 * stores getInternalMaster(), and generatorName stores getMasterName().
 * <p>
 * Older panel files store all of these settings as attributes of the timebase
 * element. {@link jmri.jmrit.simpleclock.configurexml.SimpleTimebaseXml}
 * loads them.
 */
public class DefaultTimebaseXml extends jmri.configurexml.AbstractXmlAdapter {

    @Override
    public Element store(Object o) {
        Timebase clock = (Timebase) o;

        Element element = new Element("timebase");
        element.setAttribute("class", this.getClass().getName());

        element.addContent(new Element("internalGenerator").addContent(yesNo(clock.getInternalMaster())));
        if (!clock.getInternalMaster() && clock.getMasterName() != null) {
            element.addContent(new Element("generatorName").addContent(clock.getMasterName()));
        }
        element.addContent(new Element("synchronize").addContent(yesNo(clock.getSynchronize())));
        element.addContent(new Element("correctHardware").addContent(yesNo(clock.getCorrectHardware())));

        return element;
    }

    /**
     * Load the settings, then open the clock window and start the hardware
     * clocks. The internal clock loads before this and applies the start
     * options.
     */
    @Override
    public boolean load(Element shared, Element perNode) {
        Timebase clock = InstanceManager.getDefault(Timebase.class);

        String text = shared.getChildTextTrim("internalGenerator");
        if (text != null) {
            clock.setInternalMaster(isYes(text), false);
            String generatorName = shared.getChildTextTrim("generatorName");
            if (!isYes(text) && generatorName != null) {
                clock.setMasterName(generatorName);
            }
        }
        text = shared.getChildTextTrim("synchronize");
        if (text != null) {
            clock.setSynchronize(isYes(text), false);
        }
        text = shared.getChildTextTrim("correctHardware");
        if (text != null) {
            clock.setCorrectHardware(isYes(text), false);
        }

        // the window is a preference, so a second panel file must not open it again
        if (!clock.getIsInitialized()) {
            clock.initializeClock();
        }

        clock.initializeHardwareClock();
        return true;
    }

    @Override
    public int loadOrder() {
        return jmri.Manager.TIMEBASE;
    }

    private static String yesNo(boolean value) {
        return value ? "yes" : "no";
    }

    private static boolean isYes(String text) {
        return "yes".equals(text);
    }

//    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DefaultTimebaseXml.class);
}
