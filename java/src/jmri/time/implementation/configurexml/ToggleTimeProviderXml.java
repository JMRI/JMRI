package jmri.time.implementation.configurexml;

import java.util.Objects;

import jmri.InstanceManager;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.ToggleTimeProvider;

import org.jdom2.Element;

/**
 * Store and load a ToggleTimeProvider.
 */
public class ToggleTimeProviderXml extends AbstractTimeConsumerXml {

    @Override
    public Element store(Object o) {
        ToggleTimeProvider p = (ToggleTimeProvider) o;

        Element element = new Element("ToggleTimeProvider");
        element.setAttribute("class", this.getClass().getName());
        element.addContent(new Element("systemName").addContent(p.getSystemName()));

        storeCommon(p, element);

        storeLink(element, "default", p.getDefaultTimeProvider());
        storeLink(element, "alternate", p.getAlternateTimeProvider());
        element.addContent(new Element("alternateActive").addContent(p.isAlternateActive() ? "yes" : "no"));
        element.addContent(new Element("stopOld").addContent(p.isStopOld() ? "yes" : "no"));
        element.addContent(new Element("restartStopped").addContent(p.isRestartStopped() ? "yes" : "no"));
        if (p.getAlternateMessage() != null) {
            element.addContent(new Element("alternateMessage").addContent(p.getAlternateMessage()));
        }

        return element;
    }

    private static void storeLink(Element element, String childName, TimeProvider tp) {
        if (tp != null) {
            element.addContent(new Element(childName).addContent(tp.getSystemName()));
        }
    }

    @Override
    public boolean load(Element shared, Element perNode) throws JmriConfigureXmlException {
        String sys = getSystemName(shared);
        String uname = getUserName(shared);

        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(sys);

        if (tp == null) {
            tp = new ToggleTimeProvider(sys, getInternalTimeProvider(), getInternalTimeProvider()).init();
            InstanceManager.getDefault(TimeProviderManager.class).register(tp);
        }

        if (!Objects.equals(uname, tp.getUserName())) {
            tp.setUserName(uname);
        }

        loadCommon(tp, shared);

        if (tp instanceof ToggleTimeProvider) {
            ((ToggleTimeProvider) tp).setStopOld("yes".equals(shared.getChildTextTrim("stopOld")));
            ((ToggleTimeProvider) tp).setRestartStopped("yes".equals(shared.getChildTextTrim("restartStopped")));
            ((ToggleTimeProvider) tp).setAlternateMessage(shared.getChildText("alternateMessage"));
        }

        return true;
    }

    /** {@inheritDoc} */
    @Override
    public boolean loadLinks(Element shared) {
        String sys = getSystemName(shared);
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(sys);
        if (!(tp instanceof ToggleTimeProvider)) {
            return true;
        }
        ToggleTimeProvider p = (ToggleTimeProvider) tp;
        boolean defaultLoaded = loadLink(shared, "default", p::setDefaultTimeProvider);
        boolean alternateLoaded = loadLink(shared, "alternate", p::setAlternateTimeProvider);
        p.loadAlternateActive("yes".equals(shared.getChildTextTrim("alternateActive")));
        return defaultLoaded && alternateLoaded;
    }

}
