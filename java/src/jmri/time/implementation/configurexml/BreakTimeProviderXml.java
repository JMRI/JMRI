package jmri.time.implementation.configurexml;

import java.util.Objects;

import jmri.InstanceManager;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.BreakTimeProvider;

import org.jdom2.Element;

/**
 * Store and load a BreakTimeProvider.
 */
public class BreakTimeProviderXml extends AbstractTimeConsumerXml {

    @Override
    public Element store(Object o) {
        BreakTimeProvider p = (BreakTimeProvider) o;

        Element element = new Element("BreakTimeProvider");
        element.setAttribute("class", this.getClass().getName());
        element.addContent(new Element("systemName").addContent(p.getSystemName()));

        storeCommon(p, element);

        storeLink(element, "normal", p.getNormalTimeProvider());
        storeLink(element, "break", p.getBreakTimeProvider());
        element.addContent(new Element("breakActive").addContent(p.isBreakActive() ? "yes" : "no"));
        element.addContent(new Element("stopOld").addContent(p.isStopOld() ? "yes" : "no"));
        if (p.getBreakMessage() != null) {
            element.addContent(new Element("breakMessage").addContent(p.getBreakMessage()));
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
            tp = new BreakTimeProvider(sys, getInternalTimeProvider(), getInternalTimeProvider()).init();
            InstanceManager.getDefault(TimeProviderManager.class).register(tp);
        }

        if (!Objects.equals(uname, tp.getUserName())) {
            tp.setUserName(uname);
        }

        loadCommon(tp, shared);

        if (tp instanceof BreakTimeProvider) {
            ((BreakTimeProvider) tp).setStopOld("yes".equals(shared.getChildTextTrim("stopOld")));
            ((BreakTimeProvider) tp).setBreakMessage(shared.getChildText("breakMessage"));
        }

        return true;
    }

    /** {@inheritDoc} */
    @Override
    public boolean loadLinks(Element shared) {
        String sys = getSystemName(shared);
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(sys);
        if (!(tp instanceof BreakTimeProvider)) {
            return true;
        }
        BreakTimeProvider p = (BreakTimeProvider) tp;
        boolean normalLoaded = loadLink(shared, "normal", p::setNormalTimeProvider);
        boolean breakLoaded = loadLink(shared, "break", p::setBreakTimeProvider);
        p.loadBreakActive("yes".equals(shared.getChildTextTrim("breakActive")));
        return normalLoaded && breakLoaded;
    }

}
