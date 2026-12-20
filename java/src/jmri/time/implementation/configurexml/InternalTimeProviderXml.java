package jmri.time.implementation.configurexml;

import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Objects;

import jmri.InstanceManager;
import jmri.configurexml.LoadAndStorePreferences;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.time.RateSetter;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.time.implementation.TimeProviderStateKeeper;
import jmri.time.rate.configurexml.ChangeableDoubleRateXml;

import org.jdom2.Element;

/**
 * Store and load an InternalTimeProvider.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public class InternalTimeProviderXml extends jmri.managers.configurexml.AbstractNamedBeanManagerConfigXML {

    @Override
    public Element store(Object o) {
        InternalTimeProvider p = (InternalTimeProvider) o;

        Element element = new Element("InternalTimeProvider");
        element.setAttribute("class", this.getClass().getName());
        element.addContent(new Element("systemName").addContent(p.getSystemName()));

        storeCommon(p, element);

        element.addContent(new Element("isRunning").addContent(p.isRunning() ? "yes" : "no"));
        ChangeableDoubleRateXml.store(p.getRate(), element);

        // The time is not stored. Without the option to set the time at
        // start, the time provider starts at the computer time, as with
        // SimpleTimebase, and the panel file does not change at each store.
        element.addContent(new Element("setStartRun").addContent(p.isSetStartRun() ? "yes" : "no"));
        element.addContent(new Element("startRun").addContent(p.getStartRun() ? "yes" : "no"));
        element.addContent(new Element("setStartRate").addContent(p.isSetStartRate() ? "yes" : "no"));
        element.addContent(new Element("startRate").addContent(Double.toString(p.getStartRate())));
        element.addContent(new Element("setStartTime").addContent(p.isSetStartTime() ? "yes" : "no"));
        if (!InstanceManager.getDefault(LoadAndStorePreferences.class).isExcludeTimebase()) {
            element.addContent(new Element("startTime").addContent(p.getStartTime().toString()));
        }

        return element;
    }

    @Override
    public boolean load(Element shared, Element perNode) throws JmriConfigureXmlException {
        String sys = getSystemName(shared);
        String uname = getUserName(shared);

        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(sys);
        // a later panel file must not replace the state from the previous session
        boolean keepState = tp != null && InstanceManager.getDefault(TimeProviderStateKeeper.class).isRestored();

        if (tp == null) {
            InternalTimeProvider newTimeProvider = new InternalTimeProvider(sys, uname).init();
            // start it, as the manager does with the internal time provider that it makes
            newTimeProvider.start();
            InstanceManager.getDefault(TimeProviderManager.class).register(newTimeProvider);
            tp = newTimeProvider;
        }

        if (!Objects.equals(uname, tp.getUserName())) {
            tp.setUserName(uname);
        }

        loadCommon(tp, shared);

        if (tp instanceof InternalTimeProvider) {
            InternalTimeProvider idt = (InternalTimeProvider)tp;

            Element elem = shared.getChild("isRunning");
            if (elem != null && !keepState) {
                if (elem.getTextTrim().equals("yes")) {
                    idt.start();
                } else {
                    idt.stop();
                }
            }

            elem = shared.getChild("rate");
            if (elem != null && !keepState) {
                try  {
                    double rate = Double.parseDouble(elem.getTextTrim());
                    // a hand-edited rate of 0 would otherwise freeze the clock
                    if (!idt.getRate().isRateInRange(rate)) {
                        log.error("Stored rate {} is outside {} - {}, keeping {}", rate,
                                idt.getRate().getMinimumRate(), idt.getRate().getMaximumRate(), idt.getRate().getRate());
                    } else {
                        ((RateSetter) idt.getRate()).setRate(rate);
                    }
                } catch (NumberFormatException e) {
                    log.error("Rate is not a double: {}", elem.getTextTrim());
                    return false;
                }
            }

            return loadStartOptions(idt, shared, keepState);
        } else {
            log.error("The loaded time provider is not an InternalTimeProvider: {}",
                    tp.getClass().getName());
            return false;
        }
    }

    /**
     * Load the start options and apply them: first the run state, then the
     * rate and last the time, as SimpleTimebaseXml does. With keepState, the
     * options are loaded but not applied.
     */
    private boolean loadStartOptions(InternalTimeProvider idt, Element shared, boolean keepState) {
        boolean result = true;

        String text = shared.getChildTextTrim("setStartRun");
        if (text != null) {
            idt.setSetStartRun("yes".equals(text));
            idt.setStartRun("yes".equals(shared.getChildTextTrim("startRun")));
            if (idt.isSetStartRun() && !keepState) {
                if (idt.getStartRun()) {
                    idt.start();
                } else {
                    idt.stop();
                }
            }
        }

        text = shared.getChildTextTrim("setStartRate");
        if (text != null) {
            idt.setSetStartRate("yes".equals(text));
        }
        text = shared.getChildTextTrim("startRate");
        if (text != null) {
            try {
                double startRate = Double.parseDouble(text);
                if (!idt.getRate().isRateInRange(startRate)) {
                    log.error("Stored start rate {} is outside {} - {}, keeping {}", startRate,
                            idt.getRate().getMinimumRate(), idt.getRate().getMaximumRate(), idt.getStartRate());
                } else {
                    idt.setStartRate(startRate);
                    if (idt.isSetStartRate() && !keepState) {
                        ((RateSetter) idt.getRate()).setRate(startRate);
                    }
                }
            } catch (NumberFormatException e) {
                log.error("Start rate is not a double: {}", text);
                result = false;
            }
        }

        text = shared.getChildTextTrim("setStartTime");
        if (text != null) {
            idt.setSetStartTime("yes".equals(text));
        }
        // the Exclude Timebase preference leaves out the start time
        text = shared.getChildTextTrim("startTime");
        if (text != null) {
            try {
                idt.setStartTime(ZonedDateTime.parse(text));
                if (idt.isSetStartTime() && !keepState) {
                    idt.setDateTime(idt.getStartTime());
                }
            } catch (DateTimeParseException e) {
                log.error("Start time is not a ZonedDateTime: {}", text);
                result = false;
            }
        }

        return result;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(InternalTimeProviderXml.class);
}
